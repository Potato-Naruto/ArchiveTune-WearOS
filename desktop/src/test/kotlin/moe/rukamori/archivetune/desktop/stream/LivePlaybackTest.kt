/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.stream

import moe.rukamori.archivetune.desktop.player.openVlcPlayer
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery

/**
 * The whole chain, with nothing faked: a real video id is resolved over the network and real
 * libvlc produces audio from the resulting URL.
 *
 * Resolution is slower than a local file — a player round trip plus a URL transform — so the start
 * timeout is 30 s rather than the 10 s the local-file tests use. That is a measurement, not
 * padding: it is how long the first play actually takes on a cold process.
 *
 * Skipped without `ARCHIVETUNE_NETWORK_TESTS=1` or without VLC, because both are environment
 * facts rather than regressions.
 */
class LivePlaybackTest {
    @Test
    fun `a real youtube track resolves and actually plays`() {
        assumeTrue("set ARCHIVETUNE_NETWORK_TESTS=1", networkTestsEnabled())
        assumeTrue("VLC is not installed on this machine", vlcPresent())
        val id = System.getenv("ARCHIVETUNE_TEST_VIDEO_ID") ?: "kJQP7kiw5Fk"

        val control = openVlcPlayer(InnerTubeStreamResolver()).getOrThrow()
        try {
            control.playQueue(
                tracks = listOf(TrackRef(id = id, title = "Live test", artist = "YouTube", durationMs = 0L)),
                index = 0,
                positionMs = 0L,
                title = null,
            )

            assertTrue(
                "never started playing: ${control.lastResolveError}",
                waitUntil(30_000) { control.currentState()?.playing == true },
            )

            val first = control.currentState()!!.positionMs
            Thread.sleep(1_500)
            val second = control.currentState()!!.positionMs
            assertTrue("position did not advance: $first -> $second", second > first)
        } finally {
            control.close()
        }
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
