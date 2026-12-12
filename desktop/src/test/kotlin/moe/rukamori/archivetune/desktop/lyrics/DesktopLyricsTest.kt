/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.lyrics

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.Assume.assumeTrue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopLyricsTest {
    @Test
    fun `timed lines are sorted and keep their millisecond offset`() {
        val text =
            """
            [00:12.50]second
            [00:01.05]first
            [00:01.05]first again
            """.trimIndent()

        val lines = parseLyrics(text)

        assertEquals(listOf("first", "first again", "second"), lines.map { it.text })
        assertEquals(listOf(1_050L, 1_050L, 12_500L), lines.map { it.atMs })
    }

    @Test
    fun `metadata rows are not lyrics`() {
        val lines = parseLyrics("[ar:Someone]\n[offset:+120]\n[00:03.00]actual line")

        assertEquals(listOf("actual line"), lines.map { it.text })
    }

    @Test
    fun `plain lyrics stay in order with no timing`() {
        val lines = parseLyrics("one\ntwo\nthree")

        assertEquals(listOf("one", "two", "three"), lines.map { it.text })
        assertTrue(lines.all { it.atMs < 0 })
    }

    @Test
    fun `the current line is the last one that has started`() {
        val lines = parseLyrics("[00:00.00]a\n[00:05.00]b\n[00:10.00]c")

        assertEquals(0, currentLineIndex(lines, 0))
        assertEquals(0, currentLineIndex(lines, 4_999))
        assertEquals(1, currentLineIndex(lines, 5_000))
        assertEquals(2, currentLineIndex(lines, 99_000))
    }

    @Test
    fun `plain lyrics never highlight a line`() {
        val lines = parseLyrics("one\ntwo")

        assertEquals(-1, currentLineIndex(lines, 30_000))
    }

    @Test
    fun `richsync TTML becomes timed lines`() {
        val ttml =
            """<?xml version="1.0" encoding="UTF-8"?>
<tt xmlns="http://www.w3.org/ns/ttml"><body><div>
<p begin="31.680s" end="35.800s"><span begin="31.680s" end="35.562s">Like</span> <span begin="35.562s" end="35.571s"> </span> <span begin="35.571s" end="35.800s">the legend</span></p>
<p begin="00:35.800" end="37.130s"><span begin="35.800s" end="37.130s">All ends with beginnings</span></p>
</div></body></tt>"""

        val lines = parseLyrics(ttml)

        assertEquals(listOf("Like the legend", "All ends with beginnings"), lines.map { it.text })
        assertEquals(listOf(31_680L, 35_800L), lines.map { it.atMs })
    }

    @Test
    fun `every provider has its own lowercase storage key`() {
        val keys = DesktopLyricsProvider.entries.map { it.storageKey }

        assertEquals(keys.size, keys.distinct().size, "duplicate storage key in $keys")
        assertTrue(keys.all { it == it.lowercase() }, "lookup ignores case, so keys must be lowercase: $keys")
    }

    @Test
    fun `provider storage keys round-trip and unknown values fall back to LrcLib`() {
        DesktopLyricsProvider.entries.forEach { provider ->
            assertEquals(provider, DesktopLyricsProvider.fromStorage(provider.storageKey))
            assertEquals(provider, DesktopLyricsProvider.fromStorage(provider.storageKey.uppercase()))
        }
        assertEquals(DesktopLyricsProvider.LrcLib, DesktopLyricsProvider.fromStorage(null))
        assertEquals(DesktopLyricsProvider.LrcLib, DesktopLyricsProvider.fromStorage("nonsense"))
    }

    /** Switching the picker has to be a refetch; keeping the old answer is the bug this prevents. */
    @Test
    fun `changing the provider refetches the same track`() {
        val track = TrackRef("provider-test", "A Song", "An Artist", 200_000L)
        var chosen = DesktopLyricsProvider.LrcLib
        val calls = mutableListOf<DesktopLyricsProvider>()
        val controller =
            DesktopLyricsController(
                scope = CoroutineScope(Dispatchers.Unconfined),
                provider = { chosen },
                fetch = { provider, _, _, _ ->
                    calls += provider
                    Result.success("[00:01.00]a line")
                },
            )

        controller.show(track)
        assertTrue(controller.state.value is LyricsUiState.Loaded)

        chosen = DesktopLyricsProvider.Musixmatch
        controller.show(track)

        assertEquals(listOf(DesktopLyricsProvider.LrcLib, DesktopLyricsProvider.Musixmatch), calls)
        assertTrue(controller.state.value is LyricsUiState.Loaded)
    }

    /** The second provider, end to end: token, macro subtitles, and whichever text it returns. */
    @Test
    fun `musixmatch resolves a real track`() {
        assumeTrue(
            "set -DARCHIVETUNE_NETWORK_TESTS=1 to run network tests",
            System.getProperty("ARCHIVETUNE_NETWORK_TESTS") == "1",
        )
        val controller =
            DesktopLyricsController(
                scope = CoroutineScope(Dispatchers.IO),
                provider = { DesktopLyricsProvider.Musixmatch },
            )
        controller.show(
            TrackRef(
                id = "musixmatch-check",
                title = "Get Lucky",
                artist = "Daft Punk",
                durationMs = 249_000L,
            ),
        )

        val settled =
            runBlocking {
                withTimeout(40_000) {
                    controller.state.first { it !is LyricsUiState.Loading && it !is LyricsUiState.Idle }
                }
            }

        val loaded = assertNotNull(settled as? LyricsUiState.Loaded, "Musixmatch lyrics did not resolve: $settled")
        assertTrue(loaded.lines.isNotEmpty(), "Musixmatch returned no lines")
        assertTrue(
            loaded.lines.any { it.atMs >= 0 },
            "Musixmatch returned no timings: ${loaded.lines.take(3)}",
        )
    }

    /**
     * The whole path against the live provider: lookup, duration match, and LRC parsing. Skipped
     * unless `-DARCHIVETUNE_NETWORK_TESTS=1`, like the other live-service tests here.
     */
    @Test
    fun `a real track resolves to timed lyrics`() {
        assumeTrue(
            "set -DARCHIVETUNE_NETWORK_TESTS=1 to run network tests",
            System.getProperty("ARCHIVETUNE_NETWORK_TESTS") == "1",
        )
        val controller = DesktopLyricsController(CoroutineScope(Dispatchers.IO))
        controller.show(
            TrackRef(
                id = "live-check",
                title = "Get Lucky",
                artist = "Daft Punk",
                durationMs = 249_000L,
            ),
        )

        val settled =
            runBlocking {
                withTimeout(30_000) {
                    controller.state.first { it !is LyricsUiState.Loading && it !is LyricsUiState.Idle }
                }
            }

        val loaded = assertNotNull(settled as? LyricsUiState.Loaded, "lyrics did not resolve: $settled")
        assertTrue(loaded.lines.any { it.atMs >= 0 }, "no timed line: ${loaded.lines.take(3)}")
    }
}
