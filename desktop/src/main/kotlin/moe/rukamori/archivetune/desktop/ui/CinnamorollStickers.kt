/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance

/**
 * The sticker set the Cinnamoroll palette wears: clouds, hearts, sparkles, a paw print and a
 * cinnamon-roll swirl.
 *
 * Drawn rather than shipped as images so they are generated from the same scheme as the rest of
 * the window — a PNG would freeze one pastel and stop matching the moment the palette changes.
 * Positioned along the right of the content, clear of the rail, the list text and the transport bar.
 *
 * The dark scheme gets the same motifs at the popout's brightness plus two more of them: the light
 * mode's near-transparent ink all but vanishes on a dark surface, which left that theme with a
 * large empty list. Nothing is added to the left half, where the titles are.
 */
@Composable
fun CinnamorollStickers(modifier: Modifier = Modifier) {
    if (LocalThemeSeed.current != CinnamorollSeed) return
    val density = LocalStickerDensity.current
    if (density == StickerDensity.Off) return
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val ink = MaterialTheme.colorScheme.primary
    val accent = MaterialTheme.colorScheme.tertiary
    val extra = density == StickerDensity.Full
    val scale = if (extra) 1.35f else 1f
    val cloudAlpha = (if (dark) 0.30f else 0.11f) * scale
    val heartAlpha = (if (dark) 0.42f else 0.14f) * scale
    val sparkleAlpha = (if (dark) 0.50f else 0.18f) * scale
    val pawAlpha = (if (dark) 0.38f else 0.15f) * scale
    val swirlAlpha = (if (dark) 0.34f else 0.13f) * scale
    Canvas(modifier) {
        val unit = minOf(size.width, size.height)
        fun at(x: Float, y: Float) = Offset(size.width * x, size.height * y)

        drawCloud(at(0.70f, 0.14f), unit * 0.20f, ink.copy(alpha = cloudAlpha))
        drawSparkle(at(0.53f, 0.23f), unit * 0.030f, accent.copy(alpha = sparkleAlpha))
        drawHeart(at(0.88f, 0.33f), unit * 0.045f, ink.copy(alpha = heartAlpha))
        drawSparkle(at(0.61f, 0.45f), unit * 0.022f, ink.copy(alpha = sparkleAlpha))
        drawPaw(at(0.90f, 0.58f), unit * 0.036f, accent.copy(alpha = pawAlpha))
        drawSwirl(at(0.73f, 0.74f), unit * 0.048f, ink.copy(alpha = swirlAlpha))
        drawHeart(at(0.46f, 0.63f), unit * 0.026f, accent.copy(alpha = heartAlpha * 0.9f))
        if (extra) {
            drawSparkle(at(0.58f, 0.60f), unit * 0.016f, accent.copy(alpha = sparkleAlpha * 0.85f))
            drawCloud(at(0.64f, 0.87f), unit * 0.12f, ink.copy(alpha = cloudAlpha * 0.85f))
        }
    }
}

/**
 * The confetti around the popout's mascot.
 *
 * Only on the dark popout: a pale card already reads as decorated, while the dark one turned the
 * cover into a large empty square with a single white sticker in the middle of it.
 */
@Composable
fun CinnamorollCoverStickers(modifier: Modifier = Modifier) {
    if (LocalThemeSeed.current != CinnamorollSeed) return
    val density = LocalStickerDensity.current
    if (density == StickerDensity.Off) return
    // Subtle has always been the dark popout's own decoration; "Full" also dresses the pale card.
    if (density == StickerDensity.Subtle && MaterialTheme.colorScheme.surface.luminance() > 0.5f) return
    val ink = MaterialTheme.colorScheme.primary
    val accent = MaterialTheme.colorScheme.tertiary
    Canvas(modifier) {
        val unit = minOf(size.width, size.height)
        fun at(x: Float, y: Float) = Offset(size.width * x, size.height * y)

        drawHeart(at(0.16f, 0.22f), unit * 0.045f, accent.copy(alpha = 0.55f))
        drawSparkle(at(0.84f, 0.17f), unit * 0.040f, ink.copy(alpha = 0.60f))
        drawCloud(at(0.15f, 0.80f), unit * 0.16f, ink.copy(alpha = 0.35f))
        drawSwirl(at(0.84f, 0.76f), unit * 0.050f, accent.copy(alpha = 0.50f))
        drawSparkle(at(0.80f, 0.42f), unit * 0.022f, accent.copy(alpha = 0.55f))
        drawHeart(at(0.20f, 0.50f), unit * 0.026f, ink.copy(alpha = 0.55f))
    }
}

/**
 * The character itself, for the popout's empty cover.
 *
 * The cover placeholder is the one surface with nothing on it, so the mascot reads as decoration
 * there instead of an overlay on artwork. Drawn in the scheme's own ink; a fixed white would
 * disappear in light mode and glare in dark.
 */
@Composable
fun CinnamorollMascot(modifier: Modifier = Modifier) {
    if (LocalThemeSeed.current != CinnamorollSeed) return
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    // A white puppy: the dark scheme's `surface` is nearly the same as the cover behind it, so the
    // coat is a warm white with its own outline there instead of the theme's surface colour.
    val coat = if (dark) Color(0xFFF7F4F0) else MaterialTheme.colorScheme.surface
    val line =
        if (dark) {
            Color(0xFF3A4750).copy(alpha = 0.70f)
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        }
    val blush = Color(0xFFFFB3C7).copy(alpha = 0.60f)
    Canvas(modifier) {
        val unit = minOf(size.width, size.height)
        val center = Offset(size.width / 2f, size.height / 2f)
        val earWidth = unit * 0.19f
        val earHeight = unit * 0.46f
        val headWidth = unit * 0.52f
        val headHeight = unit * 0.42f
        val headCenter = Offset(center.x, center.y + unit * 0.08f)

        fun ear(
            pivot: Offset,
            degrees: Float,
        ) {
            rotate(degrees = degrees, pivot = pivot) {
                drawOval(
                    color = coat,
                    topLeft = Offset(pivot.x - earWidth / 2f, pivot.y - earHeight / 2f),
                    size = Size(earWidth, earHeight),
                )
                drawOval(
                    color = line.copy(alpha = 0.35f),
                    topLeft = Offset(pivot.x - earWidth / 2f, pivot.y - earHeight / 2f),
                    size = Size(earWidth, earHeight),
                    style = Stroke(width = 1.6f),
                )
            }
        }

        ear(Offset(center.x - unit * 0.27f, center.y - unit * 0.10f), -22f)
        ear(Offset(center.x + unit * 0.27f, center.y - unit * 0.10f), 22f)
        drawOval(
            color = coat,
            topLeft = Offset(headCenter.x - headWidth / 2f, headCenter.y - headHeight / 2f),
            size = Size(headWidth, headHeight),
        )
        drawOval(
            color = line.copy(alpha = 0.35f),
            topLeft = Offset(headCenter.x - headWidth / 2f, headCenter.y - headHeight / 2f),
            size = Size(headWidth, headHeight),
            style = Stroke(width = 1.6f),
        )

        val eyeY = headCenter.y - unit * 0.03f
        drawCircle(line, radius = unit * 0.014f, center = Offset(headCenter.x - unit * 0.075f, eyeY))
        drawCircle(line, radius = unit * 0.014f, center = Offset(headCenter.x + unit * 0.075f, eyeY))
        drawCircle(blush, radius = unit * 0.033f, center = Offset(headCenter.x - unit * 0.135f, eyeY + unit * 0.055f))
        drawCircle(blush, radius = unit * 0.033f, center = Offset(headCenter.x + unit * 0.135f, eyeY + unit * 0.055f))
        drawArc(
            color = line,
            startAngle = 20f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(headCenter.x - unit * 0.035f, eyeY + unit * 0.030f),
            size = Size(unit * 0.07f, unit * 0.05f),
            style = Stroke(width = 1.6f),
        )
        // The swirl the character is named for, kept faint so it reads as a curl of fur.
        drawSwirl(Offset(headCenter.x, headCenter.y - unit * 0.155f), unit * 0.032f, line.copy(alpha = 0.30f))
    }
}

private fun DrawScope.drawCloud(
    center: Offset,
    width: Float,
    color: Color,
) {
    val height = width * 0.58f
    drawCircle(color, radius = height * 0.40f, center = Offset(center.x - width * 0.24f, center.y + height * 0.05f))
    drawCircle(color, radius = height * 0.30f, center = Offset(center.x + width * 0.22f, center.y + height * 0.10f))
    drawCircle(color, radius = height * 0.34f, center = Offset(center.x, center.y - height * 0.12f))
    drawRoundRect(
        color = color,
        topLeft = Offset(center.x - width * 0.42f, center.y + height * 0.02f),
        size = Size(width * 0.84f, height * 0.40f),
        cornerRadius = CornerRadius(height * 0.20f, height * 0.20f),
    )
}

private fun DrawScope.drawHeart(
    center: Offset,
    halfWidth: Float,
    color: Color,
) {
    val width = halfWidth * 2f
    val height = halfWidth * 1.8f
    val left = center.x - halfWidth
    val top = center.y - halfWidth * 0.9f
    val path =
        Path().apply {
            moveTo(left, top + height * 0.30f)
            cubicTo(left, top, left + width * 0.5f, top, left + width * 0.5f, top + height * 0.32f)
            cubicTo(left + width * 0.5f, top, left + width, top, left + width, top + height * 0.30f)
            cubicTo(
                left + width,
                top + height * 0.62f,
                left + width * 0.22f,
                top + height * 0.82f,
                left + width * 0.5f,
                top + height,
            )
            cubicTo(
                left + width * 0.78f,
                top + height * 0.82f,
                left,
                top + height * 0.62f,
                left,
                top + height * 0.30f,
            )
            close()
        }
    drawPath(path, color)
}

private fun DrawScope.drawSparkle(
    center: Offset,
    radius: Float,
    color: Color,
) {
    val waist = radius * 0.22f
    val path =
        Path().apply {
            moveTo(center.x, center.y - radius)
            quadraticTo(center.x + waist, center.y - waist, center.x + radius, center.y)
            quadraticTo(center.x + waist, center.y + waist, center.x, center.y + radius)
            quadraticTo(center.x - waist, center.y + waist, center.x - radius, center.y)
            quadraticTo(center.x - waist, center.y - waist, center.x, center.y - radius)
            close()
        }
    drawPath(path, color)
}

private fun DrawScope.drawPaw(
    center: Offset,
    radius: Float,
    color: Color,
) {
    drawOval(
        color = color,
        topLeft = Offset(center.x - radius * 0.48f, center.y - radius * 0.10f),
        size = Size(radius * 0.96f, radius * 0.80f),
    )
    val toe = radius * 0.24f
    listOf(-0.44f to -0.44f, -0.14f to -0.66f, 0.18f to -0.64f, 0.46f to -0.40f).forEach { (dx, dy) ->
        drawCircle(color, radius = toe, center = Offset(center.x + radius * dx, center.y + radius * dy))
    }
}

private fun DrawScope.drawSwirl(
    center: Offset,
    radius: Float,
    color: Color,
) {
    drawArc(
        color = color,
        startAngle = 20f,
        sweepAngle = 300f,
        useCenter = false,
        topLeft = Offset(center.x - radius, center.y - radius),
        size = Size(radius * 2f, radius * 2f),
        style = Stroke(width = radius * 0.34f),
    )
    drawArc(
        color = color,
        startAngle = 200f,
        sweepAngle = 300f,
        useCenter = false,
        topLeft = Offset(center.x - radius * 0.48f, center.y - radius * 0.48f),
        size = Size(radius * 0.96f, radius * 0.96f),
        style = Stroke(width = radius * 0.30f),
    )
}
