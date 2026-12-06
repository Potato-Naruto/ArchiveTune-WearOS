/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.account

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

/**
 * The login URL is the first thing the flow does, and a truncated `continue` value is invisible:
 * the user simply lands on the YouTube home page instead of Music and signs in "successfully" with
 * no session to capture.
 */
class LoginUrlTest {
    @Test
    fun `the login returns to youtube music`() {
        val url = googleLoginUrl()

        assertTrue(url.startsWith("https://accounts.google.com/ServiceLogin?continue="))

        val rawContinue = url.substringAfter("continue=")
        assertEquals("https://music.youtube.com", URLDecoder.decode(rawContinue, "UTF-8"))
    }

    @Test
    fun `the continue value is encoded`() {
        val rawContinue = googleLoginUrl().substringAfter("continue=")

        assertTrue(rawContinue.contains("%3A%2F%2F"))
        assertTrue(!rawContinue.contains("://"))
    }
}
