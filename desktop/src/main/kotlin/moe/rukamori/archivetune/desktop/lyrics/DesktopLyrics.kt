/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.lyrics

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.betterlyrics.BetterLyrics
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import moe.rukamori.archivetune.lrclib.LrcLib
import moe.rukamori.archivetune.musixmatch.Musixmatch
import moe.rukamori.archivetune.unison.Unison
import moe.rukamori.archivetune.youlyplus.YouLyPlus

/** Where a lyric lookup goes. The stored key is what `settings.json` keeps. */
enum class DesktopLyricsProvider(
    val storageKey: String,
    val label: String,
) {
    LrcLib("lrclib", "LrcLib"),
    Musixmatch("musixmatch", "Musixmatch"),
    BetterLyrics("betterlyrics", "BetterLyrics"),
    BetterLyricsPortato("betterlyrics-portato", "BetterLyrics Portato"),
    YouLyPlus("youlyplus", "YouLyPlus"),
    Unison("unison", "Unison"),
    ;

    companion object {
        fun fromStorage(raw: String?): DesktopLyricsProvider =
            entries.firstOrNull { it.storageKey.equals(raw, ignoreCase = true) } ?: LrcLib
    }
}

/** One line of lyrics, or [atMs] = -1 when the provider only had the plain text. */
data class LyricLine(
    val atMs: Long,
    val text: String,
)

sealed interface LyricsUiState {
    data object Idle : LyricsUiState

    data object Loading : LyricsUiState

    data object None : LyricsUiState

    data class Loaded(
        val lines: List<LyricLine>,
    ) : LyricsUiState
}

/**
 * Lyrics for whatever is playing, looked up once per track.
 *
 * The phone's provider chain lives in the Android module, so the desktop calls the same provider
 * objects directly, one per picker entry. A track re-requested while another lookup is in flight
 * cancels the first one: switching songs quickly must not paint the previous song's words.
 */
class DesktopLyricsController(
    private val scope: CoroutineScope,
    /** Read per lookup so switching provider in settings applies without rebuilding the app. */
    private val provider: () -> DesktopLyricsProvider = { DesktopLyricsProvider.LrcLib },
    private val fetch: suspend (DesktopLyricsProvider, String, String, Int) -> Result<String> =
        { provider, title, artist, duration ->
            when (provider) {
                DesktopLyricsProvider.LrcLib -> LrcLib.getLyrics(title = title, artist = artist, duration = duration)
                DesktopLyricsProvider.Musixmatch -> musixmatchLyrics(title = title, artist = artist, durationSeconds = duration)
                DesktopLyricsProvider.BetterLyrics ->
                    BetterLyrics.getLyrics(title = title, artist = artist, durationSeconds = duration)

                DesktopLyricsProvider.BetterLyricsPortato ->
                    BetterLyrics.getPortatoLyrics(title = title, artist = artist, durationSeconds = duration)

                DesktopLyricsProvider.YouLyPlus ->
                    YouLyPlus.getLyrics(title = title, artist = artist, durationSeconds = duration)

                DesktopLyricsProvider.Unison ->
                    Unison.getLyrics(title = title, artist = artist, durationSeconds = duration)
            }
        },
) {
    private val _state = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
    val state: StateFlow<LyricsUiState> = _state.asStateFlow()

    private var current: TrackRef? = null
    private var currentProvider: DesktopLyricsProvider? = null
    private var job: Job? = null

    fun show(track: TrackRef?) {
        val chosen = provider()
        if (track == null) {
            job?.cancel()
            current = null
            currentProvider = null
            _state.value = LyricsUiState.Idle
            return
        }
        // The provider is part of the key: switching it in settings has to refetch, not keep the
        // previous provider's answer on screen.
        if (track.id == current?.id && chosen == currentProvider) return
        current = track
        currentProvider = chosen
        job?.cancel()
        if (track.title.isBlank()) {
            _state.value = LyricsUiState.None
            return
        }
        _state.value = LyricsUiState.Loading
        job =
            scope.launch {
                // LrcLib only accepts an exact match within two seconds; a stream whose length is
                // not known yet is better served by its relevance ranking than by "no lyrics".
                val duration = if (track.durationMs > 0) (track.durationMs / 1_000).toInt() else -1
                val text =
                    runCatching { fetch(chosen, track.title, track.artist, duration) }.getOrNull()?.getOrNull()
                if (current?.id != track.id || currentProvider != chosen) return@launch
                val lines = text?.let(::parseLyrics).orEmpty()
                _state.value = if (lines.isEmpty()) LyricsUiState.None else LyricsUiState.Loaded(lines)
            }
    }

    /** Looks the current track up again, for the panel's retry after a network failure. */
    fun reload() {
        val track = current ?: return
        current = null
        show(track)
    }
}

/**
 * One Musixmatch request, which is either richsync (TTML), a subtitle (LRC) or plain lyrics.
 *
 * `getLyrics` rather than `getAllLyrics`: it retries once with a fresh token when the cached one is
 * rejected, and that single retry is the difference between working and silently finding nothing on
 * the first request of a session.
 */
private suspend fun musixmatchLyrics(
    title: String,
    artist: String,
    durationSeconds: Int,
): Result<String> = Musixmatch.getLyrics(title = title, artist = artist, duration = durationSeconds)

private val LRC_TAG = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

/**
 * LRC into timed lines.
 *
 * A file with no time tags at all is plain lyrics: every row stays, with [LyricLine.atMs] = -1 so
 * the view can tell it has nothing to follow. Bracket metadata (`[ar:…]`, `[offset:…]`) is not
 * lyrics and is dropped either way.
 */
internal fun parseLyrics(text: String): List<LyricLine> {
    if (text.isBlank()) return emptyList()
    // Musixmatch's richsync is TTML; LrcLib and its subtitle fallback are LRC.
    if (text.trimStart().startsWith("<")) return parseTtml(text)
    val timed = mutableListOf<LyricLine>()
    val plain = mutableListOf<LyricLine>()
    text.lineSequence().forEach { raw ->
        val line = raw.trim()
        if (line.isEmpty()) return@forEach
        val tags = LRC_TAG.findAll(line).toList()
        if (tags.isEmpty()) {
            if (!line.startsWith("[")) plain += LyricLine(atMs = -1, text = line)
            return@forEach
        }
        val content = line.substring(tags.last().range.last + 1).trim()
        if (content.isEmpty()) return@forEach
        // One row can carry several timestamps, which is how LRC repeats a chorus.
        tags.forEach { tag ->
            val fraction = tag.groupValues[3]
            val millis =
                when (fraction.length) {
                    0 -> 0L
                    1 -> fraction.toLong() * 100
                    2 -> fraction.toLong() * 10
                    else -> fraction.take(3).toLong()
                }
            timed +=
                LyricLine(
                    atMs = tag.groupValues[1].toLong() * 60_000 + tag.groupValues[2].toLong() * 1_000 + millis,
                    text = content,
                )
        }
    }
    return if (timed.isEmpty()) plain else timed.sortedBy { it.atMs }
}

private val TTML_LINE =
    Regex(
        """<p\b[^>]*\bbegin="([^"]+)"[^>]*>(.*?)</p>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

private val XML_TAG = Regex("""<[^>]+>""")

private val XML_ENTITIES =
    mapOf(
        "&amp;" to "&",
        "&lt;" to "<",
        "&gt;" to ">",
        "&quot;" to "\"",
        "&apos;" to "'",
        "&#39;" to "'",
    )

/**
 * Musixmatch richsync into timed lines: one line per `<p>`, and the tags inside it stripped.
 *
 * The document times individual words, which this view does not draw; a line is the smallest unit
 * the pane highlights, so the paragraph's own `begin` is the timing that matters.
 */
private fun parseTtml(text: String): List<LyricLine> =
    TTML_LINE
        .findAll(text)
        .mapNotNull { match ->
            val at = ttmlTimeToMillis(match.groupValues[1]) ?: return@mapNotNull null
            val line = decodeXml(match.groupValues[2].replace(XML_TAG, ""))
            if (line.isEmpty()) null else LyricLine(atMs = at, text = line)
        }.sortedBy { it.atMs }
        .toList()

private fun decodeXml(raw: String): String {
    var text = raw
    XML_ENTITIES.forEach { (entity, value) -> text = text.replace(entity, value) }
    return text.replace(Regex("\\s+"), " ").trim()
}

/** TTML allows `31.680s` and clock forms (`00:31.680`, `1:02:03.5`); both appear in the wild. */
private fun ttmlTimeToMillis(raw: String): Long? {
    val value = raw.trim().removeSuffix("s")
    if (value.isEmpty()) return null
    return if (':' in value) {
        val parts = value.split(':')
        val seconds = parts.last().toDoubleOrNull() ?: return null
        val minutes = parts.getOrNull(parts.lastIndex - 1)?.toDoubleOrNull() ?: 0.0
        val hours = if (parts.size >= 3) parts.first().toDoubleOrNull() ?: 0.0 else 0.0
        (((hours * 60) + minutes) * 60_000 + seconds * 1_000).toLong()
    } else {
        value.toDoubleOrNull()?.let { (it * 1_000).toLong() }
    }
}

/** The line being sung at [positionMs], or -1 when the lyrics carry no timing. */
internal fun currentLineIndex(
    lines: List<LyricLine>,
    positionMs: Long,
): Int {
    if (lines.isEmpty() || lines.first().atMs < 0) return -1
    var index = -1
    for (i in lines.indices) {
        if (lines[i].atMs <= positionMs) index = i else break
    }
    return index
}
