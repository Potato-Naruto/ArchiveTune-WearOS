/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.browse

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Search against the real service.
 *
 * M2 measured *playback* resolution on a bare JVM but not the browse endpoint that search uses, so
 * "the results list is populated" was an assumption. This test turns it into an observation.
 * Skipped unless `-DARCHIVETUNE_NETWORK_TESTS=1`, because it needs the network and a live service.
 */
class LiveSearchTest {
    @Test
    fun `a real query returns playable song tracks`() {
        assumeTrue(
            "set -DARCHIVETUNE_NETWORK_TESTS=1 to run network tests",
            System.getProperty("ARCHIVETUNE_NETWORK_TESTS") == "1",
        )

        val tracks =
            runBlocking {
                SearchRepository().searchSongs("daft punk one more time").getOrThrow()
            }

        assertTrue("search returned no tracks", tracks.isNotEmpty())
        assertTrue(
            "no track had a usable video id: ${tracks.take(3).map { it.id }}",
            tracks.all { it.id.isNotBlank() },
        )
        assertTrue(
            "no track had a title",
            tracks.all { it.title.isNotBlank() },
        )
    }
}
