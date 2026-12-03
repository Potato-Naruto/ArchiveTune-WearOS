/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import kotlinx.coroutines.flow.Flow
import moe.rukamori.archivetune.devicesync.wire.TrackRef

/**
 * What a device is currently playing, in the same shape as a wire `state` frame.
 *
 * [track] is null when nothing is loaded; [index] is -1 in that case so the "idle" state is
 * unambiguous on the wire (it is also one of the golden vectors).
 */
data class DeviceState(
    val track: TrackRef?,
    val index: Int,
    val positionMs: Long,
    val playing: Boolean,
    val queueLength: Int,
)

/**
 * The narrow playback surface a remote peer is allowed to touch. Each platform adapts its own
 * engine to this; the desktop maps it onto its mpv controller, Android onto `PlayerConnection`
 * plus `ImmersivePlayerRepository`.
 *
 * Deliberately no volume, no queue editing, no "next up" reordering: a remote peer that can
 * restructure the queue is a remote peer that can delete the user's shuffle. Transfer and the
 * five transport actions are the whole contract (see the spec's non-goals).
 */
interface PlaybackSink {
    /**
     * Replace the whole queue and start at [positionMs] of `queue[index]`.
     *
     * Whole-queue replacement rather than "append then skip" so a transfer is one atomic
     * operation: a half-applied transfer leaves the device playing the wrong track at the
     * wrong offset, which is worse than refusing the transfer.
     */
    suspend fun play(
        track: TrackRef,
        positionMs: Long,
        queue: List<TrackRef>,
        index: Int,
    )

    suspend fun pause()

    suspend fun resume()

    suspend fun skipNext()

    suspend fun skipPrevious()

    suspend fun seekTo(positionMs: Long)

    /** Local playback changes, so the owner can push `state` frames to the active peer. */
    fun state(): Flow<DeviceState>
}
