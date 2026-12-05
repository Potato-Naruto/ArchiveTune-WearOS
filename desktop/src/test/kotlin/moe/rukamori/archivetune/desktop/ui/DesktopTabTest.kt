/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The stored tab name is user-editable JSON, so it is parsed defensively.
 *
 * The first release wrote lowercase names (`"search"`) before the enum gained a parser; both
 * spellings have to resolve to the same tab, and a garbage value must not crash startup.
 */
class DesktopTabTest {
    @Test
    fun `canonical names round-trip`() {
        DesktopTab.entries.forEach { tab ->
            assertEquals(tab, DesktopTab.fromStorage(tab.name))
        }
    }

    @Test
    fun `lowercase names from the first release still resolve`() {
        assertEquals(DesktopTab.Search, DesktopTab.fromStorage("search"))
        assertEquals(DesktopTab.Library, DesktopTab.fromStorage("library"))
        assertEquals(DesktopTab.Queue, DesktopTab.fromStorage("queue"))
    }

    @Test
    fun `an unknown name falls back to search`() {
        assertEquals(DesktopTab.Search, DesktopTab.fromStorage("something else"))
        assertEquals(DesktopTab.Search, DesktopTab.fromStorage(""))
    }

    @Test
    fun `theme modes resolve case-insensitively and default to system`() {
        assertEquals(ThemeMode.Dark, ThemeMode.fromStorage("dark"))
        assertEquals(ThemeMode.Light, ThemeMode.fromStorage("LIGHT"))
        assertEquals(ThemeMode.System, ThemeMode.fromStorage("AUTO"))
    }
}
