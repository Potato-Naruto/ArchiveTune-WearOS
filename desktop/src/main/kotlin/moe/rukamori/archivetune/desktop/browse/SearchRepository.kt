/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.browse

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.rukamori.archivetune.desktop.stream.ensureVisitorDataOnce
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.pages.SearchResult

/**
 * Song search over `:core`'s InnerTube client.
 *
 * Visitor data is ensured before the first request for the same reason resolution needs it: a JVM
 * process starts without any, and YouTube treats that as suspicious. The gate is shared with the
 * resolver ([ensureVisitorDataOnce]) rather than duplicated, so a search warms the session that
 * playback will use.
 */
class SearchRepository(
    private val ensureVisitorData: suspend () -> Unit = ::ensureVisitorDataOnce,
    private val search: suspend (String) -> Result<SearchResult> = { query ->
        YouTube.search(query = query, filter = YouTube.SearchFilter.FILTER_SONG)
    },
) : SongSearch {
    private val lock = Mutex()
    private var visitorDataReady = false

    override suspend fun searchSongs(query: String): Result<List<TrackRef>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return Result.success(emptyList())

        return try {
            if (!visitorDataReady) {
                lock.withLock {
                    if (!visitorDataReady) {
                        // Throws when YouTube cannot be reached; that must become a failed result
                        // rather than an uncaught exception, or the caller's spinner never stops.
                        ensureVisitorData()
                        visitorDataReady = true
                    }
                }
            }
            search(trimmed).map { page -> page.items.toSongQueue() }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            Result.failure(failure)
        }
    }
}
