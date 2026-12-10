/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.devices

import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Guards against handing a queue over the wire that contains tracks only one device can play.
 */
class HandoffGuardTest {
    @Test
    fun `a youtube queue is handoffable`() {
        assertNull(handoffBlockedReason(listOf(TrackRef("dQw4w9WgXcQ", "T", "A", 1_000))))
    }

    @Test
    fun `an https url is handoffable`() {
        assertNull(handoffBlockedReason(listOf(TrackRef("https://example.com/a.mp3", "T", "A", 1_000))))
    }

    @Test
    fun `a local file blocks the handoff`() {
        val message = handoffBlockedReason(listOf(TrackRef("C:\\music\\a.mp3", "T", "A", 1_000)))
        assertEquals("Cannot hand off a queue with 1 local file(s): only this computer can play local paths.", message)
    }

    @Test
    fun `an empty queue is not blocked`() {
        assertNull(handoffBlockedReason(emptyList()))
    }

    @Test
    fun `a mixed queue blocks on the local path`() {
        val message = handoffBlockedReason(listOf(
            TrackRef("dQw4w9WgXcQ", "T", "A", 1_000),
            TrackRef("C:\\music\\b.mp3", "T", "B", 2_000),
        ))
        assertEquals("Cannot hand off a queue with 1 local file(s): only this computer can play local paths.", message)
    }
}
