/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.account

import moe.rukamori.archivetune.innertube.utils.hasYouTubeLoginCookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The DevTools reply is the only place the captured credential comes from, and a parsing mistake
 * here is silent in the app: it either signs in as the wrong thing or never signs in at all.
 *
 * The sample frames are shaped exactly like a real `Network.getCookies` result, including the
 * path-duplicated cookies the endpoint returns for a logged-in YouTube session.
 */
class CookieHeaderTest {
    @Test
    fun `cookies are folded into one header the app accepts`() {
        val response =
            """
            {"id":1,"result":{"cookies":[
              {"name":"SID","value":"abc","domain":".youtube.com","path":"/"},
              {"name":"HSID","value":"def","domain":".youtube.com","path":"/"},
              {"name":"SAPISID","value":"ghi","domain":".youtube.com","path":"/"}
            ]}}
            """.trimIndent()

        val header = cookieHeaderFrom(response)

        assertEquals("SID=abc; HSID=def; SAPISID=ghi", header)
        assertTrue(hasYouTubeLoginCookie(header))
    }

    @Test
    fun `the last value wins when a cookie name repeats`() {
        // Chrome returns one entry per (name, domain, path); the header can only carry one, and a
        // duplicate name is ambiguous to the server. The phone's merge behaves the same way.
        val response =
            """
            {"id":7,"result":{"cookies":[
              {"name":"SAPISID","value":"stale","path":"/old"},
              {"name":"SAPISID","value":"fresh","path":"/"}
            ]}}
            """.trimIndent()

        val header = cookieHeaderFrom(response)

        assertEquals("SAPISID=fresh", header)
    }

    @Test
    fun `a visitor-only jar is not a login`() {
        val response =
            """
            {"id":2,"result":{"cookies":[
              {"name":"VISITOR_INFO1_LIVE","value":"v"},
              {"name":"PREF","value":"p"}
            ]}}
            """.trimIndent()

        val header = cookieHeaderFrom(response)

        assertEquals("VISITOR_INFO1_LIVE=v; PREF=p", header)
        assertFalse(hasYouTubeLoginCookie(header))
    }

    @Test
    fun `a malformed or empty reply yields no header`() {
        assertNull(cookieHeaderFrom("not json"))
        assertNull(cookieHeaderFrom("""{"id":1,"result":{"cookies":[]}}"""))
        assertNull(cookieHeaderFrom("""{"id":1,"error":{"message":"denied"}}"""))
    }

    @Test
    fun `entries without a name are skipped`() {
        val response =
            """
            {"id":3,"result":{"cookies":[
              {"value":"nameless"},
              {"name":"SAPISID","value":"ok"}
            ]}}
            """.trimIndent()

        assertEquals("SAPISID=ok", cookieHeaderFrom(response))
    }
}
