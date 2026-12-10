/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.identity

import moe.rukamori.archivetune.devicesync.wire.WireBase64
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom

/**
 * A device's long-lived key. The private half never leaves the platform keystore it was
 * generated into (Android Keystore / DPAPI on Windows); the public half is what a peer pins.
 */
class Identity private constructor(
    val publicKey: ByteArray,
    val privateKey: ByteArray,
) {
    val publicKeyWire: String get() = WireBase64.encode(publicKey)

    fun sign(data: ByteArray): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(privateKey, 0))
        signer.update(data, 0, data.size)
        return signer.generateSignature()
    }

    companion object {
        const val SEED_BYTES = 32
        const val PUBLIC_KEY_BYTES = 32
        const val SIGNATURE_BYTES = 64

        fun generate(random: SecureRandom = SecureRandom()): Identity {
            val seed = ByteArray(SEED_BYTES)
            random.nextBytes(seed)
            return fromSeed(seed)
        }

        /** Deterministic constructor — tests and vector generation only. */
        fun fromSeed(seed: ByteArray): Identity {
            require(seed.size == SEED_BYTES) { "Ed25519 seed must be $SEED_BYTES bytes" }
            val private = Ed25519PrivateKeyParameters(seed, 0)
            return Identity(private.generatePublicKey().encoded, private.encoded)
        }

        fun fromStored(
            publicKey: ByteArray,
            privateKey: ByteArray,
        ): Identity {
            require(publicKey.size == PUBLIC_KEY_BYTES) { "public key must be $PUBLIC_KEY_BYTES bytes" }
            require(privateKey.size == SEED_BYTES) { "private key seed must be $SEED_BYTES bytes" }
            return Identity(publicKey.copyOf(), privateKey.copyOf())
        }

        fun verify(
            publicKey: ByteArray,
            data: ByteArray,
            signature: ByteArray,
        ): Boolean {
            if (publicKey.size != PUBLIC_KEY_BYTES || signature.size != SIGNATURE_BYTES) return false
            return runCatching {
                val verifier = Ed25519Signer()
                verifier.init(false, Ed25519PublicKeyParameters(publicKey, 0))
                verifier.update(data, 0, data.size)
                verifier.verifySignature(signature)
            }.getOrDefault(false)
        }
    }
}
