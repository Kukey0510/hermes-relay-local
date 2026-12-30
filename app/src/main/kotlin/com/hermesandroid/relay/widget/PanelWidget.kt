package com.hermesandroid.relay.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import com.hermesandroid.relay.R
import com.hermesandroid.relay.data.ConnectionStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal val tabs = mapOf(
    PanelView.QUOTA to (R.id.tab_quota to "ACTION_SELECT_QUOTA"),
    PanelView.IDEAS to (R.id.tab_ideas to "ACTION_SELECT_IDEAS"),
    PanelView.MEMOS to (R.id.tab_memos to "ACTION_SELECT_MEMOS"),
    PanelView.STATUS to (R.id.tab_status to "ACTION_SELECT_STATUS"),
)

internal fun Context.panelPreferences(widgetId: Int): SharedPreferences =
    getSharedPreferences("panel_widget_$widgetId", Context.MODE_PRIVATE)

internal fun SharedPreferences.selectedView(): PanelView =
    PanelView.fromName(getString(PanelView.selectedKey, null)) ?: PanelView.QUOTA

internal suspend fun render(context: Context, manager: AppWidgetManager, widgetId: Int) {
    val prefs = context.panelPreferences(widgetId)
    val view = prefs.selectedView()
    val connection = if (view != PanelView.STATUS && prefs.contains(view.cacheKey)) {
        try {
            withTimeoutOrNull(2_000) { ConnectionStore.persistedActiveConnection(context).first() }
        } catch (_: Exception) {
            null
        }
    } else null
    if (prefs.selectedView() != view || manager.getAppWidgetInfo(widgetId) == null) return
    val cache = PanelWidgetCache.decode(prefs.getString(view.cacheKey, null))
        ?.takeIf { it.belongsTo(connection) }
    val started = prefs.getLong(PanelWidgetCache.refreshingAtKey, 0L)
    val refreshing = prefs.getString("refreshing_view", null) == view.name &&
        System.currentTimeMillis() - started in 0L until 20_000L
    showPanel(context, manager, widgetId, view, cache, refreshing)
}

internal fun showPanel(
    context: Context,
    manager: AppWidgetManager,
    widgetId: Int,
    view: PanelView,
    cache: PanelWidgetCache?,
    refreshing: Boolean,
) {
    val width = manager.getAppWidgetOptions(widgetId).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
    val layout = if (useWidePanel(width)) R.layout.widget_panel_wide else R.layout.widget_panel_small
    val views = RemoteViews(context.packageName, layout)
    fun bind(id: Int, action: String) {
        val intent = Intent(context, PanelWidgetReceiver::class.java)
            .setAction(action)
            .setData(Uri.parse("hermes-widget://panel/$widgetId/$action"))
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        val pending = PendingIntent.getBroadcast(
            context, widgetId, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(id, pending)
    }
    tabs.forEach { (tab, button) ->
        val (id, action) = button
        bind(id, action)
        views.setInt(id, "setBackgroundColor", if (view == tab) 0xFFD9D5E6.toInt() else 0)
    }
    bind(R.id.btn_refresh, PanelWidgetReceiver.ACTION_REFRESH)

    val prefs = context.panelPreferences(widgetId)
    val failed = prefs.getBoolean(view.failedKey, false)
    val updated = if (view == PanelView.STATUS) prefs.getLong("status_updated_at", 0L) else cache?.fetchedAt ?: 0L
    val timestamp = when {
        updated <= 0 -> context.getString(R.string.widget_panel_never_updated)
        failed -> context.getString(R.string.widget_panel_last_success, panelTime(updated))
        else -> context.getString(R.string.widget_panel_updated_at, panelTime(updated))
    }
    val footer = if (cache?.quota?.stale == true) {
        context.getString(R.string.widget_panel_stale) + " · " + timestamp
    } else timestamp
    val status = if (view == PanelView.STATUS) {
        runCatching { PanelWidgetStatusReader.snapshot(context) }
            .getOrElse { WidgetStatus(false, null, false, false) }
    } else null
    val rows = buildList<String> {
        if (refreshing) add(context.getString(R.string.widget_panel_refreshing))
        else if (failed) add(context.getString(R.string.widget_panel_unavailable))
        when {
            status != null -> addAll(context.statusRows(status))
            cache?.quota != null -> addAll(context.quotaRows(cache.quota))
            cache == null && !failed && !refreshing -> add(context.getString(R.string.widget_panel_refresh_button))
            cache != null && cache.titles.isEmpty() -> add(context.getString(view.emptyLabel))
            else -> addAll(cache?.titles.orEmpty().take(3))
        }
    }
    val ids = listOf(R.id.line_1, R.id.line_2, R.id.line_3, R.id.line_4, R.id.line_5)
    val lines = panelLines(rows, footer)
    ids.forEachIndexed { index, id ->
        val text = lines.getOrNull(index)
        views.setViewVisibility(id, if (text == null) View.GONE else View.VISIBLE)
        views.setTextViewText(id, text.orEmpty())
        val warning = (failed && !refreshing && index == 0) ||
            status?.items()?.any { it.warning && context.statusText(it) == text } == true
        views.setTextColor(id, if (warning) 0xFFB3261E.toInt() else 0xFF171826.toInt())
    }
    manager.updateAppWidget(widgetId, views)
}

private fun Context.quotaRows(quota: WidgetQuota): List<String> = buildList {
    add(getString(R.string.widget_panel_ocg_month, quota.ocgMonthly))
    add(getString(R.string.widget_panel_codex_week, quota.codexWeekly))
    quota.codexFiveHourRemaining?.let { add(getString(R.string.widget_panel_codex_5h, it)) }
    shortResetTime(quota.codexFiveHourResetsAt)?.let { next ->
        val second = shortResetTime(quota.codexFiveHourNextReset)
        add(
            if (second == null) getString(R.string.widget_panel_codex_5h_next, next)
            else getString(R.string.widget_panel_codex_5h_resets, next, second),
        )
    }
}

private fun Context.statusRows(status: WidgetStatus): List<String> {
    val rows = status.items().map { statusText(it) }.toMutableList()
    status.relayLastConnectedAt?.let {
        rows.add(1, getString(R.string.widget_panel_last_online, panelTime(it)))
    }
    return rows
}

private fun Context.statusText(item: WidgetStatusItem): String {
    return when (item) {
        WidgetStatusItem.RELAY_ONLINE -> getString(R.string.widget_panel_relay_online)
        WidgetStatusItem.RELAY_OFFLINE -> getString(R.string.widget_panel_relay_offline)
        WidgetStatusItem.SCREEN_OK -> getString(R.string.widget_panel_screen_ok)
        WidgetStatusItem.SCREEN_MISSING -> getString(R.string.widget_panel_screen_missing)
        WidgetStatusItem.ACCESSIBILITY_OK -> getString(R.string.widget_panel_accessibility_ok)
        WidgetStatusItem.ACCESSIBILITY_MISSING -> getString(R.string.widget_panel_accessibility_missing)
    }
}

private fun panelTime(timestamp: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestamp))
