/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.stream

import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.NewPipeUtils
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.YouTubeClient
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The measurement this milestone stands on.
 *
 * The design doc's top open risk is that desktop playback hits PO-token or throttling walls the
 * phone avoids, and that risk decides whether the rest of the plan is worth building. Measured
 * 2026-12-03: the wall is real but it is **visitor data**, not BotGuard. A bare JVM process sends
 * no visitor data, so YouTube answers "Sign in to confirm you're not a bot" for almost every
 * video. Setting it turns 6/6 tested videos into resolvable streams through the token-free
 * `VISIONOS` and `ANDROID_VR_1_65_10` clients.
 *
 * Skipped (not failed) without `ARCHIVETUNE_NETWORK_TESTS=1`: no network is an environment fact.
 */
class LiveResolutionTest {
    @Test
    fun `a real video id resolves to a playable url`() = runBlocking<Unit> {
        assumeTrue("set ARCHIVETUNE_NETWORK_TESTS=1 to run", networkTestsEnabled())
        // Not dQw4w9WgXcQ: that one resolves even with no visitor data, so it proves nothing.
        val id = System.getenv("ARCHIVETUNE_TEST_VIDEO_ID") ?: "kJQP7kiw5Fk"

        YouTube.visitorData = YouTube.visitorData().getOrThrow()

        val response = YouTube.player(videoId = id, client = YouTubeClient.VISIONOS).getOrThrow()
        val formats = checkNotNull(response.streamingData?.adaptiveFormats) { "no formats at all" }
        val audioOnly = formats.filter { it.mimeType.startsWith("audio/") }
        println("frame=AUDIO_ONLY_COUNT count=${audioOnly.size}")
        println("frame=WITH_URL count=${formats.count { it.url != null }}")

        val format = audioOnly.maxByOrNull { it.bitrate } ?: error("no audio-only format")
        val url = NewPipeUtils.getStreamUrl(format, id, YouTubeClient.VISIONOS).getOrThrow()
        println("frame=RESOLVED itag=${format.itag} mime=${format.mimeType} url=${url.take(120)}")

        assertTrue("url must be https, was: ${url.take(40)}", url.startsWith("https://"))
    }
}

internal fun networkTestsEnabled(): Boolean =
    System.getenv("ARCHIVETUNE_NETWORK_TESTS") == "1" ||
        System.getProperty("ARCHIVETUNE_NETWORK_TESTS") == "1"
