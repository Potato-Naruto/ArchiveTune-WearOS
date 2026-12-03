/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.desktop.player.openVlcPlayer
import moe.rukamori.archivetune.desktop.ui.DesktopApp
import moe.rukamori.archivetune.desktop.ui.MissingVlc
import moe.rukamori.archivetune.desktop.ui.chooseAudioFiles
import moe.rukamori.archivetune.desktop.ui.filesToTracks
import moe.rukamori.archivetune.devicesync.session.DeviceState
import java.awt.Dimension

fun main() {
    // Opened before the window exists so a missing VLC becomes a message in the window rather
    // than a stack trace on the way up. The engine is released when the window's content leaves.
    val opened = openVlcPlayer()

    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "ArchiveTune",
            state = rememberWindowState(size = DpSize(1280.dp, 800.dp)),
        ) {
            // rememberWindowState sets the initial size only; the floor has to be set on the frame.
            LaunchedEffect(Unit) { window.minimumSize = Dimension(900, 600) }
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val control = opened.getOrNull()
                    if (control != null) {
                        DisposableEffect(control) {
                            onDispose { control.close() }
                        }
                        // Polling lives here, not in the UI: the composable stays a pure function
                        // of state, which is what makes it renderable off-screen for testing.
                        val state by
                            produceState<DeviceState?>(null, control) {
                                while (true) {
                                    value = control.currentState()
                                    delay(STATE_POLL_MS)
                                }
                            }
                        val duration by
                            produceState(0L, control) {
                                while (true) {
                                    value = control.durationMs()
                                    delay(DURATION_POLL_MS)
                                }
                            }
                        DesktopApp(
                            state = state,
                            durationMs = duration,
                            onOpenFiles = {
                                val files = chooseAudioFiles()
                                if (files.isNotEmpty()) {
                                    control.playQueue(
                                        tracks = filesToTracks(files),
                                        index = 0,
                                        positionMs = 0L,
                                        title = null,
                                    )
                                }
                            },
                            onSeek = control::seekTo,
                            onPrevious = control::skipPrevious,
                            onNext = control::skipNext,
                            onPlayPause = {
                                if (state?.playing == true) control.pause() else control.resume()
                            },
                        )
                    } else {
                        MissingVlc(opened.exceptionOrNull()?.message ?: "VLC could not be started.")
                    }
                }
            }
        }
    }
}

private const val STATE_POLL_MS = 400L
private const val DURATION_POLL_MS = 700L
