/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The on-disk half of the account: what survives a restart and what a broken file costs.
 *
 * These tests exist because both failure modes are silent in the app. A dropped field looks like
 * "the account forgot my name", and a corrupt file that throws would stop the player from starting
 * at all — neither shows up in a render test or a compile.
 */
class DesktopAccountStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `a full session round-trips through disk`() {
        val store = DesktopAccountStore(folder.root)
        val session =
            StoredSession(
                accessToken = "ya29.access",
                refreshToken = "1//refresh",
                expiresAt = 1_900_000_000_000L,
                cookie = "SID=abc; HSID=def",
                visitorData = "Cgt2aXNpdG9y",
                dataSyncId = "UC_channel",
                accountName = "A Name",
                accountEmail = "someone@example.com",
                accountHandle = "@handle",
            )

        store.saveSession(session)

        assertEquals(session, store.loadSession())
    }

    @Test
    fun `a missing file is a signed-out session, not an error`() {
        val store = DesktopAccountStore(File(folder.root, "never-created"))

        assertFalse(store.loadSession().isSignedIn)
        assertEquals("", store.loadSession().cookie)
    }

    @Test
    fun `corrupt JSON degrades to defaults instead of throwing`() {
        val root = folder.newFolder("corrupt")
        root.resolve("session.json").writeText("{ this is not json")
        root.resolve("settings.json").writeText("[]")
        val store = DesktopAccountStore(root)

        assertEquals(StoredSession(), store.loadSession())
        assertEquals(DesktopSettings(), store.loadSettings())
    }

    @Test
    fun `a cookie alone counts as signed in`() {
        // Cookie sign-in is the path that unblocks the library, so it must not read as signed out
        // merely because no OAuth token was ever issued.
        assertTrue(StoredSession(cookie = "SID=abc").isSignedIn)
    }

    @Test
    fun `a refresh token alone counts as signed in`() {
        assertTrue(StoredSession(refreshToken = "1//refresh").isSignedIn)
    }

    @Test
    fun `an empty session is signed out`() {
        assertFalse(StoredSession().isSignedIn)
    }

    @Test
    fun `settings round-trip with a seed colour wider than Int`() {
        val store = DesktopAccountStore(folder.root)
        val settings =
            DesktopSettings(
                volume = 42,
                tab = "Library",
                darkTheme = "Dark",
                // 0xFFED5564 does not fit in an Int; JSON numbers must keep it as a Long.
                seedColor = 0xFFED5564,
                compactRows = true,
            )

        store.saveSettings(settings)

        assertEquals(settings, store.loadSettings())
        assertEquals(0xFFED5564, store.loadSettings().seedColor)
    }

    @Test
    fun `sticker density survives a reload and defaults to subtle`() {
        val root = folder.newFolder("sticker-store")
        val store = DesktopAccountStore(root)

        assertEquals("subtle", DesktopSettings().stickerDensity)

        store.saveSettings(DesktopSettings(stickerDensity = "off"))

        assertEquals("off", store.loadSettings().stickerDensity)
    }

    @Test
    fun `saving settings does not disturb the stored session`() {
        val store = DesktopAccountStore(folder.root)
        val session = StoredSession(refreshToken = "1//refresh", accountName = "A Name")
        store.saveSession(session)

        store.saveSettings(DesktopSettings(volume = 10))

        assertEquals(session, store.loadSession())
    }

    @Test
    fun `a rewritten file replaces the previous content`() {
        val store = DesktopAccountStore(folder.root)
        store.saveSession(StoredSession(accountName = "First"))
        store.saveSession(StoredSession(accountName = "Second"))

        assertEquals("Second", store.loadSession().accountName)
    }

    @Test
    fun `clearing the session removes the file but keeps settings`() {
        val store = DesktopAccountStore(folder.root)
        store.saveSession(StoredSession(refreshToken = "1//refresh"))
        store.saveSettings(DesktopSettings(volume = 33))

        store.clearSession()

        assertFalse(store.loadSession().isSignedIn)
        assertEquals(33, store.loadSettings().volume)
    }

    @Test
    fun `sort choices survive a reload`() {
        val store = DesktopAccountStore(root = folder.newFolder("sort-store"))
        store.saveSettings(
            DesktopSettings(
                trackSort = "title",
                trackSortDescending = true,
                librarySort = "author",
                searchSort = "duration",
            ),
        )

        val loaded = store.loadSettings()
        assertEquals("title", loaded.trackSort)
        assertTrue(loaded.trackSortDescending)
        assertEquals("author", loaded.librarySort)
        assertEquals("duration", loaded.searchSort)
    }

    @Test
    fun `a settings file without sort fields keeps the other values`() {
        val root = folder.newFolder("legacy-settings")
        File(root, "settings.json").writeText(
            """{"volume":42,"tab":"queue","dark_theme":"dark","seed_color":123,"compact_rows":true}""",
        )

        val loaded = DesktopAccountStore(root).loadSettings()
        assertEquals(42, loaded.volume)
        assertEquals("dark", loaded.darkTheme)
        assertEquals("original", loaded.trackSort)
        assertFalse(loaded.trackSortDescending)
    }
}
