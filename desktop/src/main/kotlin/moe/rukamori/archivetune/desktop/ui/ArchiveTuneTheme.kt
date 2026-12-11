/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import java.util.concurrent.ConcurrentHashMap

/**
 * The same seed the phone app uses (`DefaultThemeColor` in `ui/theme/Theme.kt`).
 *
 * The scheme is generated rather than copied: a copied table of hex values drifts silently the
 * moment the phone's seed or palette style changes, while `dynamicColorScheme` answers the same
 * input with the same output on any Compose target.
 */
val DefaultThemeColor = Color(0xFFED5564)

/**
 * The palette presets the appearance screen offers, mirroring the phone's colour-source choices.
 * Names match what a user reads on the phone so the two settings screens describe the same thing.
 */
data class ThemePreset(
    val label: String,
    val seed: Color,
)

/**
 * The Cinnamoroll palette's seed, and the switch for the theme's sticker layer: the decorations
 * are keyed on this exact colour, so they cannot appear under another preset.
 */
val CinnamorollSeed = Color(0xFF8ED2F0)

/**
 * The seed the current composition's scheme was built from.
 *
 * The decorative layer needs the palette's identity, and threading the seed through every
 * composable between the window and that layer is a parameter someone will forget to pass.
 */
val LocalThemeSeed = staticCompositionLocalOf { DefaultThemeColor }

/**
 * How much of the Cinnamoroll decoration to draw.
 *
 * A preference rather than a theme constant: the stickers are pastel background art, and someone
 * who picked the palette for its colours alone may not want clouds on the list.
 */
enum class StickerDensity(
    val label: String,
) {
    Off("Off"),
    Subtle("Subtle"),
    Full("Full"),
    ;

    val storageKey: String get() = name.lowercase()

    companion object {
        fun fromStorage(raw: String): StickerDensity =
            entries.firstOrNull { it.storageKey == raw.trim().lowercase() } ?: Subtle
    }
}

/** The density the current window was composed with; defaults to the look before the setting. */
val LocalStickerDensity = staticCompositionLocalOf { StickerDensity.Subtle }

val themePresets: List<ThemePreset> =
    listOf(
        ThemePreset("ArchiveTune", DefaultThemeColor),
        ThemePreset("Ocean", Color(0xFF4A90D9)),
        ThemePreset("Forest", Color(0xFF3E8E5A)),
        ThemePreset("Amber", Color(0xFFD98E2B)),
        ThemePreset("Violet", Color(0xFF8E5AD9)),
        ThemePreset("Rose", Color(0xFFD95A8E)),
        // Cinnamoroll: the soft sky blue of the Sanrio character, pale enough that the generated
        // scheme lands on pastel surfaces in light mode rather than a saturated blue.
        ThemePreset("Cinnamoroll", CinnamorollSeed),
    )

/** How the appearance screen resolves the system setting. */
enum class ThemeMode {
    System,
    Light,
    Dark,
    ;

    companion object {
        fun fromStorage(raw: String): ThemeMode = entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: System
    }
}

/**
 * Builds the Material 3 scheme the Android app would build for the same seed.
 *
 * `PaletteStyle.TonalSpot` matches `paletteStyleFor()`: the seed's chroma is well above 12, so the
 * app picks TonalSpot for every role. The `runCatching` is a deliberate last resort — colour
 * generation must never be the reason a user cannot play music, and a scheme that fails to link
 * (the library is compiled against an older Material 3) degrades to an on-brand scheme instead of
 * aborting startup.
 */
fun archiveTuneColorScheme(
    isDark: Boolean,
    seed: Color = DefaultThemeColor,
): ColorScheme =
    generatedSchemes.getOrPut(SchemeKey(seed.value, isDark)) {
        buildColorScheme(isDark, seed)
    }

/**
 * Generates and remembers the schemes for both modes, for [seed].
 *
 * A palette is a pure function of its seed but costs about a tenth of a second to compute, and it
 * is needed during the very first frame. `main()` calls this on its own thread while Compose is
 * still starting up, so the window's first composition finds the result already there.
 */
fun prefetchColorScheme(seed: Color = DefaultThemeColor) {
    generatedSchemes.getOrPut(SchemeKey(seed.value, dark = false)) { buildColorScheme(false, seed) }
    generatedSchemes.getOrPut(SchemeKey(seed.value, dark = true)) { buildColorScheme(true, seed) }
}

/** Keyed by mode and seed, so a theme change regenerates once and a relaunch does not at all. */
private data class SchemeKey(
    val seed: ULong,
    val dark: Boolean,
)

private val generatedSchemes = ConcurrentHashMap<SchemeKey, ColorScheme>()

private fun buildColorScheme(
    isDark: Boolean,
    seed: Color,
): ColorScheme =
    runCatching {
        dynamicColorScheme(
            seedColor = seed,
            isDark = isDark,
            contrastLevel = 0.0,
            style = PaletteStyle.TonalSpot,
        )
    }.getOrElse {
        if (isDark) darkColorScheme(primary = seed) else lightColorScheme(primary = seed)
    }

@Composable
fun ArchiveTuneTheme(
    mode: ThemeMode = ThemeMode.System,
    seed: Color = DefaultThemeColor,
    stickers: StickerDensity = StickerDensity.Subtle,
    content: @Composable () -> Unit,
) {
    val dark =
        when (mode) {
            ThemeMode.System -> isSystemInDarkTheme()
            ThemeMode.Light -> false
            ThemeMode.Dark -> true
        }
    val colorScheme = remember(dark, seed) { archiveTuneColorScheme(isDark = dark, seed = seed) }
    CompositionLocalProvider(
        LocalThemeSeed provides seed,
        LocalStickerDensity provides stickers,
    ) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}

/**
 * Boolean form kept for callers that already know which scheme they want (the render tests).
 *
 * It is a real overload rather than a defaulted parameter on [ArchiveTuneTheme] because a call with
 * no arguments must still mean "follow the system", and `darkTheme: Boolean = isSystemInDarkTheme()`
 * cannot express the third, system state.
 */
@Composable
fun ArchiveTuneTheme(
    darkTheme: Boolean,
    seed: Color = DefaultThemeColor,
    stickers: StickerDensity = StickerDensity.Subtle,
    content: @Composable () -> Unit,
) {
    ArchiveTuneTheme(
        mode = if (darkTheme) ThemeMode.Dark else ThemeMode.Light,
        seed = seed,
        stickers = stickers,
        content = content,
    )
}
