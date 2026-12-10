/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.account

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
 * The detail view's ordering rules: a superseded or closed load must never write state, and a
 * failure has to be visible and retryable rather than a short list that looks complete.
 */
class PlaylistDetailControllerTest {
    @Test
    fun `opening a playlist publishes loading then all tracks`() =
        runTest {
            val gate = CompletableDeferred<Result<List<TrackRef>>>()
            withController(load = { gate.await() }) { controller ->
                controller.open(summary("p1"))
                assertTrue(controller.state!!.loading)
                assertEquals("p1", controller.state!!.playlist.id)
                runCurrent()

                gate.complete(Result.success((1..2_500).map(::track)))
                runCurrent()
                assertFalse(controller.state!!.loading)
                assertEquals(2_500, controller.state!!.tracks.size)
                assertNull(controller.state!!.error)
            }
        }

    @Test
    fun `a failure shows the message and stops loading`() =
        runTest {
            withController(load = { Result.failure(IllegalStateException("offline")) }) { controller ->
                controller.open(summary("p1"))
                runCurrent()
                assertFalse(controller.state!!.loading)
                assertEquals("offline", controller.state!!.error)
                assertTrue(controller.state!!.tracks.isEmpty())
            }
        }

    @Test
    fun `retry reloads the same playlist and recovers`() =
        runTest {
            var attempt = 0
            withController(
                load = {
                    attempt++
                    if (attempt == 1) {
                        Result.failure(IllegalStateException("offline"))
                    } else {
                        Result.success(listOf(track(1)))
                    }
                },
            ) { controller ->
                controller.open(summary("p1"))
                runCurrent()
                assertEquals("offline", controller.state!!.error)

                controller.retry()
                runCurrent()
                assertEquals("p1", controller.state!!.playlist.id)
                assertEquals(1, controller.state!!.tracks.size)
                assertNull(controller.state!!.error)
            }
        }

    @Test
    fun `an older load cannot overwrite a newer playlist`() =
        runTest {
            val gates = mutableListOf<CompletableDeferred<Result<List<TrackRef>>>>()
            withController(
                load = {
                    gates += CompletableDeferred()
                    gates.last().await()
                },
            ) { controller ->
                controller.open(summary("first"))
                runCurrent()
                controller.open(summary("second"))
                runCurrent()

                gates[1].complete(Result.success(listOf(track(2))))
                runCurrent()
                gates[0].complete(Result.success(listOf(track(1))))
                runCurrent()

                assertEquals("second", controller.state!!.playlist.id)
                assertEquals(listOf("video-2"), controller.state!!.tracks.map { it.id })
            }
        }

    @Test
    fun `closing clears the playlist and ignores a late answer`() =
        runTest {
            val gate = CompletableDeferred<Result<List<TrackRef>>>()
            withController(load = { gate.await() }) { controller ->
                controller.open(summary("p1"))
                runCurrent()
                controller.close()

                gate.complete(Result.success(listOf(track(1))))
                runCurrent()
                assertNull(controller.state)
            }
        }

    private fun TestScope.withController(
        load: suspend (String) -> Result<List<TrackRef>>,
        block: (PlaylistDetailController) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
        try {
            block(PlaylistDetailController(load, scope))
        } finally {
            scope.cancel()
        }
    }

    private fun summary(id: String) =
        PlaylistSummary(
            id = id,
            title = "Playlist $id",
            author = null,
            thumbnail = null,
            songCountText = "2 songs",
        )

    private fun track(index: Int) =
        TrackRef(
            id = "video-$index",
            title = "Song $index",
            artist = "Artist",
            durationMs = 180_000L,
        )
}
