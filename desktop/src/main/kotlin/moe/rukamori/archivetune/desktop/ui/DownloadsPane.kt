/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.desktop.download.DownloadEntry
import moe.rukamori.archivetune.desktop.download.DownloadPhase
import moe.rukamori.archivetune.desktop.download.isLocalSource
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import java.awt.Desktop
import java.io.File
import javax.swing.JFileChooser

/**
 * Songs saved to disk, with their cover art and tags.
 *
 * A download is a file the user keeps, so this pane is mostly about telling them where it went and
 * how far along it is — the queue of *future* downloads is the same list, which is why a click on a
 * row elsewhere lands here immediately instead of only when the fetch is done.
 */
@Composable
fun DownloadsContent(
    entries: List<DownloadEntry>,
    folder: String,
    nowPlaying: TrackRef?,
    onDownloadNowPlaying: () -> Unit,
    onChooseFolder: () -> Unit,
    onOpenFolder: () -> Unit,
    onClearDownloads: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // Two rows on purpose: four buttons beside a headline do not fit the minimum window, and a
        // clipped "Change folder" button is worse than one more line.
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp, top = 16.dp, end = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Downloads",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(
                onClick = onDownloadNowPlaying,
                enabled = nowPlaying != null && !isLocalSource(nowPlaying.id),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Download what's playing")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 24.dp, top = 6.dp, end = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "Saving to $folder",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onOpenFolder) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open folder")
            }
            OutlinedButton(onClick = onChooseFolder) { Text("Change folder…") }
            TextButton(onClick = onClearDownloads, enabled = entries.any { it.phase.finished }) {
                Text("Clear finished")
            }
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.padding(top = 12.dp),
        )

        if (entries.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))
                Text("Nothing downloaded yet", style = MaterialTheme.typography.titleMedium)
                Text(
                    text =
                        "Press the download arrow on any song, Download all on a playlist, or the " +
                            "button above for the song that is playing. Each file gets its cover art and " +
                            "title, artist and album tags.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 460.dp).padding(top = 6.dp),
                )
            }
            return
        }

        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp)) {
            items(entries, key = { it.track.id }) { entry -> DownloadRow(entry) }
        }
    }
}

@Composable
private fun DownloadRow(entry: DownloadEntry) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackArtwork(url = entry.track.thumbnail, size = 40.dp)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.track.title.ifBlank { "Unknown title" },
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text =
                    listOfNotNull(
                        entry.track.artist.takeIf { it.isNotBlank() },
                        statusLine(entry).takeIf { it.isNotBlank() },
                    ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color =
                    when (entry.phase) {
                        DownloadPhase.Failed -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (entry.phase == DownloadPhase.Downloading) {
                Spacer(Modifier.height(6.dp))
                // Determinate only with a length the server actually stated; otherwise the bar
                // moves without claiming a position it does not know. Capped as well, because a bar
                // spanning a maximised window reads as a property of the pane, not of the row.
                if (entry.progress >= 0f) {
                    LinearProgressIndicator(
                        progress = { entry.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth())
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        when (entry.phase) {
            DownloadPhase.Queued,
            DownloadPhase.Downloading,
            DownloadPhase.Tagging,
            ->
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)

            DownloadPhase.Done -> Text("Saved", style = MaterialTheme.typography.labelMedium)
            DownloadPhase.Failed ->
                Text(
                    text = "Failed",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
        }
    }
}

private val DownloadPhase.finished: Boolean
    get() = this == DownloadPhase.Done || this == DownloadPhase.Failed

private fun statusLine(entry: DownloadEntry): String =
    when (entry.phase) {
        DownloadPhase.Queued -> "Waiting…"
        DownloadPhase.Downloading ->
            if (entry.progress >= 0f) "Downloading ${(entry.progress * 100).toInt()}%" else "Downloading…"

        DownloadPhase.Tagging -> "Writing tags…"
        // The status column already says Saved; repeating it here doubled the word on every
        // finished row. The file name is the useful thing to show instead.
        DownloadPhase.Done -> entry.message ?: entry.file?.name ?: ""
        DownloadPhase.Failed -> entry.message ?: "The download failed."
    }

/**
 * A folder picker.
 *
 * AWT's `FileDialog` has no directories-only mode, so this is Swing's; the runtime already carries
 * it because Compose Desktop is built on it.
 */
internal fun chooseDownloadFolder(current: String): File? {
    val start = current.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isDirectory }
    val chooser = JFileChooser(start ?: File(System.getProperty("user.home").orEmpty()))
    chooser.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
    chooser.dialogTitle = "Choose a download folder"
    return if (chooser.showDialog(null, "Choose") == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}

/** Opens the download folder in the file manager, creating it first so the click is never a no-op. */
internal fun openDownloadFolder(folder: File) {
    runCatching {
        folder.mkdirs()
        Desktop.getDesktop().open(folder)
    }
}
