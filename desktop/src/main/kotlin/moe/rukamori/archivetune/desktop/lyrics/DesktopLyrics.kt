/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.lyrics

import kotlinx.coroutines.CancellationException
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

/**
 * The order a lookup tries: the picked provider first, then every other one.
 *
 * A track one provider does not know is often on another — a remix on Musixmatch but not LrcLib,
 * or a regional release only Unison has. Stopping at the picker turned that into "No lyrics",
 * which is the one answer a player should not give while other providers are still worth asking.
 */
internal fun providerOrder(selected: DesktopLyricsProvider): List<DesktopLyricsProvider> =
    listOf(selected) + DesktopLyricsProvider.entries.filter { it != selected }

/**
 * How far one press of the offset buttons moves the lyrics.
 *
 * Fine enough to see a line land: two seconds per press overshot the drift it was meant to correct,
 * so nudging was impossible and every correction had to be undone with the opposite button.
 */
internal const val LYRICS_OFFSET_STEP_MS = 50L

/**
 * Half the range the offset can reach.
 *
 * Twenty seconds is well past any real drift (a provider timing that is off by more than that is
 * mistimed, not shifted); the limit only exists so a stuck button cannot walk the words out of the
 * song entirely, not as a target a person is expected to reach.
 */
internal const val LYRICS_OFFSET_LIMIT_MS = 20_000L

/**
 * Moves the lyric timing by [stepMs], clamped to the range a person can undo by hand.
 *
 * Positive means the words are held back — the provider put a line early, so the highlight waits
 * longer to arrive. Negative pulls them forward.
 */
internal fun shiftLyricsOffset(
    currentMs: Long,
    stepMs: Long = LYRICS_OFFSET_STEP_MS,
): Long = (currentMs + stepMs).coerceIn(-LYRICS_OFFSET_LIMIT_MS, LYRICS_OFFSET_LIMIT_MS)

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
        /** The provider that actually answered, which may not be the one picked in Settings. */
        val provider: DesktopLyricsProvider = DesktopLyricsProvider.LrcLib,
        /** Latin-alphabet reading of [lines], index for index; null when there is none. */
        val romanized: List<String>? = null,
        val romanizing: Boolean = false,
        val romanizationError: String? = null,
    ) : LyricsUiState
}

/** One song a search found, already parsed so opening it costs no second request. */
data class LyricsMatch(
    val provider: DesktopLyricsProvider,
    val title: String,
    val artist: String,
    val lines: List<LyricLine>,
)

sealed interface LyricsSearchState {
    data object Idle : LyricsSearchState

    data class Searching(val query: String) : LyricsSearchState

    /** An empty [matches] list is a search that finished with nothing, not a search in progress. */
    data class Results(
        val query: String,
        val matches: List<LyricsMatch>,
    ) : LyricsSearchState
}

/** One provider request. Kept out of the controller so search and lookup cannot diverge. */
internal suspend fun fetchProviderLyrics(
    provider: DesktopLyricsProvider,
    title: String,
    artist: String,
    duration: Int,
): Result<String> =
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

/**
 * Free-text search across every provider.
 *
 * LrcLib is the only one with a free-text endpoint, so it answers the query as written — that is
 * what makes a title mismatch ("… (Remix)" on the stream, the plain title in the database) findable.
 * The rest take a title/artist pair, so they are asked with the playing artist as the hint.
 */
internal suspend fun searchAcrossProviders(
    query: String,
    artistHint: String,
): List<LyricsMatch> {
    val clean = query.trim()
    if (clean.isEmpty()) return emptyList()
    val matches = mutableListOf<LyricsMatch>()

    runCatching { searchLrcLib(clean) }
        .getOrDefault(emptyList())
        .take(12)
        .forEach { track ->
            val text =
                track.syncedLyrics?.takeIf { it.isNotBlank() }
                    ?: track.plainLyrics?.takeIf { it.isNotBlank() }
            val lines = text?.let(::parseLyrics).orEmpty()
            if (lines.isNotEmpty()) {
                matches += LyricsMatch(DesktopLyricsProvider.LrcLib, track.trackName, track.artistName, lines)
            }
        }

    val artist = artistHint.trim()
    if (artist.isNotEmpty()) {
        DesktopLyricsProvider.entries
            .filter { it != DesktopLyricsProvider.LrcLib }
            .forEach { candidate ->
                val answer =
                    try {
                        fetchProviderLyrics(candidate, clean, artist, -1).getOrNull()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                val lines = answer?.let(::parseLyrics).orEmpty()
                if (lines.isNotEmpty()) matches += LyricsMatch(candidate, clean, artist, lines)
            }
    }

    // The same recording is usually on several providers; one row per distinct opening line keeps
    // the list about songs rather than about services.
    return matches.distinctBy { match -> match.lines.firstOrNull()?.text?.trim()?.lowercase() }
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
        { chosen, title, artist, duration -> fetchProviderLyrics(chosen, title, artist, duration) },
    /** Read per lookup for the same reason as [provider]: the switch applies immediately. */
    private val romanizationEnabled: () -> Boolean = { false },
    /** The AI call; null keeps the controller usable in tests and in headless runs. */
    private val romanizer: (suspend (List<String>) -> Result<List<String>>)? = null,
    /** The provider sweep behind the search box; injected so tests need no network. */
    private val findMatches: suspend (String, String) -> List<LyricsMatch> = ::searchAcrossProviders,
) {
    private val _state = MutableStateFlow<LyricsUiState>(LyricsUiState.Idle)
    val state: StateFlow<LyricsUiState> = _state.asStateFlow()

    private val _searchState = MutableStateFlow<LyricsSearchState>(LyricsSearchState.Idle)
    val searchState: StateFlow<LyricsSearchState> = _searchState.asStateFlow()

    private var current: TrackRef? = null
    private var currentProvider: DesktopLyricsProvider? = null
    private var job: Job? = null
    private var romanizeJob: Job? = null
    private var searchJob: Job? = null

    fun show(track: TrackRef?) {
        val chosen = provider()
        if (track == null) {
            job?.cancel()
            romanizeJob?.cancel()
            searchJob?.cancel()
            current = null
            currentProvider = null
            _searchState.value = LyricsSearchState.Idle
            _state.value = LyricsUiState.Idle
            return
        }
        // The provider is part of the key: switching it in settings has to refetch, not keep the
        // previous provider's answer on screen.
        if (track.id == current?.id && chosen == currentProvider) return
        current = track
        currentProvider = chosen
        job?.cancel()
        romanizeJob?.cancel()
        searchJob?.cancel()
        _searchState.value = LyricsSearchState.Idle
        if (track.title.isBlank()) {
            _state.value = LyricsUiState.None
            return
        }
        _state.value = LyricsUiState.Loading
        val record = track
        job =
            scope.launch {
                // LrcLib only accepts an exact match within two seconds; a stream whose length is
                // not known yet is better served by its relevance ranking than by "no lyrics".
                val duration = if (record.durationMs > 0) (record.durationMs / 1_000).toInt() else -1
                var served: DesktopLyricsProvider? = null
                var text: String? = null
                for (candidate in providerOrder(chosen)) {
                    val answer =
                        try {
                            fetch(candidate, record.title, record.artist, duration).getOrNull()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    if (!answer.isNullOrBlank() && parseLyrics(answer).isNotEmpty()) {
                        served = candidate
                        text = answer
                        break
                    }
                }
                if (current?.id != record.id || currentProvider != chosen) return@launch
                val lines = text?.let(::parseLyrics).orEmpty()
                if (served == null || lines.isEmpty()) {
                    _state.value = LyricsUiState.None
                    return@launch
                }
                _state.value = LyricsUiState.Loaded(lines = lines, provider = served)
                romanize(lines, served)
            }
    }

    /** Looks the current track up again, for the panel's retry after a network failure. */
    fun reload() {
        val track = current ?: return
        current = null
        show(track)
    }

    /** Applies or clears romanization after the Settings switch changes. */
    fun refreshRomanization() {
        val loaded = _state.value as? LyricsUiState.Loaded ?: return
        if (!romanizationEnabled()) {
            romanizeJob?.cancel()
            if (loaded.romanized != null || loaded.romanizing || loaded.romanizationError != null) {
                _state.value = loaded.copy(romanized = null, romanizing = false, romanizationError = null)
            }
            return
        }
        if (loaded.romanized == null && !loaded.romanizing) romanize(loaded.lines, loaded.provider)
    }

    /** Searches every provider for [query]; the results replace the pane until one is opened. */
    fun search(query: String) {
        val clean = query.trim()
        if (clean.isEmpty()) {
            closeSearch()
            return
        }
        searchJob?.cancel()
        _searchState.value = LyricsSearchState.Searching(clean)
        val artist = current?.artist.orEmpty()
        searchJob =
            scope.launch {
                val matches =
                    try {
                        findMatches(clean, artist)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                _searchState.value = LyricsSearchState.Results(clean, matches)
            }
    }

    /** Shows a search hit without another lookup; its lyrics are already parsed. */
    fun openMatch(match: LyricsMatch) {
        searchJob?.cancel()
        _searchState.value = LyricsSearchState.Idle
        job?.cancel()
        romanizeJob?.cancel()
        // A hit is not the playing track, so the next `show` for the same song must look it up
        // again rather than deciding it is already on screen.
        current = null
        currentProvider = provider()
        _state.value = LyricsUiState.Loaded(match.lines, match.provider)
        romanize(match.lines, match.provider)
    }

    fun closeSearch() {
        searchJob?.cancel()
        _searchState.value = LyricsSearchState.Idle
    }

    private fun romanize(
        lines: List<LyricLine>,
        servedBy: DesktopLyricsProvider,
    ) {
        val runner = romanizer ?: return
        if (!romanizationEnabled()) return
        val texts = lines.map { it.text }
        // A Latin-only song needs no transliteration; asking would spend tokens to return the same
        // lines, and an error there would look like a broken feature on every English track.
        if (texts.none { line -> line.any { it.code > 0x7f } }) return
        val recordId = current?.id
        _state.value = LyricsUiState.Loaded(lines = lines, provider = servedBy, romanizing = true)
        romanizeJob?.cancel()
        romanizeJob =
            scope.launch {
                val result =
                    try {
                        runner(texts)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }
                if (current?.id != recordId) return@launch
                if (_state.value !is LyricsUiState.Loaded) return@launch
                val romanized = result.getOrNull()
                _state.value =
                    when {
                        romanized != null && romanized.size == lines.size ->
                            LyricsUiState.Loaded(lines, servedBy, romanized = romanized)

                        romanized != null ->
                            LyricsUiState.Loaded(
                                lines,
                                servedBy,
                                romanizationError = "The AI returned ${romanized.size} lines for ${lines.size}",
                            )

                        else ->
                            LyricsUiState.Loaded(
                                lines,
                                servedBy,
                                romanizationError =
                                    result.exceptionOrNull()?.message ?: "Romanization failed",
                            )
                    }
            }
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

/**
 * The line being sung at [positionMs], or -1 when the lyrics carry no timing.
 *
 * [offsetMs] is applied to the provider's timestamps rather than to the playback position, so
 * seeking by clicking a line lands where that line is highlighted.
 */
internal fun currentLineIndex(
    lines: List<LyricLine>,
    positionMs: Long,
    offsetMs: Long = 0L,
): Int {
    if (lines.isEmpty() || lines.first().atMs < 0) return -1
    var index = -1
    for (i in lines.indices) {
        if (lines[i].atMs + offsetMs <= positionMs) index = i else break
    }
    return index
}
