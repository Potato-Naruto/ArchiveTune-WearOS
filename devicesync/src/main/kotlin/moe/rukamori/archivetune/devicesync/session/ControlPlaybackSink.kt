/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import moe.rukamori.archivetune.devicesync.wire.TrackRef

/**
 * [PlaybackSink] over any platform's [PlayerControl].
 *
 * Every method is a straight mapping onto [PlayerControl]. The orderings that matter are
 * enforced one layer up, in `DeviceSession` (ack before the sender pauses, full queue before
 * the ack), so nothing here is allowed to be "clever" about sequencing.
 *
 * Shared by the phone and the desktop: both implement [PlayerControl] over their own engine
 * and get this mapping — and its tests — for free.
 */
class ControlPlaybackSink(
    private val control: PlayerControl,
) : PlaybackSink {
    override suspend fun play(
        track: TrackRef,
        positionMs: Long,
        queue: List<TrackRef>,
        index: Int,
    ) {
        control.playQueue(tracks = queue, index = index, positionMs = positionMs, title = null)
    }

    override suspend fun insert(
        tracks: List<TrackRef>,
        index: Int,
    ) {
        control.insertIntoQueue(tracks, index)
    }

    override suspend fun pause() {
        control.pause()
    }

    override suspend fun resume() {
        control.resume()
    }

    override suspend fun skipNext() {
        control.skipNext()
    }

    override suspend fun skipPrevious() {
        control.skipPrevious()
    }

    override suspend fun seekTo(positionMs: Long) {
        control.seekTo(positionMs)
    }

    /**
     * Unused: the host pushes state from [PlayerControl.currentState] on its own heartbeat,
     * because a player's own flows are connection-scoped and would stop emitting the moment
     * the owning activity or window is stopped — which is exactly when a transfer arrives.
     */
    override fun state(): Flow<DeviceState> = emptyFlow()
}
