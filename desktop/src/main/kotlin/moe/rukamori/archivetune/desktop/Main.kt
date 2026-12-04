/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import moe.rukamori.archivetune.desktop.browse.BrowseController
import moe.rukamori.archivetune.desktop.browse.SearchRepository
import moe.rukamori.archivetune.desktop.player.openVlcPlayer
import moe.rukamori.archivetune.desktop.stream.InnerTubeStreamResolver
import moe.rukamori.archivetune.desktop.ui.ArchiveTuneTheme
import moe.rukamori.archivetune.desktop.ui.CloseAction
import moe.rukamori.archivetune.desktop.ui.DesktopApp
import moe.rukamori.archivetune.desktop.ui.DesktopTab
import moe.rukamori.archivetune.desktop.ui.MissingVlc
import moe.rukamori.archivetune.desktop.ui.TrayIconPainter
import moe.rukamori.archivetune.desktop.ui.chooseAudioFiles
import moe.rukamori.archivetune.desktop.ui.closeAction
import moe.rukamori.archivetune.desktop.ui.filesToTracks
import moe.rukamori.archivetune.desktop.ui.playPauseLabel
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

        // One entry point for "play this list from here", so the queue the UI shows can never
        // disagree with the queue the engine walks.
        val playQueue: (List<TrackRef>, Int) -> Unit = { tracks, index ->
            val player = control
            if (player != null && tracks.isNotEmpty()) {
                queue.value = tracks
                player.playQueue(tracks = tracks, index = index, positionMs = 0L, title = null)
            }
        }
        val windowRef = remember { mutableStateOf<ComposeWindow?>(null) }
        // Search lives at application scope for the same reason playback state does: the window
        // can be hidden to the tray and shown again, and the results should still be there.
        val scope = rememberCoroutineScope()
        val browse = remember { BrowseController(SearchRepository(), scope) }
        val traySupported =
            remember {
                // Headless sessions have no tray; isSupported() reports false rather than throwing
                // there, but the runCatching keeps an exotic AWT failure from killing startup.
                runCatching { SystemTray.isSupported() }.getOrDefault(false)
            }

        if (control != null) {
            LaunchedEffect(control) {
                // The engine is the source of truth for volume at startup; after that the slider
                // is, because nothing else changes it.
                volume.intValue = control.volume()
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

            ArchiveTuneTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (control != null) {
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
                            onPlayResult = { index -> playQueue(browse.state.results, index) },
                            tab = tab.value,
                            onTabChange = { tab.value = it },
                            queue = queue.value,
                            onPlayQueueItem = { index -> playQueue(queue.value, index) },
                            volume = volume.intValue,
                            onVolumeChange = {
                                volume.intValue = it
                                control.setVolume(it)
                            },
                        )
                    } else {
                        MissingVlc(opened.exceptionOrNull()?.message ?: "VLC could not be started.")
                    }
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
