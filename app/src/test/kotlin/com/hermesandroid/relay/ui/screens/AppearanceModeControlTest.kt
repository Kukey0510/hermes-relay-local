package com.hermesandroid.relay.ui.screens

import androidx.datastore.preferences.core.mutablePreferencesOf
import com.hermesandroid.relay.data.AppearancePreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class AppearanceModeControlTest {
    @Test
    fun savedModeAlwaysResolvesToLight() {
        for (preference in listOf("auto", "light", "dark")) {
            val saved = mutablePreferencesOf(AppearancePreferences.themeKey to preference)
            assertEquals("light", AppearancePreferences.decode(saved).themePreference)
        }
    }

    @Test
    fun legacyFixedThemeIdsRemainSelectedWithLightAppearance() {
        for (id in listOf("nous-blue", "midnight")) {
            val saved = mutablePreferencesOf(
                AppearancePreferences.themeKey to "auto",
                AppearancePreferences.appThemeKey to id,
            )
            val restored = AppearancePreferences.decode(saved)
            assertEquals("light", restored.themePreference)
            assertEquals(id, restored.appThemeId)
        }
    }
}
