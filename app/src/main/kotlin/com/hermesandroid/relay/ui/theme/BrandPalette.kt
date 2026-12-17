package com.hermesandroid.relay.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.hermesandroid.relay.data.CustomThemePreset

/**
 * Brand tokens for the selected light theme. The Material color scheme and
 * legacy [RelayRefresh] accessors share the same palette.
 */
@Immutable
data class BrandPalette(
    // ── Foreground / neutrals ───────────────────────────────────────────
    /** Primary readable body text on [background]. */
    val ink: Color,
    /** Foreground used on elevated panels + as on-accent text. */
    val paper: Color,
    /** Secondary / de-emphasized text. */
    val muted: Color,
    /** Tertiary / disabled text. */
    val dim: Color,
    // ── Surfaces ────────────────────────────────────────────────────────
    /** Page background. */
    val background: Color,
    /** Lowest container step. */
    val surfaceLowest: Color,
    /** Low container step. */
    val surfaceLow: Color,
    /** Elevated panel base (Material surfaceContainer). */
    val navy: Color,
    /** Elevated panel (Material surfaceContainerHigh / [relayPanel] default). */
    val navy2: Color,
    /** Highest elevated panel (Material surfaceContainerHighest). */
    val navy3: Color,
    // ── Accents ─────────────────────────────────────────────────────────
    /** Soft brand accent — icon tints, accent labels. */
    val relay: Color,
    /** Secondary accent. */
    val purple: Color,
    /** Strong brand accent — primary filled chips. */
    val electric: Color,
    /** Softened [electric] for large filled surfaces. */
    val electricMuted: Color,
    /** Tertiary accent. */
    val cyan: Color,
    // ── Semantic ────────────────────────────────────────────────────────
    val green: Color,
    val amber: Color,
    val danger: Color,
    // ── Hairlines ───────────────────────────────────────────────────────
    val line: Color,
    val lineStrong: Color,
)

fun CustomThemePreset.toBrandPalette(): BrandPalette {
    val colors = withLightSurfaces()
    val background = checkNotNull(accentColor(colors.backgroundHex))
    val surface = checkNotNull(accentColor(colors.surfaceHex))
    val accent = checkNotNull(accentColor(accentHex))
    val text = checkNotNull(accentColor(colors.textHex))
    val reference = BrandPalettes.HermesLight
    val muted = lerp(text, background, 0.38f)
    val dim = lerp(text, background, 0.58f)
    return reference.copy(
        ink = text,
        paper = text,
        muted = muted,
        dim = dim,
        background = background,
        surfaceLowest = background.lighten(0.20f),
        surfaceLow = lerp(background, surface, 0.48f),
        navy = lerp(background, surface, 0.72f),
        navy2 = surface,
        navy3 = surface.darken(0.06f),
        relay = accent.darken(0.08f),
        purple = lerp(accent, reference.purple, 0.36f),
        electric = accent,
        electricMuted = accent.lighten(0.12f),
        cyan = lerp(accent, reference.cyan, 0.44f),
        line = text.copy(alpha = 0.14f),
        lineStrong = text.copy(alpha = 0.28f),
    )
}

fun CustomThemePreset.toAppTheme(): AppTheme = AppTheme(
    id = appThemeId,
    label = name,
    description = "Saved custom theme",
    palette = toBrandPalette(),
)

/** Active palette accessor for new, composition-correct code. */
val LocalBrand = staticCompositionLocalOf { BrandPalettes.HermesLight }

private fun Color.lighten(f: Float): Color = lerp(this, Color.White, f)
private fun Color.darken(f: Float): Color = lerp(this, Color.Black, f)

/** User-selectable accent seeds. Stored as stable RGB strings in DataStore. */
val AccentSwatches = listOf(
    "#356CFF", "#00B5A0", "#62C51E", "#ED4E8B", "#FF4B00",
)

fun normalizeAccentHex(value: String?): String? {
    val normalized = value?.trim()?.uppercase()?.let { if (it.startsWith("#")) it else "#$it" }
    return normalized?.takeIf { it.matches(Regex("#[0-9A-F]{6}")) }
}

fun accentColor(value: String?): Color? = normalizeAccentHex(value)?.let {
    Color(0xFF000000L or it.drop(1).toLong(16))
}

fun contrastRatio(foreground: Color, background: Color): Float {
    val light = maxOf(foreground.luminance(), background.luminance())
    val dark = minOf(foreground.luminance(), background.luminance())
    return (light + 0.05f) / (dark + 0.05f)
}

fun readableContentColor(background: Color): Color =
    listOf(Color.Black, Color.White).maxBy { contrastRatio(it, background) }

/** Apply one accent seed without changing surfaces or semantic status colors. */
fun BrandPalette.withAccent(accentHex: String?): BrandPalette {
    val accent = accentColor(accentHex) ?: return this
    return copy(
        relay = accent.darken(0.08f),
        electric = accent,
        electricMuted = accent.lighten(0.12f),
        purple = lerp(accent, purple, 0.38f),
        cyan = lerp(accent, cyan, 0.45f),
    )
}

/** Derive the Material 3 light color scheme from the active palette. */
fun BrandPalette.toColorScheme(): ColorScheme {
    val renderedPrimaryContainer = relay.copy(alpha = 0.22f).compositeOver(background)
    val renderedSecondaryContainer = purple.copy(alpha = 0.16f).compositeOver(background)
    val renderedTertiaryContainer = cyan.copy(alpha = 0.16f).compositeOver(background)
    return lightColorScheme(
        primary = electric,
        onPrimary = readableContentColor(electric),
        primaryContainer = relay.copy(alpha = 0.22f),
        onPrimaryContainer = readableContentColor(renderedPrimaryContainer),
        secondary = purple,
        onSecondary = readableContentColor(purple),
        secondaryContainer = purple.copy(alpha = 0.16f),
        onSecondaryContainer = readableContentColor(renderedSecondaryContainer),
        tertiary = cyan,
        onTertiary = readableContentColor(cyan),
        tertiaryContainer = cyan.copy(alpha = 0.16f),
        onTertiaryContainer = readableContentColor(renderedTertiaryContainer),
        background = background,
        onBackground = ink,
        surface = background,
        onSurface = ink,
        surfaceVariant = navy2,
        onSurfaceVariant = muted,
        surfaceContainerLowest = surfaceLowest,
        surfaceContainerLow = surfaceLow,
        surfaceContainer = navy,
        surfaceContainerHigh = navy2,
        surfaceContainerHighest = navy3,
        error = danger,
        onError = Color.White,
        errorContainer = danger.copy(alpha = 0.14f),
        onErrorContainer = danger.darken(0.42f),
        outline = dim,
        outlineVariant = line,
    )
}

/** Built-in palettes with a shared light surface and text hierarchy. */
object BrandPalettes {
    val HermesLight = BrandPalette(
        ink = Color(0xFF171826),
        paper = Color(0xFF23202E),
        muted = Color(0xFF5A576C),
        dim = Color(0xFF83809A),
        background = Color(0xFFF6F4FB),
        surfaceLowest = Color(0xFFFFFFFF),
        surfaceLow = Color(0xFFF0EEF7),
        navy = Color(0xFFECE9F4),
        navy2 = Color(0xFFE4E1EE),
        navy3 = Color(0xFFD9D5E6),
        relay = Color(0xFF3D4BC9),
        purple = Color(0xFF6A3FE0),
        electric = Color(0xFF1A24D6),
        electricMuted = Color(0xFF4F5BD5),
        cyan = Color(0xFF0E84B8),
        green = Color(0xFF2E9E48),
        amber = Color(0xFFB5791E),
        danger = Color(0xFFC7283A),
        line = Color(0xFF171826).copy(alpha = 0.10f),
        lineStrong = Color(0xFF171826).copy(alpha = 0.22f),
    )

    val HermesTeal = lightBrand(
        accent = Color(0xFF00766C),
        secondary = Color(0xFF875710),
        tertiary = Color(0xFF00736B),
    )

    val NousBlue = BrandPalette(
        ink = Color(0xFF0A1F3C),
        paper = Color(0xFF0A1F3C),
        muted = Color(0xFF4A6079),
        dim = Color(0xFF7089A3),
        background = Color(0xFFE8F2FD),
        surfaceLowest = Color(0xFFFFFFFF),
        surfaceLow = Color(0xFFF2F7FE),
        navy = Color(0xFFDDEAFB),
        navy2 = Color(0xFFCFE0F7),
        navy3 = Color(0xFFBFD4F2),
        relay = Color(0xFF0053FD),
        purple = Color(0xFF3B6FE0),
        electric = Color(0xFF0053FD),
        electricMuted = Color(0xFF3D74E8),
        cyan = Color(0xFF0091C2),
        green = Color(0xFF1B8E4B),
        amber = Color(0xFFB07A12),
        danger = Color(0xFFD2342A),
        line = Color(0xFF0A1F3C).copy(alpha = 0.10f),
        lineStrong = Color(0xFF0A1F3C).copy(alpha = 0.22f),
    )

    val Midnight = lightBrand(
        accent = Color(0xFF5842BA),
        secondary = Color(0xFF644AB9),
        tertiary = Color(0xFF365FA9),
    )

    val Ember = lightBrand(
        accent = Color(0xFFB63C19),
        secondary = Color(0xFF9B3C12),
        tertiary = Color(0xFF995221),
    )

    val Mono = lightBrand(
        accent = Color(0xFF565656),
        secondary = Color(0xFF626262),
        tertiary = Color(0xFF595959),
    )

    val Cyberpunk = lightBrand(
        accent = Color(0xFF007440),
        secondary = Color(0xFF06746B),
        tertiary = Color(0xFF006F60),
    )

    val Rose = lightBrand(
        accent = Color(0xFFAD3466),
        secondary = Color(0xFF7D449E),
        tertiary = Color(0xFFA54671),
    )

    private fun lightBrand(accent: Color, secondary: Color, tertiary: Color): BrandPalette =
        HermesLight.copy(
            relay = accent.darken(0.08f),
            purple = secondary,
            electric = accent,
            electricMuted = accent.lighten(0.12f),
            cyan = tertiary,
        )
}

/** A selectable app theme and its representative picker colors. */
@Immutable
data class AppTheme(
    val id: String,
    val label: String,
    val description: String,
    val palette: BrandPalette,
    /** Optional sphere skin this theme prefers when the user hasn't overridden it. */
    val defaultSphereSkinId: String? = null,
) {
    val swatch: List<Color> get() = listOf(palette.background, palette.electric, palette.ink)
}

/** Registry of built-in app themes, in picker order. */
object AppThemes {
    const val DEFAULT_ID = "hermes-relay"

    val HermesRelay = AppTheme(
        id = DEFAULT_ID,
        label = "Hermes Relay",
        description = "The signature electric-blue brand",
        palette = BrandPalettes.HermesLight,
    )

    val HermesTeal = AppTheme(
        id = "hermes-teal",
        label = "Hermes Teal",
        description = "Classic Hermes teal with warm amber accents",
        palette = BrandPalettes.HermesTeal,
    )

    val NousBlue = AppTheme(
        id = "nous-blue",
        label = "Nous Blue",
        description = "Vivid Nous-blue accents on a pale blue canvas",
        palette = BrandPalettes.NousBlue,
    )

    val Midnight = AppTheme(
        id = "midnight",
        label = "Midnight",
        description = "Deep blue-violet with cool accents",
        palette = BrandPalettes.Midnight,
    )

    val Ember = AppTheme(
        id = "ember",
        label = "Ember",
        description = "Warm crimson and bronze — forge vibes",
        palette = BrandPalettes.Ember,
    )

    val Mono = AppTheme(
        id = "mono",
        label = "Mono",
        description = "Clean grayscale — minimal and focused",
        palette = BrandPalettes.Mono,
    )

    val Cyberpunk = AppTheme(
        id = "cyberpunk",
        label = "Cyberpunk",
        description = "Terminal green with teal accents",
        palette = BrandPalettes.Cyberpunk,
    )

    val Rose = AppTheme(
        id = "rose",
        label = "Rosé",
        description = "Soft pink and warm ivory — easy on the eyes",
        palette = BrandPalettes.Rose,
    )

    /** All themes in picker order: brand first, then the Nous baselines. */
    val ALL: List<AppTheme> = listOf(
        HermesRelay,
        HermesTeal,
        NousBlue,
        Midnight,
        Ember,
        Mono,
        Cyberpunk,
        Rose,
    )

    private val byId = ALL.associateBy { it.id }

    fun byId(id: String?): AppTheme = byId[id] ?: HermesRelay
}
