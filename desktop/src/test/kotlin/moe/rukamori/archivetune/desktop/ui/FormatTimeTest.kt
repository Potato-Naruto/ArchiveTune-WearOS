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
 * The transport clock.
 *
 * Worth pinning because the obvious implementation (`minutes:seconds`) silently renders a
 * two-hour podcast as `120:00`, which is not a time anyone reads as a time.
 */
class FormatTimeTest {
    @Test
    fun `zero is zero`() {
        assertEquals("0:00", formatTime(0L))
    }

    @Test
    fun `seconds are zero-padded`() {
        assertEquals("1:05", formatTime(65_000L))
    }

    @Test
    fun `sub-second positions round down rather than up`() {
        assertEquals("0:00", formatTime(999L))
    }

    @Test
    fun `a negative position is clamped, not rendered`() {
        // libvlc can report a small negative time before the media is open.
        assertEquals("0:00", formatTime(-5_000L))
    }

    @Test
    fun `an hour or more grows a third field`() {
        assertEquals("1:02:05", formatTime(3_725_000L))
    }

    @Test
    fun `exactly one hour still grows a third field`() {
        assertEquals("1:00:00", formatTime(3_600_000L))
    }
}
