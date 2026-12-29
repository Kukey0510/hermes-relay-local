package com.hermesandroid.relay.widget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.hermesandroid.relay.R
import com.hermesandroid.relay.data.ConnectionStore
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import java.text.DateFormat
import java.util.Date

internal class PanelWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val widgetId = GlanceAppWidgetManager(context).getAppWidgetId(id)
        // B38：状态快照绝不能把整块组件拖崩（读权限/设置抛异常时退回全 false）。
        val status = runCatching { PanelWidgetStatusReader.snapshot(context) }
            .getOrElse { WidgetStatus(false, null, false, false) }
        val connections = ConnectionStore.persistedActiveConnection(context).catch { emit(null) }
        val initialConnection = connections.first()
        provideContent {
            val connection by connections.collectAsState(initial = initialConnection)
            val prefs = currentState<Preferences>()
            val view = PanelView.fromName(prefs[PanelView.selectedKey]) ?: PanelView.QUOTA
            val cache = PanelWidgetCache.decode(prefs[view.cacheKey])
                ?.takeIf { it.belongsTo(connection) }
            PanelContent(
                widgetId, view, cache,
                failed = prefs[view.failedKey] == true,
                refreshing = (prefs[PanelWidgetCache.refreshingAtKey] ?: 0L).let {
                    it > 0L && System.currentTimeMillis() - it < 20_000L
                },
                status = status,
            )
        }
    }
}

private val foreground = ColorProvider(Color(0xFF171826))
private val muted = ColorProvider(Color(0xFF5A576C))
private val warning = ColorProvider(Color(0xFFB3261E))
private val selectedBackground = ColorProvider(Color(0xFFD9D5E6))

@Composable
private fun PanelContent(
    widgetId: Int,
    view: PanelView,
    cache: PanelWidgetCache?,
    failed: Boolean,
    refreshing: Boolean,
    status: WidgetStatus,
) {
    val context = LocalContext.current
    val wide = LocalSize.current.width >= 220.dp
    val refreshIntent = PanelWidgetRefreshReceiver.intent(
        context, widgetId, PanelWidgetRefreshReceiver.REFRESH,
    )
    // B38：整块 Column 不再挂 clickable —— 给根容器加 clickable 会让 Glance 把整棵树包一层
    // Box + ripple 图（真机上整块组件变空白）。刷新只走 tab 行末尾的刷新按钮。
    Column(
        GlanceModifier.fillMaxSize().appWidgetBackground()
            .background(ColorProvider(Color(0xFFF6F4FB)))
            .padding(horizontal = if (wide) 12.dp else 4.dp, vertical = 5.dp),
    ) {
        // B36：tab 行不再用 forEach + 嵌套 Box（真机上三个 tab 一个都没渲染出来、只剩 ↻ 一个子项），
        // 改成逐个写出、直接放 Row 里，也不用 defaultWeight。
        Row(
            GlanceModifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PanelButton(
                context.getString(R.string.widget_panel_quota), context.getString(R.string.widget_panel_quota),
                view == PanelView.QUOTA, wide,
                PanelWidgetRefreshReceiver.selectIntent(context, widgetId, PanelView.QUOTA),
            )
            PanelButton(
                context.getString(R.string.widget_panel_ideas), context.getString(R.string.widget_panel_ideas),
                view == PanelView.IDEAS, wide,
                PanelWidgetRefreshReceiver.selectIntent(context, widgetId, PanelView.IDEAS),
            )
            PanelButton(
                context.getString(R.string.widget_panel_memos), context.getString(R.string.widget_panel_memos),
                view == PanelView.MEMOS, wide,
                PanelWidgetRefreshReceiver.selectIntent(context, widgetId, PanelView.MEMOS),
            )
            PanelButton(
                context.getString(R.string.widget_panel_status), context.getString(R.string.widget_panel_status),
                view == PanelView.STATUS, wide,
                PanelWidgetRefreshReceiver.selectIntent(context, widgetId, PanelView.STATUS),
            )
            PanelButton(
                if (wide) context.getString(R.string.widget_panel_refresh_button) else "↻",
                context.getString(R.string.widget_panel_refresh), false, wide,
                refreshIntent, tall = wide,
            )
        }

        if (view == PanelView.STATUS) {
            StatusSection(context, status, wide)
        } else {
            cache?.quota?.let { quota ->
                PanelLine(context.getString(R.string.widget_panel_ocg_month, quota.ocgMonthly), wide)
                PanelLine(context.getString(R.string.widget_panel_codex_week, quota.codexWeekly), wide)
                quota.codexFiveHourRemaining?.let {
                    PanelLine(context.getString(R.string.widget_panel_codex_5h, it), wide)
                }
                val nextReset = shortResetTime(quota.codexFiveHourResetsAt)
                if (nextReset != null) {
                    val nextNextReset = shortResetTime(quota.codexFiveHourNextReset)
                    val text = if (nextNextReset != null) {
                        context.getString(R.string.widget_panel_codex_5h_resets, nextReset, nextNextReset)
                    } else {
                        context.getString(R.string.widget_panel_codex_5h_next, nextReset)
                    }
                    PanelLine(text, wide, secondary = true)
                }
                if (quota.stale) {
                    PanelLine(context.getString(R.string.widget_panel_stale), wide, secondary = true)
                }
            }
            val titles = cache?.titles.orEmpty()
            if (titles.isNotEmpty()) PanelLine(titles[0], wide)
            if (titles.size > 1) PanelLine(titles[1], wide)
            if (titles.size > 2) PanelLine(titles[2], wide)
            when {
                refreshing -> PanelLine(context.getString(R.string.widget_panel_loading), wide, secondary = true)
                failed -> {
                    PanelLine(context.getString(R.string.widget_panel_unavailable), wide, secondary = true)
                    val lastSuccess = cache?.let {
                        context.getString(R.string.widget_panel_last_success, formatShortTime(it.fetchedAt))
                    } ?: context.getString(R.string.widget_panel_never_updated)
                    PanelLine(lastSuccess, wide, secondary = true)
                }
                cache == null -> PanelLine(context.getString(R.string.widget_panel_loading), wide)
                cache.quota == null && cache.titles.isEmpty() -> PanelLine(context.getString(view.emptyLabel), wide)
            }
        }
    }
}

@Composable
private fun StatusSection(context: Context, status: WidgetStatus, wide: Boolean) {
    val items = status.items()
    if (items.size == 3) {
        StatusLine(context, items[0], wide)
        status.relayLastConnectedAt?.let {
            PanelLine(context.getString(R.string.widget_panel_last_online, formatShortTime(it)), wide, secondary = true)
        }
        StatusLine(context, items[1], wide)
        StatusLine(context, items[2], wide)
    }
}

@Composable
private fun StatusLine(context: Context, item: WidgetStatusItem, wide: Boolean) {
    val text = when (item) {
        WidgetStatusItem.RELAY_ONLINE -> context.getString(R.string.widget_panel_relay_online)
        WidgetStatusItem.RELAY_OFFLINE -> context.getString(R.string.widget_panel_relay_offline)
        WidgetStatusItem.SCREEN_OK -> context.getString(R.string.widget_panel_screen_ok)
        WidgetStatusItem.SCREEN_MISSING -> context.getString(R.string.widget_panel_screen_missing)
        WidgetStatusItem.ACCESSIBILITY_OK -> context.getString(R.string.widget_panel_accessibility_ok)
        WidgetStatusItem.ACCESSIBILITY_MISSING -> context.getString(R.string.widget_panel_accessibility_missing)
    }
    Text(
        text,
        modifier = GlanceModifier.fillMaxWidth(),
        maxLines = 1,
        style = TextStyle(
            color = if (item.warning) warning else foreground,
            fontSize = if (wide) 13.sp else 11.sp,
            fontWeight = if (item.warning) FontWeight.Bold else FontWeight.Normal,
        ),
    )
}

@Composable
private fun PanelButton(label: String, description: String, selected: Boolean, wide: Boolean, intent: Intent,
    tall: Boolean = false) {
    var modifier = if (selected) GlanceModifier.background(selectedBackground) else GlanceModifier
    if (tall) modifier = modifier.height(44.dp)
    Box(
        modifier = modifier
            .clickable(actionSendBroadcast(intent))
            .semantics { contentDescription = description }
            .padding(horizontal = if (wide) 8.dp else 2.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            maxLines = 1,
            style = TextStyle(
                color = foreground,
                fontSize = if (wide) 13.sp else 10.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            ),
        )
    }
}

@Composable
private fun PanelLine(text: String, wide: Boolean, secondary: Boolean = false) {
    Text(
        text,
        modifier = GlanceModifier.fillMaxWidth(),
        maxLines = 1,
        style = TextStyle(
            color = if (secondary) muted else foreground,
            fontSize = when {
                secondary -> if (wide) 10.sp else 9.sp
                wide -> 14.sp
                else -> 11.sp
            },
        ),
    )
}

private fun formatShortTime(ts: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ts))
