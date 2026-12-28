package com.hermesandroid.relay.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.state.updateAppWidgetState
import com.hermesandroid.relay.auth.AuthManager
import com.hermesandroid.relay.auth.CertPinStore
import com.hermesandroid.relay.data.ConnectionStore
import com.hermesandroid.relay.network.relay.ChannelMultiplexer
import com.hermesandroid.relay.network.upstream.HermesApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class PanelWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PanelWidget()

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        super.onUpdate(context, manager, appWidgetIds)
        appWidgetIds.forEach { widgetId ->
            context.sendBroadcast(
                PanelWidgetRefreshReceiver.intent(context, widgetId, PanelWidgetRefreshReceiver.INITIAL_UPDATE),
            )
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { PanelWidgetRefreshReceiver.cancel(it) }
        super.onDeleted(context, appWidgetIds)
    }
}

class PanelWidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val selected = PanelView.fromName(action.removePrefix(ACTION_PREFIX))
        if (action != INITIAL_UPDATE && action != REFRESH && selected == null) return
        val widgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID,
        )
        Log.i("PanelWidget", "onReceive action=$action widgetId=$widgetId")
        val appContext = context.applicationContext
        val owner = ComponentName(appContext, PanelWidgetReceiver::class.java)
        if (AppWidgetManager.getInstance(appContext).getAppWidgetInfo(widgetId)?.provider != owner) return

        if (action == INITIAL_UPDATE && jobs[widgetId]?.isActive == true) return
        cancel(widgetId)
        val pending = goAsync()
        val job = receiverScope.launch {
            try {
                withTimeoutOrNull(14_000) { refresh(appContext, widgetId, selected) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                Log.w("PanelWidget", "Widget state update failed")
            }
        }
        jobs[widgetId] = job
        job.invokeOnCompletion {
            if (jobs[widgetId] == job) jobs.remove(widgetId)
            pending.finish()
        }
    }

    private suspend fun refresh(context: Context, widgetId: Int, selection: PanelView?) {
        val id = GlanceAppWidgetManager(context).getGlanceIdBy(widgetId)
        val widget = PanelWidget()
        var view = PanelView.QUOTA
        var previousQuota: WidgetQuota? = null
        updateAppWidgetState(context, id) { prefs ->
            view = selection ?: PanelView.fromName(prefs[PanelView.selectedKey]) ?: PanelView.QUOTA
            prefs[PanelView.selectedKey] = view.name
            previousQuota = PanelWidgetCache.decode(prefs[view.cacheKey])?.quota
            prefs[PanelWidgetCache.refreshingAtKey] = System.currentTimeMillis()
        }
        widget.update(context, id)

        // B37：状态页只读本地状态（relay 连接 + 截屏/无障碍权限），不用打服务器。
        if (view == PanelView.STATUS) {
            updateAppWidgetState(context, id) { prefs ->
                prefs.remove(PanelWidgetCache.refreshingAtKey)
                prefs.remove(view.failedKey)
            }
            widget.update(context, id)
            return
        }

        // Keystore initialization can block in a platform call. Keep the broadcast
        // deadline independent of that call, and cancel its job when we stop waiting.
        val request = receiverScope.async(Dispatchers.IO) { fetch(context, view, previousQuota) }
        val result = try {
            withTimeoutOrNull(12_000) { request.await() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            request.cancel()
        }
        updateAppWidgetState(context, id) { prefs ->
            prefs.remove(PanelWidgetCache.refreshingAtKey)
            if (result == null) {
                prefs[view.failedKey] = true
            } else {
                prefs.remove(view.failedKey)
                prefs[view.cacheKey] = Json.encodeToString(result)
            }
        }
        widget.update(context, id)
    }

    private suspend fun fetch(context: Context, view: PanelView, previousQuota: WidgetQuota?): PanelWidgetCache {
        val connection = checkNotNull(ConnectionStore.persistedActiveConnection(context).first())
        val bearer = checkNotNull(
            AuthManager(
                context, ChannelMultiplexer(), receiverScope,
                connectionId = connection.id,
                tokenStoreKey = connection.tokenStoreKey,
                eagerHydrate = false,
            ).getApiKey(),
        )
        val client = HermesApiClient(
            baseUrl = connection.apiServerUrl,
            apiKey = bearer,
            httpClient = http.newBuilder()
                .certificatePinner(CertPinStore(context).buildPinnerSnapshotFor(connection.apiServerUrl))
                .build(),
        )
        val cache = PanelWidgetCache(connection.id, connection.apiServerUrl)
        val content = when (view) {
            PanelView.QUOTA -> cache.copy(
                quota = client.getPanelQuota().getOrThrow().widgetQuota(previousQuota)
                    ?: error("quota unavailable"),
            )
            PanelView.IDEAS -> cache.copy(titles = client.getPanelIdeas().getOrThrow().widgetIdeaTitles())
            PanelView.MEMOS -> cache.copy(titles = client.getProjectMemos().getOrThrow().widgetTodoTitles())
            // 状态页在 refresh() 里就提前 return 了，走不到这里；保留分支让 when 穷尽。
            PanelView.STATUS -> cache.copy(titles = emptyList())
        }
        return content.copy(fetchedAt = System.currentTimeMillis())
    }

    internal companion object {
        private const val ACTION_PREFIX = "com.hermesandroid.relay.widget."
        internal const val INITIAL_UPDATE = "${ACTION_PREFIX}INITIAL_UPDATE"
        internal const val REFRESH = "${ACTION_PREFIX}REFRESH"

        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        // Broadcast callbacks and refresh job bookkeeping are confined to the main thread.
        private val jobs = mutableMapOf<Int, Job>()
        private val http = OkHttpClient.Builder()
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()

        fun cancel(widgetId: Int) {
            jobs.remove(widgetId)?.cancel()
        }

        fun intent(context: Context, widgetId: Int, action: String): Intent =
            Intent(context, PanelWidgetRefreshReceiver::class.java)
                .setAction(action)
                .setData(Uri.Builder().scheme("hermes-widget").authority("panel")
                    .appendPath(widgetId.toString()).appendPath(action).build())
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)

        fun selectIntent(context: Context, widgetId: Int, view: PanelView): Intent =
            intent(context, widgetId, "$ACTION_PREFIX${view.name}")
    }
}
