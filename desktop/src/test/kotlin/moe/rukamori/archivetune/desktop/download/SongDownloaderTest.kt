/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.download

import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.desktop.stream.ResolvedStream
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The parts of a download that can go wrong without a network: which name the file gets, which
 * extension its container claims, and what happens to a fetch that fails.
 */
class SongDownloaderTest {
    private val track = TrackRef(id = "dQw4w9WgXcQ", title = "A: B/C?", artist = "Someone", durationMs = 200_000L)

    @Test
    fun `a name keeps the artist and drops the characters Windows refuses`() {
        assertEquals("Someone - A_ B_C_.m4a", downloadFileName(track, "m4a"))
    }

    @Test
    fun `an artistless track is named for its title alone`() {
        assertEquals("A_ B_C_.mp3", downloadFileName(track.copy(artist = ""), "mp3"))
    }

    @Test
    fun `an empty title still produces a usable name`() {
        assertEquals("Unknown title.m4a", downloadFileName(track.copy(title = "  ", artist = ""), "m4a"))
    }

    @Test
    fun `long names are cut so the path stays under the Windows limit`() {
        val long = track.copy(title = "x".repeat(300), artist = "")
        assertTrue(downloadFileName(long, "m4a").length < 130)
    }

    @Test
    fun `the container extension follows the stream mime`() {
        assertEquals("m4a", extensionForMime("audio/mp4; codecs=\"mp4a.40.2\""))
        assertEquals("webm", extensionForMime("audio/webm; codecs=\"opus\""))
        assertEquals("mp3", extensionForMime("audio/mpeg"))
        assertEquals("flac", extensionForMime("audio/flac"))
        assertEquals("ogg", extensionForMime("audio/ogg"))
    }

    @Test
    fun `artwork starts at the full-size still and falls back to the row's thumbnail`() {
        val candidates = artworkCandidates(track.copy(thumbnail = "https://example.test/small.jpg"))
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", candidates.first())
        assertEquals("https://example.test/small.jpg", candidates.last())
    }

    @Test
    fun `the album cover is asked for at full size before the video still`() {
        val artists =
            track.copy(thumbnail = "https://lh3.googleusercontent.com/coverabc=w120-h120-l90-rj")
        val candidates = artworkCandidates(artists)
        assertEquals("https://lh3.googleusercontent.com/coverabc=w544-h544-l90-rj", candidates.first())
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", candidates[1])
    }

    @Test
    fun `a thumbnail without a size suffix is left alone`() {
        assertEquals(null, upscaledArtwork("https://lh3.googleusercontent.com/coverabc"))
        assertEquals(null, upscaledArtwork("https://example.test/plain.jpg"))
    }

    @Test
    fun `a local path is not something to fetch`() {
        assertTrue(isLocalSource("C:\\Users\\me\\Music\\song.flac"))
        assertFalse(isLocalSource("dQw4w9WgXcQ"))
    }

    @Test
    fun `downloading twice never overwrites the first file`() {
        val folder = File(System.getProperty("java.io.tmpdir"), "archivetune-unique-${System.nanoTime()}")
        folder.mkdirs()
        try {
            val first = uniqueTarget(folder, track, "m4a")
            first.writeText("one")
            val second = uniqueTarget(folder, track, "m4a")
            assertEquals("Someone - A_ B_C_ (2).m4a", second.name)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun `a webm download is saved untagged rather than failing on the tagger`() =
        runTest {
            val folder = File(System.getProperty("java.io.tmpdir"), "archivetune-download-${System.nanoTime()}")
            folder.mkdirs()
            try {
                val downloader =
                    SongDownloader(
                        scope = this,
                        resolveStream = {
                            ResolvedStream(
                                url = "https://example.test/audio",
                                mimeType = "audio/webm; codecs=\"opus\"",
                                bitrate = 128,
                                expiresAtMs = null,
                            )
                        },
                        directory = { folder },
                        fetch = { _, into, onProgress -> into.writeText("audio"); onProgress(1f) },
                        fetchArtwork = { null },
                    )
                downloader.download(track)
                advanceUntilIdle()

                val entry = downloader.entries.value.single()
                assertEquals(DownloadPhase.Done, entry.phase)
                assertEquals("Someone - A_ B_C_.webm", entry.file?.name)
                assertEquals("Saved without tags: a .webm file cannot carry tags", entry.message)
            } finally {
                folder.deleteRecursively()
            }
        }

    @Test
    fun `a failed fetch leaves no partial file behind`() =
        runTest {
            val folder = File(System.getProperty("java.io.tmpdir"), "archivetune-failed-${System.nanoTime()}")
            folder.mkdirs()
            try {
                val downloader =
                    SongDownloader(
                        scope = this,
                        resolveStream = {
                            ResolvedStream("https://example.test/audio", "audio/mp4", 128, null)
                        },
                        directory = { folder },
                        fetch = { _, into, _ ->
                            into.writeText("half")
                            error("The server answered 403.")
                        },
                        fetchArtwork = { null },
                    )
                downloader.download(track)
                advanceUntilIdle()

                val entry = downloader.entries.value.single()
                assertEquals(DownloadPhase.Failed, entry.phase)
                assertEquals("The server answered 403.", entry.message)
                assertEquals(0, folder.listFiles().orEmpty().size)
            } finally {
                folder.deleteRecursively()
            }
        }

    @Test
    fun `a playlist is queued in its own order, duplicates dropped`() =
        runTest {
            val folder = File(System.getProperty("java.io.tmpdir"), "archivetune-playlist-${System.nanoTime()}")
            folder.mkdirs()
            try {
                val downloader =
                    SongDownloader(
                        scope = this,
                        resolveStream = { ResolvedStream("https://example.test/audio", "audio/mp4", 128, null) },
                        directory = { folder },
                        fetch = { _, into, onProgress -> into.writeText("audio"); onProgress(1f) },
                        fetchArtwork = { null },
                    )
                val playlist =
                    listOf("video-one", "video-two", "video-two", "video-three").map { id ->
                        track.copy(id = id, title = id)
                    }

                downloader.downloadAll(playlist)

                // Top row first: the batch is inserted in list order, so the song that starts
                // first is the one the eye is already on.
                assertEquals(
                    listOf("video-one", "video-two", "video-three"),
                    downloader.entries.value.map { it.track.id },
                )
                advanceUntilIdle()
                assertTrue(downloader.entries.value.all { it.phase == DownloadPhase.Done })
                assertEquals(3, folder.listFiles().orEmpty().size)
            } finally {
                folder.deleteRecursively()
            }
        }

    @Test
    fun `a playlist of files already on this computer queues nothing`() =
        runTest {
            val downloader =
                SongDownloader(
                    scope = this,
                    resolveStream = { error("a local file must never reach the network") },
                    directory = { File(System.getProperty("java.io.tmpdir")) },
                )

            downloader.downloadAll(listOf(track.copy(id = "C:\\Users\\me\\Music\\song.flac", title = "song")))

            assertTrue(downloader.entries.value.isEmpty())
        }
}
