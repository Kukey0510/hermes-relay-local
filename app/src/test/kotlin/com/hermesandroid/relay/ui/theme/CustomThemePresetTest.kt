package com.hermesandroid.relay.ui.theme

import androidx.compose.ui.graphics.luminance
import com.hermesandroid.relay.data.AppearancePreferences
import com.hermesandroid.relay.data.CustomThemePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomThemePresetTest {
    private val aurora = CustomThemePreset(
        id = "aurora",
        name = "  Aurora  ",
        backgroundHex = "f5f5ff",
        surfaceHex = "#E8E8FA",
        accentHex = "#5b6cff",
        textHex = "#171826",
        shapeId = "balanced",
    )

    @Test
    fun presetNormalizesStablePersistedValues() {
        val normalized = checkNotNull(aurora.normalized())
        assertEquals("Aurora", normalized.name)
        assertEquals("#F5F5FF", normalized.backgroundHex)
        assertEquals("#5B6CFF", normalized.accentHex)
        assertEquals("balanced", normalized.shapeId)
        assertTrue(normalized.hasReadableLightColors())
        assertEquals("custom:aurora", normalized.appThemeId)
    }

    @Test
    fun invalidPresetFailsClosed() {
        assertNull(aurora.copy(id = "../../escape").normalized())
        assertNull(aurora.copy(textHex = "not-a-color").normalized())
    }

    @Test
    fun persistenceIsBoundedAndRoundTrips() {
        val themes = (0 until CustomThemePreset.MAX_PRESETS + 5).map { index ->
            aurora.copy(id = "theme-$index", name = "Theme $index")
        }
        val decoded = AppearancePreferences.decodeCustomThemes(
            AppearancePreferences.encodeCustomThemes(themes),
        )
        assertEquals(CustomThemePreset.MAX_PRESETS, decoded.size)
        assertEquals("theme-0", decoded.first().id)
        assertNull(AppearancePreferences.upsertCustomTheme(decoded, aurora.copy(id = "overflow")))
        val replaced = checkNotNull(
            AppearancePreferences.upsertCustomTheme(decoded, decoded.first().copy(name = "Updated")),
        )
        assertEquals("Updated", replaced.first().name)
    }

    @Test
    fun customPaletteUsesAuthoredCoreRoles() {
        val palette = checkNotNull(aurora.normalized()).toBrandPalette()
        assertEquals(accentColor("#F5F5FF"), palette.background)
        assertEquals(accentColor("#E8E8FA"), palette.navy2)
        assertEquals(accentColor("#5B6CFF"), palette.electric)
        assertEquals(accentColor("#171826"), palette.ink)
        assertTrue(palette.background.luminance() > palette.ink.luminance())
    }

    @Test
    fun legacyJsonWithModeRestoresLightSurfacesAndRetainsAccent() {
        val json = """
            [{"id":"aurora","name":"Aurora","mode":"dark","backgroundHex":"#0B0B0F",
              "surfaceHex":"#141421","accentHex":"#5B6CFF","textHex":"#F5F6F7","shapeId":"sharp"}]
        """.trimIndent()

        val restored = AppearancePreferences.decodeCustomThemes(json).single()
        assertEquals("aurora", restored.id)
        assertEquals("Aurora", restored.name)
        assertEquals("sharp", restored.shapeId)
        assertEquals("#5B6CFF", restored.accentHex)
        assertEquals("#F6F4FB", restored.backgroundHex)
        assertEquals("#E4E1EE", restored.surfaceHex)
        assertEquals("#171826", restored.textHex)
        assertTrue(restored.hasReadableLightColors())
        val encoded = AppearancePreferences.encodeCustomThemes(listOf(restored))
        assertFalse(encoded.contains("\"mode\""))
        assertEquals(restored, AppearancePreferences.decodeCustomThemes(encoded).single())
    }
}
