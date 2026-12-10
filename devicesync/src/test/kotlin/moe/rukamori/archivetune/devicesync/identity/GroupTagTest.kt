/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.identity

import moe.rukamori.archivetune.devicesync.wire.WireBase64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupTagTest {
    /**
     * These two values were computed independently of this implementation
     * (SHA-256 of "archivetune-group-v1" + channel id, first 12 bytes, base64url).
     * If a platform disagrees with them, the two apps will never see each other and the
     * symptom looks exactly like "discovery is broken" — hence the pin.
     */
    @Test
    fun `matches the cross-platform golden values`() {
        assertEquals("DioFITmcE2L-Xfxp", groupTag("UCtestChannel"))
        assertEquals("2bMuPkdNqvTWzlOz", groupTag("UCdifferentChannel"))
    }

    @Test
    fun `is twelve bytes of url safe input`() {
        val decoded = WireBase64.decode(groupTag("UCsomeChannel"))
        assertEquals(12, decoded.size)
        assertTrue(groupTag("UCsomeChannel").none { it == '+' || it == '/' || it == '=' })
    }

    @Test
    fun `is stable for the same channel`() {
        assertEquals(groupTag("UCabc"), groupTag("UCabc"))
    }

    @Test
    fun `differs for different channels`() {
        assertNotEquals(groupTag("UCabc"), groupTag("UCabd"))
    }

    @Test
    fun `does not echo the channel id`() {
        assertFalse(groupTag("UCleakyChannelName").contains("UCleakyChannelName"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects a blank channel`() {
        groupTag("   ")
    }

    @Test
    fun `tag comparison is exact`() {
        assertTrue(matchesGroupTag("abc", "abc"))
        assertFalse(matchesGroupTag("abc", "abd"))
        assertFalse(matchesGroupTag("abc", "abcd"))
    }
}
