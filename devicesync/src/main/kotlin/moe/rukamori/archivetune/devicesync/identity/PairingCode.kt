/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.identity

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The one-time code that turns "we are on the same account" into "we trust this peer".
 *
 * The approving device generates it and shows it; the initiating device types it. It is
 * bound to the initiating device's public key *and* the approver's nonce, so a code observed
 * on the network by a third party is useless without that device's private key — and vice
 * versa: a man in the middle cannot replay it onto a different key.
 */
object PairingCode {
    const val DIGITS = 6
    const val TTL_MS = 120_000L
    const val MAX_ATTEMPTS = 5
    private const val MODULUS = 1_000_000

    fun newCode(random: SecureRandom = SecureRandom()): String =
        random.nextInt(MODULUS).toString().padStart(DIGITS, '0')

    fun isValidFormat(code: String): Boolean =
        code.length == DIGITS && code.all { it in '0'..'9' }

    fun mac(
        publicKey: ByteArray,
        nonce: ByteArray,
        code: String,
    ): ByteArray {
        require(isValidFormat(code)) { "pairing code must be $DIGITS digits" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(code.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
        mac.update(publicKey)
        mac.update(nonce)
        return mac.doFinal()
    }

    fun verify(
        publicKey: ByteArray,
        nonce: ByteArray,
        code: String,
        providedMac: ByteArray,
    ): Boolean {
        if (!isValidFormat(code)) return false
        return MessageDigest.isEqual(mac(publicKey, nonce, code), providedMac)
    }
}
