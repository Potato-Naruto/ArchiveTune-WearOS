/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.desktop.lyrics.LyricsUiState
import moe.rukamori.archivetune.desktop.lyrics.currentLineIndex

/** Rows are a fixed height so the auto-scroll can centre the current line without measuring. */
private val LINE_HEIGHT = 40.dp

/** Space above the first line and below the last, so either end can still reach the middle. */
private val LIST_PADDING = 24.dp

/**
 * Lyrics for the current track, the line being sung kept in the middle of the pane.
 *
 * The pane follows [positionMs] the same way the phone's lyrics screen follows its player. Clicking
 * a line seeks there — the one gesture worth having here, because finding a chorus by dragging the
 * transport slider is guesswork against a list of words that already names the moment.
 */
@Composable
fun LyricsContent(
    lyrics: LyricsUiState,
    positionMs: Long,
    onRetry: () -> Unit,
    onSeek: (Long) -> Unit,
) {
    when (val state = lyrics) {
        LyricsUiState.Idle ->
            CenteredPaneMessage {
                Text("Nothing playing", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Play a song and its lyrics appear here, synced to the music.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }

        LyricsUiState.Loading ->
            CenteredPaneMessage {
                CircularProgressIndicator()
                Text("Looking for lyrics…", style = MaterialTheme.typography.bodyMedium)
            }

        LyricsUiState.None ->
            CenteredPaneMessage {
                Text("No lyrics for this song", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "LrcLib does not have a match for this track.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.heightIn(min = 4.dp))
                TextButton(onClick = onRetry) { Text("Try again") }
            }

        is LyricsUiState.Loaded -> {
            val lines = state.lines
            val current = currentLineIndex(lines, positionMs)
            val listState = rememberLazyListState()
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val center = with(LocalDensity.current) { (maxHeight / 2).toPx() }
                val rowPx = with(LocalDensity.current) { LINE_HEIGHT.toPx() }
                val paddingPx = with(LocalDensity.current) { LIST_PADDING.toPx() }
                LaunchedEffect(current) {
                    if (current >= 0) {
                        // One scroll, not two. Animating the line to the top and then animating
                        // back by half a viewport made every line change fly up past its place and
                        // settle again; the centring offset belongs in the same scroll so the list
                        // moves there in one motion. The top content padding is added back because
                        // the list measures from below it, which otherwise parks the line under the
                        // middle of the pane by exactly that padding.
                        val offset = rowPx / 2 - center + paddingPx
                        listState.animateScrollToItem(current, scrollOffset = offset.toInt())
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = LIST_PADDING),
                ) {
                    itemsIndexed(lines) { index, line ->
                        val isCurrent = index == current
                        Text(
                            text = line.text,
                            style =
                                if (isCurrent) {
                                    MaterialTheme.typography.titleLarge
                                } else {
                                    MaterialTheme.typography.titleMedium
                                },
                            fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                            color =
                                if (isCurrent) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                                },
                            textAlign = TextAlign.Center,
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    // Clickable before the padding, so the hit area includes the gap
                                    // between lines rather than a text-height strip in the middle.
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(enabled = line.atMs >= 0) { onSeek(line.atMs) }
                                    .heightIn(min = LINE_HEIGHT)
                                    .padding(horizontal = 48.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CenteredPaneMessage(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        content()
    }
}
