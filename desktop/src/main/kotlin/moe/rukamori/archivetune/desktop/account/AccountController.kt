/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie

/** What the account screen shows. */
sealed interface AccountState {
    data object SignedOut : AccountState

    /** A device code has been issued and the desktop is waiting for the user to approve it. */
    data class AwaitingCode(
        val code: YtmDeviceOAuth.DeviceCode,
    ) : AccountState

    /**
     * A browser window is open for a Google login. There is nothing to type here: the capture ends
     * by itself when the browser holds a usable session.
     */
    data object AwaitingBrowser : AccountState

    data class SignedIn(
        val name: String,
        val email: String,
        val handle: String,
        /** True when the session can browse the account's library, not merely play. */
        val libraryEnabled: Boolean,
    ) : AccountState

    data class Error(
        val message: String,
    ) : AccountState
}

/** The library tab's state. */
data class LibraryState(
    val loading: Boolean = false,
    val playlists: List<PlaylistSummary> = emptyList(),
    val error: String? = null,
    val signedOut: Boolean = false,
    /**
     * Signed in, but only through the OAuth path. Playlists are served from the YouTube Music web
     * session, so this state is not an empty library — it is a library that has not been unlocked.
     */
    val needsCookie: Boolean = false,
)

/**
 * Owns the signed-in session: restores it, starts either sign-in path, applies the credentials to
 * the shared InnerTube client, and loads the account library.
 *
 * The two sign-in paths are not interchangeable and the UI says so:
 *  - **Google device code** is a real Google login (the phone offers it as its alternative path)
 *    and authenticates playback, but YouTube Music's library endpoint is cookie-only.
 *  - **Cookie sign-in** is what makes the account's playlists appear, because `WEB_REMIX` accepts
 *    nothing else.
 *
 * State is Compose state rather than flows: every consumer is a composable in this window, and a
 * second copy of "am I signed in" would drift from the client's actual auth state.
 */
class AccountController(
    private val store: DesktopAccountStore,
    private val scope: CoroutineScope,
    private val library: LibraryRepository = LibraryRepository(),
    // Both are built on first use. Each one owns an OkHttpClient, and constructing them here cost
    // a few hundred milliseconds of the first frame — before the window exists — for screens the
    // user may never open.
    oauthProvider: () -> YtmDeviceOAuth = { YtmDeviceOAuth(store) },
    browserLoginProvider: () -> BrowserLogin = { BrowserLogin() },
) {
    private val oauth: YtmDeviceOAuth by lazy(oauthProvider)

    private val browserLogin: BrowserLogin by lazy(browserLoginProvider)
    var account: AccountState by mutableStateOf(AccountState.SignedOut)
        private set

    var libraryState: LibraryState by mutableStateOf(LibraryState())
        private set

    var settings: DesktopSettings by mutableStateOf(store.loadSettings())
        private set

    private var loginJob: Job? = null

    /**
     * The session to return to if a browser sign-in is cancelled or its window is closed.
     *
     * Only a signed-in account is remembered: cancelling must not leave a previously working
     * playback session looking signed out, and there is nothing to restore for a signed-out user.
     */
    private var accountBeforeBrowserLogin: AccountState.SignedIn? = null

    /**
     * Applies any saved session at startup. Safe to call once; repeated calls are idempotent.
     *
     * Call it off the UI thread: the cookie path sets the shared InnerTube client up, which loads
     * that class tree for the first time.
     */
    fun restore() {
        val session = store.loadSession()
        if (!session.isSignedIn) {
            account = AccountState.SignedOut
            libraryState = LibraryState(signedOut = true)
            return
        }
        // A cookie session is usable immediately; the OAuth token has to be refreshed first, which
        // is why that path goes through the coroutine.
        if (session.cookie.isNotBlank()) {
            YouTube.authState =
                PlaybackAuthState(
                    cookie = session.cookie,
                    visitorData = session.visitorData.takeIf { it.isNotBlank() },
                    dataSyncId = session.dataSyncId.takeIf { it.isNotBlank() },
                )
            account =
                AccountState.SignedIn(
                    name = session.accountName,
                    email = session.accountEmail,
                    handle = session.accountHandle,
                    libraryEnabled = true,
                )
            // Show the library as it was last time, then refresh it behind the list.
            refreshLibrary(fromCache = true)
            return
        }
        scope.launch {
            val token = oauth.validAccessToken()
            if (token == null) {
                account = AccountState.SignedOut
                libraryState = LibraryState(signedOut = true)
            } else {
                YouTube.authState = PlaybackAuthState(oauthToken = token)
                account =
                    AccountState.SignedIn(
                        name = session.accountName,
                        email = session.accountEmail,
                        handle = session.accountHandle,
                        libraryEnabled = false,
                    )
                libraryState = LibraryState(needsCookie = true)
            }
        }
    }

    /**
     * Starts the Google device-code flow.
     *
     * The code is published before polling begins so the screen can show it immediately; polling
     * then runs for as long as the grant lives (usually a minute or two of user typing).
     */
    fun startDeviceLogin() {
        loginJob?.cancel()
        loginJob =
            scope.launch {
                account = AccountState.SignedOut
                val code = oauth.requestDeviceCode()
                if (code == null) {
                    account = AccountState.Error("Could not reach Google. Check the connection and retry.")
                    return@launch
                }
                account = AccountState.AwaitingCode(code)
                when (val result = oauth.pollForToken(code)) {
                    is YtmDeviceOAuth.PollResult.Success -> {
                        YouTube.authState =
                            PlaybackAuthState(oauthToken = oauth.validAccessToken() ?: result.session.accessToken)
                        account =
                            AccountState.SignedIn(
                                name = result.session.accountName,
                                email = result.session.accountEmail,
                                handle = result.session.accountHandle,
                                libraryEnabled = false,
                            )
                        libraryState = LibraryState(needsCookie = true)
                    }

                    is YtmDeviceOAuth.PollResult.Failed -> {
                        account =
                            AccountState.Error(
                                when (result.reason) {
                                    "expired" -> "The sign-in code expired. Start again."
                                    "access_denied" -> "Sign-in was declined."
                                    else -> "Sign-in failed (${result.reason})."
                                },
                            )
                    }

                    YtmDeviceOAuth.PollResult.Pending -> Unit
                }
            }
    }

    fun cancelLogin() {
        loginJob?.cancel()
        loginJob = null
        when (account) {
            is AccountState.AwaitingCode -> account = AccountState.SignedOut
            // Cancelling a browser sign-in must not sign out a session that already worked: an
            // OAuth-only account is still signed in for playback, it just has no library yet.
            is AccountState.AwaitingBrowser -> account = accountBeforeBrowserLogin ?: AccountState.SignedOut
            else -> Unit
        }
        accountBeforeBrowserLogin = null
    }

    /**
     * Starts the primary sign-in: a normal Google login in an installed Edge or Chrome.
     *
     * The browser runs on a disposable profile and the app reads the resulting YouTube Music
     * session over the browser's DevTools endpoint, so the user never copies a cookie by hand.
     * Nothing here is device-code OAuth: the library endpoint only accepts the web session, and
     * this is how that session is obtained without developer tools.
     */
    fun startBrowserLogin() {
        loginJob?.cancel()
        accountBeforeBrowserLogin = account as? AccountState.SignedIn
        loginJob =
            scope.launch {
                account = AccountState.AwaitingBrowser
                when (val result = browserLogin.capture()) {
                    is BrowserLogin.Result.Success -> {
                        libraryState = LibraryState(loading = true)
                        completeCookieSignIn(result.cookie)
                    }

                    is BrowserLogin.Result.Failure -> {
                        account =
                            when (result.reason) {
                                BrowserLogin.Reason.NoBrowser ->
                                    AccountState.Error(
                                        "No Microsoft Edge or Google Chrome was found. Install one, " +
                                            "or paste a cookie instead.",
                                    )

                                // A closed window is a deliberate action, not an error: go back to
                                // whatever the account looked like before.
                                BrowserLogin.Reason.Closed -> accountBeforeBrowserLogin ?: AccountState.SignedOut

                                BrowserLogin.Reason.Timeout ->
                                    AccountState.Error(
                                        "The sign-in window timed out. Finish signing in to music.youtube.com " +
                                            "and try again, or paste a cookie instead.",
                                    )

                                BrowserLogin.Reason.NoCookie ->
                                    AccountState.Error(
                                        "The browser closed without a YouTube session. Make sure the sign-in " +
                                            "actually completed at music.youtube.com, then try again.",
                                    )
                            }
                    }
                }
                accountBeforeBrowserLogin = null
            }
    }

    /**
     * Signs in with a copied YouTube Music cookie, which is what unlocks playlists.
     *
     * Two things are checked before the cookie is stored: the account menu must answer (rejecting a
     * stale or truncated copy), and the account's `datasyncId` must be readable. The second is not
     * optional — `WEB_REMIX` scopes a library browse to a channel through that id, so a cookie
     * without it authenticates every request but still returns a signed-out library.
     */
    fun signInWithCookie(rawCookie: String) {
        val cookie = rawCookie.trim()
        if (!hasYouTubeLoginCookie(cookie)) {
            account = AccountState.Error("That does not look like a YouTube Music cookie. Copy the whole `cookie` value.")
            return
        }
        loginJob?.cancel()
        loginJob =
            scope.launch {
                account = AccountState.SignedOut
                libraryState = LibraryState(loading = true)
                completeCookieSignIn(cookie)
            }
    }

    /**
     * Validates and stores a YouTube Music web session, then loads the library.
     *
     * Shared by both ways of obtaining the cookie — the browser capture and the manual paste — so
     * the account-switch, `datasyncId` and storage rules cannot drift apart between them.
     */
    private suspend fun completeCookieSignIn(cookie: String) {
        YouTube.authState = PlaybackAuthState(cookie = cookie)
        val info =
            try {
                YouTube.accountInfo().getOrNull()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
        if (info == null) {
            YouTube.authState = PlaybackAuthState()
            account = AccountState.Error("The cookie was rejected. Make sure you are signed in to music.youtube.com, then copy it again.")
            libraryState = LibraryState()
            return
        }
        val dataSyncId =
            try {
                YouTube.accountDataSyncId().getOrNull()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Throwable) {
                null
            }
        if (dataSyncId == null) {
            YouTube.authState = PlaybackAuthState()
            account =
                AccountState.Error(
                    "The cookie signed in, but the account's channel could not be read. " +
                        "Open music.youtube.com once, then copy the cookie again.",
                )
            libraryState = LibraryState()
            return
        }

        val visitorData = YouTube.visitorData
        YouTube.authState =
            PlaybackAuthState(
                cookie = cookie,
                visitorData = visitorData,
                dataSyncId = dataSyncId,
            )

        val previous = store.loadSession()
        // Switching accounts must not leave the previous account's OAuth grant behind:
        // playback would authenticate as someone the library is not showing.
        val sameAccount =
            previous.accountEmail.isBlank() ||
                info.email.isNullOrBlank() ||
                previous.accountEmail == info.email
        val session =
            previous.copy(
                cookie = cookie,
                visitorData = visitorData.orEmpty(),
                dataSyncId = dataSyncId,
                accountName = info.name,
                accountEmail = info.email.orEmpty(),
                accountHandle = info.channelHandle.orEmpty(),
                accessToken = if (sameAccount) previous.accessToken else "",
                refreshToken = if (sameAccount) previous.refreshToken else "",
                expiresAt = if (sameAccount) previous.expiresAt else 0L,
            )
        store.saveSession(session)
        account =
            AccountState.SignedIn(
                name = info.name,
                email = info.email.orEmpty(),
                handle = info.channelHandle.orEmpty(),
                libraryEnabled = true,
            )
        refreshLibrary()
    }

    fun signOut() {
        loginJob?.cancel()
        loginJob = null
        scope.launch {
            oauth.signOut()
            YouTube.authState = PlaybackAuthState()
            account = AccountState.SignedOut
            // The next account must not start from a cached list it never loaded.
            store.clearPlaylists()
            libraryState = LibraryState(signedOut = true)
        }
    }

    /**
     * Reloads the account's playlists. No-op while signed out of the cookie path.
     *
     * [fromCache] paints the last saved list before the request starts, which is what a restart
     * needs: the library only changes on YouTube Music, so refetching it is an update, not the
     * source of the first frame. The request still runs, so a playlist added on the phone appears
     * without the app having to be reopened.
     */
    fun refreshLibrary(fromCache: Boolean = false) {
        if (account !is AccountState.SignedIn) return
        if (!(account as AccountState.SignedIn).libraryEnabled) return
        // The channel id is what the cache is filed under; the email can be blank on a cookie
        // session and would then share one cache between accounts.
        val accountKey = store.loadSession().dataSyncId
        if (fromCache) {
            val cached = store.loadPlaylists(accountKey)
            if (cached.isNotEmpty()) libraryState = LibraryState(playlists = stampAddedDates(cached))
        }
        scope.launch {
            libraryState = libraryState.copy(loading = true, error = null)
            val result = library.playlists()
            libraryState =
                result.fold(
                    onSuccess = { loaded ->
                        val stamped = stampAddedDates(loaded)
                        store.savePlaylists(accountKey, stamped)
                        LibraryState(loading = false, playlists = stamped)
                    },
                    onFailure = { failure ->
                        // Offline is not an empty library: keep the cached rows on screen rather
                        // than replacing them with an error the user cannot act on.
                        val kept = libraryState.playlists
                        LibraryState(
                            loading = false,
                            playlists = kept,
                            error =
                                if (kept.isEmpty()) {
                                    failure.message ?: "Could not load playlists."
                                } else {
                                    null
                                },
                        )
                    },
                )
        }
    }

    fun updateSettings(settings: DesktopSettings) {
        this.settings = settings
        store.saveSettings(settings)
    }

    /**
     * Fills in when each playlist was first seen here, and remembers it in settings.
     *
     * The library browse has no dates, so "date added" can only mean the first sighting — the same
     * thing the phone's database records. Entries for playlists that left the library are dropped
     * so the file does not grow without bound; a playlist the user removes and saves again is
     * legitimately new.
     */
    private fun stampAddedDates(playlists: List<PlaylistSummary>): List<PlaylistSummary> {
        val known = settings.playlistAddedAt
        val now = System.currentTimeMillis()
        val next = playlists.associate { it.id to (known[it.id] ?: now) }
        if (next != known) updateSettings(settings.copy(playlistAddedAt = next))
        return playlists.map { it.copy(addedAtMs = next[it.id] ?: 0L) }
    }
}
