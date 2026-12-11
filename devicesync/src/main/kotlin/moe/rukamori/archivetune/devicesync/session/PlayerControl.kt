/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import moe.rukamori.archivetune.devicesync.wire.TrackRef

/**
 * The playback operations a remote peer may perform, expressed without Media3 types.
 *
 * This exists so [ControlPlaybackSink] — the code that decides *what* a `cmd` means — is
 * testable on a plain JVM with a fake, instead of needing a real `ExoPlayer` and an
 * `Instrumentation` runner. The Media3 adapter is the untested-at-unit-level half, which is
 * the cheap half to get wrong and the expensive half to mock.
 *
 * Lives in `:devicesync` rather than in either app so the phone and the desktop implement one
 * contract instead of two that drift: a wrong mapping is then wrong identically on both.
 */
interface PlayerControl {
    fun pause()

    fun resume()

    fun skipNext()

    fun skipPrevious()

    fun seekTo(positionMs: Long)

    /**
     * Replace the queue and start at `tracks[index]` at [positionMs].
     *
     * Whole-queue replacement so a transfer is atomic: a half-applied queue plays the wrong
     * song at the wrong offset, which is worse than refusing the transfer.
     */
    fun playQueue(
        tracks: List<TrackRef>,
        index: Int,
        positionMs: Long,
        title: String?,
    )

    /**
     * Adds [tracks] to the loaded queue at [index], leaving what is playing alone.
     *
     * A queue edit made on the controlling device is nearly always an addition ("add to queue",
     * "play next"). Applying it through [playQueue] re-opens the current stream, which is heard as
     * a pause mid-song, so an addition is spliced in where it belongs instead.
     */
    fun insertIntoQueue(
        tracks: List<TrackRef>,
        index: Int,
    )

    /** Current playback, or null when nothing is attached (app gone, service unbound). */
    fun currentState(): DeviceState?

    /** Current queue as wire refs, or null when there is nothing to hand off. */
    fun currentQueue(): QueueSnapshot?
}
