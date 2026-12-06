/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.desktop.account.AccountController
import moe.rukamori.archivetune.desktop.account.DesktopAccountStore
import moe.rukamori.archivetune.desktop.account.DesktopSettings
import moe.rukamori.archivetune.desktop.account.LibraryRepository
import moe.rukamori.archivetune.desktop.account.PlaylistDetailController
import moe.rukamori.archivetune.desktop.browse.BrowseController
import moe.rukamori.archivetune.desktop.browse.SearchRepository
import moe.rukamori.archivetune.desktop.player.openVlcPlayer
import moe.rukamori.archivetune.desktop.sort.PlaylistSortKey
import moe.rukamori.archivetune.desktop.sort.TrackSortKey
import moe.rukamori.archivetune.desktop.stream.InnerTubeStreamResolver
import moe.rukamori.archivetune.desktop.ui.AccountPane
import moe.rukamori.archivetune.desktop.ui.ArchiveTuneTheme
import moe.rukamori.archivetune.desktop.ui.CloseAction
import moe.rukamori.archivetune.desktop.ui.DesktopApp
import moe.rukamori.archivetune.desktop.ui.DesktopTab
import moe.rukamori.archivetune.desktop.ui.MissingVlc
import moe.rukamori.archivetune.desktop.ui.SettingsDialog
import moe.rukamori.archivetune.desktop.ui.ThemeMode
import moe.rukamori.archivetune.desktop.ui.TrayIconPainter
import moe.rukamori.archivetune.desktop.ui.accountDisplayName
import moe.rukamori.archivetune.desktop.ui.chooseAudioFiles
import moe.rukamori.archivetune.desktop.ui.closeAction
import moe.rukamori.archivetune.desktop.ui.filesToTracks
import moe.rukamori.archivetune.desktop.ui.playPauseLabel
import moe.rukamori.archivetune.desktop.ui.settingsSeed
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import java.awt.Dimension
import java.awt.Frame
import java.awt.SystemTray

fun main() {
    // Opened before the window exists so a missing VLC becomes a message in the window rather
    // than a stack trace on the way up. The engine is released when the app's composition ends.
    val opened = openVlcPlayer(InnerTubeStreamResolver())

    application {
        // Registered explicitly rather than relying on service-loader discovery: a missing network
        // fetcher would leave every cover permanently blank with no error to notice.
        setSingletonImageLoaderFactory { context ->
            ImageLoader.Builder(context)
                .components { add(OkHttpNetworkFetcherFactory()) }
                .build()
        }

        val control = opened.getOrNull()

        // Playback state is hoisted to application scope rather than living in the window, because
        // the tray menu reads it too: a tray that says "Play" while music is playing is the exact
        // bug a second copy of this state would introduce.
        val state = remember { mutableStateOf<DeviceState?>(null) }
        val duration = remember { mutableLongStateOf(0L) }
        // The queue is not on the wire's DeviceState (only its length and the current index are),
        // so the UI keeps the list it handed to the engine. It is the same list the engine walks.
        val queue = remember { mutableStateOf<List<TrackRef>>(emptyList()) }
        val tab = remember { mutableStateOf(DesktopTab.Search) }
        val volume = remember { mutableIntStateOf(80) }
        val showAccount = remember { mutableStateOf(false) }
        val showSettings = remember { mutableStateOf(false) }

        val scope = rememberCoroutineScope()
        val store = remember { DesktopAccountStore() }
        val libraryRepository = remember { LibraryRepository() }
        val playlistDetail =
            remember {
                PlaylistDetailController(
                    loadSongs = { playlistId -> libraryRepository.songs(playlistId) },
                    scope = scope,
                )
            }
        // The saved volume is applied when the engine exists; reading it here keeps the slider at
        // the user's last level rather than at the engine's default for one frame.
        val accountController =
            remember {
                AccountController(store = store, scope = scope, library = libraryRepository).also { controller ->
                    volume.intValue = controller.settings.volume
                    tab.value = DesktopTab.fromStorage(controller.settings.tab)
                    controller.restore()
                }
            }

        // Read once per composition so the window and the setters agree on what is currently
        // stored; every write still goes through `accountController.settings` for the freshest copy.
        val settings = accountController.settings

        // The playlists a signed-in account owns are fetched once at restore; the Library tab's
        // Refresh button calls the same entry point.
        val persistSettings: (DesktopSettings) -> Unit = { next ->
            accountController.updateSettings(next.copy(tab = tab.value.name, volume = volume.intValue))
        }

        // One entry point for "play this list from here", so the queue the UI shows can never
        // disagree with the queue the engine walks.
        val playQueue: (List<TrackRef>, Int) -> Unit = { tracks, index ->
            val player = control
            if (player != null && tracks.isNotEmpty()) {
                queue.value = tracks
                player.playQueue(tracks = tracks, index = index, positionMs = 0L, title = null)
            }
        }

        // "Add to queue" is local and non-interrupting: append in the engine, then mirror its queue.
        // When nothing is playing the engine starts the first appended track, so the UI replaces its
        // queue instead of appending to an empty one.
        val enqueueTracks: (List<TrackRef>) -> Unit = { tracks ->
            val player = control
            if (player != null && tracks.isNotEmpty()) {
                val started = player.appendToQueue(tracks)
                queue.value = if (started) tracks else queue.value + tracks
            }
        }
        val windowRef = remember { mutableStateOf<ComposeWindow?>(null) }
        // Search lives at application scope for the same reason playback state does: the window
        // can be hidden to the tray and shown again, and the results should still be there.
        val browse = remember { BrowseController(SearchRepository(), scope) }
        val traySupported =
            remember {
                // Headless sessions have no tray; isSupported() reports false rather than throwing
                // there, but the runCatching keeps an exotic AWT failure from killing startup.
                runCatching { SystemTray.isSupported() }.getOrDefault(false)
            }

        if (control != null) {
            LaunchedEffect(control) {
                // The engine opens at its own default, which is not the saved level; apply the
                // restored setting once, after which the slider is the only thing that moves it.
                control.setVolume(volume.intValue)
            }
            LaunchedEffect(control) {
                while (true) {
                    state.value = control.currentState()
                    delay(STATE_POLL_MS)
                }
            }
            LaunchedEffect(control) {
                while (true) {
                    duration.longValue = control.durationMs()
                    delay(DURATION_POLL_MS)
                }
            }
            DisposableEffect(control) {
                onDispose { control.close() }
            }
        }

        val showWindow: () -> Unit = {
            windowRef.value?.let { window ->
                // Deiconify before showing: a window that is still ICONIFIED reappears in the
                // taskbar minimised instead of coming back, which looks like the menu did nothing.
                window.extendedState = Frame.NORMAL
                window.isVisible = true
                window.toFront()
                window.requestFocus()
            }
        }

        Window(
            onCloseRequest = {
                when (closeAction(traySupported)) {
                    CloseAction.HideToTray -> windowRef.value?.isVisible = false
                    CloseAction.Quit -> exitApplication()
                }
            },
            title = "ArchiveTune",
            icon = TrayIconPainter,
            state = rememberWindowState(size = DpSize(1280.dp, 800.dp)),
        ) {
            LaunchedEffect(window, traySupported) {
                windowRef.value = window
                window.minimumSize = Dimension(900, 600)
                if (traySupported) {
                    // Minimising hides the window instead of sending it to the taskbar, so
                    // playback continues out of the way. Restoring is the tray menu's job.
                    window.addWindowStateListener { event ->
                        if (event.newState and Frame.ICONIFIED != 0) window.isVisible = false
                    }
                }
            }

            ArchiveTuneTheme(
                mode = ThemeMode.fromStorage(accountController.settings.darkTheme),
                seed = settingsSeed(accountController.settings.seedColor),
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (control != null) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (showAccount.value) {
                                AccountPane(
                                    controller = accountController,
                                    onBack = { showAccount.value = false },
                                )
                            } else {
                                DesktopApp(
                                    state = state.value,
                                    durationMs = duration.longValue,
                                    onOpenFiles = {
                                        val files = chooseAudioFiles()
                                        if (files.isNotEmpty()) playQueue(filesToTracks(files), 0)
                                    },
                                    onSeek = control::seekTo,
                                    onPrevious = control::skipPrevious,
                                    onNext = control::skipNext,
                                    onPlayPause = {
                                        if (state.value?.playing == true) control.pause() else control.resume()
                                    },
                                    resolveError = control.lastResolveError,
                                    browse = browse.state,
                                    onQueryChange = browse::onQueryChange,
                                    onSearch = browse::search,
                                    onPlayResult = { tracks, index -> playQueue(tracks, index) },
                                    tab = tab.value,
                                    onTabChange = { next ->
                                        tab.value = next
                                        persistSettings(accountController.settings)
                                    },
                                    queue = queue.value,
                                    onPlayQueueItem = { index -> playQueue(queue.value, index) },
                                    volume = volume.intValue,
                                    onVolumeChange = {
                                        volume.intValue = it
                                        control.setVolume(it)
                                        persistSettings(accountController.settings)
                                    },
                                    library = accountController.libraryState,
                                    accountName = accountDisplayName(accountController.account),
                                    onOpenAccount = {
                                        playlistDetail.close()
                                        showAccount.value = true
                                    },
                                    onOpenSettings = { showSettings.value = true },
                                    onRefreshLibrary = accountController::refreshLibrary,
                                    playlistDetail = playlistDetail.state,
                                    onOpenPlaylist = playlistDetail::open,
                                    onClosePlaylist = playlistDetail::close,
                                    onRetryPlaylist = playlistDetail::retry,
                                    onPlayAllPlaylist = { tracks -> playQueue(tracks, 0) },
                                    onEnqueuePlaylist = { tracks -> enqueueTracks(tracks) },
                                    onPlayPlaylistTrack = { tracks, index -> playQueue(tracks, index) },
                                    librarySort = PlaylistSortKey.fromStorage(settings.librarySort),
                                    librarySortDescending = settings.librarySortDescending,
                                    onLibrarySortChange = { key, descending ->
                                        persistSettings(
                                            accountController.settings.copy(
                                                librarySort = key.storageKey,
                                                librarySortDescending = descending,
                                            ),
                                        )
                                    },
                                    trackSort = TrackSortKey.fromStorage(settings.trackSort),
                                    trackSortDescending = settings.trackSortDescending,
                                    onTrackSortChange = { key, descending ->
                                        persistSettings(
                                            accountController.settings.copy(
                                                trackSort = key.storageKey,
                                                trackSortDescending = descending,
                                            ),
                                        )
                                    },
                                    searchSort = TrackSortKey.fromStorage(settings.searchSort),
                                    searchSortDescending = settings.searchSortDescending,
                                    onSearchSortChange = { key, descending ->
                                        persistSettings(
                                            accountController.settings.copy(
                                                searchSort = key.storageKey,
                                                searchSortDescending = descending,
                                            ),
                                        )
                                    },
                                    compactRows = settings.compactRows,
                                )
                            }
                        }
                    } else {
                        MissingVlc(opened.exceptionOrNull()?.message ?: "VLC could not be started.")
                    }
                }

                // Inside the theme: an AlertDialog composed next to it would use Compose's default
                // scheme and appear in the wrong colours.
                if (showSettings.value) {
                    SettingsDialog(
                        settings = accountController.settings,
                        accountName = accountDisplayName(accountController.account),
                        onSettingsChange = { next -> persistSettings(next) },
                        onOpenAccount = {
                            showSettings.value = false
                            showAccount.value = true
                        },
                        onDismiss = { showSettings.value = false },
                    )
                }
            }
        }

        if (control != null && traySupported) {
            Tray(
                icon = TrayIconPainter,
                state = rememberTrayState(),
                tooltip = "ArchiveTune",
                onAction = showWindow,
                menu = {
                    Item("Show ArchiveTune", onClick = showWindow)
                    Separator()
                    Item(
                        text = playPauseLabel(state.value?.playing == true),
                        onClick = {
                            if (state.value?.playing == true) control.pause() else control.resume()
                        },
                    )
                    Item("Next", onClick = control::skipNext)
                    Item("Previous", onClick = control::skipPrevious)
                    Separator()
                    Item("Quit", onClick = { exitApplication() })
                },
            )
        }
    }
}

private const val STATE_POLL_MS = 400L
private const val DURATION_POLL_MS = 700L
