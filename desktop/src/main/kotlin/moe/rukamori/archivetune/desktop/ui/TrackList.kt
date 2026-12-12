/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import kotlin.math.abs
import kotlin.math.roundToInt

/** How far a row has to travel before letting go runs its action rather than springing back. */
private val SwipeTrigger = 72.dp

/** How far a row can be dragged, so it never uncovers more than the hint it is revealing. */
private val SwipeMax = 168.dp

/**
 * The two actions a horizontal swipe offers on a track row.
 *
 * [reversed] is the user's setting rather than a third action: some people read "swipe towards the
 * queue" as right, others as left, and the only thing that changes is which side runs which.
 */
data class TrackSwipeActions(
    val addToQueue: (TrackRef) -> Unit,
    val playNext: (TrackRef) -> Unit,
    val reversed: Boolean = false,
)

private data class SwipeAction(
    val label: String,
    val icon: ImageVector,
    val run: () -> Unit,
)

/**
 * A clickable track list, used for both search results and the queue.
 *
 * Clicking a row plays from that index rather than replacing the queue with one track: playing a
 * result and then having Next do nothing is the behaviour nobody wants.
 */
@Composable
fun TrackList(
    tracks: List<TrackRef>,
    onPlay: (Int) -> Unit,
    modifier: Modifier = Modifier,
    nowPlayingId: String? = null,
    compact: Boolean = false,
    swipeActions: TrackSwipeActions? = null,
    /** Null hides the row's download arrow; nothing to save without a network or a video id. */
    onDownload: ((TrackRef) -> Unit)? = null,
) {
    LazyColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else 2.dp)) {
        itemsIndexed(tracks) { index, track ->
            val isCurrent = nowPlayingId != null && track.id == nowPlayingId
            val open: () -> Unit = { onPlay(index) }
            if (swipeActions == null) {
                val download = onDownload?.let { save -> { save(track) } }
                TrackRow(track, isCurrent, compact, Modifier.clickable(onClick = open), download)
            } else {
                val addToQueue = SwipeAction("Add to queue", Icons.AutoMirrored.Rounded.QueueMusic) { swipeActions.addToQueue(track) }
                val playNext = SwipeAction("Play next", Icons.Rounded.SkipNext) { swipeActions.playNext(track) }
                SwipeRow(
                    start = if (swipeActions.reversed) playNext else addToQueue,
                    end = if (swipeActions.reversed) addToQueue else playNext,
                ) {
                    TrackRow(
                        track = track,
                        isCurrent = isCurrent,
                        compact = compact,
                        onDownload = onDownload?.let { save -> { save(track) } },
                        // Opaque, or the revealed hint shows through the row that is sliding over it.
                        modifier =
                            Modifier
                                .background(MaterialTheme.colorScheme.surface)
                                .pointerInput(track.id) { detectTapGestures { open() } },
                    )
                }
            }
        }
    }
}

@Composable
private fun TrackRow(
    track: TrackRef,
    isCurrent: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
    onDownload: (() -> Unit)? = null,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = if (compact) 4.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The marker replaces the row's left padding with an icon of the same width, so
        // titles do not jump sideways when playback moves to another track.
        TrackArtwork(url = track.thumbnail, size = if (compact) 28.dp else 40.dp)
        Spacer(Modifier.width(12.dp))
        Box(modifier = Modifier.width(24.dp)) {
            if (isCurrent) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = "Now playing",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyLarge,
                color =
                    if (isCurrent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (track.artist.isNotBlank()) {
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        if (track.durationMs > 0L) {
            Text(
                text = formatTime(track.durationMs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onDownload != null) {
            IconButton(onClick = onDownload, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = "Download",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Holds [start]/[end] hints behind a sliding row and runs whichever one the drag passed.
 *
 * The drag detector sits on the ancestor and the tap detector on the row, so Compose's gesture
 * arbitration settles the two: the drag consumes the moves that turn a tap into a swipe, which is
 * what cancels the tap instead of playing the track *and* queueing it.
 */
@Composable
private fun SwipeRow(
    start: SwipeAction,
    end: SwipeAction,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    val density = LocalDensity.current
    val trigger = with(density) { SwipeTrigger.toPx() }
    val max = with(density) { SwipeMax.toPx() }

    val settle: () -> Unit = {
        val travelled = offset.value
        val action = if (travelled > trigger) start else if (travelled < -trigger) end else null
        scope.launch {
            action?.run()
            offset.animateTo(0f)
        }
    }

    Box(
        modifier =
            Modifier
                .pointerInput(start, end) {
                    detectHorizontalDragGestures(
                        onDragEnd = { settle() },
                        onDragCancel = { scope.launch { offset.animateTo(0f) } },
                    ) { change, dragAmount ->
                        change.consume()
                        scope.launch { offset.snapTo((offset.value + dragAmount).coerceIn(-max, max)) }
                    }
                },
    ) {
        SwipeHint(start, Alignment.CenterStart, offset)
        SwipeHint(end, Alignment.CenterEnd, offset)
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(offset.value.roundToInt(), 0) },
        ) { content() }
    }
}

/** Fades in as the row uncovers it, and reads the animation only in the draw phase. */
@Composable
private fun BoxScope.SwipeHint(
    action: SwipeAction,
    alignment: Alignment,
    offset: Animatable<Float, *>,
) {
    val density = LocalDensity.current
    val trigger = with(density) { SwipeTrigger.toPx() }
    Row(
        modifier =
            Modifier
                .align(alignment)
                .padding(horizontal = 20.dp)
                .graphicsLayer { alpha = (abs(offset.value) / trigger).coerceIn(0f, 1f) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = action.icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = action.label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}
