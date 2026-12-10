/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Dimension
import java.awt.Rectangle

/**
 * Guards the window's opening size against HiDPI screens.
 *
 * Sizes are dp, which the JVM reports one-for-one in AWT user space, so these inputs are what
 * `maximumWindowBounds` returns for a given panel and scaling.
 */
class WindowSizesTest {
    @Test
    fun `a 1080p laptop at 175 percent gets a window that fits`() {
        val sizes = windowSizesFor(Rectangle(0, 0, 1097, 577))

        assertEquals(1033f, sizes.default.width.value, 0.01f)
        assertEquals(513f, sizes.default.height.value, 0.01f)
        // The minimum must not exceed the screen, or Windows grows the window past the default.
        assertEquals(900, sizes.minimum.width)
        assertEquals(513, sizes.minimum.height)
    }

    @Test
    fun `a large screen keeps the original 1280 by 800 window`() {
        val sizes = windowSizesFor(Rectangle(0, 0, 1829, 1116))

        assertEquals(1280f, sizes.default.width.value, 0.01f)
        assertEquals(800f, sizes.default.height.value, 0.01f)
        assertEquals(Dimension(900, 600), sizes.minimum)
    }

    @Test
    fun `a screen smaller than the layout minimum still opens inside it`() {
        val sizes = windowSizesFor(Rectangle(0, 0, 780, 439))

        assertTrue(sizes.default.width.value <= 780f)
        assertTrue(sizes.default.height.value <= 439f)
        assertTrue(sizes.minimum.width <= sizes.default.width.value.toInt())
        assertTrue(sizes.minimum.height <= sizes.default.height.value.toInt())
    }

    @Test
    fun `an unreadable screen size falls back to the original window`() {
        val sizes = windowSizesFor(null)

        assertEquals(1280f, sizes.default.width.value, 0.01f)
        assertEquals(800f, sizes.default.height.value, 0.01f)
    }
}
