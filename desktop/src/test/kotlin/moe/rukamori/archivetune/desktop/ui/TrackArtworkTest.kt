/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.sun.net.httpserver.HttpServer
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.UUID

/**
 * Proves the artwork pipeline really fetches, decodes and paints.
 *
 * A local HTTP server is used rather than a `file:` URI because Coil's JVM core ships no file
 * fetcher — the fetch would fail for a reason unrelated to the app. HTTP is also the real path:
 * covers come from YouTube's CDN, through the same OkHttp fetcher that
 * [setSingletonImageLoaderFactory] registers here.
 *
 * Coil loads asynchronously, so one render can legitimately show the fallback. The test renders
 * in a loop until the sampled pixel changes, which is what a user sees a moment after a list
 * appears.
 */
class TrackArtworkTest {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `a remote image is fetched, decoded and painted`() {
        val png = magentaPng()
        val server = serve(png)
        val url = "http://127.0.0.1:${server.address.port}/art-${UUID.randomUUID()}.png"

        try {
            val scene =
                ImageComposeScene(width = 64, height = 64, density = Density(1f)) {
                    setSingletonImageLoaderFactory { context ->
                        ImageLoader.Builder(context)
                            .components { add(OkHttpNetworkFetcherFactory()) }
                            .build()
                    }
                    ArchiveTuneTheme(darkTheme = false) {
                        TrackArtwork(url = url, size = 64.dp)
                    }
                }

            try {
                val deadline = System.currentTimeMillis() + LOAD_TIMEOUT_MS
                var lastColour = 0
                while (System.currentTimeMillis() < deadline) {
                    val bitmap = Bitmap.makeFromImage(scene.render())
                    lastColour = bitmap.getColor(32, 32)
                    if (isMagenta(lastColour)) return
                    Thread.sleep(POLL_INTERVAL_MS)
                }
                throw AssertionError(
                    "artwork never painted; centre pixel stayed #${lastColour.toUInt().toString(16)}",
                )
            } finally {
                scene.close()
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `a missing url paints an opaque fallback`() {
        val scene =
            ImageComposeScene(width = 64, height = 64, density = Density(1f)) {
                ArchiveTuneTheme(darkTheme = false) { TrackArtwork(url = null, size = 64.dp) }
            }
        try {
            val bitmap = Bitmap.makeFromImage(scene.render())
            val centre = bitmap.getColor(32, 32)
            // A transparent centre would mean neither the container nor the glyph was drawn.
            assertTrue("fallback painted nothing: #${centre.toUInt().toString(16)}", alpha(centre) == 255)
        } finally {
            scene.close()
        }
    }

    /** Serves [bytes] at every path on a loopback port. */
    private fun serve(bytes: ByteArray): HttpServer {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.responseHeaders.add("Content-Type", "image/png")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        return server
    }

    /** Renders a 16×16 solid magenta PNG. */
    private fun magentaPng(): ByteArray {
        val surface = Surface.makeRasterN32Premul(16, 16)
        surface.canvas.clear(MAGENTA)
        return checkNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes
    }

    private fun alpha(argb: Int): Int = (argb ushr 24) and 0xFF

    private fun isMagenta(argb: Int): Boolean {
        val red = (argb shr 16) and 0xFF
        val green = (argb shr 8) and 0xFF
        val blue = argb and 0xFF
        // Allow a little slack instead of demanding exactly 0xFF00FF; the centre is unaffected by
        // the rounded corners, but colour-space conversion can shift a channel or two.
        return red > 200 && green < 60 && blue > 200
    }

    private companion object {
        const val MAGENTA = 0xFFFF00FF.toInt()
        const val LOAD_TIMEOUT_MS = 15_000L
        const val POLL_INTERVAL_MS = 50L
    }
}
