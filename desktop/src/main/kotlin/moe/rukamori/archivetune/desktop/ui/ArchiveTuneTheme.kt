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
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme

/**
 * The same seed the phone app uses (`DefaultThemeColor` in `ui/theme/Theme.kt`).
 *
 * The scheme is generated rather than copied: a copied table of hex values drifts silently the
 * moment the phone's seed or palette style changes, while `dynamicColorScheme` answers the same
 * input with the same output on any Compose target.
 */
val DefaultThemeColor = Color(0xFFED5564)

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
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = remember(darkTheme) { archiveTuneColorScheme(isDark = darkTheme) }
    MaterialTheme(colorScheme = colorScheme, content = content)
}
