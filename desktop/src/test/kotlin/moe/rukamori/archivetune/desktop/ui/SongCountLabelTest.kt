/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SongCountLabelTest {
    @Test
    fun `one result is singular`() {
        assertEquals("1 song", songCountLabel(1))
    }

    @Test
    fun `everything else is plural`() {
        assertEquals("0 songs", songCountLabel(0))
        assertEquals("2 songs", songCountLabel(2))
        assertEquals("40 songs", songCountLabel(40))
    }
}
