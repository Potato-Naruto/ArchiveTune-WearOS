/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The parts of tray support that can be decided without a system tray.
 *
 * The tray itself needs a desktop session, but three things around it are plain logic and each has
 * a failure the user would feel:
 *
 * - an icon that draws nothing is invisible in the tray, which reads as "the app failed to start";
 * - a play/pause label wired backwards makes the tray menu lie;
 * - hiding the window on close when there is no tray leaves an app that cannot be reached or quit.
 *
 * The icon is drawn into a real scene rather than inspected as source, because "I called
 * drawCircle" is not evidence that anything appeared.
 */
class TrayBehaviourTest {
    @Test
    fun `the icon draws a mostly opaque disc`() {
        val fraction = opaqueFraction(renderTrayIcon(32))
        assertTrue("only ${(fraction * 100).toInt()}% of the icon is opaque", fraction > 0.4f)
    }

    @Test
    fun `the icon has contrast rather than being a flat blob`() {
        // A single-colour square is also "opaque" and would pass the test above while looking like
        // a rendering bug. Two distinct colours means the glyph actually drew.
        val colours = distinctOpaqueColours(renderTrayIcon(32))
        assertTrue("icon is a flat colour, no glyph visible: $colours", colours.size >= 2)
    }

    @Test
    fun `the icon still draws at the size windows scales it to`() {
        // The taskbar renders tray icons near 16px; a glyph that only works at 32 is not an icon.
        assertTrue(opaqueFraction(renderTrayIcon(16)) > 0.4f)
    }

    @Test
    fun `the tray label offers pause while playing`() {
        assertEquals("Pause", playPauseLabel(playing = true))
    }

    @Test
    fun `the tray label offers play while stopped`() {
        assertEquals("Play", playPauseLabel(playing = false))
    }

    @Test
    fun `closing hides to the tray when a tray exists`() {
        assertEquals(CloseAction.HideToTray, closeAction(trayAvailable = true))
    }

    @Test
    fun `an installer close request quits even when a tray exists`() {
        // Restart Manager closes the app during uninstall through the same close path as the X.
        // Hiding there leaves every file locked, which is how the MSI uninstalled "successfully"
        // while keeping the whole install.
        assertEquals(CloseAction.Quit, closeAction(trayAvailable = true, installerRunning = true))
    }

    @Test
    fun `closing quits when there is no tray to hide into`() {
        // The dangerous case: hiding with nowhere to hide makes the app unreachable.
        assertEquals(CloseAction.Quit, closeAction(trayAvailable = false))
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun renderTrayIcon(side: Int): ImageBitmap {
        val scene =
            ImageComposeScene(width = side, height = side, density = Density(1f)) {
                Canvas(Modifier.fillMaxSize()) { drawTrayIcon() }
            }
        return try {
            scene.render().toComposeImageBitmap()
        } finally {
            scene.close()
        }
    }

    private fun opaqueFraction(icon: ImageBitmap): Float {
        val pixels = icon.toPixelMap()
        var opaque = 0
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                if (pixels[x, y].alpha > 0.9f) opaque += 1
            }
        }
        return opaque.toFloat() / (pixels.width * pixels.height)
    }

    private fun distinctOpaqueColours(icon: ImageBitmap): Set<Int> {
        val pixels = icon.toPixelMap()
        val colours = mutableSetOf<Int>()
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                val colour = pixels[x, y]
                if (colour.alpha > 0.9f) colours += colour.toArgb()
            }
        }
        return colours
    }
}
