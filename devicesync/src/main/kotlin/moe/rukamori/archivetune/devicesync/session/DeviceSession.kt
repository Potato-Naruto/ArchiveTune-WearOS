/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.devicesync.wire.ACTION_PAUSE
import moe.rukamori.archivetune.devicesync.wire.ACTION_PLAY
import moe.rukamori.archivetune.devicesync.wire.ACTION_PLAY_INDEX
import moe.rukamori.archivetune.devicesync.wire.ACTION_PULL
import moe.rukamori.archivetune.devicesync.wire.ACTION_SEEK
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_NEXT
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_PREV
import moe.rukamori.archivetune.devicesync.wire.Bye
import moe.rukamori.archivetune.devicesync.wire.Cmd
import moe.rukamori.archivetune.devicesync.wire.DEFAULT_MAX_TRACKS
import moe.rukamori.archivetune.devicesync.wire.DeviceMessage
import moe.rukamori.archivetune.devicesync.wire.ERROR_PROTOCOL_UNSUPPORTED
import moe.rukamori.archivetune.devicesync.wire.ERROR_TRANSFER_REJECTED
import moe.rukamori.archivetune.devicesync.wire.ErrorMessage
import moe.rukamori.archivetune.devicesync.wire.MAX_FRAME_BYTES
import moe.rukamori.archivetune.devicesync.wire.MAX_TRACKS_NEGOTIATED
import moe.rukamori.archivetune.devicesync.wire.MessageCodec
import moe.rukamori.archivetune.devicesync.wire.QUEUE_CHUNK_TRACKS
import moe.rukamori.archivetune.devicesync.wire.State
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import moe.rukamori.archivetune.devicesync.wire.Transfer

sealed interface TransferOutcome {
    /** The peer acked and is now playing. The local sink has already been paused. */
    data class Accepted(
        val state: DeviceState,
        val sentTracks: Int = state.queueLength,
        val requestedTracks: Int = sentTracks,
    ) : TransferOutcome {
        /** True when some of the queue stayed behind: an old peer, or the 4 MB frame budget. */
        val truncated: Boolean get() = sentTracks < requestedTracks
    }

    /** The peer refused, or never acked. Local playback was left untouched. */
    data class Rejected(
        val code: String,
        val message: String,
    ) : TransferOutcome
}

/**
 * One authenticated connection's playback traffic.
 *
 * Three responsibilities that must not be merged: [offerTransfer] is the *sending* side (we
 * hand our queue away and stop), [runRemoteLoop] is the *player* side (we accept transfers and
 * execute commands), and [runControllerLoop] is the *controller* side (we watch the peer and
 * mirror its queue). A device can be any of them, depending on who picked "play on".
 *
 * [queueProvider] is how the player role answers a `pull` or a `play_index`: the session may not
 * own the player, so it asks. It returns null when there is nothing worth handing over.
 */
class DeviceSession(
    private val pipe: DevicePipe,
    private val sink: PlaybackSink,
    private val queueProvider: () -> QueueSnapshot? = { null },
    private val peerMaxTracks: Int = DEFAULT_MAX_TRACKS,
    private val onPullFinished: (TransferOutcome) -> Unit = {},
) {
    @Volatile
    private var switching = false

    /**
     * True while a transfer is in flight. Heartbeats must not be written during one: the sender
     * is blocked waiting for the single ack frame, and an interleaved `state` would be read as it.
     */
    val isSwitching: Boolean get() = switching

    /**
     * Hands [queue] to the peer and, once it acks, stops playing locally.
     *
     * The pause is deliberately after the ack: pausing first leaves the user in silence if the
     * transfer fails, and pausing "eventually" while the peer already started produces the
     * doubled echo that Review Focus #3 exists to prevent. [sink] is not touched on any
     * failure path.
     */
    suspend fun offerTransfer(
        queue: List<TrackRef>,
        index: Int,
        positionMs: Long,
        playing: Boolean,
        maxTracks: Int = DEFAULT_MAX_TRACKS,
    ): TransferOutcome {
        switching = true
        return try {
            sendTransfer(queue, index, positionMs, playing, maxTracks)
        } finally {
            switching = false
        }
    }

    private suspend fun sendTransfer(
        queue: List<TrackRef>,
        index: Int,
        positionMs: Long,
        playing: Boolean,
        maxTracks: Int,
    ): TransferOutcome {
        val limit = maxTracks.coerceIn(1, MAX_TRACKS_NEGOTIATED)
        val problem = validateOutbound(queue, index, limit)
        if (problem != null) return TransferOutcome.Rejected(ERROR_TRANSFER_REJECTED, problem)

        val position = positionMs.coerceAtLeast(0L)
        val requestedTracks = queue.size
        var trimmed = queue.take(limit).map { it.normalized() }

        fun frameFor(size: Int): Transfer =
            Transfer(
                queue = trimmed.subList(0, size),
                index = index,
                positionMs = position,
                playing = playing,
            )

        fun fits(size: Int): Boolean =
            MessageCodec.encode(frameFor(size)).toByteArray(Charsets.UTF_8).size <= MAX_FRAME_BYTES

        if (!fits(trimmed.size)) {
            // Shrink to the largest prefix that still fits the 4 MB frame. Binary search is safe
            // because the encoded size only grows with the prefix length.
            var low = index + 1
            var high = trimmed.size
            var best = -1
            while (low <= high) {
                val mid = (low + high) / 2
                if (fits(mid)) {
                    best = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            if (best < 0) {
                return TransferOutcome.Rejected(
                    ERROR_TRANSFER_REJECTED,
                    "current track is beyond the frame budget",
                )
            }
            trimmed = trimmed.subList(0, best)
        }

        val message = frameFor(trimmed.size)

        val ack =
            try {
                pipe.send(message)
                withTimeout(TRANSFER_ACK_TIMEOUT_MS) { pipe.receive() }
            } catch (timeout: TimeoutCancellationException) {
                return TransferOutcome.Rejected(ERROR_TRANSFER_REJECTED, "peer did not ack the transfer")
            }

        return when (ack) {
            is State -> {
                // A State that reports no track means the peer did not actually take the
                // queue (its queue length is empty); treat it as a refusal, not a success.
                if (ack.track == null || ack.index < 0 || ack.queueLength <= 0) {
                    TransferOutcome.Rejected(ERROR_TRANSFER_REJECTED, "peer reported no active track")
                } else {
                    sink.pause()
                    TransferOutcome.Accepted(
                        DeviceState(
                            track = ack.track,
                            index = ack.index,
                            positionMs = ack.positionMs,
                            playing = ack.playing,
                            queueLength = ack.queueLength,
                        ),
                        sentTracks = trimmed.size,
                        requestedTracks = requestedTracks,
                    )
                }
            }

            is ErrorMessage -> TransferOutcome.Rejected(ack.code, ack.message)
            else ->
                TransferOutcome.Rejected(
                    ERROR_PROTOCOL_UNSUPPORTED,
                    "expected state ack, got ${ack::class.simpleName}",
                )
        }
    }

    /**
     * Serves the peer until it says goodbye or the socket dies.
     *
     * Returns normally on a clean end (bye, EOF, peer error) and rethrows cancellation, so the
     * caller can distinguish "the peer left" from "we are being torn down".
     */
    suspend fun runRemoteLoop() {
        while (true) {
            val message =
                try {
                    pipe.receive()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    return
                }

            when (message) {
                is Transfer -> receiveTransfer(message)
                is Cmd -> applyCommand(message)
                // Heartbeat / status: valid, expected, and carries no action. Treating an
                // inbound state as "unexpected" would tear down every idle session.
                is State -> Unit
                is Bye -> return
                is ErrorMessage -> return
                else -> {
                    // Fail closed: silently ignoring an unexpected frame desynchronises the
                    // conversation, and the next frame would be read as the wrong type.
                    runCatching {
                        pipe.send(
                            ErrorMessage(
                                code = ERROR_PROTOCOL_UNSUPPORTED,
                                message = "unexpected ${message::class.simpleName} during playback",
                            ),
                        )
                    }
                    return
                }
            }
        }
    }

    /**
     * Watches the player we are controlling.
     *
     * Unlike [runRemoteLoop] this side is not allowed to touch playback on its own behalf: a
     * `cmd` arriving here is either a stale frame from a peer that still thinks we are the player
     * or a protocol misuse, and acting on it would make both devices skip. It is therefore
     * ignored. An `error` is *not* fatal — an old peer answers `unknown action: pull` and the
     * session must survive so the user can still press play/pause.
     */
    suspend fun runControllerLoop(
        onState: (DeviceState) -> Unit = {},
        onQueue: (List<TrackRef>) -> Unit = {},
        onTransfer: (DeviceState) -> Unit = {},
        onFailure: (code: String, message: String) -> Unit = { _, _ -> },
    ) {
        val assembler = QueueAssembler()
        while (true) {
            val message =
                try {
                    pipe.receive()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    return
                }

            when (message) {
                is State -> {
                    // A state carrying queue fields is part of a snapshot; only publish the
                    // queue once every chunk is present, and otherwise just track the now-playing
                    // state so the remote screen is never blank while chunks trickle in.
                    val queue = assembler.accept(message)
                    if (queue != null) onQueue(queue) else onState(message.toDeviceState())
                }

                is Transfer -> {
                    val applied = receiveTransfer(message)
                    if (applied != null) onTransfer(applied)
                }

                // We are the controller; a player-only command is not ours to execute.
                is Cmd -> Unit

                is ErrorMessage -> onFailure(message.code, message.message)
                is Bye -> return
                else -> Unit
            }
        }
    }

    /** Pushes the local state; also the heartbeat that keeps the session alive. */
    suspend fun sendState(state: DeviceState) {
        pipe.send(
            State(
                track = state.track,
                index = state.index,
                positionMs = state.positionMs,
                playing = state.playing,
                queueLength = state.queueLength,
            ),
        )
    }

    /**
     * Mirrors [tracks] as a versioned snapshot: consecutive `state` frames of at most
     * [QUEUE_CHUNK_TRACKS] each. The receiver's [QueueAssembler] treats the version as the
     * snapshot's identity, so a new snapshot simply invalidates an unfinished one.
     */
    suspend fun sendQueueSnapshot(
        state: DeviceState,
        tracks: List<TrackRef>,
        version: Int,
    ) {
        val capped = tracks.take(MAX_TRACKS_NEGOTIATED).map { it.normalized() }
        if (capped.isEmpty()) {
            pipe.send(snapshotFrame(state, emptyList(), start = 0, total = 0, version = version))
            return
        }

        var start = 0
        while (start < capped.size) {
            val chunk = capped.subList(start, minOf(start + QUEUE_CHUNK_TRACKS, capped.size))
            pipe.send(
                snapshotFrame(
                    state = state,
                    chunk = chunk,
                    start = start,
                    total = capped.size,
                    version = version,
                ),
            )
            start += chunk.size
        }
    }

    private fun snapshotFrame(
        state: DeviceState,
        chunk: List<TrackRef>,
        start: Int,
        total: Int,
        version: Int,
    ): State =
        State(
            track = state.track,
            index = state.index,
            positionMs = state.positionMs,
            playing = state.playing,
            queueLength = total,
            queue = chunk,
            queueStart = start,
            queueTotal = total,
            queueVersion = version,
        )

    /**
     * Tells the peer what to do. Used by the device that currently holds the UI but is not the
     * device making sound — i.e. after a transfer, or when the picker selects a peer.
     */
    suspend fun sendCommand(
        action: String,
        positionMs: Long? = null,
        index: Int? = null,
    ) {
        pipe.send(Cmd(action = action, positionMs = positionMs, index = index))
    }

    /** Asks the player to hand its queue here, so this device can take over mid-track. */
    suspend fun sendPull() {
        pipe.send(Cmd(action = ACTION_PULL))
    }

    /** Plays one entry of the peer's mirrored queue without replacing that queue. */
    suspend fun sendPlayIndex(index: Int) {
        pipe.send(Cmd(action = ACTION_PLAY_INDEX, index = index))
    }

    suspend fun sayGoodbye(reason: String = "user_quit") {
        runCatching { pipe.send(Bye(reason = reason)) }
    }

    /**
     * Takes the peer's queue. Returns the applied state, or null when the transfer was refused —
     * the refusal error has already been sent, so a caller only has to decide what to tell its UI.
     */
    private suspend fun receiveTransfer(transfer: Transfer): DeviceState? {
        val problem = validateInbound(transfer.queue, transfer.index)
        if (problem != null) {
            pipe.send(ErrorMessage(code = ERROR_TRANSFER_REJECTED, message = problem))
            return null
        }

        val queue = transfer.queue.map { it.normalized() }
        val index = transfer.index
        val position = transfer.positionMs.coerceAtLeast(0L)
        val track = queue[index]

        sink.play(track = track, positionMs = position, queue = queue, index = index)
        if (!transfer.playing) sink.pause()

        // The ack is what releases the sender's pause, so it must be sent only after the
        // sink has actually taken the queue.
        val applied =
            DeviceState(
                track = track,
                index = index,
                positionMs = position,
                playing = transfer.playing,
                queueLength = queue.size,
            )
        pipe.send(
            State(
                track = track,
                index = index,
                positionMs = position,
                playing = transfer.playing,
                queueLength = queue.size,
            ),
        )
        return applied
    }

    private suspend fun applyCommand(cmd: Cmd) {
        when (cmd.action) {
            ACTION_PLAY -> sink.resume()
            ACTION_PAUSE -> sink.pause()
            ACTION_SKIP_NEXT -> sink.skipNext()
            ACTION_SKIP_PREV -> sink.skipPrevious()
            ACTION_SEEK -> {
                val position = cmd.positionMs
                if (position == null) {
                    pipe.send(
                        ErrorMessage(
                            code = ERROR_PROTOCOL_UNSUPPORTED,
                            message = "seek requires positionMs",
                        ),
                    )
                } else {
                    sink.seekTo(position.coerceAtLeast(0L))
                }
            }

            ACTION_PLAY_INDEX -> {
                val index = cmd.index
                val snapshot = queueProvider()
                when {
                    index == null ->
                        pipe.send(
                            ErrorMessage(
                                code = ERROR_PROTOCOL_UNSUPPORTED,
                                message = "play_index requires index",
                            ),
                        )

                    snapshot == null || snapshot.queue.isEmpty() ->
                        pipe.send(
                            ErrorMessage(
                                code = ERROR_TRANSFER_REJECTED,
                                message = "nothing to play",
                            ),
                        )

                    index < 0 || index > snapshot.queue.lastIndex ->
                        pipe.send(
                            ErrorMessage(
                                code = ERROR_PROTOCOL_UNSUPPORTED,
                                message = "index $index outside a queue of ${snapshot.queue.size}",
                            ),
                        )

                    // The queue is deliberately reused, not replaced: the controller is pointing
                    // at a row of the mirror it already has, and rebuilding the queue would
                    // invalidate every other row's index.
                    else ->
                        sink.play(
                            track = snapshot.queue[index],
                            positionMs = 0,
                            queue = snapshot.queue,
                            index = index,
                        )
                }
            }

            ACTION_PULL -> {
                val snapshot = queueProvider()
                if (snapshot == null || snapshot.queue.isEmpty()) {
                    pipe.send(
                        ErrorMessage(
                            code = ERROR_TRANSFER_REJECTED,
                            message = "nothing to transfer",
                        ),
                    )
                } else {
                    val outcome =
                        offerTransfer(
                            queue = snapshot.queue,
                            index = snapshot.index.coerceIn(0, snapshot.queue.lastIndex),
                            positionMs = snapshot.positionMs,
                            playing = snapshot.playing,
                            maxTracks = peerMaxTracks,
                        )
                    onPullFinished(outcome)
                }
            }

            else ->
                pipe.send(
                    ErrorMessage(
                        code = ERROR_PROTOCOL_UNSUPPORTED,
                        message = "unknown action: ${cmd.action}",
                    ),
                )
        }
    }

    private fun validateOutbound(
        queue: List<TrackRef>,
        index: Int,
        limit: Int,
    ): String? =
        when {
            queue.isEmpty() -> "nothing to transfer"
            index < 0 || index > queue.lastIndex -> "index $index outside a queue of ${queue.size}"
            index >= limit -> "index $index beyond the $limit track cap"
            else -> null
        }

    private fun validateInbound(
        queue: List<TrackRef>,
        index: Int,
    ): String? =
        when {
            queue.isEmpty() -> "transfer carried an empty queue"
            queue.size > MAX_TRACKS_NEGOTIATED -> "transfer carried ${queue.size} tracks, cap is $MAX_TRACKS_NEGOTIATED"
            index < 0 || index > queue.lastIndex -> "index $index outside a queue of ${queue.size}"
            else -> null
        }

    private fun State.toDeviceState(): DeviceState =
        DeviceState(
            track = track,
            index = index,
            positionMs = positionMs,
            playing = playing,
            queueLength = queueLength,
        )

    companion object {
        /** Long enough for a slow device to start mpv, short enough to fail visibly. */
        const val TRANSFER_ACK_TIMEOUT_MS = 5_000L
    }
}

/** Re-exported so callers can talk about a message without importing the wire package. */
typealias SessionMessage = DeviceMessage
