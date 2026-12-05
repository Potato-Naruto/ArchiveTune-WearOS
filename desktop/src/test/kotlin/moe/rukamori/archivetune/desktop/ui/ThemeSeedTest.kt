/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The seed colour crosses the disk boundary as an ARGB integer.
 *
 * Compose has two unrelated encodings: `Color.value` is a packed 64-bit value carrying the colour
 * space, while `Color(Long)` reads a 32-bit ARGB integer. Persisting the former and reading it back
 * with the latter produces a wrong colour without failing anything, so the round trip is asserted
 * here rather than trusted.
 */
class ThemeSeedTest {
    @Test
    fun `a preset survives the settings round trip`() {
        themePresets.forEach { preset ->
            val stored = preset.seed.toArgb().toLong()

            assertEquals(
                "palette preset ${preset.label} changed colour",
                preset.seed,
                settingsSeed(stored),
            )
        }
    }

    @Test
    fun `the default seed matches the value written to a fresh settings file`() {
        val defaults = moe.rukamori.archivetune.desktop.account.DesktopSettings()

        assertEquals(DefaultThemeColor, settingsSeed(defaults.seedColor))
    }
}
