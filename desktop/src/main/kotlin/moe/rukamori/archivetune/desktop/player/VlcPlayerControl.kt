/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.desktop.stream.LatestRequest
import moe.rukamori.archivetune.desktop.stream.StreamResolver
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.session.PlayerControl
import moe.rukamori.archivetune.devicesync.session.QueueSnapshot
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import uk.co.caprica.vlcj.factory.MediaPlayerFactory
import uk.co.caprica.vlcj.factory.discovery.NativeDiscovery
import uk.co.caprica.vlcj.player.base.MediaPlayer
import uk.co.caprica.vlcj.player.base.MediaPlayerEventAdapter
import java.io.File

/**
 * [PlayerControl] over VLCJ.
 *
 * The queue is kept here rather than in libvlc's media list because [currentState] has to report
 * `index` and `queueLength` in the wire's terms, and `TrackRef` is the only track representation
 * that crosses a device boundary. One `MediaPlayer` playing one MRL at a time is the whole engine.
 *
 * **`TrackRef.id` is either a local path/URL or a YouTube video id.** [isDirectMedia] decides
 * which: a value with a scheme or an absolute path is handed to libvlc as-is, anything else is
 * resolved through [resolver]. When [resolver] is null (local-file tests, and any build without
 * network support) every id is played directly, which is the milestone-1 behaviour.
 */
class VlcPlayerControl(
    private val factory: MediaPlayerFactory,
    private val resolver: StreamResolver? = null,
) : PlayerControl,
    AutoCloseable {
    private val player: MediaPlayer = factory.mediaPlayers().newEmbeddedMediaPlayer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val latest = LatestRequest()

    private var queue: List<TrackRef> = emptyList()
    private var index: Int = -1
    private var pendingSeek: Job? = null

    /**
     * The track last handed to libvlc, so a `finished` event can be matched to a queue entry.
     *
     * Volatile because the callback arrives on a libvlc thread while the UI thread changes it.
     */
    @Volatile
    private var playingTrackId: String? = null

    init {
        player.events().addMediaPlayerEventListener(
            object : MediaPlayerEventAdapter() {
                override fun finished(mediaPlayer: MediaPlayer) {
                    // The queue is the queue: stopping after one track leaves the user pressing
                    // next forever. This callback arrives on a libvlc dispatch thread, and
                    // starting a media from inside that dispatch is how a player deadlocks with
                    // itself, so the actual advance is handed to the engine's own dispatcher.
                    scope.launch { advanceAfterFinish() }
                }
            },
        )
    }

    /**
     * The level the user asked for, or null until they ask.
     *
     * libvlc can report a level it will not let us change (no audio output in a headless session),
     * and a slider that springs back after every drag reads as "my change was ignored". Once the
     * user chooses a level, that choice is what the UI shows.
     */
    @Volatile
    private var volumeSetting: Int? = null

    /**
     * The most recent user-facing resolution failure, or null. Cleared on the next success.
     *
     * Volatile because the UI thread reads it while a resolution completes on [scope].
     */
    @Volatile
    var lastResolveError: String? = null
        private set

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
        startPlayback(tracks[start], positionMs)
    }

    /**
     * Appends [tracks] without disturbing the current track, starting the first one when idle.
     * Returns true when it started playback, which tells the caller to replace its mirrored queue
     * rather than append to it.
     *
     * Deliberately not on [PlayerControl]: that interface is the remote-control contract, and a
     * local "add to queue" action has no business changing the wire protocol.
     */
    fun appendToQueue(tracks: List<TrackRef>): Boolean {
        if (tracks.isEmpty()) return false
        val start =
            synchronized(lock) {
                if (queue.isEmpty()) {
                    queue = tracks.toList()
                    index = 0
                    tracks.first()
                } else {
                    queue = queue + tracks
                    null
                }
            }
        if (start == null) return false
        startPlayback(start, positionMs = 0L)
        return true
    }

    /**
     * Inserts [tracks] directly behind the current one, leaving playback untouched.
     *
     * Returns true when it started playback, which only happens when the queue was empty: an empty
     * queue has no "next", so the request becomes a play. Like [appendToQueue], this is a local
     * queue edit and deliberately not on [PlayerControl].
     */
    fun insertNext(tracks: List<TrackRef>): Boolean {
        if (tracks.isEmpty()) return false
        val start =
            synchronized(lock) {
                if (queue.isEmpty()) {
                    queue = tracks.toList()
                    index = 0
                    tracks.first()
                } else {
                    val at = (index + 1).coerceIn(0, queue.size)
                    queue = queue.take(at) + tracks + queue.drop(at)
                    null
                }
            }
        if (start == null) return false
        startPlayback(start, positionMs = 0L)
        return true
    }

    /**
     * Splices rows into the queue without touching the media libvlc is playing.
     *
     * A remote edit arrives as a whole list; this is the half of it that adds rows, so the song
     * keeps playing where it is instead of being re-opened from its start position.
     */
    override fun insertIntoQueue(
        tracks: List<TrackRef>,
        index: Int,
    ) {
        if (tracks.isEmpty()) return
        synchronized(lock) {
            if (queue.isEmpty()) return
            val at = index.coerceIn(0, queue.size)
            queue = queue.take(at) + tracks + queue.drop(at)
            // Nothing was restarted, so the index of the playing track follows the rows spliced
            // in ahead of it.
            if (at <= this.index) this.index += tracks.size
        }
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
        startPlayback(next, positionMs = 0L)
    }

    override fun skipPrevious() {
        val previous =
            synchronized(lock) {
                if (queue.isEmpty() || index <= 0) return
                index -= 1
                queue[index]
            }
        startPlayback(previous, positionMs = 0L)
    }

    /**
     * Plays [track], resolving it first when it is not a local path or URL.
     *
     * The index is already updated by the caller, so [currentState] reports the requested track
     * immediately even though `playing` stays false until the URL arrives. The [LatestRequest]
     * token is what stops a slow resolution from starting over a newer one.
     */
    private fun startPlayback(
        track: TrackRef,
        positionMs: Long,
    ) {
        val token = latest.begin()
        val activeResolver = resolver
        if (activeResolver == null || isDirectMedia(track.id)) {
            lastResolveError = null
            playingTrackId = track.id
            player.media().play(track.id)
            applySeekWhenReady(positionMs)
            prefetchNextAfter(track)
            return
        }

        scope.launch {
            try {
                val resolved = activeResolver.resolve(track.id)
                if (!latest.isCurrent(token)) return@launch
                lastResolveError = null
                playingTrackId = track.id
                player.media().play(resolved.url)
                applySeekWhenReady(positionMs)
                prefetchNextAfter(track)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Throwable) {
                if (!latest.isCurrent(token)) return@launch
                lastResolveError = failure.message ?: "Could not play ${track.title}."
            }
        }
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
     * The queue we are currently playing, or null when idle.
     *
     * Under [lock] to avoid reading an inconsistent state while playQueue is updating. Returns a
     * snapshot so callers can safely store it for the remote screen without holding [lock].
     */
    override fun currentQueue(): QueueSnapshot? =
        synchronized(lock) {
            if (queue.isEmpty() || index !in queue.indices) return null
            val status = player.status()
            QueueSnapshot(
                queue = queue.toList(),
                index = index,
                positionMs = status.time().coerceAtLeast(0L),
                playing = status.isPlaying(),
            )
        }

    /**
     * Length of the loaded media, or 0 when nothing is loaded or the length is not yet known.
     *
     * Deliberately not on [PlayerControl]: the wire's `DeviceState` has no duration field, and
     * adding one would be a protocol change for a value only the local UI needs.
     */
    fun durationMs(): Long = player.status().length().coerceAtLeast(0L)

    /**
     * Local output level, 0..100. Deliberately not on [PlayerControl]: volume is where the sound
     * comes out, not part of the queue being handed to another device.
     *
     * libvlc answers -1 when there is no audio output (before the first media is open, or on a
     * machine with no audio device). Reporting that as 0 would start the UI muted, so the level
     * last set is reported instead.
     */
    fun volume(): Int {
        volumeSetting?.let { return it }
        val current = player.audio().volume()
        return if (current < 0) DEFAULT_VOLUME else current.coerceIn(0, 100)
    }

    fun setVolume(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        volumeSetting = clamped
        player.audio().setVolume(clamped)
    }

    /**
     * Starts the following queue entry when the current one plays to its end.
     *
     * A `finished` event can arrive after the user already skipped, by which point libvlc is
     * playing the new track. Both the queue entry and the position therefore have to agree that
     * this is an end-of-track before the index moves, or a late event would skip a song the user
     * never heard.
     */
    private fun advanceAfterFinish() {
        val length = player.status().length()
        val position = player.status().time()
        if (length > 0L && position < length - FINISH_TOLERANCE_MS) return

        val next =
            synchronized(lock) {
                if (index !in queue.indices) return
                if (queue[index].id != playingTrackId) return
                // The end of the last tracked track is the end of the queue, not a wrap-around.
                if (index >= queue.lastIndex) return
                index += 1
                queue[index]
            }
        startPlayback(next, positionMs = 0L)
    }

    /**
     * Resolves the next queue entry while the current one still plays.
     *
     * Resolution is a network round trip, so doing it only when the user presses next is exactly
     * the delay they notice. The resolver keeps its answers, so this warm-up is what the later
     * play finds; a failure here is left alone, because the play itself retries and reports then.
     */
    private fun prefetchNextAfter(track: TrackRef) {
        val activeResolver = resolver ?: return
        val next =
            synchronized(lock) {
                if (index !in queue.indices || queue[index].id != track.id) return
                queue.getOrNull(index + 1)
            } ?: return
        if (isDirectMedia(next.id)) return
        scope.launch {
            try {
                activeResolver.resolve(next.id)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                // Prefetching is an optimisation; the real play reports the failure.
            }
        }
    }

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

        /** How close to the reported length counts as "played to the end". */
        private const val FINISH_TOLERANCE_MS = 1_500L

        /** What libvlc uses itself, and what the UI should show until it reports a level. */
        const val DEFAULT_VOLUME = 80
    }
}

/**
 * True when [id] is already something libvlc can open: a URL with a scheme, or an absolute path.
 *
 * A YouTube video id is neither — it is eleven characters with no separator and no root — so this
 * is the discriminator between "play it" and "resolve it first". Kept pure and public-in-module so
 * it is testable without a player.
 */
internal fun isDirectMedia(id: String): Boolean = id.contains("://") || File(id).isAbsolute

/**
 * Opens the engine, or explains why it cannot be opened.
 *
 * The availability check runs first because `MediaPlayerFactory` throws when it cannot load
 * `libvlc`, and that throw is not a sentence a user can act on.
 *
 * A packaged install carries its own libvlc (see [BundledVlc]); pointing JNA at it has to happen
 * before anything touches a vlcj class, because JNA reads `jna.library.path` once when it loads.
 * That is why the property is set here rather than inside [VlcPlayerControl].
 */
fun openVlcPlayer(resolver: StreamResolver? = null): Result<VlcPlayerControl> =
    runCatching {
        val bundled = BundledVlc.locate()
        if (bundled != null) {
            System.setProperty("jna.library.path", bundled.toString())
        }
        val factoryArgs =
            if (bundled != null) {
                // libvlc resolves its demuxers and decoders relative to the plugin directory.
                // Without this it finds the DLL, starts, and then plays nothing.
                arrayOf("--plugin-path=${bundled.resolve("plugins")}")
            } else {
                emptyArray()
            }

        // Discovery is skipped when the runtime travelled with the app: there is nothing to
        // discover, and NativeDiscovery would answer "not found" because it looks at the
        // machine's installs rather than at jna.library.path.
        when (val availability = checkVlc { bundled != null || NativeDiscovery().discover() }) {
            VlcAvailability.Ready -> VlcPlayerControl(MediaPlayerFactory(*factoryArgs), resolver)
            is VlcAvailability.Missing -> error(availability.message)
        }
    }
