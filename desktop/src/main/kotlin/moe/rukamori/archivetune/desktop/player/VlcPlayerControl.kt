/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.session.PlayerControl
import moe.rukamori.archivetune.devicesync.session.QueueSnapshot
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer

/**
 * [PlayerControl] over VLCJ.
 *
 * The queue is kept here rather than in libvlc's media list because [currentState] has to report
 * `index` and `queueLength` in the wire's terms, and `TrackRef` is the only track representation
 * that crosses a device boundary. One `MediaPlayer` playing one MRL at a time is the whole engine.
 *
 * **`TrackRef.id` is used directly as the MRL.** For local files that is the path, which is the
 * only honest option in this milestone: the desktop cannot yet resolve a YouTube id to a stream,
 * so a transferred queue would play nothing. Stream resolution is milestone 2.
 */
class VlcPlayerControl(
    private val factory: MediaPlayerFactory,
) : PlayerControl,
    AutoCloseable {
    private val player: MediaPlayer = factory.mediaPlayers().newEmbeddedMediaPlayer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    private var queue: List<TrackRef> = emptyList()
    private var index: Int = -1
    private var pendingSeek: Job? = null

    override fun playQueue(
        tracks: List<TrackRef>,
        index: Int,
        positionMs: Long,
        title: String?,
    ) {
        if (tracks.isEmpty()) return
        val start = index.coerceIn(tracks.indices)
        synchronized(lock) {
            queue = tracks.toList()
            this.index = start
        }
        // `title` is ignored: TrackRef.title is already on the wire and the engine needs only the
        // MRL. It stays in the signature because the shared interface carries it.
        player.media().play(tracks[start].id)
        applySeekWhenReady(positionMs)
    }

    override fun pause() {
        player.controls().setPause(true)
    }

    override fun resume() {
        player.controls().setPause(false)
    }

    override fun skipNext() {
        val next =
            synchronized(lock) {
                // At the end of the queue there is no next track, and replaying the last one
                // would look like a skip that did nothing. Returning keeps the index honest.
                if (queue.isEmpty() || index >= queue.lastIndex) return
                index += 1
                queue[index]
            }
        player.media().play(next.id)
    }

    override fun skipPrevious() {
        val previous =
            synchronized(lock) {
                if (queue.isEmpty() || index <= 0) return
                index -= 1
                queue[index]
            }
        player.media().play(previous.id)
    }

    override fun seekTo(positionMs: Long) {
        // An unknown length means libvlc has not opened the media yet, or it is a live stream.
        // Clamping against a 0 length would jump to 0, so the guard is the difference between
        // "no-op" and "rewind".
        val length = player.status().length()
        if (length <= 0L) return
        player.controls().setTime(positionMs.coerceIn(0L, length))
    }

    override fun currentState(): DeviceState? {
        val (tracks, at) = synchronized(lock) { queue to index }
        if (tracks.isEmpty() || at !in tracks.indices) return null
        val status = player.status()
        return DeviceState(
            track = tracks[at],
            index = at,
            positionMs = status.time().coerceAtLeast(0L),
            playing = status.isPlaying(),
            queueLength = tracks.size,
        )
    }

    /**
     * Null: this milestone has no way to turn a `TrackRef` back into something another device can
     * play, so handing a queue off would produce a queue that plays silence on the far side.
     */
    override fun currentQueue(): QueueSnapshot? = null

    /**
     * Length of the loaded media, or 0 when nothing is loaded or the length is not yet known.
     *
     * Deliberately not on [PlayerControl]: the wire's `DeviceState` has no duration field, and
     * adding one would be a protocol change for a value only the local UI needs.
     */
    fun durationMs(): Long = player.status().length().coerceAtLeast(0L)

    /**
     * libvlc ignores `setTime` until the media is actually playing, so a transfer that starts
     * mid-track would silently start at 0. Poll briefly rather than trusting one call.
     */
    private fun applySeekWhenReady(positionMs: Long) {
        pendingSeek?.cancel()
        if (positionMs <= 0L) return
        pendingSeek =
            scope.launch {
                repeat(SEEK_POLL_ATTEMPTS) {
                    if (player.status().isPlaying()) {
                        player.controls().setTime(positionMs)
                        return@launch
                    }
                    delay(SEEK_POLL_INTERVAL_MS)
                }
            }
    }

    override fun close() {
        pendingSeek?.cancel()
        scope.cancel()
        runCatching { player.release() }
        runCatching { factory.release() }
    }

    companion object {
        private const val SEEK_POLL_ATTEMPTS = 40
        private const val SEEK_POLL_INTERVAL_MS = 50L
    }
}

/**
 * Opens the engine, or explains why it cannot be opened.
 *
 * The availability check runs first because `MediaPlayerFactory` throws when it cannot load
 * `libvlc`, and that throw is not a sentence a user can act on.
 */
fun openVlcPlayer(): Result<VlcPlayerControl> =
    runCatching {
        when (val availability = checkVlc({ NativeDiscovery().discover() }, System.getenv("VLC_HOME"))) {
            VlcAvailability.Ready -> VlcPlayerControl(MediaPlayerFactory())
            is VlcAvailability.Missing -> error(availability.message)
        }
    }
