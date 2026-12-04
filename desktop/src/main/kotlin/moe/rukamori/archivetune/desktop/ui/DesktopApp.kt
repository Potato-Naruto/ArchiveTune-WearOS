/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.desktop.browse.BrowseUiState
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import kotlin.math.roundToInt

/** Which pane the middle of the window shows. Hoisted so the choice survives hide-to-tray. */
enum class DesktopTab {
    Search,
    Queue,
}

/**
 * The application surface: search on top, content in the middle, transport pinned to the bottom.
 *
 * A pure function of its inputs — no polling, no engine reference. The caller owns the poll (see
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
    browse: BrowseUiState = BrowseUiState(),
    onQueryChange: (String) -> Unit = {},
    onSearch: () -> Unit = {},
    onPlayResult: (Int) -> Unit = {},
    tab: DesktopTab = DesktopTab.Search,
    onTabChange: (DesktopTab) -> Unit = {},
    queue: List<TrackRef> = emptyList(),
    onPlayQueueItem: (Int) -> Unit = {},
    volume: Int = 80,
    onVolumeChange: (Int) -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize()) {
        TopBar(
            browse = browse,
            onQueryChange = onQueryChange,
            onSearch = onSearch,
            onOpenFiles = onOpenFiles,
        )
        Tabs(tab = tab, onTabChange = onTabChange, queueSize = queue.size)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                DesktopTab.Search ->
                    BrowseContent(
                        browse = browse,
                        nowPlayingId = state?.track?.id,
                        onPlayResult = onPlayResult,
                        onRetry = onSearch,
                    )

                DesktopTab.Queue ->
                    QueueContent(
                        queue = queue,
                        currentIndex = state?.index ?: -1,
                        nowPlayingId = state?.track?.id,
                        onPlayQueueItem = onPlayQueueItem,
                    )
            }
        }

        NowPlayingBar(
            state = state,
            durationMs = durationMs,
            resolveError = resolveError,
            volume = volume,
            onVolumeChange = onVolumeChange,
            onSeek = onSeek,
            onPrevious = onPrevious,
            onNext = onNext,
            onPlayPause = onPlayPause,
        )
    }
}

@Composable
private fun TopBar(
    browse: BrowseUiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onOpenFiles: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "ArchiveTune",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        SearchField(
            query = browse.query,
            onQueryChange = onQueryChange,
            onSearch = onSearch,
            enabled = !browse.searching,
            modifier = Modifier.widthIn(min = 240.dp, max = 420.dp).width(360.dp),
        )
        Spacer(Modifier.width(12.dp))
        TextButton(onClick = onOpenFiles) {
            Icon(Icons.Rounded.FolderOpen, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Open files…")
        }
    }
}

@Composable
private fun Tabs(
    tab: DesktopTab,
    onTabChange: (DesktopTab) -> Unit,
    queueSize: Int,
) {
    TabRow(
        selectedTabIndex = tab.ordinal,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Tab(
            selected = tab == DesktopTab.Search,
            onClick = { onTabChange(DesktopTab.Search) },
            text = { Text("Search") },
        )
        Tab(
            selected = tab == DesktopTab.Queue,
            onClick = { onTabChange(DesktopTab.Queue) },
            text = { Text(if (queueSize > 0) "Queue ($queueSize)" else "Queue") },
        )
    }
}

@Composable
private fun BrowseContent(
    browse: BrowseUiState,
    nowPlayingId: String?,
    onPlayResult: (Int) -> Unit,
    onRetry: () -> Unit,
) {
    when {
        browse.searching && browse.results.isEmpty() -> CenteredMessage {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text("Searching…", style = MaterialTheme.typography.bodyMedium)
        }

        browse.error != null -> CenteredMessage {
            Text(
                text = "Search failed",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = browse.error,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRetry) { Text("Try again") }
        }

        browse.results.isNotEmpty() -> Column(modifier = Modifier.fillMaxSize()) {
            // Re-searching keeps the previous list on screen; a thin bar says work is happening
            // without replacing results the user may still be reading.
            if (browse.searching) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Text(
                text = songCountLabel(browse.results.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, top = 12.dp, bottom = 4.dp),
            )
            TrackList(
                tracks = browse.results,
                onPlay = onPlayResult,
                nowPlayingId = nowPlayingId,
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }

        browse.hasSearched -> CenteredMessage {
            Icon(
                imageVector = Icons.Rounded.SearchOff,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Text("No songs found", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Nothing matched “${browse.searchedQuery}”.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        else -> CenteredMessage {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(16.dp))
            Text("Search YouTube Music", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "Type a song, artist or album above. You can also open audio files from this computer.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
    }
}

@Composable
private fun QueueContent(
    queue: List<TrackRef>,
    currentIndex: Int,
    nowPlayingId: String?,
    onPlayQueueItem: (Int) -> Unit,
) {
    if (queue.isEmpty()) {
        CenteredMessage {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Text("Nothing queued yet", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Play a search result and the songs around it become the queue.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        val position = if (currentIndex in queue.indices) " · ${currentIndex + 1} of ${queue.size}" else ""
        Text(
            text = songCountLabel(queue.size) + position,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, top = 12.dp, bottom = 4.dp),
        )
        TrackList(
            tracks = queue,
            onPlay = onPlayQueueItem,
            nowPlayingId = nowPlayingId,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}

@Composable
private fun CenteredMessage(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        content()
    }
}

/**
 * The transport bar.
 *
 * It stays visible with nothing playing rather than appearing on first play: a control surface
 * that materialises out of nowhere moves everything above it, and the disabled slider is an
 * honest "there is nothing to seek yet".
 */
@Composable
private fun NowPlayingBar(
    state: DeviceState?,
    durationMs: Long,
    resolveError: String?,
    volume: Int,
    onVolumeChange: (Int) -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPlayPause: () -> Unit,
) {
    val playing = state?.playing == true
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TrackArtwork(url = state?.track?.thumbnail, size = 48.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state?.track?.title ?: "Nothing playing",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val artist = state?.track?.artist.orEmpty()
                    if (artist.isNotBlank()) {
                        Text(
                            text = artist,
                            style = MaterialTheme.typography.bodySmall,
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
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TransportButtons(
                    playing = playing,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onPlayPause = onPlayPause,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatTime(state?.positionMs ?: 0L),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(48.dp),
                )
                // Disabled rather than hidden while the length is unknown: a slider that silently
                // does nothing is worse than one that shows it cannot act yet.
                Slider(
                    value = (state?.positionMs ?: 0L).coerceIn(0L, maxOf(durationMs, 1L)).toFloat(),
                    onValueChange = { onSeek(it.toLong()) },
                    valueRange = 0f..maxOf(durationMs, 1L).toFloat(),
                    enabled = durationMs > 0L,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
                Text(
                    text = formatTime(durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.width(48.dp),
                )
                Spacer(Modifier.width(12.dp))
                IconButton(onClick = { onVolumeChange(if (volume > 0) 0 else MUTE_RESTORE) }) {
                    Icon(
                        imageVector = volumeIcon(volume),
                        contentDescription = if (volume > 0) "Mute" else "Unmute",
                    )
                }
                Slider(
                    value = volume.coerceIn(0, 100).toFloat(),
                    onValueChange = { onVolumeChange(it.roundToInt()) },
                    valueRange = 0f..100f,
                    modifier = Modifier.width(110.dp),
                )
            }
        }
    }
}

@Composable
private fun TransportButtons(
    playing: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPlayPause: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(onClick = onPrevious) {
            Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous")
        }
        FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (playing) "Pause" else "Play",
            )
        }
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

/** Which speaker glyph matches [volume], so the icon itself says where the slider is. */
internal fun volumeIcon(volume: Int): androidx.compose.ui.graphics.vector.ImageVector =
    when {
        volume <= 0 -> Icons.Rounded.VolumeOff
        volume < 50 -> Icons.Rounded.VolumeDown
        else -> Icons.Rounded.VolumeUp
    }

/**
 * "1 song" rather than "1 songs". The list is the only thing on screen, so a wrong plural is the
 * kind of detail that makes an app read as unfinished.
 */
internal fun songCountLabel(count: Int): String = if (count == 1) "1 song" else "$count songs"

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

private const val MUTE_RESTORE = 80

private val AUDIO_EXTENSIONS = setOf("mp3", "flac", "m4a", "aac", "opus", "ogg", "wav", "webm")
