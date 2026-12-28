package com.hermesandroid.relay.widget

import android.content.Context
import com.hermesandroid.relay.permissions.AppPermissionStatusProbe

/** Snapshot shown by the panel widget's STATUS tab (B37). */
internal data class WidgetStatus(
    val relayConnected: Boolean,
    val relayLastConnectedAt: Long?,
    val screenCapturePermitted: Boolean,
    val accessibilityEnabled: Boolean,
)

internal enum class WidgetStatusItem {
    RELAY_ONLINE, RELAY_OFFLINE, SCREEN_OK, SCREEN_MISSING, ACCESSIBILITY_OK, ACCESSIBILITY_MISSING;

    val warning: Boolean
        get() = this == RELAY_OFFLINE || this == SCREEN_MISSING || this == ACCESSIBILITY_MISSING
}

/** Three status rows in fixed order: relay link, screen capture grant, accessibility service. */
internal fun WidgetStatus.items(): List<WidgetStatusItem> = listOf(
    if (relayConnected) WidgetStatusItem.RELAY_ONLINE else WidgetStatusItem.RELAY_OFFLINE,
    if (screenCapturePermitted) WidgetStatusItem.SCREEN_OK else WidgetStatusItem.SCREEN_MISSING,
    if (accessibilityEnabled) WidgetStatusItem.ACCESSIBILITY_OK else WidgetStatusItem.ACCESSIBILITY_MISSING,
)

/**
 * Last-known relay socket state, written by [com.hermesandroid.relay.viewmodel.ConnectionViewModel]
 * on every connection transition so the widget can show it without a live ViewModel.
 */
internal object PanelWidgetStatusStore {
    private const val PREFS = "panel_widget_status"
    private const val KEY_CONNECTED = "relay_connected"
    private const val KEY_CONNECTED_AT = "relay_connected_at"

    fun record(context: Context, connected: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit().putBoolean(KEY_CONNECTED, connected)
        if (connected) editor.putLong(KEY_CONNECTED_AT, System.currentTimeMillis())
        editor.apply()
    }

    fun isConnected(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_CONNECTED, false)

    fun lastConnectedAt(context: Context): Long? =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_CONNECTED_AT, 0L).takeIf { it > 0L }
}

internal object PanelWidgetStatusReader {
    fun snapshot(context: Context): WidgetStatus {
        val permissions = AppPermissionStatusProbe.snapshot(context)
        return WidgetStatus(
            relayConnected = PanelWidgetStatusStore.isConnected(context),
            relayLastConnectedAt = PanelWidgetStatusStore.lastConnectedAt(context),
            screenCapturePermitted = permissions.screenCapturePermitted,
            accessibilityEnabled = permissions.accessibilityServiceEnabled,
        )
    }
}
