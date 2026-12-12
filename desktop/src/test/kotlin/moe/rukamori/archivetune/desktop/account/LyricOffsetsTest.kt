/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * Lyric offsets are per song, so the store has to keep them apart and survive a damaged file: a
 * broken offsets file must cost the nudges, not the player.
 */
class LyricOffsetsTest {
    private fun tempRoot(): File = File(System.getProperty("java.io.tmpdir"), "archivetune-offsets-${System.nanoTime()}")

    @Test
    fun `offsets are kept per track`() {
        val root = tempRoot()
        try {
            val store = DesktopAccountStore(root)
            store.saveLyricOffsets(mapOf("video-a" to 250, "video-b" to -1_500))

            val reloaded = DesktopAccountStore(root).loadLyricOffsets()
            assertEquals(250, reloaded["video-a"] ?: 0)
            assertEquals(-1_500, reloaded["video-b"] ?: 0)
            assertNull(reloaded["video-c"])
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `no file means no offsets rather than an error`() {
        val root = tempRoot()
        try {
            assertEquals(emptyMap<String, Int>(), DesktopAccountStore(root).loadLyricOffsets())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `a corrupt file is treated as absent`() {
        val root = tempRoot()
        try {
            root.mkdirs()
            File(root, "lyric_offsets.json").writeText("{ this is not json")
            assertEquals(emptyMap<String, Int>(), DesktopAccountStore(root).loadLyricOffsets())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `a settings file from before the download folder existed still loads`() {
        val root = tempRoot()
        try {
            root.mkdirs()
            File(root, "settings.json").writeText("""{"volume": 40, "tab": "Lyrics"}""")
            val settings = DesktopAccountStore(root).loadSettings()
            assertEquals(40, settings.volume)
            assertEquals("", settings.downloadFolder)
        } finally {
            root.deleteRecursively()
        }
    }
}
