/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import android.content.Context
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.devicesync.session.Peer
import moe.rukamori.archivetune.devicesync.session.PeerStore
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Pinned peers and failed-approval counters, persisted in app-private preferences.
 *
 * Plain JSON, not encrypted: a pinned public key is public by definition, and the failure
 * counter only needs to survive a restart. The identity seed — the one secret — is elsewhere,
 * wrapped by the Keystore.
 *
 * Not `DataStore`/Room because this is written a handful of times in a device's lifetime and
 * must be readable synchronously from `PeerStore`'s non-suspend API.
 */
@Singleton
class KeystorePeerStore @Inject constructor(
    @ApplicationContext context: Context,
) : PeerStore {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Synchronized
    override fun pinned(deviceId: String): Peer? = read().peers.firstOrNull { it.deviceId == deviceId }?.toPeer()

    @Synchronized
    override fun pin(peer: Peer) {
        val current = read()
        val updated =
            current.peers.filterNot { it.deviceId == peer.deviceId } + StoredPeer(
                deviceId = peer.deviceId,
                deviceName = peer.deviceName,
                platform = peer.platform,
                publicKey = Base64.encodeToString(peer.publicKey, Base64.NO_WRAP),
            )
        write(current.copy(peers = updated))
    }

    @Synchronized
    override fun forget(deviceId: String) {
        val current = read()
        write(
            current.copy(
                peers = current.peers.filterNot { it.deviceId == deviceId },
                failures = current.failures - deviceId,
            ),
        )
    }

    @Synchronized
    override fun all(): List<Peer> = read().peers.mapNotNull { it.toPeer() }

    @Synchronized
    override fun failedApprovals(deviceId: String): Int = read().failures[deviceId] ?: 0

    @Synchronized
    override fun recordFailedApproval(deviceId: String) {
        val current = read()
        write(current.copy(failures = current.failures + (deviceId to (current.failures[deviceId] ?: 0) + 1)))
    }

    @Synchronized
    override fun clearFailedApprovals(deviceId: String) {
        val current = read()
        if (deviceId !in current.failures) return
        write(current.copy(failures = current.failures - deviceId))
    }

    private fun read(): StoredPeers {
        val raw = prefs.getString(KEY_STATE, null) ?: return StoredPeers()
        return runCatching { json.decodeFromString(StoredPeers.serializer(), raw) }
            .getOrElse { StoredPeers() }
    }

    /** `commit`, not `apply`: a lost pin turns into a surprise re-pair, and a lost failure
     *  counter silently resets the pairing rate limit. Both are worth a few milliseconds. */
    private fun write(state: StoredPeers) {
        prefs.edit().putString(KEY_STATE, json.encodeToString(StoredPeers.serializer(), state)).commit()
    }

    private fun StoredPeer.toPeer(): Peer? =
        runCatching {
            Peer(
                deviceId = deviceId,
                deviceName = deviceName,
                platform = platform,
                publicKey = Base64.decode(publicKey, Base64.NO_WRAP),
            )
        }.getOrNull()

    @Serializable
    private data class StoredPeer(
        val deviceId: String,
        val deviceName: String,
        val platform: String,
        val publicKey: String,
    )

    @Serializable
    private data class StoredPeers(
        val peers: List<StoredPeer> = emptyList(),
        val failures: Map<String, Int> = emptyMap(),
    )

    private companion object {
        const val PREFS_NAME = "archivetune_devicesync_peers"
        const val KEY_STATE = "state_v1"
    }
}
