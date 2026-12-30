package com.hermesandroid.relay.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import com.hermesandroid.relay.R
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
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class PanelWidgetReceiver : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        receiveAsync {
            appWidgetIds.forEach { render(context, manager, it) }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        receiveAsync { render(context, manager, appWidgetId) }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            jobs.remove(id)?.cancel()
            context.panelPreferences(id).edit().clear().apply()
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        Log.i("PanelWidget", "onReceive action=$action widgetId=$widgetId")
        val selection = tabs.entries.firstOrNull { it.value.second == action }?.key
        if (selection == null && action != ACTION_REFRESH) {
            super.onReceive(context, intent)
            return
        }
        val manager = AppWidgetManager.getInstance(context)
        if (manager.getAppWidgetInfo(widgetId)?.provider != ComponentName(context, PanelWidgetReceiver::class.java)) return
        val prefs = context.panelPreferences(widgetId)
        if (selection != null) {
            prefs.edit().putString(PanelView.selectedKey, selection.name).apply()
            receiveAsync { render(context, manager, widgetId) }
            return
        }

        val view = prefs.selectedView()
        jobs.remove(widgetId)?.cancel()
        prefs.edit().putLong(PanelWidgetCache.refreshingAtKey, System.currentTimeMillis())
            .putString("refreshing_view", view.name).apply()
        showPanel(context, manager, widgetId, view, null, refreshing = true)
        Toast.makeText(context, R.string.widget_panel_refreshing, Toast.LENGTH_SHORT).show()
        val job = receiveAsync {
            refresh(context, widgetId, view)
            render(context, manager, widgetId)
        }
        jobs[widgetId] = job
        job.invokeOnCompletion { jobs.remove(widgetId, job) }
    }

    private fun receiveAsync(block: suspend () -> Unit): Job {
        val pending = goAsync()
        val job = receiverScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("PanelWidget", "Update stopped: ${error.javaClass.simpleName}")
            }
        }
        job.invokeOnCompletion { pending.finish() }
        return job
    }

    private suspend fun refresh(context: Context, widgetId: Int, view: PanelView) {
        val prefs = context.panelPreferences(widgetId)
        val editor = prefs.edit().remove(PanelWidgetCache.refreshingAtKey).remove("refreshing_view")
        val failure = try {
            if (view == PanelView.STATUS) {
                PanelWidgetStatusReader.snapshot(context)
                editor.putLong("status_updated_at", System.currentTimeMillis())
            } else {
                val previous = PanelWidgetCache.decode(prefs.getString(view.cacheKey, null))
                // A blocking keystore call must not extend the broadcast deadline.
                val request = receiverScope.async(Dispatchers.IO) { fetch(context, view, previous) }
                val result = try {
                    withTimeoutOrNull(12_000) { request.await() }
                } finally {
                    request.cancel()
                }
                if (result == null) throw SocketTimeoutException()
                editor.putString(view.cacheKey, Json.encodeToString(result))
            }
            null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            R.string.widget_panel_timeout
        } catch (_: Disconnected) {
            R.string.widget_panel_disconnected
        } catch (_: Exception) {
            R.string.widget_panel_fetch_error
        }
        editor.putBoolean(view.failedKey, failure != null).apply()
        val message = if (failure == null) {
            val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            context.getString(R.string.widget_panel_refreshed, context.getString(view.label), time)
        } else {
            context.getString(R.string.widget_panel_refresh_failed, context.getString(failure))
        }
        Log.i("PanelWidget", "widgetId=$widgetId view=$view result=$message")
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    private class Disconnected : Exception()

    private suspend fun fetch(
        context: Context,
        view: PanelView,
        previous: PanelWidgetCache?,
    ): PanelWidgetCache {
        val connection = ConnectionStore.persistedActiveConnection(context).first() ?: throw Disconnected()
        val bearer = AuthManager(
            context, ChannelMultiplexer(), receiverScope,
            connectionId = connection.id,
            tokenStoreKey = connection.tokenStoreKey,
            eagerHydrate = false,
        ).getApiKey() ?: throw Disconnected()
        val client = HermesApiClient(
            baseUrl = connection.apiServerUrl,
            apiKey = bearer,
            httpClient = http.newBuilder()
                .certificatePinner(CertPinStore(context).buildPinnerSnapshotFor(connection.apiServerUrl))
                .build(),
        )
        val previousQuota = previous?.takeIf { it.belongsTo(connection) }?.quota
        val cache = PanelWidgetCache(connection.id, connection.apiServerUrl)
        val content = when (view) {
            PanelView.QUOTA -> cache.copy(
                quota = client.getPanelQuota().getOrThrow().widgetQuota(previousQuota)
                    ?: error("quota unavailable"),
            )
            PanelView.IDEAS -> cache.copy(titles = client.getPanelIdeas().getOrThrow().widgetIdeaTitles())
            PanelView.MEMOS -> cache.copy(titles = client.getProjectMemos().getOrThrow().widgetTodoTitles())
            PanelView.STATUS -> error("Local snapshot only")
        }
        return content.copy(fetchedAt = System.currentTimeMillis())
    }

    internal companion object {
        const val ACTION_REFRESH = "com.hermesandroid.relay.widget.REFRESH"
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private val jobs = mutableMapOf<Int, Job>()
        private val http = OkHttpClient.Builder()
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }
}
