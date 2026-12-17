package com.hermesandroid.relay.data

import androidx.compose.ui.graphics.luminance
import com.hermesandroid.relay.ui.theme.AppearanceShape
import com.hermesandroid.relay.ui.theme.accentColor
import com.hermesandroid.relay.ui.theme.contrastRatio
import com.hermesandroid.relay.ui.theme.normalizeAccentHex
import kotlinx.serialization.Serializable

@Serializable
data class CustomThemePreset(
    val id: String,
    val name: String,
    val backgroundHex: String,
    val surfaceHex: String,
    val accentHex: String,
    val textHex: String,
    val shapeId: String = AppearanceShape.DEFAULT.id,
) {
    val appThemeId: String get() = "$APP_THEME_PREFIX$id"

    fun normalized(): CustomThemePreset? {
        val normalizedId = id.trim().take(64).takeIf { it.matches(ID_PATTERN) } ?: return null
        val normalizedName = name.trim().replace(WHITESPACE, " ").take(MAX_NAME_LENGTH)
            .takeIf(String::isNotBlank) ?: return null
        return copy(
            id = normalizedId,
            name = normalizedName,
            backgroundHex = normalizeAccentHex(backgroundHex) ?: return null,
            surfaceHex = normalizeAccentHex(surfaceHex) ?: return null,
            accentHex = normalizeAccentHex(accentHex) ?: return null,
            textHex = normalizeAccentHex(textHex) ?: return null,
            shapeId = AppearanceShape.fromId(shapeId).id,
        )
    }

    /** Preserve the identity, accent, and shape of presets using the old surface polarity. */
    internal fun withLightSurfaces(): CustomThemePreset {
        val background = checkNotNull(accentColor(backgroundHex))
        val surface = checkNotNull(accentColor(surfaceHex))
        val text = checkNotNull(accentColor(textHex))
        val lowestSurfaceLuminance = minOf(background.luminance(), surface.luminance())
        return if (lowestSurfaceLuminance >= MIN_SURFACE_LUMINANCE &&
            text.luminance() < lowestSurfaceLuminance
        ) {
            this
        } else {
            copy(backgroundHex = "#F6F4FB", surfaceHex = "#E4E1EE", textHex = "#171826")
        }
    }

    internal fun hasReadableLightColors(): Boolean {
        if (withLightSurfaces() != this) return false
        val text = checkNotNull(accentColor(textHex))
        val background = checkNotNull(accentColor(backgroundHex))
        val surface = checkNotNull(accentColor(surfaceHex))
        return contrastRatio(text, background) >= 4.5f && contrastRatio(text, surface) >= 4.5f
    }

    companion object {
        const val APP_THEME_PREFIX = "custom:"
        const val MAX_PRESETS = 20
        const val MAX_NAME_LENGTH = 24

        private const val MIN_SURFACE_LUMINANCE = 0.4f
        private val ID_PATTERN = Regex("[A-Za-z0-9_-]+")
        private val WHITESPACE = Regex("\\s+")

        fun idFromAppTheme(appThemeId: String?): String? = appThemeId
            ?.takeIf { it.startsWith(APP_THEME_PREFIX) }
            ?.removePrefix(APP_THEME_PREFIX)
            ?.takeIf(String::isNotBlank)
    }
}
