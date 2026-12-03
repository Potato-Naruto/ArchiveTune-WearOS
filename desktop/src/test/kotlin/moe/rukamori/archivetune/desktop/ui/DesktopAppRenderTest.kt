/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Renders the surface off-screen and inspects the pixels.
 *
 * The window opens at the right size on this machine, but a screenshot cannot be taken from a
 * non-interactive session ("The handle is invalid"), so "it launched" was the strongest claim
 * available. Rendering through [ImageComposeScene] is stronger: it proves the composable lays out
 * and draws at the sizes that matter, and leaves a PNG a human can look at.
 */
class DesktopAppRenderTest {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders a playing track at the default window size`() {
        val png = renderToFile(WIDTH, HEIGHT, playing = true)
        assertTrue("no image written", png.length() > 0L)
        assertTrue("image was suspiciously small: ${png.length()} bytes", png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders at the minimum window size without throwing`() {
        val png = renderToFile(900, 600, playing = false)
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders a very wide, short window without throwing`() {
        // Review Focus 3: an extreme aspect ratio must not crash the layout.
        val png = renderToFile(1_600, 620, playing = true)
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun renderToFile(
        width: Int,
        height: Int,
        playing: Boolean,
    ): File {
        val state =
            DeviceState(
                track =
                    TrackRef(
                        id = "render-test",
                        title = "A Deliberately Long Track Title To Check Ellipsis Behaviour",
                        artist = "An Artist Name That Is Also Fairly Long",
                        durationMs = 210_000L,
                    ),
                index = 0,
                positionMs = 65_000L,
                playing = playing,
                queueLength = 12,
            )

        val scene =
            ImageComposeScene(width = width, height = height, density = Density(1f)) {
                MaterialTheme {
                    Surface {
                        DesktopApp(
                            state = state,
                            durationMs = 210_000L,
                            onOpenFiles = {},
                            onSeek = {},
                            onPrevious = {},
                            onNext = {},
                            onPlayPause = {},
                        )
                    }
                }
            }
        // ImageComposeScene has close() but does not implement AutoCloseable, so `use` is not
        // available. try/finally gives the same guarantee.
        return try {
            scene.renderToPng(width, height)
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun ImageComposeScene.renderToPng(
        width: Int,
        height: Int,
    ): File {
        val image = render()
        assertEquals(width, image.width)
        assertEquals(height, image.height)
        val data = checkNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "skia could not encode" }
        val out = File(System.getProperty("java.io.tmpdir"), "archivetune-desktop-${width}x$height.png")
        out.writeBytes(data.bytes)
        return out
    }

    private companion object {
        const val WIDTH = 1_280
        const val HEIGHT = 800
    }
}
