/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.download

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The part of the yt-dlp path that can be checked without the tool installed. */
class YtDlpFetcherTest {
    @Test
    fun `a download line becomes a fraction`() {
        assertEquals(0.423f, ytDlpProgress("[download]  42.3% of  4.63MiB at  2.10MiB/s ETA 00:02") ?: -1f, 0.001f)
        assertNull(ytDlpProgress("[youtube] dQw4w9WgXcQ: Downloading webpage"))
    }

    @Test
    fun `the command asks for a taggable m4a and hands yt-dlp the ffmpeg it needs`() {
        val command =
            ytDlpCommand(
                executable = "yt-dlp.exe",
                url = "https://music.youtube.com/watch?v=dQw4w9WgXcQ",
                outputTemplate = "C:/tmp/%(id)s.%(ext)s",
                ffmpeg = "C:/ffmpeg/ffmpeg.exe",
            )

        assertTrue(command.containsAll(listOf("--extract-audio", "--audio-format", "m4a")))
        assertEquals("C:/ffmpeg/ffmpeg.exe", command[command.indexOf("--ffmpeg-location") + 1])
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", command.last())
    }

    @Test
    fun `the release asset matches the platform`() {
        assertEquals("yt-dlp.exe", ytDlpReleaseAsset("Windows 11"))
        assertEquals("yt-dlp_macos", ytDlpReleaseAsset("Mac OS X 15.1"))
        assertEquals("yt-dlp_linux", ytDlpReleaseAsset("Linux 6.8"))
    }

    @Test
    fun `the watch page goes to yt-dlp and a resolved media url does not`() {
        assertTrue(isYtDlpStream(ytDlpStream("dQw4w9WgXcQ").url))
        assertFalse(isYtDlpStream("https://rr3---sn-abc.googlevideo.com/videoplayback?expire=1"))
        // An id that is not a video id resolves to nothing, which is the direct path's error.
        assertFalse(isYtDlpStream(ytDlpStream("not a video id").url))
    }

    @Test
    fun `no ffmpeg means no ffmpeg flag rather than an empty argument`() {
        val command = ytDlpCommand("yt-dlp", "https://example.test/v", "%(id)s", ffmpeg = null)

        assertTrue("--ffmpeg-location" !in command)
        assertEquals("https://example.test/v", command.last())
    }
}
