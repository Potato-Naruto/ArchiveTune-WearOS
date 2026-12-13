/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.download

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.desktop.stream.ResolvedStream
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

/** The stages a download goes through, in the order it goes through them. */
enum class DownloadPhase { Queued, Downloading, Tagging, Done, Failed }

/**
 * One row of the Downloads pane.
 *
 * [progress] is a fraction of the expected length, or -1 while the server has not said how large
 * the file is — a bar stuck at 0% would describe a download that is actually running.
 */
data class DownloadEntry(
    val track: TrackRef,
    val phase: DownloadPhase,
    val progress: Float = -1f,
    val file: File? = null,
    val message: String? = null,
)

/**
 * Downloads songs as tagged files, one at a time.
 *
 * Serial on purpose: YouTube throttles parallel fetches of the same client, so two songs at once
 * make both slower and leave two half files when either is cancelled. A click while something is
 * already running queues the new song behind it rather than dropping the click.
 *
 * Only the video id is needed to download, so this works signed out and for rows that came from
 * search, a playlist or the queue alike.
 */
class SongDownloader(
    private val scope: CoroutineScope,
    /** Resolves the id to a fetchable URL; injected so tests need no network. */
    private val resolveStream: suspend (String) -> ResolvedStream,
    /** Read per download, so changing the folder applies to the next song rather than a restart. */
    private val directory: () -> File,
    private val fetch: suspend (url: String, into: File, onProgress: (Float) -> Unit) -> Unit = ::fetchToFile,
    private val fetchArtwork: suspend (url: String) -> ByteArray? = ::fetchArtworkBytes,
) {
    private val _entries = MutableStateFlow<List<DownloadEntry>>(emptyList())

    /** Newest first: the row the user just asked for is the one they are watching. */
    val entries: StateFlow<List<DownloadEntry>> = _entries.asStateFlow()

    private val queueGate = Mutex()


    fun download(track: TrackRef) {
        if (track.title.isBlank() && track.id.isBlank()) return
        if (isLocalSource(track.id)) {
            remember(DownloadEntry(track, DownloadPhase.Failed, message = "This file is already on this computer."))
            return
        }
        val running = _entries.value.firstOrNull { it.track.id == track.id }
        if (running != null && running.phase in ACTIVE) return
        remember(DownloadEntry(track, DownloadPhase.Queued))
        scope.launch { queueGate.withLock { run(track) } }
    }

    /**
     * Queues a whole playlist as one action.
     *
     * The rows go in in the order the list was shown, and the batch is inserted in one go so the
     * top row is the song that starts first. Local files are skipped rather than marking the list
     * as a run of failures, and a song already waiting or downloading is not queued twice.
     */
    fun downloadAll(tracks: List<TrackRef>) {
        val batch = LinkedHashMap<String, TrackRef>()
        for (track in tracks) {
            if (track.id.isBlank() || isLocalSource(track.id)) continue
            if (track.id in batch) continue
            if (_entries.value.any { it.track.id == track.id && it.phase in ACTIVE }) continue
            batch[track.id] = track
        }
        if (batch.isEmpty()) return
        _entries.value =
            batch.values.map { DownloadEntry(it, DownloadPhase.Queued) } +
                _entries.value.filterNot { it.track.id in batch }
        batch.values.forEach { track -> scope.launch { queueGate.withLock { run(track) } } }
    }

    /** Drops the finished and failed rows; a queued or running download stays. */
    fun clearFinished() {
        _entries.value = _entries.value.filter { it.phase in ACTIVE }
    }

    private fun remember(entry: DownloadEntry) {
        _entries.value = listOf(entry) + _entries.value.filterNot { it.track.id == entry.track.id }
    }

    private fun update(
        id: String,
        change: (DownloadEntry) -> DownloadEntry,
    ) {
        _entries.value = _entries.value.map { if (it.track.id == id) change(it) else it }
    }

    private suspend fun run(track: TrackRef) {
        var partial: File? = null
        try {
            val stream = resolveStream(track.id)
            val extension = extensionForMime(stream.mimeType)
            val folder = directory().apply { mkdirs() }
            val target = uniqueTarget(folder, track, extension)
            // The tagger picks its reader from the extension, and `.part` last would read as an
            // unknown container ("No Reader associated with this extension"): the partial file
            // keeps the real one, with `.part` in the middle where players ignore it.
            partial = File(target.parentFile, "${target.nameWithoutExtension}.part.${target.extension}")
            update(track.id) { it.copy(phase = DownloadPhase.Downloading, progress = -1f) }

            var lastPercent = -2
            fetch(stream.url, partial) { fraction ->
                val percent = (fraction * 100).toInt()
                // Repainting once per percent keeps a long download from rebuilding the list
                // hundreds of times a second.
                if (percent != lastPercent) {
                    lastPercent = percent
                    update(track.id) { it.copy(phase = DownloadPhase.Downloading, progress = fraction) }
                }
            }
            if (partial.length() == 0L) error("The download was empty.")

            update(track.id) { it.copy(phase = DownloadPhase.Tagging) }
            val artwork =
                if (extension in TAGGABLE_EXTENSIONS) {
                    artworkCandidates(track).firstNotNullOfOrNull { url ->
                        runCatching { fetchArtwork(url) }.getOrNull()
                    }
                } else {
                    null
                }
            val tagging =
                if (extension in TAGGABLE_EXTENSIONS) {
                    AudioTagWriter.write(
                        partial,
                        AudioTags(
                            title = track.title,
                            artist = track.artist,
                            album = track.album.orEmpty(),
                            sourceUrl = sourceUrlFor(track.id),
                            artwork = artwork,
                        ),
                    )
                } else {
                    Result.failure(IllegalStateException("a .$extension file cannot carry tags"))
                }

            if (!partial.renameTo(target)) {
                partial.copyTo(target, overwrite = true)
                partial.delete()
            }
            partial = null
            update(track.id) {
                it.copy(
                    phase = DownloadPhase.Done,
                    progress = 1f,
                    file = target,
                    message =
                        tagging.exceptionOrNull()?.let { reason ->
                            "Saved without tags: ${reason.message ?: reason.javaClass.simpleName}"
                        },
                )
            }
        } catch (cancellation: CancellationException) {
            partial?.delete()
            throw cancellation
        } catch (failure: Throwable) {
            partial?.delete()
            update(track.id) {
                it.copy(
                    phase = DownloadPhase.Failed,
                    message = failure.message ?: "The download failed.",
                )
            }
        }
    }

    private companion object {
        val ACTIVE = setOf(DownloadPhase.Queued, DownloadPhase.Downloading, DownloadPhase.Tagging)
        val TAGGABLE_EXTENSIONS = setOf("m4a", "mp3", "flac", "ogg")
    }
}

/**
 * True for a row that points at a file on this computer rather than at YouTube.
 *
 * Local tracks carry their absolute path as the id (see `filesToTracks`), and fetching one over
 * HTTP is not a thing that can work.
 */
internal fun isLocalSource(id: String): Boolean = id.isNotBlank() && (File(id).isAbsolute || id.startsWith("file:"))

/** Where downloads land: the user's Music folder unless Settings says otherwise. */
internal fun downloadDirectory(configured: String): File =
    configured.takeIf { it.isNotBlank() }?.let(::File)
        ?: File(System.getProperty("user.home").orEmpty(), "Music/ArchiveTune")

internal fun sourceUrlFor(videoId: String): String =
    if (VIDEO_ID.matches(videoId)) "https://music.youtube.com/watch?v=$videoId" else ""

/**
 * The container extension for a stream mime, which is what the file must be named for every player
 * (and the tagger) to read it as what it is.
 */
internal fun extensionForMime(mimeType: String): String =
    when {
        mimeType.contains("mp4", ignoreCase = true) -> "m4a"
        mimeType.contains("webm", ignoreCase = true) -> "webm"
        mimeType.contains("mpeg", ignoreCase = true) -> "mp3"
        mimeType.contains("flac", ignoreCase = true) -> "flac"
        mimeType.contains("ogg", ignoreCase = true) || mimeType.contains("opus", ignoreCase = true) -> "ogg"
        else -> "m4a"
    }

/** `Artist - Title.ext`, which is how a music folder sorted by name stays readable. */
internal fun downloadFileName(
    track: TrackRef,
    extension: String,
): String {
    val title = track.title.trim().ifBlank { "Unknown title" }
    val artist = track.artist.trim()
    val base = if (artist.isBlank()) title else "$artist - $title"
    return "${sanitizeFileName(base)}.$extension"
}

internal fun sanitizeFileName(name: String): String =
    name
        .replace(INVALID_FILENAME, "_")
        .trim()
        .trimEnd('.')
        .take(MAX_NAME_LENGTH)
        // A name of only dashes or dots is legal but useless; the fallback keeps the file findable.
        .trim()
        .ifBlank { "Unknown title" }

/**
 * [target], or the next free ` (2)`, ` (3)`… beside it: downloading the same song twice must not
 * silently overwrite the first file.
 */
internal fun uniqueTarget(
    folder: File,
    track: TrackRef,
    extension: String,
): File {
    val name = downloadFileName(track, extension)
    val stem = name.substringBeforeLast('.')
    var candidate = File(folder, name)
    var copy = 2
    while (candidate.exists()) {
        candidate = File(folder, "$stem ($copy).$extension")
        copy++
    }
    return candidate
}

/**
 * Cover art candidates, best first.
 *
 * The row's own thumbnail is the album cover, but it is asked for at 120 px — far too small to
 * embed, and Google's CDN honours a larger size in the URL for the same image. That upscaled cover
 * is tried before `maxresdefault`, which is the *video* still: for a music video that is a frame
 * from the clip rather than the artwork a player should show. `hqdefault` is the size every upload
 * has, and the raw thumbnail is the last resort for ids that are not YouTube videos at all.
 */
internal fun artworkCandidates(track: TrackRef): List<String> {
    val own = track.thumbnail?.takeIf { it.isNotBlank() }
    val fromId =
        if (VIDEO_ID.matches(track.id)) {
            listOf(
                "https://i.ytimg.com/vi/${track.id}/maxresdefault.jpg",
                "https://i.ytimg.com/vi/${track.id}/hqdefault.jpg",
            )
        } else {
            emptyList()
        }
    return listOfNotNull(own?.let(::upscaledArtwork)) + fromId + listOfNotNull(own)
}

/**
 * The same image at 544 px, or null when the URL is not one of Google's size-suffixed CDN links.
 *
 * 544 is YouTube Music's own album-art size at 2x; requesting it from a `w120-h120` link returns the
 * artwork, not a thumbnail of it.
 */
internal fun upscaledArtwork(url: String): String? {
    if (!url.contains("googleusercontent.com")) return null
    if (!SIZED_ARTWORK.containsMatchIn(url)) return null
    return SIZED_ARTWORK.replaceFirst(url, "=w$ARTWORK_SIZE-h$ARTWORK_SIZE")
}

private val VIDEO_ID = Regex("""[A-Za-z0-9_-]{11}""")

/** `=w120-h120`, `=s120`, and the suffix chains Google appends after them. */
private val SIZED_ARTWORK = Regex("""=[swh]\d+(-h\d+)?""")
private const val ARTWORK_SIZE = 544
private val INVALID_FILENAME = Regex("""[\\/:*?"<>|\u0000-\u001f]""")
private const val MAX_NAME_LENGTH = 120
private const val MAX_ARTWORK_BYTES = 6 * 1024 * 1024
private const val USER_AGENT = "ArchiveTune/1.0 (desktop)"
private const val TIMEOUT_MS = 30_000

internal suspend fun fetchToFile(
    url: String,
    into: File,
    onProgress: (Float) -> Unit,
) = withContext(Dispatchers.IO) {
    val connection = open(url)
    try {
        if (connection.responseCode !in 200..299) error("The server answered ${connection.responseCode}.")
        val total = connection.contentLengthLong
        connection.inputStream.use { input ->
            into.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var written = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    written += read
                    if (total > 0L) onProgress((written.toDouble() / total).toFloat().coerceIn(0f, 1f))
                }
            }
        }
    } finally {
        connection.disconnect()
    }
}

/** Null rather than an exception: a missing cover must not fail a download that otherwise worked. */
private suspend fun fetchArtworkBytes(url: String): ByteArray? =
    withContext(Dispatchers.IO) {
        val connection = open(url)
        try {
            if (connection.responseCode !in 200..299) return@withContext null
            if (connection.contentLengthLong > MAX_ARTWORK_BYTES) return@withContext null
            val bytes = connection.inputStream.readBytes()
            bytes.takeIf { it.size in 1..MAX_ARTWORK_BYTES }
        } finally {
            connection.disconnect()
        }
    }

private fun open(url: String): HttpURLConnection =
    (URI.create(url).toURL().openConnection() as HttpURLConnection).apply {
        connectTimeout = TIMEOUT_MS
        readTimeout = TIMEOUT_MS
        setRequestProperty("User-Agent", USER_AGENT)
        // Without this the response may arrive compressed and the progress would be measured on
        // the compressed byte count, which never reaches the length the server declared.
        setRequestProperty("Accept-Encoding", "identity")
    }
