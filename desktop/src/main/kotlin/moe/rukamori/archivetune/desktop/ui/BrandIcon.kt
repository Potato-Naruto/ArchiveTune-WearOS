/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Image

/**
 * The ArchiveTune mark, loaded once from the jar's resources.
 *
 * This is the same PNG the Android launcher uses (a transparent green rounded square with the
 * white glyph), so the window, taskbar and tray show the product's identity instead of a
 * placeholder. The installer's `.ico` is generated from the same artwork; see
 * `desktop/icons/archivetune.ico`.
 *
 * Decoded lazily rather than at class-load: the native Skia decoder is only needed once a window
 * actually exists, and a failure here must not stop `main()` from reporting a missing VLC runtime.
 */
internal object BrandIcon {
    val painter: Painter by lazy {
        val stream =
            checkNotNull(BrandIcon::class.java.getResourceAsStream("/app_icon.png")) {
                "app_icon.png is missing from the desktop resources"
            }
        val bitmap = stream.use { Image.makeFromEncoded(it.readBytes()).toComposeImageBitmap() }
        BitmapPainter(bitmap)
    }
}
