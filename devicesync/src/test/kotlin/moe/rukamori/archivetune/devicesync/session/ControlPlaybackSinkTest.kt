/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import kotlinx.coroutines.flow.count
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The mapping from a remote command to a local player action.
 *
 * Deliberately written against [PlayerControl] rather than a concrete player, because the
 * interesting failures here ("pause resumed instead", "a 3-track transfer became 1 track")
 * are decision bugs, not engine bugs.
 *
 * Note on one plan deviation: the original step was named
 * `pause_maps_to_play_when_ready_false`, but `PlayerConnection.playWhenReady` is a read-only
 * mirror of the player, not a setter, so assigning it would compile and do nothing. Pausing
 * therefore calls `player.pause()`, and this test pins that.
 */
class ControlPlaybackSinkTest {
    private val records = RecordingControl()
    private val sink = ControlPlaybackSink(records)

    private val queue =
        listOf(
            track("a1", "Alpha"),
            track("b2", "Beta"),
            track("c3", "Gamma"),
        )

    @Test
    fun `pause pauses the player`() {
        runBlocking {
            sink.pause()
            assertEquals(listOf("pause"), records.calls)
        }
    }

    @Test
    fun `resume starts the player`() {
        runBlocking {
            sink.resume()
            assertEquals(listOf("resume"), records.calls)
        }
    }

    @Test
    fun `skip next uses the player's manual skip`() {
        runBlocking {
            sink.skipNext()
            assertEquals(listOf("skipNext"), records.calls)
        }
    }

    @Test
    fun `skip previous uses the player's manual skip`() {
        runBlocking {
            sink.skipPrevious()
            assertEquals(listOf("skipPrevious"), records.calls)
        }
    }

    @Test
    fun `seek forwards the exact position`() {
        runBlocking {
            sink.seekTo(90_000L)
            assertEquals(listOf("seek:90000"), records.calls)
        }
    }

    @Test
    fun `a transfer hands over the whole queue, index and position`() {
        runBlocking {
            sink.play(track = queue[1], positionMs = 2_500L, queue = queue, index = 1)

            val call = checkNotNull(records.lastQueue) { "playQueue was never called" }
            assertEquals("the whole queue must move", 3, call.tracks.size)
            assertEquals(queue.map { it.id }, call.tracks.map { it.id })
            assertEquals(1, call.index)
            assertEquals(2_500L, call.positionMs)
        }
    }

    @Test
    fun `a single-track transfer still replaces the queue`() {
        runBlocking {
            sink.play(track = queue[0], positionMs = 0L, queue = listOf(queue[0]), index = 0)

            val call = checkNotNull(records.lastQueue)
            assertEquals(1, call.tracks.size)
            assertEquals(0, call.index)
        }
    }

    @Test
    fun `an added row is spliced where the peer asked for it`() {
        runBlocking {
            sink.insert(listOf(queue[2]), 1)

            assertEquals(listOf("insert:1@1"), records.calls)
        }
    }

    @Test
    fun `state flow carries nothing because the host polls currentState`() {
        // Guards against wiring a connection-scoped flow here: a player's flows stop emitting
        // when the owning activity or window stops, which is exactly when a transfer arrives.
        runBlocking {
            assertEquals(0, sink.state().count())
        }
    }

    private data class PlayCall(
        val tracks: List<TrackRef>,
        val index: Int,
        val positionMs: Long,
        val title: String?,
    )

    private class RecordingControl : PlayerControl {
        val calls = mutableListOf<String>()
        var lastQueue: PlayCall? = null

        override fun pause() {
            calls += "pause"
        }

        override fun resume() {
            calls += "resume"
        }

        override fun skipNext() {
            calls += "skipNext"
        }

        override fun skipPrevious() {
            calls += "skipPrevious"
        }

        override fun seekTo(positionMs: Long) {
            calls += "seek:$positionMs"
        }

        override fun playQueue(
            tracks: List<TrackRef>,
            index: Int,
            positionMs: Long,
            title: String?,
        ) {
            lastQueue = PlayCall(tracks, index, positionMs, title)
            calls += "playQueue:${tracks.size}"
        }

        override fun insertIntoQueue(
            tracks: List<TrackRef>,
            index: Int,
        ) {
            calls += "insert:${tracks.size}@$index"
        }

        override fun currentState(): DeviceState? = null

        override fun currentQueue(): QueueSnapshot? = null
    }

    private companion object {
        fun track(
            id: String,
            title: String,
        ) = TrackRef(id = id, title = title, artist = "Artist", durationMs = 1_000L)
    }
}
