/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.download

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.desktop.player.openVlcPlayer
import moe.rukamori.archivetune.desktop.stream.InnerTubeStreamResolver
import moe.rukamori.archivetune.desktop.stream.networkTestsEnabled
import moe.rukamori.archivetune.desktop.stream.pickDownloadFormat
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import java.io.File

/**
 * The whole download path against a real video: resolve, fetch, tag, and read the file back.
 *
 * Every other download test injects the fetch, so none of them prove that YouTube actually serves
 * bytes to this client, that the MP4 preference holds in practice, or that the tagger can reopen
 * what it wrote. This is the one that would fail if the downloader were only plausible.
 *
 * Skipped (not failed) without `ARCHIVETUNE_NETWORK_TESTS=1`: no network is an environment fact.
 * The file is left in the temp folder and its path printed, so the result can be listened to.
 */
class LiveDownloadTest {
    @Test
    fun `a real song downloads to a tagged file with cover art`() =
        runBlocking<Unit> {
            assumeTrue("set ARCHIVETUNE_NETWORK_TESTS=1 to run", networkTestsEnabled())
            val id = System.getenv("ARCHIVETUNE_TEST_VIDEO_ID") ?: "kJQP7kiw5Fk"
            val title = System.getenv("ARCHIVETUNE_TEST_TITLE") ?: "Despacito"
            val artist = System.getenv("ARCHIVETUNE_TEST_ARTIST") ?: "Luis Fonsi"

            // The same choice Main makes: yt-dlp when it is installed, so this test exercises the
            // path the app actually takes rather than the fallback that 403s.
            val ytDlp = YtDlp.isAvailable()
            val resolver = InnerTubeStreamResolver(pickFormat = ::pickDownloadFormat)
            val stream = if (ytDlp) ytDlpStream(id) else resolver.resolve(id)
            println("frame=RESOLVED via=${if (ytDlp) "yt-dlp" else "innertube"} mime=${stream.mimeType}")
            assertEquals(
                "the download resolver must ask for a taggable container",
                "m4a",
                extensionForMime(stream.mimeType),
            )

            val folder = File(System.getProperty("java.io.tmpdir"), "archivetune-live-download")
            folder.deleteRecursively()
            folder.mkdirs()
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                val downloader =
                    SongDownloader(
                        scope = scope,
                        resolveStream = { stream },
                        directory = { folder },
                        fetch = if (ytDlp) ::fetchWithYtDlp else ::fetchToFile,
                    )
                val track = TrackRef(id = id, title = title, artist = artist, durationMs = 0L)
                downloader.download(track)
                val done =
                    withTimeout(240_000L) {
                        downloader.entries.first { entries ->
                            entries.any { it.phase == DownloadPhase.Done || it.phase == DownloadPhase.Failed }
                        }
                    }.first()
                println("frame=DOWNLOAD phase=${done.phase} message=${done.message} file=${done.file}")

                assertEquals("download failed: ${done.message}", DownloadPhase.Done, done.phase)
                val file = assertNotNull("no file was written", done.file).let { done.file!! }
                assertTrue("file is suspiciously small: ${file.length()} bytes", file.length() > 500_000L)
                assertEquals("m4a", file.extension)

                val audio = AudioFileIO.read(file)
                val tag = assertNotNull("the file carries no tag", audio.getTag()).let { audio.getTag() }
                assertEquals(title, tag.getFirst(FieldKey.TITLE))
                assertEquals(artist, tag.getFirst(FieldKey.ARTIST))
                assertEquals("https://music.youtube.com/watch?v=$id", tag.getFirst(FieldKey.COMMENT))

                val artwork = assertNotNull("no embedded cover art", tag.getFirstArtwork()).let { tag.getFirstArtwork() }
                val bytes = artwork.binaryData
                assertTrue("cover art is only ${bytes.size} bytes", bytes.size > 1_000)
                // A JPEG, which is what the stream's still is; an empty APIC/covr frame would pass
                // a byte-count check but show nothing in a player.
                assertEquals(0xFF, bytes[0].toInt() and 0xFF)
                assertEquals(0xD8, bytes[1].toInt() and 0xFF)
                println("frame=TAGS title=${tag.getFirst(FieldKey.TITLE)} artworkBytes=${bytes.size} size=${file.length()}")

                // Writing tags rewrites the container, so the file that was downloaded is not the
                // file that was verified above. Only libvlc opening it proves the rewrite kept the
                // media playable — and a tagged but silent file is the failure that matters here.
                assumeTrue("VLC is not installed on this machine", vlcPresent())
                val player = openVlcPlayer(InnerTubeStreamResolver()).getOrThrow()
                try {
                    player.setVolume(0)
                    player.playQueue(
                        tracks = listOf(TrackRef(id = file.absolutePath, title = title, artist = artist, durationMs = 0L)),
                        index = 0,
                        positionMs = 0L,
                        title = null,
                    )
                    val started =
                        waitUntil(20_000) {
                            player.currentState()?.playing == true && (player.currentState()?.positionMs ?: 0L) > 0L
                        }
                    assertTrue("the tagged file never started playing: ${player.lastResolveError}", started)
                    val first = player.currentState()?.positionMs ?: 0L
                    Thread.sleep(1_500)
                    val second = player.currentState()?.positionMs ?: 0L
                    assertTrue("position did not advance in the tagged file: $first -> $second", second > first)
                    println("frame=PLAYBACK position=${second}ms duration=${player.durationMs()}ms")
                } finally {
                    player.close()
                }
                println("frame=FILE $file")
            } finally {
                scope.cancel()
            }
        }

    /**
     * The app fetches yt-dlp itself when it is missing, so the download has to work against the
     * real release: a 404 asset name or a redirect this client will not follow is a download
     * feature that never turns on for anyone without the tool installed.
     */
    @Test
    fun `the yt-dlp release downloads and reports a version`() =
        runBlocking<Unit> {
            assumeTrue("set ARCHIVETUNE_NETWORK_TESTS=1 to run", networkTestsEnabled())
            val folder = File(System.getProperty("java.io.tmpdir"), "archivetune-ytdlp-release")
            folder.deleteRecursively()
            folder.mkdirs()
            var lastProgress = 0f
            val binary = downloadYtDlp(folder) { lastProgress = it }
            println("frame=TOOL file=${binary.name} bytes=${binary.length()} progress=$lastProgress")
            assertTrue("the release is only ${binary.length()} bytes", binary.length() > 5_000_000L)
            assertEquals(1f, lastProgress, 0.01f)

            val process = ProcessBuilder(binary.absolutePath, "--version").redirectErrorStream(true).start()
            val version = process.inputStream.bufferedReader().readText().trim()
            assertEquals("yt-dlp --version said: $version", 0, process.waitFor())
            println("frame=VERSION $version")
            assertTrue("not a release version: $version", Regex("""\d{4}\.\d{2}\.\d{2}""").containsMatchIn(version))
        }

    private fun waitUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(100)
        }
        return condition()
    }

    private fun vlcPresent(): Boolean = runCatching { NativeDiscovery().discover() }.getOrDefault(false)
}
