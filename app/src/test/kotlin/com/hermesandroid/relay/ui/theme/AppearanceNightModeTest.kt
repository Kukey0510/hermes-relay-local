package com.hermesandroid.relay.ui.theme

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.graphics.luminance
import androidx.datastore.preferences.core.mutablePreferencesOf
import com.hermesandroid.relay.data.AppearancePreferences
import com.hermesandroid.relay.data.CustomThemePreset
import com.hermesandroid.relay.data.normalizePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceNightModeTest {
    @Test
    fun savedModesUseLightAppearanceAndPlatformWindows() {
        for (preference in listOf("light", "dark", "auto")) {
            val saved = mutablePreferencesOf(AppearancePreferences.themeKey to preference)
            assertEquals("light", AppearancePreferences.decode(saved).themePreference)
            assertEquals(AppCompatDelegate.MODE_NIGHT_NO, AppearanceNightMode.mode)
        }
    }

    @Test
    fun allBuiltInThemesResolveToLightPalettes() {
        assertEquals(8, AppThemes.ALL.size)
        for (theme in AppThemes.ALL) {
            val saved = mutablePreferencesOf(
                AppearancePreferences.themeKey to "dark",
                AppearancePreferences.appThemeKey to theme.id,
            )
            val restored = AppearancePreferences.decode(saved)
            assertEquals(theme.id, restored.appThemeId)
            val palette = AppThemes.byId(restored.appThemeId).palette
            for (surface in listOf(palette.background, palette.surfaceLow, palette.navy2, palette.navy3)) {
                assertTrue(theme.id, surface.luminance() > 0.5f)
                assertTrue(theme.id, palette.ink.luminance() < surface.luminance())
            }
            assertTrue(theme.id, contrastRatio(palette.electric, palette.background) >= 4.5f)
        }
    }

    @Test
    fun customThemesKeepLightSurfacesWithEitherSavedPreference() {
        val custom = CustomThemePreset(
            id = "day",
            name = "Day",
            backgroundHex = "#F5F5F5",
            surfaceHex = "#FFFFFF",
            accentHex = "#0E18D6",
            textHex = "#111111",
        )
        for (preference in listOf("dark", "light")) {
            val saved = mutablePreferencesOf(
                AppearancePreferences.themeKey to preference,
                AppearancePreferences.appThemeKey to custom.appThemeId,
                AppearancePreferences.customThemesKey to AppearancePreferences.encodeCustomThemes(listOf(custom)),
            )
            val restored = AppearancePreferences.decode(saved)
            assertEquals(custom, restored.customTheme)
            assertEquals("light", restored.themePreference)
        }
    }

    @Test
    fun normalizePreferenceAlwaysReturnsLight() {
        assertEquals("light", normalizePreference(null))
        assertEquals("light", normalizePreference("sepia"))
        assertEquals("light", normalizePreference("light"))
        assertEquals("light", normalizePreference("dark"))
        assertEquals("light", normalizePreference("auto"))
    }

    @Test
    fun persistedSnapshotKeepsBuiltInAndCustomPalettesLight() {
        val saved = mutablePreferencesOf(
            AppearancePreferences.themeKey to "light",
            AppearancePreferences.appThemeKey to AppThemes.DEFAULT_ID,
        )
        val appearance = AppearancePreferences.decode(saved)
        assertEquals("light", appearance.themePreference)
        assertEquals(BrandPalettes.HermesLight, AppThemes.byId(appearance.appThemeId).palette)

        saved[AppearancePreferences.themeKey] = "auto"
        assertEquals("light", AppearancePreferences.decode(saved).themePreference)

        val custom = CustomThemePreset(
            id = "custom-preset",
            name = "Custom preset",
            backgroundHex = "#FAF9FF",
            surfaceHex = "#EBE6F2",
            accentHex = "#5B6CFF",
            textHex = "#171826",
        )
        saved[AppearancePreferences.customThemesKey] =
            AppearancePreferences.encodeCustomThemes(listOf(custom))
        saved[AppearancePreferences.appThemeKey] = custom.appThemeId
        val restoredCustom = AppearancePreferences.decode(saved)
        assertEquals(custom.id, restoredCustom.customTheme?.id)
        assertEquals(accentColor(custom.backgroundHex), restoredCustom.customTheme?.toBrandPalette()?.background)
    }
}
