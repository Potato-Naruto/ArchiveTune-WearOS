/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.identity

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentityTest {
    private val seed = ByteArray(Identity.SEED_BYTES) { it.toByte() }
    private val identity = Identity.fromSeed(seed)
    private val payload = "handshake nonce".toByteArray()

    @Test
    fun `signature verifies with the matching public key`() {
        val signature = identity.sign(payload)
        assertEquals(Identity.SIGNATURE_BYTES, signature.size)
        assertTrue(Identity.verify(identity.publicKey, payload, signature))
    }

    @Test
    fun `tampered payload fails verification`() {
        val signature = identity.sign(payload)
        assertFalse(Identity.verify(identity.publicKey, "handshake noncée".toByteArray(), signature))
    }

    @Test
    fun `another identity's key fails verification`() {
        val other = Identity.fromSeed(ByteArray(Identity.SEED_BYTES) { (it + 1).toByte() })
        val signature = identity.sign(payload)
        assertFalse(Identity.verify(other.publicKey, payload, signature))
    }

    @Test
    fun `same seed produces the same key pair`() {
        val again = Identity.fromSeed(seed)
        assertArrayEquals(identity.publicKey, again.publicKey)
        assertArrayEquals(identity.privateKey, again.privateKey)
    }

    @Test
    fun `different seeds produce different keys`() {
        val other = Identity.generate()
        assertFalse(identity.publicKey.contentEquals(other.publicKey))
    }

    @Test
    fun `stored round trip preserves signing`() {
        val restored = Identity.fromStored(identity.publicKey, identity.privateKey)
        assertTrue(Identity.verify(identity.publicKey, payload, restored.sign(payload)))
    }

    @Test
    fun `public key wire form round trips`() {
        assertArrayEquals(identity.publicKey, moe.rukamori.archivetune.devicesync.wire.WireBase64.decode(identity.publicKeyWire))
    }

    @Test
    fun `rejects malformed keys and signatures`() {
        assertFalse(Identity.verify(ByteArray(31), payload, ByteArray(Identity.SIGNATURE_BYTES)))
        assertFalse(Identity.verify(identity.publicKey, payload, ByteArray(63)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects a short seed`() {
        Identity.fromSeed(ByteArray(16))
    }
}
