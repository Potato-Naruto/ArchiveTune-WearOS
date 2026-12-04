/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import org.junit.Assert.assertSame
import org.junit.Test

class VolumeIconTest {
    @Test
    fun `zero is the muted glyph`() {
        assertSame(Icons.Rounded.VolumeOff, volumeIcon(0))
    }

    @Test
    fun `low levels use the half glyph`() {
        assertSame(Icons.Rounded.VolumeDown, volumeIcon(1))
        assertSame(Icons.Rounded.VolumeDown, volumeIcon(49))
    }

    @Test
    fun `normal levels use the full glyph`() {
        assertSame(Icons.Rounded.VolumeUp, volumeIcon(50))
        assertSame(Icons.Rounded.VolumeUp, volumeIcon(100))
    }
}
