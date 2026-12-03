/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter

/** What the window's close button should do. */
internal enum class CloseAction {
    HideToTray,
    Quit,
}

/**
 * Closing hides to the tray when there is a tray, and quits when there is not.
 *
 * Hiding with nowhere to hide leaves a running process with no window, no tray icon and no way
 * back — the user's only recourse is Task Manager. `SystemTray.isSupported()` is false on some
 * remote sessions and headless setups, so this is not a theoretical branch.
 */
internal fun closeAction(trayAvailable: Boolean): CloseAction =
    if (trayAvailable) CloseAction.HideToTray else CloseAction.Quit

/**
 * Tray-menu wording for the transport toggle.
 *
 * A menu item is named for what it will *do*, not for the current state, so playing shows
 * "Pause". Getting this backwards is a one-character bug that makes the menu lie.
 */
internal fun playPauseLabel(playing: Boolean): String = if (playing) "Pause" else "Play"

/**
 * The tray icon: a purple disc with a white play triangle.
 *
 * Drawn rather than shipped as a binary, so it stays in step with the theme and scales to whatever
 * size the tray asks for. Legible at 16px after Windows scales it, and visible against both light
 * and dark taskbars.
 *
 * A plain [DrawScope] extension rather than a bitmap: building an `ImageBitmap` outside a running
 * Compose scene throws ("No Compose UI graphics implementation is registered"), which would make
 * this untestable and fragile at startup.
 */
internal fun DrawScope.drawTrayIcon() {
    val side = size.minDimension
    drawCircle(color = BRAND_PURPLE, radius = side / 2f * 0.96f)
    val glyph =
        Path().apply {
            moveTo(side * 0.40f, side * 0.28f)
            lineTo(side * 0.74f, side * 0.50f)
            lineTo(side * 0.40f, side * 0.72f)
            close()
        }
    drawPath(glyph, Color.White)
}

/** [drawTrayIcon] as something `Tray(icon = ...)` accepts. */
internal object TrayIconPainter : Painter() {
    override val intrinsicSize: Size = Size(32f, 32f)

    override fun DrawScope.onDraw() = drawTrayIcon()
}

/** Material 3's baseline primary, so the tray matches the window's theme. */
private val BRAND_PURPLE = Color(0xFF6750A4)
