/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import coil3.compose.AsyncImage
import moe.rukamori.archivetune.devicesync.session.DeviceState

/** Card width; the window adds the margin that lets the transparent corners read as a shadow. */
private val CARD_WIDTH = 288.dp

private val CARD_MARGIN = 10.dp

private val COMPACT_WINDOW_SIZE = DpSize(CARD_WIDTH + CARD_MARGIN * 2, 390.dp)

private val CLOSE_DOT = Color(0xFFFF5F57)

/**
 * The window the app collapses into: a small floating card, not a shorter transport bar.
 *
 * Undecorated and transparent so the card itself is the window, the way the reference design is
 * drawn. It stays above other windows, because a player this small is meant to sit beside whatever
 * else is on screen, and it is not resizable: every control in it is sized for one square of cover.
 */
@Composable
fun CompactPlayerWindow(
    visible: Boolean,
    state: DeviceState?,
    durationMs: Long,
    mode: ThemeMode,
    seed: Color,
    stickers: StickerDensity = StickerDensity.Subtle,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    onExpand: () -> Unit,
) {
    Window(
        visible = visible,
        onCloseRequest = onClose,
        state = rememberWindowState(size = COMPACT_WINDOW_SIZE, position = WindowPosition(Alignment.BottomEnd)),
        title = "ArchiveTune",
        icon = TrayIconPainter,
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
    ) {
        // The same scheme as the full window: the popout is the app collapsed, not a separate
        // dark player that ignores the palette the user picked.
        ArchiveTuneTheme(mode = mode, seed = seed, stickers = stickers) {
            CompactPlayerCard(
                state = state,
                durationMs = durationMs,
                onPlayPause = onPlayPause,
                onPrevious = onPrevious,
                onNext = onNext,
                onClose = onClose,
                onExpand = onExpand,
                // Only an undecorated window needs a drag handle, and only the real window has
                // one to drag; the off-screen render passes the default stand-in.
                dragHandle = { modifier ->
                    WindowDraggableArea(modifier = modifier) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { DragDots() }
                    }
                },
            )
        }
    }
}

/**
 * The card's contents, without the window around it.
 *
 * Split out so the layout can be rendered and inspected off-screen: a `Window` cannot be composed
 * into `ImageComposeScene`, which is the only way this surface gets looked at without a screen.
 *
 * @param dragHandle the strip between the close dot and the expand button; the window makes it
 *   drag the window, the preview just draws the dots.
 */
@Composable
fun CompactPlayerCard(
    state: DeviceState?,
    durationMs: Long,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
    onExpand: () -> Unit,
    dragHandle: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier, contentAlignment = Alignment.Center) { DragDots() }
    },
) {
    val playing = state?.playing == true
    val track = state?.track
    val position = state?.positionMs ?: 0L
    val fraction = if (durationMs > 0L) (position.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    Column(
        modifier =
            Modifier
                .padding(CARD_MARGIN)
                .width(CARD_WIDTH)
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        // The title strip is the themed part of the card: same container the full window's bar
        // uses, so the popout reads as the same app at a smaller size.
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The close dot is the card's own traffic light: closing it brings the full window back
            // rather than quitting, which is what the expand button does too.
            Box(
                modifier =
                    Modifier
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(CLOSE_DOT)
                        .clickable(onClick = onClose),
            )
            dragHandle(Modifier.weight(1f).fillMaxHeight())
            IconButton(onClick = onExpand, modifier = Modifier.size(20.dp)) {
                Icon(
                    imageVector = Icons.Rounded.OpenInFull,
                    contentDescription = "Full player",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(13.dp),
                )
            }
        }

        Box(
            modifier =
                Modifier
                    .padding(horizontal = 10.dp)
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) {
            val artwork = track?.thumbnail
            if (!artwork.isNullOrBlank()) {
                AsyncImage(
                    model = artwork,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (LocalThemeSeed.current == CinnamorollSeed) {
                // The one empty surface in the app, so the mascot reads as decoration here rather
                // than as an overlay on somebody's album art.
                CinnamorollCoverStickers(Modifier.fillMaxSize())
                CinnamorollMascot(Modifier.fillMaxSize().padding(30.dp))
            } else {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(56.dp),
                )
            }
            Row(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(50))
                        // The controls sit on the cover in the reference; a scrim keeps them legible
                        // over a bright sleeve instead of depending on the artwork being dark.
                        .background(Color.Black.copy(alpha = 0.42f))
                        .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(onClick = onPrevious, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "Previous",
                        tint = Color.White,
                    )
                }
                FilledIconButton(onClick = onPlayPause, modifier = Modifier.size(44.dp)) {
                    Icon(
                        imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playing) "Pause" else "Play",
                    )
                }
                IconButton(onClick = onNext, modifier = Modifier.size(36.dp)) {
                    Icon(imageVector = Icons.Rounded.SkipNext, contentDescription = "Next", tint = Color.White)
                }
            }
        }

        Box(modifier = Modifier.fillMaxWidth().height(2.dp).background(MaterialTheme.colorScheme.surfaceVariant)) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth(fraction)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.primary),
            )
        }

        Column(modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 14.dp)) {
            Text(
                text = track?.title ?: "Nothing playing",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track?.artist.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Six dots: the visual language for "grab here and move this window". */
@Composable
private fun DragDots() {
    val tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.45f)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        repeat(2) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                repeat(3) {
                    Box(Modifier.size(2.5.dp).clip(CircleShape).background(tint))
                }
            }
        }
    }
}
