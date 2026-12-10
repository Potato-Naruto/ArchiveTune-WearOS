/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.account

import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryRepositoryTest {
    @Test
    fun `songs returns every track the loader produced`() =
        runBlocking {
            val tracks = (1..2_500).map(::track)
            val repository =
                LibraryRepository(
                    fetch = { Result.success(emptyList()) },
                    fetchSongs = { Result.success(tracks) },
                )
            val loaded = repository.songs("p1").getOrThrow()
            assertEquals(2_500, loaded.size)
            assertEquals("video-2500", loaded.last().id)
        }

    @Test
    fun `a failing loader is returned as a failure`() =
        runBlocking {
            val repository =
                LibraryRepository(
                    fetch = { Result.success(emptyList()) },
                    fetchSongs = { Result.failure(IllegalStateException("offline")) },
                )
            val result = repository.songs("p1")
            assertTrue(result.isFailure)
            assertEquals("offline", result.exceptionOrNull()?.message)
        }

    private fun track(index: Int) =
        TrackRef(
            id = "video-$index",
            title = "Song $index",
            artist = "Artist",
            durationMs = 180_000L,
        )
}
