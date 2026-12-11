/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import moe.rukamori.archivetune.devicesync.wire.ACTION_PAUSE
import moe.rukamori.archivetune.devicesync.wire.ACTION_PLAY
import moe.rukamori.archivetune.devicesync.wire.ACTION_PLAY_INDEX
import moe.rukamori.archivetune.devicesync.wire.ACTION_PULL
import moe.rukamori.archivetune.devicesync.wire.ACTION_SEEK
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_NEXT
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_PREV
import moe.rukamori.archivetune.devicesync.wire.ACTION_SYNC_QUEUE
import moe.rukamori.archivetune.devicesync.wire.Bye
import moe.rukamori.archivetune.devicesync.wire.Cmd
import moe.rukamori.archivetune.devicesync.wire.DEFAULT_MAX_TRACKS
import moe.rukamori.archivetune.devicesync.wire.DeviceMessage
import moe.rukamori.archivetune.devicesync.wire.ERROR_PROTOCOL_UNSUPPORTED
import moe.rukamori.archivetune.devicesync.wire.ERROR_TRANSFER_REJECTED
import moe.rukamori.archivetune.devicesync.wire.ErrorMessage
import moe.rukamori.archivetune.devicesync.wire.MAX_TRACKS_NEGOTIATED
import moe.rukamori.archivetune.devicesync.wire.QUEUE_CHUNK_TRACKS
import moe.rukamori.archivetune.devicesync.wire.State
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import moe.rukamori.archivetune.devicesync.wire.Transfer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun `a stale heartbeat state is not taken for the transfer ack`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val sender = DeviceSession(senderPipe, RecordingSink())

            // The receiver's heartbeat reached us before it read the transfer: an old queue.
            receiverPipe.send(
                State(
                    track = track("z9", "Old queue", 1_000),
                    index = 0,
                    positionMs = 400,
                    playing = true,
                    queueLength = 1,
                ),
            )

            val offer = async { sender.offerTransfer(queue = queue, index = 1, positionMs = 0, playing = true) }
            val transfer = receiverPipe.receive() as Transfer
            // The real ack: a state naming the track we asked the receiver to take.
            receiverPipe.send(
                State(
                    track = transfer.queue[transfer.index],
                    index = transfer.index,
                    positionMs = 0,
                    playing = true,
                    queueLength = transfer.queue.size,
                ),
            )

            val outcome = offer.await()
            assertTrue("outcome=$outcome", outcome is TransferOutcome.Accepted)
            assertEquals(queue[1].id, (outcome as TransferOutcome.Accepted).state.track?.id)
        }
    }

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

    // ---- controller role --------------------------------------------------

    @Test
    fun `controller loop surfaces peer state`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val states = mutableListOf<DeviceState>()
            val controller = DeviceSession(controllerPipe, RecordingSink())

            val loop = async { controller.runControllerLoop(onState = { states += it }) }
            playerPipe.send(State(track = queue[1], index = 1, positionMs = 500, playing = true, queueLength = 3))
            playerPipe.send(Bye(reason = "done"))
            loop.join()

            assertEquals(1, states.size)
            assertEquals(1, states.single().index)
            assertEquals(queue[1].id, states.single().track?.id)
            assertEquals(500L, states.single().positionMs)
        }
    }

    @Test
    fun `controller loop assembles a queue snapshot`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val queues = mutableListOf<List<TrackRef>>()
            val controller = DeviceSession(controllerPipe, RecordingSink())
            val large = List(2_000) { track("t$it", "T$it", 1_000) }

            val loop = async { controller.runControllerLoop(onQueue = { queues += it }) }
            chunkStates(large, version = 1).forEach { playerPipe.send(it) }
            playerPipe.send(Bye(reason = "done"))
            loop.join()

            assertEquals(1, queues.size)
            assertEquals(large, queues.single())
        }
    }

    @Test
    fun `controller loop applies a pulled transfer and acknowledges it`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val controllerSink = RecordingSink()
            val applied = mutableListOf<DeviceState>()
            val controller = DeviceSession(controllerPipe, controllerSink)

            val loop = async { controller.runControllerLoop(onTransfer = { applied += it }) }
            playerPipe.send(Transfer(queue = queue, index = 1, positionMs = 250, playing = true))

            val ack = playerPipe.receive()
            assertTrue("reply=$ack", ack is State)
            assertEquals(queue[1].id, (ack as State).track?.id)
            assertEquals(1, controllerSink.lastPlay?.index)
            assertEquals(queue.map { it.id }, controllerSink.lastPlay?.queue?.map { it.id })
            assertEquals(1, applied.size)

            playerPipe.send(Bye(reason = "done"))
            loop.join()
        }
    }

    @Test
    fun `controller loop ignores commands because it is not the player`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val controllerSink = RecordingSink()
            val controller = DeviceSession(controllerPipe, controllerSink)

            val loop = async { controller.runControllerLoop() }
            playerPipe.send(Cmd(action = ACTION_PAUSE))
            playerPipe.send(Bye(reason = "done"))
            loop.join()

            assertTrue("a controller must not act on its own commands", controllerSink.calls.isEmpty())
        }
    }

    @Test
    fun `play index plays the requested track without replacing the queue`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val playerSink = RecordingSink()
            val large = List(2_000) { track("t$it", "T$it", 1_000) }
            val player =
                DeviceSession(
                    pipe = receiverPipe,
                    sink = playerSink,
                    queueProvider = { QueueSnapshot(large, 0, 0, true) },
                )

            val loop = async { player.runRemoteLoop() }
            senderPipe.send(Cmd(action = ACTION_PLAY_INDEX, index = 1_999))
            senderPipe.send(Bye(reason = "done"))
            loop.join()

            assertEquals(1_999, playerSink.lastPlay?.index)
            assertEquals("the queue must be the same one the row indexes into", 2_000, playerSink.lastPlay?.queue?.size)
        }
    }

    @Test
    fun `pull sends the current queue and pauses after the ack`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val playerSink = RecordingSink()
            val large = List(2_000) { track("t$it", "T$it", 1_000) }
            val player =
                DeviceSession(
                    pipe = playerPipe,
                    sink = playerSink,
                    queueProvider = { QueueSnapshot(large, 0, 12_000, true) },
                    peerMaxTracks = MAX_TRACKS_NEGOTIATED,
                )

            val loop = async { player.runRemoteLoop() }
            controllerPipe.send(Cmd(action = ACTION_PULL))

            val transfer = controllerPipe.receive()
            assertTrue("reply=$transfer", transfer is Transfer)
            val pulled = transfer as Transfer
            assertEquals(2_000, pulled.queue.size)
            assertEquals(12_000L, pulled.positionMs)

            controllerPipe.send(
                State(
                    track = pulled.queue[pulled.index],
                    index = pulled.index,
                    positionMs = pulled.positionMs,
                    playing = true,
                    queueLength = pulled.queue.size,
                ),
            )
            withTimeout(2_000) { while (playerSink.pauseCount == 0) yield() }
            assertEquals(1, playerSink.pauseCount)

            controllerPipe.send(Bye(reason = "done"))
            loop.join()
        }
    }

    @Test
    fun `pull with no queue answers an error`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val playerSink = RecordingSink()
            val player = DeviceSession(playerPipe, playerSink)

            val loop = async { player.runRemoteLoop() }
            controllerPipe.send(Cmd(action = ACTION_PULL))

            val reply = controllerPipe.receive()
            assertTrue("reply=$reply", reply is ErrorMessage)
            assertEquals(ERROR_TRANSFER_REJECTED, (reply as ErrorMessage).code)
            assertTrue(playerSink.calls.isEmpty())

            controllerPipe.send(Bye(reason = "done"))
            loop.join()
        }
    }

    @Test
    fun `an old peer's unknown action does not close the controller loop`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val failures = mutableListOf<String>()
            val states = mutableListOf<DeviceState>()
            val controller = DeviceSession(controllerPipe, RecordingSink())

            val loop =
                async {
                    controller.runControllerLoop(
                        onState = { states += it },
                        onFailure = { code, _ -> failures += code },
                    )
                }
            // This is exactly what a v1 phone answers when the desktop sends `pull`.
            playerPipe.send(ErrorMessage(code = ERROR_PROTOCOL_UNSUPPORTED, message = "unknown action: pull"))
            playerPipe.send(State(track = queue[0], index = 0, positionMs = 0, playing = false, queueLength = 3))
            playerPipe.send(Bye(reason = "done"))
            loop.join()

            assertEquals(listOf(ERROR_PROTOCOL_UNSUPPORTED), failures)
            assertEquals("the session must survive an old peer's refusal", 1, states.size)
        }
    }

    @Test
    fun `a socket that dies mid-transfer is a rejection, not a throw`() {
        runBlocking {
            val sender = DeviceSession(FailingPipe(), RecordingSink())

            val outcome = sender.offerTransfer(queue = queue, index = 0, positionMs = 0, playing = true)

            assertTrue("outcome=$outcome", outcome is TransferOutcome.Rejected)
            assertEquals(ERROR_TRANSFER_REJECTED, (outcome as TransferOutcome.Rejected).code)
        }
    }

    @Test
    fun `a transfer marks the session busy until the ack`() {
        runBlocking {
            val (senderPipe, receiverPipe) = inMemoryPipePair()
            val gated = GatedPipe(senderPipe)
            val sender = DeviceSession(gated, RecordingSink())
            val receiver = DeviceSession(receiverPipe, RecordingSink())

            val loop = async { receiver.runRemoteLoop() }
            val transfer = async { sender.offerTransfer(queue = queue, index = 0, positionMs = 0, playing = true) }

            withTimeout(2_000) { while (!sender.isSwitching) yield() }
            assertTrue("a transfer in flight must mark the session busy", sender.isSwitching)

            gated.gate.complete(Unit)
            assertTrue(transfer.await() is TransferOutcome.Accepted)
            assertFalse("the ack must release the busy flag", sender.isSwitching)

            loop.cancelAndJoin()
        }
    }

    // ---- queue edits ------------------------------------------------------

    @Test
    fun `a queue edit replaces the list and keeps the current track`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val playerSink = RecordingSink()
            val player =
                DeviceSession(
                    pipe = playerPipe,
                    sink = playerSink,
                    queueProvider = { QueueSnapshot(queue, 1, 42_000, true) },
                )
            val controller = DeviceSession(controllerPipe, RecordingSink())
            val edited = listOf(queue[1], queue[0], track("d4", "Delta", 4_000))

            val loop = async { player.runRemoteLoop() }
            controller.sendQueueSet(
                state = DeviceState(track = queue[1], index = 1, positionMs = 42_000, playing = true, queueLength = 3),
                tracks = edited,
                version = 9,
            )
            withTimeout(2_000) { while (playerSink.lastPlay == null) yield() }

            val play = checkNotNull(playerSink.lastPlay)
            assertEquals(edited.map { it.id }, play.queue.map { it.id })
            assertEquals("the playing track must survive an edit around it", queue[1].id, play.track.id)
            assertEquals(0, play.index)
            assertEquals("an edit must not restart the song", 42_000L, play.positionMs)

            controllerPipe.send(Bye(reason = "done"))
            loop.join()
        }
    }

    @Test
    fun `a row added ahead of the playing one is spliced in without restarting it`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val playerSink = RecordingSink()
            val player =
                DeviceSession(
                    pipe = playerPipe,
                    sink = playerSink,
                    queueProvider = { QueueSnapshot(queue, 1, 42_000, true) },
                )
            val controller = DeviceSession(controllerPipe, RecordingSink())
            val added = track("d4", "Delta", 4_000)
            // "Play next": the new row sits directly behind the one that is playing.
            val edited = listOf(queue[0], queue[1], added, queue[2])

            val loop = async { player.runRemoteLoop() }
            controller.sendQueueSet(
                state = DeviceState(track = queue[1], index = 1, positionMs = 42_000, playing = true, queueLength = 4),
                tracks = edited,
                version = 11,
            )
            withTimeout(2_000) { while (playerSink.lastInsert == null) yield() }

            val insert = checkNotNull(playerSink.lastInsert)
            assertEquals("the row must land behind the one playing", 2, insert.index)
            assertEquals(listOf(added.id), insert.tracks.map { it.id })
            assertNull("a pure insert must not re-queue the song", playerSink.lastPlay)

            controllerPipe.send(Bye(reason = "done"))
            loop.join()
        }
    }

    @Test
    fun `a queue edit that drops the current track starts at the top`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val playerSink = RecordingSink()
            val player =
                DeviceSession(
                    pipe = playerPipe,
                    sink = playerSink,
                    queueProvider = { QueueSnapshot(queue, 1, 42_000, true) },
                )
            val controller = DeviceSession(controllerPipe, RecordingSink())
            val edited = listOf(track("d4", "Delta", 4_000), track("e5", "Epsilon", 5_000))

            val loop = async { player.runRemoteLoop() }
            controller.sendQueueSet(
                state = DeviceState(track = queue[1], index = 1, positionMs = 42_000, playing = true, queueLength = 3),
                tracks = edited,
                version = 3,
            )
            withTimeout(2_000) { while (playerSink.lastPlay == null) yield() }

            val play = checkNotNull(playerSink.lastPlay)
            assertEquals("d4", play.track.id)
            assertEquals(0, play.index)
            assertEquals(0L, play.positionMs)

            controllerPipe.send(Bye(reason = "done"))
            loop.join()
        }
    }

    @Test
    fun `a queue edit longer than one chunk is applied once, whole`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val playerSink = RecordingSink()
            val player =
                DeviceSession(
                    pipe = playerPipe,
                    sink = playerSink,
                    queueProvider = { QueueSnapshot(queue, 0, 0L, true) },
                )
            val controller = DeviceSession(controllerPipe, RecordingSink())
            val many = (0 until QUEUE_CHUNK_TRACKS + 5).map { track("t$it", "T$it", 1_000) }

            val loop = async { player.runRemoteLoop() }
            controller.sendQueueSet(
                state = DeviceState(track = many[0], index = 0, positionMs = 0, playing = true, queueLength = many.size),
                tracks = many,
                version = 7,
            )
            withTimeout(2_000) { while (playerSink.lastPlay == null) yield() }

            assertEquals("a chunked edit must arrive whole", many.size, checkNotNull(playerSink.lastPlay).queue.size)
            assertEquals("half a queue must never be applied", 1, playerSink.calls.count { it.startsWith("play:") })

            controllerPipe.send(Bye(reason = "done"))
            loop.join()
        }
    }

    @Test
    fun `an empty queue edit never silences the player`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val playerSink = RecordingSink()
            val player =
                DeviceSession(
                    pipe = playerPipe,
                    sink = playerSink,
                    queueProvider = { QueueSnapshot(queue, 0, 1_000L, true) },
                )
            val loop = async { player.runRemoteLoop() }

            // What a peer that lost its own list would send: an edit with no rows at all.
            controllerPipe.send(
                State(
                    track = queue[0],
                    index = 0,
                    positionMs = 0,
                    playing = true,
                    queueLength = 0,
                    queue = emptyList(),
                    queueStart = 0,
                    queueTotal = 0,
                    queueVersion = 1,
                    queueSet = true,
                ),
            )
            controllerPipe.send(Bye(reason = "done"))
            loop.join()

            assertTrue("an edit with no rows must not reach the sink", playerSink.calls.isEmpty())
        }
    }

    @Test
    fun `a heartbeat from the controller does not replace the player's queue`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val playerSink = RecordingSink()
            val player =
                DeviceSession(
                    pipe = playerPipe,
                    sink = playerSink,
                    queueProvider = { QueueSnapshot(queue, 1, 1_000L, true) },
                )
            val loop = async { player.runRemoteLoop() }

            // No `queueSet` flag: this is the controller's mirror of what we already own, not an
            // edit to apply. Applying it would restart the track on every heartbeat.
            controllerPipe.send(
                State(
                    track = queue[2],
                    index = 2,
                    positionMs = 0,
                    playing = true,
                    queueLength = queue.size,
                    queue = queue,
                    queueStart = 0,
                    queueTotal = queue.size,
                    queueVersion = 4,
                ),
            )
            controllerPipe.send(Bye(reason = "done"))
            loop.join()

            assertTrue("a plain snapshot must be ignored by the player", playerSink.calls.isEmpty())
        }
    }

    @Test
    fun `a queue sync request is answered with the player's own queue`() {
        runBlocking {
            val (controllerPipe, playerPipe) = inMemoryPipePair()
            val player =
                DeviceSession(
                    pipe = playerPipe,
                    sink = RecordingSink(),
                    queueProvider = { QueueSnapshot(queue, 1, 5_000L, true) },
                )
            val controller = DeviceSession(controllerPipe, RecordingSink())
            val mirrored = mutableListOf<List<TrackRef>>()

            val remote = async { player.runRemoteLoop() }
            val loop = async { controller.runControllerLoop(onQueue = { mirrored += it }) }

            controller.sendQueueSync()
            withTimeout(2_000) { while (mirrored.isEmpty()) yield() }

            assertEquals(queue.map { it.id }, mirrored.single().map { it.id })

            // The controller is the one that has to stop here, so the bye travels player ->
            // controller; the player is then cancelled out of its read.
            playerPipe.send(Bye(reason = "done"))
            loop.join()
            remote.cancelAndJoin()
        }
    }

    // ---- helpers ----------------------------------------------------------

    private fun chunkStates(
        tracks: List<TrackRef>,
        version: Int,
    ): List<State> =
        (tracks.indices step QUEUE_CHUNK_TRACKS).map { start ->
            State(
                track = tracks.getOrNull(start),
                index = start,
                positionMs = 0,
                playing = false,
                queueLength = tracks.size,
                queue = tracks.subList(start, minOf(start + QUEUE_CHUNK_TRACKS, tracks.size)),
                queueStart = start,
                queueTotal = tracks.size,
                queueVersion = version,
            )
        }

    /** A peer that closed the socket: every write fails, as it does after a rejected code. */
    private class FailingPipe : DevicePipe {
        override suspend fun send(message: DeviceMessage): Unit = throw java.io.IOException("connection reset")

        override suspend fun receive(): DeviceMessage = throw java.io.IOException("connection reset")

        override suspend fun close() = Unit
    }

    /** Holds received frames until the test opens the gate, so "busy" can be observed. */
    private class GatedPipe(
        private val delegate: DevicePipe,
    ) : DevicePipe {
        val gate = CompletableDeferred<Unit>()

        override suspend fun send(message: DeviceMessage) = delegate.send(message)

        override suspend fun receive(): DeviceMessage {
            gate.await()
            return delegate.receive()
        }

        override suspend fun close() = delegate.close()
    }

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

    private data class InsertCall(
        val tracks: List<TrackRef>,
        val index: Int,
    )

    private class RecordingSink : PlaybackSink {
        val calls = mutableListOf<String>()
        var lastPlay: PlayCall? = null
        var lastInsert: InsertCall? = null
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

        override suspend fun insert(
            tracks: List<TrackRef>,
            index: Int,
        ) {
            lastInsert = InsertCall(tracks, index)
            calls += "insert:${tracks.size}@$index"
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
