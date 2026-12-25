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
            )
        }
    }
}

private val foreground = ColorProvider(Color(0xFF171826))
private val muted = ColorProvider(Color(0xFF5A576C))
private val selectedBackground = ColorProvider(Color(0xFFD9D5E6))

@Composable
private fun PanelContent(
    widgetId: Int,
    view: PanelView,
    cache: PanelWidgetCache?,
    failed: Boolean,
    refreshing: Boolean,
) {
    val context = LocalContext.current
    val wide = LocalSize.current.width >= 220.dp
    Column(
        GlanceModifier.fillMaxSize().appWidgetBackground()
            .background(ColorProvider(Color(0xFFF6F4FB)))
            .padding(horizontal = if (wide) 12.dp else 4.dp, vertical = 5.dp),
    ) {
        Row(
            GlanceModifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PanelView.entries.forEach { tab ->
                val label = context.getString(tab.label)
                Box(
                    modifier = if (wide) GlanceModifier.defaultWeight() else GlanceModifier,
                    contentAlignment = Alignment.Center,
                ) {
                    PanelButton(
                        label, label, tab == view, wide,
                        PanelWidgetRefreshReceiver.selectIntent(context, widgetId, tab),
                    )
                }
            }
            PanelButton(
                "↻", context.getString(R.string.widget_panel_refresh), false, wide,
                PanelWidgetRefreshReceiver.intent(context, widgetId, PanelWidgetRefreshReceiver.REFRESH),
            )
        }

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
        }
        cache?.titles?.forEach { PanelLine(it, wide) }
        when {
            refreshing -> PanelLine(context.getString(R.string.widget_panel_loading), wide, secondary = true)
            failed -> {
                PanelLine(context.getString(R.string.widget_panel_unavailable), wide, secondary = true)
                val lastSuccess = cache?.let {
                    val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                        .format(Date(it.fetchedAt))
                    context.getString(R.string.widget_panel_last_success, time)
                } ?: context.getString(R.string.widget_panel_never_updated)
                PanelLine(lastSuccess, wide, secondary = true)
            }
            cache == null -> PanelLine(context.getString(R.string.widget_panel_loading), wide)
            cache.quota == null && cache.titles.isEmpty() -> PanelLine(context.getString(view.emptyLabel), wide)
        }
    }
}

@Composable
private fun PanelButton(label: String, description: String, selected: Boolean, wide: Boolean, intent: Intent) {
    val background = if (selected) GlanceModifier.background(selectedBackground) else GlanceModifier
    Box(
        modifier = background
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
