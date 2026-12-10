/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import moe.rukamori.archivetune.devicesync.identity.Identity
import java.security.KeyStore
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * This device's long-lived Ed25519 identity.
 *
 * The seed is wrapped by an AES-GCM key that lives in the Android Keystore and never leaves it,
 * so a `adb pull` of app data yields ciphertext only. Ed25519 itself is done by BouncyCastle
 * rather than Keystore because Keystore only offers Ed25519 signing from API 33 upward and this
 * app supports far below that.
 *
 * Losing this seed is not catastrophic (the peer loses its pin and re-pairs with a code); leaking
 * it is, which is why it is never written anywhere unwrapped.
 */
@Singleton
class AndroidDeviceIdentityStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    @Volatile
    private var cached: Identity? = null

    @Volatile
    private var cachedName: String? = null

    @Synchronized
    fun identity(): Identity =
        cached ?: loadOrCreate().also { cached = it }

    /** Stable per-install id. Not ANDROID_ID: that is a device-scoped advertising identifier. */
    @Synchronized
    fun deviceId(): String {
        prefs.getString(KEY_DEVICE_ID, null)?.let { return it }
        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    /**
     * The name a person recognises, not the model SKU.
     *
     * Android keeps the user's own device name in Settings ("Aravi's Pixel"); reporting
     * `Build.MODEL` instead put strings like `SM-S918B` in the other device's picker. The
     * Bluetooth name carries the same value on most ROMs, so it is the second choice.
     */
    fun deviceName(): String = cachedName ?: resolveDeviceName().also { cachedName = it }

    private fun resolveDeviceName(): String {
        val global =
            runCatching {
                Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            }.getOrNull()
        val bluetooth =
            runCatching {
                Settings.Secure.getString(context.contentResolver, "bluetooth_name")
            }.getOrNull()
        val name = listOf(global, bluetooth, Build.MODEL).firstOrNull { !it.isNullOrBlank() }.orEmpty()
        return name.trim().ifBlank { "Android device" }
    }

    private fun loadOrCreate(): Identity {
        prefs.getString(KEY_SEED, null)?.let { stored ->
            runCatching { Identity.fromSeed(unwrap(stored)) }.getOrNull()?.let { return it }
        }
        // Any failure above (keystore reset, ROM migration, corrupt blob) lands here: mint a new
        // identity rather than crashing. The cost is a re-pair, never a wrong trust decision.
        val seed = ByteArray(Identity.SEED_BYTES).also { SecureRandom().nextBytes(it) }
        val identity = Identity.fromSeed(seed)
        prefs.edit().putString(KEY_SEED, wrap(seed)).commit()
        return identity
    }

    private fun wrap(plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keystoreKey())
        val encrypted = cipher.doFinal(plain)
        return Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun unwrap(stored: String): ByteArray {
        val blob = Base64.decode(stored, Base64.NO_WRAP)
        val iv = blob.copyOfRange(0, GCM_IV_BYTES)
        val ciphertext = blob.copyOfRange(GCM_IV_BYTES, blob.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }

    private fun keystoreKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec
                .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFS_NAME = "archivetune_devicesync_identity"
        const val KEY_SEED = "identity_seed_v1"
        const val KEY_DEVICE_ID = "device_id_v1"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "archivetune-devicesync-identity-v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
    }
}
