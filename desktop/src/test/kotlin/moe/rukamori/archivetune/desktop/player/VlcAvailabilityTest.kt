/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The half of VLC support that is testable without VLC installed.
 *
 * The engine itself needs the native library, but *deciding whether we can start* and *what to
 * tell the user when we cannot* is plain logic — and it is the logic that decides whether a
 * missing VLC produces a readable sentence or a stack trace on first launch.
 */
class VlcAvailabilityTest {
    @Test
    fun `ready when discovery finds a vlc installation`() {
        val result = checkVlc(discover = { true }, vlcHome = null)
        assertEquals(VlcAvailability.Ready, result)
    }

    @Test
    fun `missing names vlc and the app when discovery fails`() {
        val result = checkVlc(discover = { false }, vlcHome = null)
        assertTrue(result is VlcAvailability.Missing)
        val message = (result as VlcAvailability.Missing).message
        assertTrue("must name VLC, was: $message", message.contains("VLC"))
        assertTrue("must name the app, was: $message", message.contains("ArchiveTune"))
    }

    @Test
    fun `missing mentions the override when a vlc home is set but unusable`() {
        val result = checkVlc(discover = { false }, vlcHome = "C:\\nope")
        assertTrue((result as VlcAvailability.Missing).message.contains("C:\\nope"))
    }

    @Test
    fun `a throwing discovery is reported, not propagated`() {
        val result = checkVlc(discover = { throw RuntimeException("boom") }, vlcHome = null)
        assertTrue(result is VlcAvailability.Missing)
    }

    @Test
    fun `a throwing discovery does not leak its exception text to the user`() {
        val result = checkVlc(discover = { throw RuntimeException("secret internal path") }, vlcHome = null)
        val message = (result as VlcAvailability.Missing).message
        assertTrue(
            "user-facing text must not contain the raw exception, was: $message",
            !message.contains("secret internal path"),
        )
    }
}
