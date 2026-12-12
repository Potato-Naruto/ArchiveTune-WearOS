/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.account

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The playlist cache, which exists so opening the app is not a download.
 *
 * Both halves are asserted: the cached rows must appear before the request finishes, and a failed
 * request must leave them on screen. The second is the one that regresses silently — an error
 * screen over a library that is still in memory looks like a sync bug.
 */
class LibraryCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val cached =
        PlaylistSummary(
            id = "PL_cached",
            title = "Cached Mix",
            author = "Rukamori",
            thumbnail = "https://example.com/thumb.jpg",
            songCountText = "12 songs",
            addedAtMs = 1_700_000_000_000L,
        )

    private fun signedInStore(): DesktopAccountStore {
        val store = DesktopAccountStore(folder.newFolder())
        store.saveSession(StoredSession(cookie = "SID=abc", dataSyncId = "UC_channel"))
        return store
    }

    @Test
    fun `the cached library is on screen before the request finishes`() {
        val store = signedInStore()
        store.savePlaylists("UC_channel", listOf(cached))
        var lookups = 0
        val controller =
            AccountController(
                store = store,
                scope = CoroutineScope(Dispatchers.Unconfined),
                library =
                    LibraryRepository(
                        fetch = {
                            lookups++
                            Result.failure(IllegalStateException("offline"))
                        },
                    ),
            )

        controller.restore()

        assertEquals(listOf("Cached Mix"), controller.libraryState.playlists.map { it.title })
        assertEquals("the cached list must still be refreshed behind the screen", 1, lookups)
    }

    @Test
    fun `a failed refresh keeps the cached rows instead of showing an error`() {
        val store = signedInStore()
        store.savePlaylists("UC_channel", listOf(cached))
        val controller =
            AccountController(
                store = store,
                scope = CoroutineScope(Dispatchers.Unconfined),
                library = LibraryRepository(fetch = { Result.failure(IllegalStateException("offline")) }),
            )

        controller.restore()

        assertNull(controller.libraryState.error)
        assertEquals(1, controller.libraryState.playlists.size)
    }

    @Test
    fun `a successful load is written back for the next start`() {
        val store = signedInStore()
        val controller =
            AccountController(
                store = store,
                scope = CoroutineScope(Dispatchers.Unconfined),
                library =
                    LibraryRepository(
                        fetch = {
                            Result.success(
                                listOf(cached.copy(id = "PL_fresh", title = "Fresh Mix")),
                            )
                        },
                    ),
            )

        controller.restore()

        assertEquals(listOf("Fresh Mix"), store.loadPlaylists("UC_channel").map { it.title })
    }

    @Test
    fun `another account's cache is not shown`() {
        val store = signedInStore()
        store.savePlaylists("UC_someone_else", listOf(cached))
        val controller =
            AccountController(
                store = store,
                scope = CoroutineScope(Dispatchers.Unconfined),
                library = LibraryRepository(fetch = { Result.success(emptyList()) }),
            )

        controller.restore()

        assertTrue(controller.libraryState.playlists.isEmpty())
    }

    @Test
    fun `signing out drops the cache`() {
        val store = signedInStore()
        store.savePlaylists("UC_channel", listOf(cached))

        store.clearPlaylists()

        assertTrue(store.loadPlaylists("UC_channel").isEmpty())
    }
}
