/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.desktop.lyrics.LYRICS_OFFSET_STEP_MS
import moe.rukamori.archivetune.desktop.lyrics.LyricsMatch
import moe.rukamori.archivetune.desktop.lyrics.LyricsSearchState
import moe.rukamori.archivetune.desktop.lyrics.LyricsUiState
import moe.rukamori.archivetune.desktop.lyrics.currentLineIndex
import moe.rukamori.archivetune.desktop.lyrics.shiftLyricsOffset

/**
 * Rows are a fixed height so the auto-scroll can centre the current line without measuring. Tall
 * enough for the romanized reading when there is one, so the two-line rows and the one-line rows
 * still scroll by the same amount.
 */
private val LINE_HEIGHT = 60.dp

/** Space above the first line and below the last, so either end can still reach the middle. */
private val LIST_PADDING = 24.dp

/**
 * Lyrics for the current track, the line being sung kept in the middle of the pane.
 *
 * The pane follows [positionMs] the same way the phone's lyrics screen follows its player. Clicking
 * a line seeks there — the one gesture worth having here, because finding a chorus by dragging the
 * transport slider is guesswork against a list of words that already names the moment.
 *
 * The search bar is always present: a stream title and a lyrics database title disagree often
 * enough ("… (Remix)", "… feat. …") that recovering from a miss should not require changing tabs.
 */
@Composable
fun LyricsContent(
    lyrics: LyricsUiState,
    positionMs: Long,
    onRetry: () -> Unit,
    onSeek: (Long) -> Unit,
    searchState: LyricsSearchState = LyricsSearchState.Idle,
    /** Ready-to-edit text for the search box: the playing song, the usual case for a miss. */
    searchSeed: String = "",
    onSearch: (String) -> Unit = {},
    onOpenMatch: (LyricsMatch) -> Unit = {},
    onCloseSearch: () -> Unit = {},
    /** Milliseconds the provider's timing is shifted by; see [shiftLyricsOffset]. */
    offsetMs: Long = 0L,
    onOffsetChange: (Long) -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxSize()) {
        LyricsSearchBar(seed = searchSeed, onSearch = onSearch)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val searching = searchState) {
                LyricsSearchState.Idle -> LyricsBody(lyrics, positionMs, onRetry, onSeek, offsetMs, onOffsetChange)
                is LyricsSearchState.Searching ->
                    CenteredPaneMessage {
                        CircularProgressIndicator()
                        Text(
                            text = "Searching every provider for \"${searching.query}\"…",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                is LyricsSearchState.Results ->
                    LyricsSearchResults(
                        state = searching,
                        onOpenMatch = onOpenMatch,
                        onClose = onCloseSearch,
                    )
            }
        }
    }
}

@Composable
private fun LyricsSearchBar(
    seed: String,
    onSearch: (String) -> Unit,
) {
    // Reseeded when the track changes, so the box describes what is playing until the user edits it.
    var query by remember(seed) { mutableStateOf(seed) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier =
                Modifier
                    .weight(1f)
                    // Enter searches; the button stays because a text field that needs a keyboard
                    // shortcut is not discoverable.
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && event.key == Key.Enter) {
                            onSearch(query)
                            true
                        } else {
                            false
                        }
                    },
            placeholder = { Text("Search lyrics by song or artist") },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium,
        )
        TextButton(onClick = { onSearch(query) }, enabled = query.isNotBlank()) {
            Text("Search")
        }
    }
}

@Composable
private fun LyricsSearchResults(
    state: LyricsSearchState.Results,
    onOpenMatch: (LyricsMatch) -> Unit,
    onClose: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${state.matches.size} result(s) for \"${state.query}\"",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onClose) { Text("Back") }
        }
        if (state.matches.isEmpty()) {
            CenteredPaneMessage {
                Text("No provider had lyrics for that search", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Try the song title without the remix or feature suffix.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                items(state.matches) { match ->
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { onOpenMatch(match) }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(match.title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${match.artist.ifBlank { "Unknown artist" }} · ${match.lines.size} lines",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = "from ${match.provider.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsBody(
    lyrics: LyricsUiState,
    positionMs: Long,
    onRetry: () -> Unit,
    onSeek: (Long) -> Unit,
    offsetMs: Long,
    onOffsetChange: (Long) -> Unit,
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
                    text = "None of the selected provider's fallbacks had a match. Search for the song instead.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.heightIn(min = 4.dp))
                TextButton(onClick = onRetry) { Text("Try again") }
            }

        is LyricsUiState.Loaded -> {
            val lines = state.lines
            val current = currentLineIndex(lines, positionMs, offsetMs)
            val listState = rememberLazyListState()
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "from ${state.provider.label}",
                        style = MaterialTheme.typography.labelSmall,
                        // Not the primary colour: the sung line is the only thing that should be
                        // painted in it, and a caption in the same colour reads as a second
                        // highlight (it also confused the render test that measures the band).
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    when {
                        state.romanizing ->
                            Text(
                                text = "Romanizing…",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                        state.romanizationError != null ->
                            Text(
                                text = state.romanizationError,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                    }
                }
                // Under the provider caption rather than in Settings: the drift is only audible
                // while the song is playing, so the control belongs where the words are.
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Lyrics offset",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                    // Muted, not primary: the sung line is the only thing in the pane painted in
                    // the highlight colour, and a control in it reads as a second highlighted line.
                    val offsetColors =
                        ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(
                        onClick = { onOffsetChange(shiftLyricsOffset(offsetMs, -LYRICS_OFFSET_STEP_MS)) },
                        colors = offsetColors,
                    ) { Text("−50ms") }
                    Text(
                        text = offsetLabel(offsetMs),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (offsetMs == 0L) FontWeight.Normal else FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = { onOffsetChange(shiftLyricsOffset(offsetMs, LYRICS_OFFSET_STEP_MS)) },
                        colors = offsetColors,
                    ) { Text("+50ms") }
                }
                BoxWithConstraints(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    val center = with(LocalDensity.current) { (maxHeight / 2).toPx() }
                    val rowPx = with(LocalDensity.current) { LINE_HEIGHT.toPx() }
                    val paddingPx = with(LocalDensity.current) { LIST_PADDING.toPx() }
                    LaunchedEffect(current) {
                        if (current >= 0) {
                            // One scroll, not two. Animating the line to the top and then animating
                            // back by half a viewport made every line change fly up past its place
                            // and settle again; the centring offset belongs in the same scroll so
                            // the list moves there in one motion. The top content padding is added
                            // back because the list measures from below it, which otherwise parks
                            // the line under the middle of the pane by exactly that padding.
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
                            val romanized = state.romanized?.getOrNull(index)?.takeIf { it.isNotBlank() }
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
                                        // Clickable before the padding, so the hit area includes the
                                        // gap between lines rather than a text-height strip.
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable(enabled = line.atMs >= 0) {
                                            // The offset is part of the timing, so the seek lands
                                            // where the line is drawn rather than where the
                                            // provider put it.
                                            onSeek((line.atMs + offsetMs).coerceAtLeast(0L))
                                        }
                                        .heightIn(min = LINE_HEIGHT)
                                        .padding(horizontal = 48.dp, vertical = 6.dp),
                            )
                            if (romanized != null && romanized != line.text) {
                                Text(
                                    text = romanized,
                                    style = MaterialTheme.typography.bodySmall,
                                    color =
                                        if (isCurrent) {
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
                                        },
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 48.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Signed milliseconds, so the direction of the shift is readable without the button labels.
 *
 * Not in seconds: at 50 ms a press, whole seconds would read "0s" for the first twenty presses and
 * the label would look like the control is doing nothing.
 */
private fun offsetLabel(offsetMs: Long): String =
    when {
        offsetMs > 0 -> "+${offsetMs}ms"
        offsetMs < 0 -> "${offsetMs}ms"
        else -> "0ms"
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
