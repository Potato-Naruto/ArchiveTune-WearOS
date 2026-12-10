/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.browse

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Search state transitions, with a fake search that answers when the test says so.
 *
 * The interesting cases are all about ordering: what happens when a slow answer arrives after a
 * newer search started, and whether pressing Enter twice costs two requests.
 *
 * The controller's scope is created per test with an unconfined test dispatcher rather than
 * `backgroundScope`: with this coroutines version, tasks launched into `backgroundScope` are not
 * executed by `advanceUntilIdle`, so a test written that way silently observes a controller that
 * never ran.
 */
class BrowseControllerTest {
    @Test
    fun `a successful search shows results and stops the spinner`() =
        runTest {
            val fake = GatedSearch()
            withController(fake) { controller ->
                controller.onQueryChange("  daft punk  ")
                controller.search()

                assertTrue(controller.state.searching)
                assertTrue(controller.state.hasSearched)
                assertEquals("daft punk", controller.state.searchedQuery)

                runCurrent()
                assertEquals(listOf("daft punk"), fake.queries)

                fake.release(0, Result.success(listOf(track("a"))))

                assertFalse(controller.state.searching)
                assertNull(controller.state.error)
                assertEquals(listOf("a"), controller.state.results.map { it.id })
            }
        }

    @Test
    fun `a blank query does nothing at all`() =
        runTest {
            val fake = GatedSearch()
            withController(fake) { controller ->
                controller.onQueryChange("   ")
                controller.search()
                runCurrent()

                assertEquals(emptyList<String>(), fake.queries)
                assertFalse(controller.state.searching)
                assertFalse(controller.state.hasSearched)
            }
        }

    @Test
    fun `a failure replaces results with a message`() =
        runTest {
            withController(SongSearch { Result.failure(IllegalStateException("offline")) }) { controller ->
                controller.onQueryChange("anything")
                controller.search()
                runCurrent()

                assertFalse(controller.state.searching)
                assertTrue(controller.state.results.isEmpty())
                assertEquals("offline", controller.state.error)
            }
        }

    @Test
    fun `an implementation that throws becomes a message, not a wedged spinner`() =
        runTest {
            withController(SongSearch { error("boom") }) { controller ->
                controller.onQueryChange("anything")
                controller.search()
                runCurrent()

                assertFalse(controller.state.searching)
                assertEquals("boom", controller.state.error)
            }
        }

    @Test
    fun `the same query is not requested twice while it is in flight`() =
        runTest {
            val fake = GatedSearch()
            withController(fake) { controller ->
                controller.onQueryChange("same")
                controller.search()
                runCurrent()
                controller.search()
                runCurrent()

                assertEquals(listOf("same"), fake.queries)
            }
        }

    @Test
    fun `a corrected query supersedes the request in flight`() =
        runTest {
            val fake = GatedSearch()
            withController(fake) { controller ->
                controller.onQueryChange("first")
                controller.search()
                runCurrent()

                controller.onQueryChange("second")
                controller.search()
                runCurrent()

                assertEquals(listOf("first", "second"), fake.queries)
            }
        }

    @Test
    fun `a cancelled search cannot overwrite the newer results`() =
        runTest {
            val fake = GatedSearch()
            withController(fake) { controller ->
                controller.onQueryChange("first")
                controller.search()
                runCurrent()

                controller.onQueryChange("second")
                controller.search()
                runCurrent()

                fake.release(1, Result.success(listOf(track("second"))))
                runCurrent()
                assertEquals(listOf("second"), controller.state.results.map { it.id })

                // The abandoned first request answers late. It must be ignored.
                fake.release(0, Result.success(listOf(track("first"))))
                runCurrent()
                assertEquals(listOf("second"), controller.state.results.map { it.id })
            }
        }

    /**
     * A controller on an unconfined dispatcher, cancelled when the block ends so a request left
     * suspended at a gate cannot outlive its test.
     */
    private fun TestScope.withController(
        search: SongSearch,
        block: (BrowseController) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        try {
            block(BrowseController(search, scope))
        } finally {
            scope.cancel()
        }
    }

    private fun track(id: String) =
        TrackRef(
            id = id,
            title = "Title $id",
            artist = "Artist",
            durationMs = 60_000L,
        )

    private class GatedSearch : SongSearch {
        val queries = mutableListOf<String>()
        private val gates = mutableListOf<CompletableDeferred<Result<List<TrackRef>>>>()

        override suspend fun searchSongs(query: String): Result<List<TrackRef>> {
            queries += query
            val gate = CompletableDeferred<Result<List<TrackRef>>>()
            gates += gate
            return gate.await()
        }

        fun release(
            index: Int,
            result: Result<List<TrackRef>>,
        ) {
            gates[index].complete(result)
        }
    }
}
