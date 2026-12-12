/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.account

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import moe.rukamori.archivetune.desktop.browse.toTrackRef
import moe.rukamori.archivetune.desktop.stream.ensureVisitorDataOnce
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.PlaylistItem
import moe.rukamori.archivetune.innertube.utils.completedOrThrow

/**
 * One playlist the signed-in account owns or has saved, as the library list needs it.
 *
 * This is deliberately a small projection of [PlaylistItem] rather than the model itself: the UI
 * shows four fields, and a wire model with thirty endpoints has no business travelling to it.
 *
 * Serializable because the list is cached on disk: opening the app should show the playlists
 * immediately instead of a spinner while the same library is fetched again.
 */
@Serializable
data class PlaylistSummary(
    val id: String,
    val title: String,
    val author: String?,
    val thumbnail: String?,
    val songCountText: String?,
    /**
     * When this computer first saw the playlist, in epoch milliseconds; `0` when unknown.
     *
     * The library browse carries no dates at all, so "date added" has to be recorded locally —
     * the same thing the phone's database does for its own playlist list.
     */
    val addedAtMs: Long = 0L,
)

/**
 * The signed-in account's YouTube Music playlists.
 *
 * Playlists live on the account, not on a device: once the desktop holds the same account cookie
 * the phone does, this call returns what the phone's library shows. That is the whole sync — there
 * is no separate upload step, which is why nothing here writes anything.
 *
 * `FEmusic_liked_playlists` is the browse id the phone's library playlists tab uses. It is served
 * by `WEB_REMIX`, and `WEB_REMIX` only accepts the cookie + SAPISIDHASH pair, which is why
 * [AccountController] keeps a cookie sign-in next to the OAuth one.
 */
class LibraryRepository(
    private val fetch: suspend () -> Result<List<PlaylistSummary>> = { fetchPlaylists() },
    private val fetchSongs: suspend (String) -> Result<List<TrackRef>> = { fetchPlaylistSongs(it) },
) {
    suspend fun playlists(): Result<List<PlaylistSummary>> =
        try {
            fetch()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            Result.failure(failure)
        }

    /** Loads every song of one playlist, ready to become the queue. */
    suspend fun songs(playlistId: String): Result<List<TrackRef>> =
        try {
            fetchSongs(playlistId)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            Result.failure(failure)
        }

    companion object {
        private const val LIBRARY_PLAYLISTS_BROWSE_ID = "FEmusic_liked_playlists"

        private suspend fun fetchPlaylistSongs(playlistId: String): Result<List<TrackRef>> {
            // Playlist pages need the same visitor-data handshake every other browse does.
            ensureVisitorDataOnce()
            return YouTube.playlist(playlistId).completedOrThrow().map { page ->
                page.songs.map { it.toTrackRef() }
            }
        }

        private suspend fun fetchPlaylists(): Result<List<PlaylistSummary>> {
            // Playlists need the same visitor-data handshake every other browse does.
            ensureVisitorDataOnce()
            return YouTube
                .library(browseId = LIBRARY_PLAYLISTS_BROWSE_ID)
                .map { page ->
                    page.items
                        .filterIsInstance<PlaylistItem>()
                        .map { item ->
                            PlaylistSummary(
                                id = item.id,
                                title = item.title,
                                author = item.author?.name,
                                thumbnail = item.thumbnail,
                                songCountText = item.songCountText,
                            )
                        }
                }
        }
    }
}
