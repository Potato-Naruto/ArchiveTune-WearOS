/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.browse

import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.pages.SearchResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The repository's contract, with the network replaced by lambdas.
 *
 * These tests pin the two things that are easy to get subtly wrong: when visitor data is fetched,
 * and that a page is converted at this boundary so the UI never sees InnerTube models.
 */
class SearchRepositoryTest {
    @Test
    fun `a blank query neither warms the session nor searches`() {
        var ensured = 0
        var searched = 0
        val repository =
            SearchRepository(
                ensureVisitorData = { ensured++ },
                search = {
                    searched++
                    Result.success(SearchResult(emptyList()))
                },
            )

        val result = runBlocking { repository.searchSongs("   ") }

        assertTrue(result.isSuccess)
        assertEquals(emptyList<Any>(), result.getOrThrow())
        assertEquals(0, ensured)
        assertEquals(0, searched)
    }

    @Test
    fun `visitor data is fetched once for several searches`() {
        var ensured = 0
        val repository =
            SearchRepository(
                ensureVisitorData = { ensured++ },
                search = { Result.success(SearchResult(emptyList())) },
            )

        runBlocking {
            repository.searchSongs("one")
            repository.searchSongs("two")
            repository.searchSongs("three")
        }

        // A second fetch per search would double the latency of every keystroke-driven query.
        assertEquals(1, ensured)
    }

    @Test
    fun `a failed visitor-data fetch is retried on the next search`() {
        var ensured = 0
        val repository =
            SearchRepository(
                ensureVisitorData = {
                    ensured++
                    if (ensured == 1) error("no network")
                },
                search = { Result.success(SearchResult(emptyList())) },
            )

        val first = runBlocking { repository.searchSongs("one") }
        val second = runBlocking { repository.searchSongs("two") }

        assertTrue("first attempt should fail", first.isFailure)
        assertTrue("second attempt should succeed", second.isSuccess)
        assertEquals(2, ensured)
    }

    @Test
    fun `the query is trimmed before it is sent`() {
        var received: String? = null
        val repository =
            SearchRepository(
                ensureVisitorData = {},
                search = { query ->
                    received = query
                    Result.success(SearchResult(emptyList()))
                },
            )

        runBlocking { repository.searchSongs("  daft punk  ") }

        assertEquals("daft punk", received)
    }

    @Test
    fun `a search failure stays a failure with its message`() {
        val repository =
            SearchRepository(
                ensureVisitorData = {},
                search = { Result.failure(IllegalStateException("quota exceeded")) },
            )

        val result = runBlocking { repository.searchSongs("anything") }

        assertTrue(result.isFailure)
        assertEquals("quota exceeded", result.exceptionOrNull()?.message)
    }

    @Test
    fun `page items are converted to wire tracks at this boundary`() {
        val page =
            SearchResult(
                items =
                    listOf(
                        SongItem(
                            id = "video-1",
                            title = "One More Time",
                            artists = listOf(Artist("Daft Punk", null)),
                            duration = 320,
                            thumbnail = "https://example.invalid/one.jpg",
                        ),
                    ),
            )
        val repository =
            SearchRepository(
                ensureVisitorData = {},
                search = { Result.success(page) },
            )

        val tracks = runBlocking { repository.searchSongs("daft punk") }.getOrThrow()

        assertEquals(1, tracks.size)
        assertEquals("video-1", tracks.single().id)
        assertEquals(320_000L, tracks.single().durationMs)
    }
}
