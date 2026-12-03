/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.identity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class PairingCodeTest {
    private val identity = Identity.fromSeed(ByteArray(Identity.SEED_BYTES) { (it * 3).toByte() })
    private val nonce = ByteArray(32) { (it * 7).toByte() }

    @Test
    fun `code is six digits`() {
        val random = SecureRandom()
        repeat(500) {
            val code = PairingCode.newCode(random)
            assertEquals(PairingCode.DIGITS, code.length)
            assertTrue(code, PairingCode.isValidFormat(code))
        }
    }

    @Test
    fun `code covers the whole range without bias`() {
        val random = SecureRandom()
        val codes = List(20_000) { PairingCode.newCode(random) }
        // 20k draws from 1e6 values: ~19.8k distinct expected. A modulo-biased or
        // truncated generator collapses this number dramatically.
        assertTrue("too few distinct codes: ${codes.toSet().size}", codes.toSet().size >= 19_500)
        assertTrue(codes.all { it.toInt() in 0..999_999 })
    }

    @Test
    fun `mac verifies with the same code and key`() {
        val mac = PairingCode.mac(identity.publicKey, nonce, "482913")
        assertTrue(PairingCode.verify(identity.publicKey, nonce, "482913", mac))
    }

    @Test
    fun `wrong code fails`() {
        val mac = PairingCode.mac(identity.publicKey, nonce, "482913")
        assertFalse(PairingCode.verify(identity.publicKey, nonce, "482914", mac))
    }

    @Test
    fun `different key fails`() {
        val mac = PairingCode.mac(identity.publicKey, nonce, "482913")
        val other = Identity.generate()
        assertFalse(PairingCode.verify(other.publicKey, nonce, "482913", mac))
    }

    @Test
    fun `different nonce fails`() {
        val mac = PairingCode.mac(identity.publicKey, nonce, "482913")
        assertFalse(PairingCode.verify(identity.publicKey, nonce.copyOf().also { it[0] = 99 }, "482913", mac))
    }

    @Test
    fun `rejects malformed codes`() {
        assertFalse(PairingCode.isValidFormat("12345"))
        assertFalse(PairingCode.isValidFormat("1234567"))
        assertFalse(PairingCode.isValidFormat("12a456"))
        assertTrue(PairingCode.isValidFormat("000000"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `mac refuses a malformed code`() {
        PairingCode.mac(identity.publicKey, nonce, "abc")
    }
}
