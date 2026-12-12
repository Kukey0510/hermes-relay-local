package com.hermesandroid.relay.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class BottomTabRoutesTest {
    @Test
    fun bottomTabsAppearInProductOrder() {
        assertEquals(
            listOf("sessions", "scripts", "projects", "info", "bridge"),
            BottomTab.entries.map { it.destination },
        )
        for (tab in BottomTab.entries) {
            assertEquals(tab, bottomTabForRoute(tab.destination))
        }
        assertEquals(BottomTab.Chat, bottomTabForRoute(Screen.Chat.route))
        assertEquals(BottomTab.Scripts, bottomTabForRoute(Screen.ScriptDetail.route))
    }

    @Test
    fun settingsAndPreviouslyGroupedRoutesSelectBridge() {
        val routes = listOf(
            Screen.Settings.route,
            Screen.ChatSettings.route,
            Screen.VoiceSettings.route,
            Screen.PairedDevices.route,
            Screen.Plugins.route,
            Screen.PluginPage.route,
            Screen.GitState.route,
            Screen.Manage.route,
            Screen.Terminal.route,
            Screen.BotMode.route,
        )
        for (route in routes) assertEquals(route, BottomTab.Bridge, bottomTabForRoute(route))
    }
}
