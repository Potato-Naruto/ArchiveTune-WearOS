/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/**
 * The milestone-1 surface: open local files, play them, drive them.
 *
 * A pure function of [state] — no polling, no engine reference. The caller owns the poll (see
 * `Main`), which keeps this composable renderable off-screen for layout verification and stops a
 * second copy of "is it playing" from drifting away from the engine's answer.
 */
@Composable
fun DesktopApp(
    state: DeviceState?,
    durationMs: Long,
    onOpenFiles: () -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPlayPause: () -> Unit,
    resolveError: String? = null,
) {
    Column(modifier = Modifier.fillMaxSize().padding(24.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "ArchiveTune",
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onOpenFiles) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Open files…")
            }
        }

        Spacer(Modifier.weight(1f))

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = state?.track?.title ?: "Nothing playing",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val artist = state?.track?.artist.orEmpty()
            if (artist.isNotBlank()) {
                Text(
                    text = artist,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (resolveError != null) {
                Text(
                    text = resolveError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }

        Spacer(Modifier.weight(1f))

        Transport(
            playing = state?.playing == true,
            positionMs = state?.positionMs ?: 0L,
            durationMs = durationMs,
            onSeek = onSeek,
            onPrevious = onPrevious,
            onNext = onNext,
            onPlayPause = onPlayPause,
        )
    }
}

@Composable
private fun Transport(
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPlayPause: () -> Unit,
) {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(formatTime(positionMs), style = MaterialTheme.typography.labelMedium)
        // Disabled rather than hidden while the length is unknown: a slider that silently does
        // nothing is worse than one that shows it cannot act yet.
        Slider(
            value = positionMs.coerceIn(0L, maxOf(durationMs, 1L)).toFloat(),
            onValueChange = { onSeek(it.toLong()) },
            valueRange = 0f..maxOf(durationMs, 1L).toFloat(),
            enabled = durationMs > 0L,
            modifier = Modifier.weight(1f),
        )
        Text(formatTime(durationMs), style = MaterialTheme.typography.labelMedium)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        IconButton(onClick = onPrevious) {
            Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous")
        }
        Spacer(Modifier.width(12.dp))
        FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(56.dp)) {
            Icon(
                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (playing) "Pause" else "Play",
            )
        }
        Spacer(Modifier.width(12.dp))
        IconButton(onClick = onNext) {
            Icon(Icons.Rounded.SkipNext, contentDescription = "Next")
        }
    }
}

@Composable
fun MissingVlc(message: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Audio is unavailable", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

internal fun filesToTracks(files: List<File>): List<TrackRef> =
    files.map { file ->
        TrackRef(
            id = file.absolutePath,
            title = file.nameWithoutExtension,
            artist = "",
            // Unknown until the engine opens it; the slider stays disabled rather than lying.
            durationMs = 0L,
        )
    }

internal fun formatTime(ms: Long): String {
    // Clamped because libvlc reports a small negative time before the media is open.
    val totalSeconds = (ms / 1_000).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val seconds = totalSeconds % 60
    // A third field only past the hour: "120:00" is not a time anyone reads as a time.
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

internal fun chooseAudioFiles(): List<File> {
    val dialog = FileDialog(null as Frame?, "Open audio files", FileDialog.LOAD)
    dialog.isMultipleMode = true
    dialog.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS }
    dialog.isVisible = true
    return dialog.files?.toList().orEmpty()
}

private val AUDIO_EXTENSIONS = setOf("mp3", "flac", "m4a", "aac", "opus", "ogg", "wav", "webm")
