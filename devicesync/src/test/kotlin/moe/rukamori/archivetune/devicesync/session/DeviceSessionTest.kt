/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.devicesync.wire.ACTION_PAUSE
import moe.rukamori.archivetune.devicesync.wire.ACTION_PLAY
import moe.rukamori.archivetune.devicesync.wire.ACTION_SEEK
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_NEXT
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_PREV
import moe.rukamori.archivetune.devicesync.wire.Bye
import moe.rukamori.archivetune.devicesync.wire.Cmd
import moe.rukamori.archivetune.devicesync.wire.DEFAULT_MAX_TRACKS
import moe.rukamori.archivetune.devicesync.wire.DeviceMessage
import moe.rukamori.archivetune.devicesync.wire.ERROR_TRANSFER_REJECTED
import moe.rukamori.archivetune.devicesync.wire.ErrorMessage
import moe.rukamori.archivetune.devicesync.wire.MAX_TRACKS_NEGOTIATED
import moe.rukamori.archivetune.devicesync.wire.QUEUE_CHUNK_TRACKS
import moe.rukamori.archivetune.devicesync.wire.State
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import moe.rukamori.archivetune.devicesync.wire.Transfer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class DeviceSessionTest {
    private val queue =
        listOf(
            track("a1", "Alpha", 1_000),
            track("b2", "Beta", 2_000),
            track("c3", "Gamma", 3_000),
        )

    // ---- transfer ---------------------------------------------------------

    @Test
    fun `transfer calls sink play with the full queue and position`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiverSink = RecordingSink()
            val senderSink = RecordingSink()
            val receiver = DeviceSession(receiverPipe, receiverSink)
            val sender = DeviceSession(senderPipe, senderSink)

            val loop = async { receiver.runRemoteLoop() }
            val outcome = sender.offerTransfer(queue = queue, index = 1, positionMs = 2_500, playing = true)

            assertTrue("outcome=$outcome", outcome is TransferOutcome.Accepted)
            val play = checkNotNull(receiverSink.lastPlay) { "receiver sink was never told to play" }
            assertEquals(queue[1].id, play.track.id)
            assertEquals(2_500L, play.positionMs)
            assertEquals(1, play.index)
            assertEquals("the whole queue must move, not just the current track", 3, play.queue.size)
            assertEquals(queue.map { it.id }, play.queue.map { it.id })

            loop.cancelAndJoin()
        }
    }

    @Test
    fun `sender stops within 300ms of the ack`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiverSink = RecordingSink()
            val senderSink = RecordingSink()
            val receiver = DeviceSession(receiverPipe, receiverSink)
            val sender = DeviceSession(senderPipe, senderSink)

            val loop = async { receiver.runRemoteLoop() }
            val outcome = sender.offerTransfer(queue = queue, index = 0, positionMs = 0, playing = true)

            assertTrue("outcome=$outcome", outcome is TransferOutcome.Accepted)
            assertTrue("sender must pause or the user hears both devices at once", senderSink.pauseCount == 1)

            val ackedAt = checkNotNull(receiverSink.playReturnedAt) { "receiver never took the queue" }
            val pausedAt = checkNotNull(senderSink.pausedAt) { "sender never paused" }
            assertTrue("sender paused before the receiver had the queue", pausedAt >= ackedAt)
            val deltaMs = TimeUnit.NANOSECONDS.toMillis(pausedAt - ackedAt)
            assertTrue("sender took $deltaMs ms to stop after the ack", deltaMs <= 300)

            loop.cancelAndJoin()
        }
    }

    @Test
    fun `paused transfer arrives paused`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiverSink = RecordingSink()
            val receiver = DeviceSession(receiverPipe, receiverSink)
            val sender = DeviceSession(senderPipe, RecordingSink())

            val loop = async { receiver.runRemoteLoop() }
            sender.offerTransfer(queue = queue, index = 2, positionMs = 900, playing = false)

            assertEquals(2, receiverSink.lastPlay?.index)
            assertEquals("a paused sender must not start audio on the receiver", 1, receiverSink.pauseCount)

            loop.cancelAndJoin()
        }
    }

    @Test
    fun `rejected transfer leaves the sender playing`() {
        runBlocking {
            val pipe = ScriptedPipe(ErrorMessage(code = ERROR_TRANSFER_REJECTED, message = "busy"))
            val senderSink = RecordingSink()
            val sender = DeviceSession(pipe, senderSink)

            val outcome = sender.offerTransfer(queue = queue, index = 0, positionMs = 0, playing = true)

            assertTrue("outcome=$outcome", outcome is TransferOutcome.Rejected)
            assertEquals(ERROR_TRANSFER_REJECTED, (outcome as TransferOutcome.Rejected).code)
            assertEquals("a refused transfer must not silence the sender", 0, senderSink.pauseCount)
        }
    }

    @Test
    fun `out of range index is refused without sending`() {
        runBlocking {
            val pipe = ScriptedPipe()
            val senderSink = RecordingSink()
            val sender = DeviceSession(pipe, senderSink)

            val outcome = sender.offerTransfer(queue = queue, index = 9, positionMs = 0, playing = true)

            assertTrue("outcome=$outcome", outcome is TransferOutcome.Rejected)
            assertTrue("nothing should have been put on the wire", pipe.sent.isEmpty())
            assertEquals(0, senderSink.pauseCount)
        }
    }

    @Test
    fun `a two thousand track queue transfers whole when the peer allows it`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiverSink = RecordingSink()
            val receiver = DeviceSession(receiverPipe, receiverSink)
            val sender = DeviceSession(senderPipe, RecordingSink())
            val large = List(2_000) { track("t$it", "T$it", 1_000) }

            val loop = async { receiver.runRemoteLoop() }
            val outcome =
                sender.offerTransfer(
                    queue = large,
                    index = 1_999,
                    positionMs = 0,
                    playing = true,
                    maxTracks = MAX_TRACKS_NEGOTIATED,
                )

            val accepted = outcome as TransferOutcome.Accepted
            assertEquals(2_000, accepted.sentTracks)
            assertFalse("a 2,000-track queue must not be reported as truncated", accepted.truncated)
            assertEquals(2_000, receiverSink.lastPlay?.queue?.size)
            assertEquals(1_999, receiverSink.lastPlay?.index)

            loop.cancelAndJoin()
        }
    }

    @Test
    fun `an old peer still receives only five hundred tracks`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiverSink = RecordingSink()
            val receiver = DeviceSession(receiverPipe, receiverSink)
            val sender = DeviceSession(senderPipe, RecordingSink())
            val large = List(2_000) { track("t$it", "T$it", 1_000) }

            val loop = async { receiver.runRemoteLoop() }
            val outcome =
                sender.offerTransfer(
                    queue = large,
                    index = 0,
                    positionMs = 0,
                    playing = true,
                    maxTracks = DEFAULT_MAX_TRACKS,
                )

            val accepted = outcome as TransferOutcome.Accepted
            assertEquals(500, accepted.sentTracks)
            assertEquals(2_000, accepted.requestedTracks)
            assertTrue("the sender must be able to tell the user it truncated", accepted.truncated)
            assertEquals(500, receiverSink.lastPlay?.queue?.size)

            loop.cancelAndJoin()
        }
    }

    @Test
    fun `an inbound queue up to the negotiated cap is accepted`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiverSink = RecordingSink()
            val receiver = DeviceSession(receiverPipe, receiverSink)
            val large = List(2_000) { track("t$it", "T$it", 1_000) }

            val loop = async { receiver.runRemoteLoop() }
            senderPipe.send(Transfer(queue = large, index = 0, positionMs = 0, playing = true))

            val reply = senderPipe.receive()
            assertTrue("reply=$reply", reply is State)
            assertEquals(2_000, (reply as State).queueLength)
            assertEquals(2_000, receiverSink.lastPlay?.queue?.size)

            senderPipe.send(Bye(reason = "done"))
            loop.join()
        }
    }

    @Test
    fun `oversized inbound transfer is rejected not truncated`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiverSink = RecordingSink()
            val receiver = DeviceSession(receiverPipe, receiverSink)

            val loop = async { receiver.runRemoteLoop() }
            val huge = List(MAX_TRACKS_NEGOTIATED + 1) { track("t$it", "T$it", 1_000) }
            senderPipe.send(Transfer(queue = huge, index = 0, positionMs = 0, playing = true))

            val reply = senderPipe.receive()
            assertTrue("reply=$reply", reply is ErrorMessage)
            assertEquals(ERROR_TRANSFER_REJECTED, (reply as ErrorMessage).code)
            assertEquals("a rejected queue must not start playback", null, receiverSink.lastPlay)

            senderPipe.send(Bye(reason = "done"))
            loop.cancelAndJoin()
        }
    }

    @Test
    fun `a queue snapshot is sent in chunks of two hundred`() {
        runBlocking {
            val pipe = ScriptedPipe()
            val session = DeviceSession(pipe, RecordingSink())
            val state =
                DeviceState(track = null, index = -1, positionMs = 0, playing = false, queueLength = 2_000)
            val large = List(2_000) { track("t$it", "T$it", 1_000) }

            session.sendQueueSnapshot(state, large, version = 7)

            val frames = pipe.sent.filterIsInstance<State>()
            assertEquals(10, frames.size)
            assertTrue(frames.all { (it.queue?.size ?: 0) in 1..QUEUE_CHUNK_TRACKS })
            assertTrue("every chunk must name the same snapshot", frames.all { it.queueVersion == 7 })
            assertEquals((0 until 2_000 step QUEUE_CHUNK_TRACKS).toList(), frames.map { it.queueStart })
            assertEquals(2_000, frames.first().queueTotal)
        }
    }

    // ---- remote control ---------------------------------------------------

    @Test
    fun `remote cmd actions map to sink calls`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiverSink = RecordingSink()
            val receiver = DeviceSession(receiverPipe, receiverSink)

            val loop = async { receiver.runRemoteLoop() }
            senderPipe.send(Cmd(action = ACTION_PLAY))
            senderPipe.send(Cmd(action = ACTION_PAUSE))
            senderPipe.send(Cmd(action = ACTION_SKIP_NEXT))
            senderPipe.send(Cmd(action = ACTION_SKIP_PREV))
            senderPipe.send(Cmd(action = ACTION_SEEK, positionMs = 90_000))
            senderPipe.send(Bye(reason = "done"))
            loop.join()

            assertEquals(
                listOf("resume", "pause", "skipNext", "skipPrevious", "seek:90000"),
                receiverSink.calls,
            )
        }
    }

    @Test
    fun `seek without a position is refused and does not seek`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiverSink = RecordingSink()
            val receiver = DeviceSession(receiverPipe, receiverSink)

            val loop = async { receiver.runRemoteLoop() }
            senderPipe.send(Cmd(action = ACTION_SEEK))
            assertTrue(senderPipe.receive() is ErrorMessage)
            assertFalse(receiverSink.calls.any { it.startsWith("seek") })

            senderPipe.send(Bye(reason = "done"))
            loop.join()
        }
    }

    @Test
    fun `negative seek is clamped to zero`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiverSink = RecordingSink()
            val receiver = DeviceSession(receiverPipe, receiverSink)

            val loop = async { receiver.runRemoteLoop() }
            senderPipe.send(Cmd(action = ACTION_SEEK, positionMs = -5_000))
            senderPipe.send(Bye(reason = "done"))
            loop.join()

            assertEquals(listOf("seek:0"), receiverSink.calls)
        }
    }

    @Test
    fun `unknown action fails closed with a visible error`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiverSink = RecordingSink()
            val receiver = DeviceSession(receiverPipe, receiverSink)

            val loop = async { receiver.runRemoteLoop() }
            senderPipe.send(Cmd(action = "eject"))
            assertTrue(senderPipe.receive() is ErrorMessage)
            assertTrue(receiverSink.calls.isEmpty())

            senderPipe.send(Bye(reason = "done"))
            loop.join()
        }
    }

    @Test
    fun `bye ends the loop cleanly`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val receiver = DeviceSession(receiverPipe, RecordingSink())

            val loop = async { receiver.runRemoteLoop() }
            senderPipe.send(Bye(reason = "user_quit"))
            loop.join()
        }
    }

    // ---- helpers ----------------------------------------------------------

    private fun track(
        id: String,
        title: String,
        durationMs: Long,
    ) = TrackRef(id = id, title = title, artist = "Artist", durationMs = durationMs)

    private data class PlayCall(
        val track: TrackRef,
        val positionMs: Long,
        val queue: List<TrackRef>,
        val index: Int,
    )

    private class RecordingSink : PlaybackSink {
        val calls = mutableListOf<String>()
        var lastPlay: PlayCall? = null
        var playReturnedAt: Long? = null
        var pausedAt: Long? = null
        var pauseCount = 0

        override suspend fun play(
            track: TrackRef,
            positionMs: Long,
            queue: List<TrackRef>,
            index: Int,
        ) {
            lastPlay = PlayCall(track, positionMs, queue, index)
            calls += "play:${track.id}"
            playReturnedAt = System.nanoTime()
        }

        override suspend fun pause() {
            pauseCount++
            pausedAt = System.nanoTime()
            calls += "pause"
        }

        override suspend fun resume() {
            calls += "resume"
        }

        override suspend fun skipNext() {
            calls += "skipNext"
        }

        override suspend fun skipPrevious() {
            calls += "skipPrevious"
        }

        override suspend fun seekTo(positionMs: Long) {
            calls += "seek:$positionMs"
        }

        override fun state(): Flow<DeviceState> = emptyFlow()
    }

    /** Replays canned replies and records what was sent. Used to force rejection paths. */
    private class ScriptedPipe(
        vararg replies: DeviceMessage,
    ) : DevicePipe {
        val sent = mutableListOf<DeviceMessage>()
        private val replies = ArrayDeque(replies.toList())

        override suspend fun send(message: DeviceMessage) {
            sent += message
        }

        override suspend fun receive(): DeviceMessage {
            check(this.replies.isNotEmpty()) { "no scripted reply left" }
            return this.replies.removeFirst()
        }

        override suspend fun close() = Unit
    }
}
