/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The rule that decides whether a `TrackRef.id` is played or resolved.
 *
 * Getting this wrong in either direction is silent: a video id treated as a path plays nothing,
 * and a file path treated as a video id sends a Windows path to YouTube.
 */
class TrackSourceTest {
    @Test
    fun `a youtube video id is not direct media`() {
        assertFalse(isDirectMedia("dQw4w9WgXcQ"))
        assertFalse(isDirectMedia("kJQP7kiw5Fk"))
    }

    @Test
    fun `an absolute path is direct media`() {
        assertTrue(isDirectMedia(File("music.wav").absolutePath))
        assertTrue(isDirectMedia(File(System.getProperty("java.io.tmpdir"), "a.wav").absolutePath))
    }

    @Test
    fun `a url is direct media`() {
        assertTrue(isDirectMedia("https://rr1---sn-ojq4f5-51.googlevideo.com/videoplayback?expire=1"))
        assertTrue(isDirectMedia("file:///C:/music/a.flac"))
        // Routed by MusicService on the phone; the desktop must not mistake it for a video id.
        assertTrue(isDirectMedia("tidal-dash://abc"))
    }
}
