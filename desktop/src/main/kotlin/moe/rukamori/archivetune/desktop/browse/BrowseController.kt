/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.browse

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.devicesync.wire.TrackRef

/**
 * Everything the search screen needs to draw itself.
 *
 * [hasSearched] exists so "no results" and "you have not searched yet" are different sentences.
 * Without it the empty state would claim a query found nothing before one was ever typed.
 */
data class BrowseUiState(
    val query: String = "",
    val results: List<TrackRef> = emptyList(),
    val searching: Boolean = false,
    val error: String? = null,
    val hasSearched: Boolean = false,
    /** The text the current results (or error) belong to, which may no longer be in the box. */
    val searchedQuery: String = "",
)

/**
 * Search as the UI consumes it: tracks and a result, never InnerTube page models.
 *
 * A one-method interface rather than a concrete class so the controller can be tested against a
 * fake that answers instantly, fails on demand, or never answers at all.
 */
fun interface SongSearch {
    suspend fun searchSongs(query: String): Result<List<TrackRef>>
}

/**
 * Owns the search lifecycle: one request at a time, last query wins.
 *
 * A new search cancels the one in flight. That is the behaviour a user expects when they correct
 * a typo and press Enter again; the alternative is a stale answer overwriting the new one, which
 * is the classic search bug where results do not match the text in the box.
 */
class BrowseController(
    private val search: SongSearch,
    private val scope: CoroutineScope,
) {
    var state by mutableStateOf(BrowseUiState())
        private set

    private var inFlight: Job? = null

    fun onQueryChange(query: String) {
        state = state.copy(query = query)
    }

    fun search() {
        val query = state.query.trim()
        // An empty query is not an error and not a request; keeping the previous results avoids
        // a blank screen for someone who cleared the box by accident.
        if (query.isEmpty()) return
        // Pressing Enter twice on the same text is a double-click, not a new question. A *changed*
        // query must go through, though: that is a correction, and ignoring it would leave the
        // results describing text that is no longer in the box.
        if (state.searching && query == state.searchedQuery) return

        inFlight?.cancel()
        state = state.copy(searching = true, error = null, hasSearched = true, searchedQuery = query)
        inFlight =
            scope.launch {
                val result =
                    try {
                        search.searchSongs(query)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (failure: Throwable) {
                        // A throwing implementation is a bug, but it must not wedge the screen in
                        // "Searching…" forever; the user gets the message instead.
                        Result.failure(failure)
                    }
                // A cancelled request must not write its result: the newer search owns the state.
                if (!isActive) return@launch
                result
                    .onSuccess { tracks ->
                        state = state.copy(searching = false, results = tracks, error = null)
                    }.onFailure { failure ->
                        if (failure is CancellationException) return@onFailure
                        state =
                            state.copy(
                                searching = false,
                                results = emptyList(),
                                error = failure.message ?: "Search failed.",
                            )
                    }
            }
    }
}
