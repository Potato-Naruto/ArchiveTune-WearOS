/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.stream

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LatestRequestTest {
    @Test
    fun `a newer request supersedes an older one`() {
        val latest = LatestRequest()
        val first = latest.begin()
        val second = latest.begin()
        assertFalse("the superseded request must not win", latest.isCurrent(first))
        assertTrue(latest.isCurrent(second))
    }

    @Test
    fun `a single request stays current until another begins`() {
        val latest = LatestRequest()
        val only = latest.begin()
        assertTrue(latest.isCurrent(only))
        assertTrue(latest.isCurrent(only))
    }

    @Test
    fun `a superseded request never becomes current again`() {
        val latest = LatestRequest()
        val first = latest.begin()
        latest.begin()
        assertFalse(latest.isCurrent(first))
    }
}
