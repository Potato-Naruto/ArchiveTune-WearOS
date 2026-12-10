/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.stream

import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerTubeStreamResolverTest {
    @Test
    fun `an expired cached url is not considered fresh`() {
        val now = 1_000_000L
        // 30s away is inside the 60s safety margin: by the time VLC has opened it, it is gone.
        assertFalse(isFresh(expiresAtMs = now + 30_000L, nowMs = now))
        assertTrue(isFresh(expiresAtMs = now + 600_000L, nowMs = now))
        assertFalse("already expired", isFresh(expiresAtMs = now - 1L, nowMs = now))
    }

    @Test
    fun `a stream with no expiry is never fresh`() {
        // Live streams carry no expiresInSeconds; guessing a lifetime would serve a dead URL.
        assertFalse(isFresh(expiresAtMs = null, nowMs = 1_000_000L))
    }

    @Test
    fun `a failing player response is reported in words a user can act on`() = runBlocking<Unit> {
        val resolver =
            InnerTubeStreamResolver(
                ensureVisitorData = {},
                resolveWithClient = { _, _ ->
                    // A realistic failure: the raw body contains JSON and a signed URL, neither of
                    // which may reach the user.
                    error("""{"playabilityStatus":{"status":"LOGIN_REQUIRED"},"url":"https://x/?sig=secret"}""")
                },
            )

        val failure = runCatching { resolver.resolve("abc123") }.exceptionOrNull()
        assertTrue("expected StreamResolveException, got $failure", failure is StreamResolveException)
        val message = failure!!.message.orEmpty()
        assertTrue("must name the video, was: $message", message.contains("abc123"))
        assertFalse("must not leak raw json, was: $message", message.contains("{"))
        assertFalse("must not leak a signed url, was: $message", message.contains("sig=secret"))
        assertTrue(
            "must suggest why, was: $message",
            message.contains("private", ignoreCase = true) || message.contains("restricted", ignoreCase = true),
        )
    }

    @Test
    fun `the next client is tried when the first one fails`() = runBlocking<Unit> {
        val tried = mutableListOf<String>()
        val resolver =
            InnerTubeStreamResolver(
                clients = listOf(YouTubeClient.VISIONOS, YouTubeClient.ANDROID_VR_1_65_10),
                ensureVisitorData = {},
                resolveWithClient = { _, client ->
                    tried += client.clientName
                    if (client == YouTubeClient.VISIONOS) error("refused") else STREAM
                },
            )

        assertEquals(STREAM, resolver.resolve("abc123"))
        // clientName, not friendlyName: ANDROID_VR_1_65_10 shares the name "ANDROID_VR".
        assertEquals(listOf("VISIONOS", "ANDROID_VR"), tried)
    }

    @Test
    fun `a fresh cached url is reused instead of resolving again`() = runBlocking<Unit> {
        var calls = 0
        val resolver =
            InnerTubeStreamResolver(
                now = { 1_000L },
                ensureVisitorData = {},
                resolveWithClient = { _, _ ->
                    calls++
                    STREAM
                },
            )

        resolver.resolve("abc123")
        resolver.resolve("abc123")
        assertEquals("the cache must save the second round trip", 1, calls)
    }

    @Test
    fun `an expired cache entry is resolved again`() = runBlocking<Unit> {
        var clock = 1_000L
        var calls = 0
        val resolver =
            InnerTubeStreamResolver(
                now = { clock },
                ensureVisitorData = {},
                resolveWithClient = { _, _ ->
                    calls++
                    STREAM
                },
            )

        resolver.resolve("abc123")
        // Past STREAM.expiresAtMs, not merely past the safety margin.
        clock = 10_000_000_000L
        resolver.resolve("abc123")
        assertEquals("an expired url must not be reused", 2, calls)
    }

    private companion object {
        val STREAM = ResolvedStream(url = "https://example.invalid/a", mimeType = "audio/webm", bitrate = 128_000, expiresAtMs = 9_999_999_999L)
    }
}
