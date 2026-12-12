/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.ui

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
 *
 * [installerRunning] overrides both: Windows Installer shuts a running app down through Restart
 * Manager, and that arrives as an ordinary close request. Hiding to the tray instead kept every
 * jar and DLL locked, so the uninstaller reported success while quietly leaving the whole install
 * behind. When an uninstall is the thing asking, the app has to actually go.
 */
internal fun closeAction(
    trayAvailable: Boolean,
    installerRunning: Boolean = false,
): CloseAction =
    when {
        installerRunning -> CloseAction.Quit
        trayAvailable -> CloseAction.HideToTray
        else -> CloseAction.Quit
    }

/**
 * Tray-menu wording for the transport toggle.
 *
 * A menu item is named for what it will *do*, not for the current state, so playing shows
 * "Pause". Getting this backwards is a one-character bug that makes the menu lie.
 */
internal fun playPauseLabel(playing: Boolean): String = if (playing) "Pause" else "Play"

/**
 * The ArchiveTune mark, drawn at whatever size the caller provides.
 *
 * Kept as a [DrawScope] seam rather than a raw [Painter] so the tray-icon render tests can draw it
 * into a real scene and verify that pixels actually appear. It is the shipped artwork, not a
 * redrawn approximation: the previous purple-disc placeholder was legible but was not the product
 * logo, which is exactly what the running window and taskbar showed.
 */
internal fun DrawScope.drawTrayIcon() {
    with(BrandIcon.painter) { draw(size) }
}

/** [BrandIcon] as something `Window(icon = ...)` and `Tray(icon = ...)` accept. */
internal val TrayIconPainter: Painter get() = BrandIcon.painter
