/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.devicesync.wire.TrackRef

/** Everything the playlist detail view needs to draw itself. */
data class PlaylistDetailState(
    val playlist: PlaylistSummary,
    val loading: Boolean = true,
    val tracks: List<TrackRef> = emptyList(),
    val error: String? = null,
)

/**
 * Owns the playlist detail lifecycle: one load at a time, last opened playlist wins.
 *
 * Opening another playlist cancels the one in flight, and closing clears the state. Both matter
 * because a full playlist can take seconds to fetch: without the cancellation a slow first answer
 * would replace the playlist the user is now looking at, and without `close` a late answer would
 * resurrect the detail behind the account pane.
 */
class PlaylistDetailController(
    private val loadSongs: suspend (String) -> Result<List<TrackRef>>,
    private val scope: CoroutineScope,
) {
    var state by mutableStateOf<PlaylistDetailState?>(null)
        private set

    private var inFlight: Job? = null

    fun open(playlist: PlaylistSummary) {
        inFlight?.cancel()
        state = PlaylistDetailState(playlist)
        inFlight =
            scope.launch {
                val result =
                    try {
                        loadSongs(playlist.id)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (failure: Throwable) {
                        // A throwing loader is a bug, but it must not leave the spinner up forever.
                        Result.failure(failure)
                    }
                // A cancelled load must not write: the newer playlist owns the state.
                if (!isActive) return@launch
                result.fold(
                    onSuccess = { tracks ->
                        state = PlaylistDetailState(playlist, loading = false, tracks = tracks)
                    },
                    onFailure = { failure ->
                        if (failure is CancellationException) return@fold
                        state =
                            PlaylistDetailState(
                                playlist = playlist,
                                loading = false,
                                error = failure.message ?: "Could not load this playlist.",
                            )
                    },
                )
            }
    }

    fun retry() {
        state?.let { open(it.playlist) }
    }

    fun close() {
        inFlight?.cancel()
        inFlight = null
        state = null
    }
}
