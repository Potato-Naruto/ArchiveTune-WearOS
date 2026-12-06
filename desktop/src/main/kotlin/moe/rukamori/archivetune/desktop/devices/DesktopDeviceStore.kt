/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.devices

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.desktop.account.DesktopAccountStore
import moe.rukamori.archivetune.devicesync.identity.Identity
import moe.rukamori.archivetune.devicesync.session.Peer
import moe.rukamori.archivetune.devicesync.session.PeerStore
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_WINDOWS
import moe.rukamori.archivetune.devicesync.wire.WireBase64
import java.io.File
import java.net.InetAddress
import java.util.UUID

/**
 * This installation's long-lived device identity and the peers it trusts.
 *
 * The private half is a 32-byte Ed25519 seed in plaintext `devices.json` under the same user
 * profile as `session.json`. That is a deliberate acceptance: the file already sits next to a
 * YouTube cookie, and the threat model is "someone else on the LAN", not "someone with the disk".
 *
 * The public half is derived from the seed on every start, so a lost seed really is a lost
 * identity — hence the seed, not the public key, is what the file stores.
 */
class DesktopDeviceStore(
    val root: File = DesktopAccountStore.defaultRoot(),
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val file: File get() = File(root, "devices.json")

    private var cached: StoredDevices? = null

    val identity: Identity by lazy { Identity.fromSeed(WireBase64.decode(data().identity.seed)) }

    val deviceId: String get() = data().identity.deviceId

    val deviceName: String get() = data().identity.deviceName

    val peerStore: PeerStore = DesktopPeerStore()

    private fun data(): StoredDevices {
        cached?.let { return it }
        synchronized(lock) {
            cached?.let { return it }
            val loaded = readOrCreate()
            cached = loaded
            return loaded
        }
    }

    private inline fun mutate(transform: (StoredDevices) -> StoredDevices) {
        synchronized(lock) {
            val updated = transform(data())
            cached = updated
            write(updated)
        }
    }

    private fun readOrCreate(): StoredDevices {
        val decoded =
            runCatching {
                if (file.isFile) json.decodeFromString<StoredDevices>(file.readText()) else null
            }.getOrNull()

        val identity = decoded?.identity?.normalized()
        if (identity != null) {
            val repaired =
                StoredDevices(
                    identity = identity,
                    // Drop entries whose key is not a usable Ed25519 public key: a peer we cannot
                    // verify is worse than no peer, because pairing would fail with a confusing
                    // signature error instead of asking to pair again.
                    peers = decoded.peers.filter { it.isValid() },
                    failedApprovals = decoded.failedApprovals.filterValues { it > 0 },
                )
            if (repaired != decoded) write(repaired)
            return repaired
        }

        // A corrupt or missing file must never stop the player starting, and must not be trusted
        // half-way either: a new identity starts with no peers, exactly like a fresh install.
        val fresh = StoredDevices(identity = freshIdentity(), peers = emptyList())
        write(fresh)
        return fresh
    }

    private fun freshIdentity(): StoredIdentity {
        val generated = Identity.generate()
        return StoredIdentity(
            seed = WireBase64.encode(generated.privateKey),
            deviceId = UUID.randomUUID().toString(),
            // A device name is for humans and mDNS; the id is what peers key on.
            deviceName = defaultDeviceName(),
        )
    }

    private fun write(value: StoredDevices) {
        val content = json.encodeToString(StoredDevices.serializer(), value)
        runCatching {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeText(content)
            if (!temp.renameTo(file)) {
                file.writeText(content)
                temp.delete()
            }
        }
    }

    private inner class DesktopPeerStore : PeerStore {
        override fun pinned(deviceId: String): Peer? =
            data().peers.firstOrNull { it.deviceId == deviceId }?.toPeer()

        override fun pin(peer: Peer) =
            mutate { stored ->
                stored.copy(peers = stored.peers.filterNot { it.deviceId == peer.deviceId } + peer.toStored())
            }

        override fun forget(deviceId: String) =
            mutate { stored ->
                stored.copy(
                    peers = stored.peers.filterNot { it.deviceId == deviceId },
                    failedApprovals = stored.failedApprovals - deviceId,
                )
            }

        override fun all(): List<Peer> = data().peers.map { it.toPeer() }

        override fun failedApprovals(deviceId: String): Int = data().failedApprovals[deviceId] ?: 0

        // The counter has to work for a peer that failed before it was ever pinned, so it lives
        // in its own map rather than on the peer entry.
        override fun recordFailedApproval(deviceId: String) =
            mutate { stored ->
                stored.copy(
                    failedApprovals =
                        stored.failedApprovals + (deviceId to (stored.failedApprovals[deviceId] ?: 0) + 1),
                )
            }

        override fun clearFailedApprovals(deviceId: String) =
            mutate { stored -> stored.copy(failedApprovals = stored.failedApprovals - deviceId) }
    }

    private fun StoredIdentity.normalized(): StoredIdentity? {
        val seedBytes = runCatching { WireBase64.decode(seed) }.getOrNull() ?: return null
        if (seedBytes.size != Identity.SEED_BYTES) return null

        val id =
            deviceId.trim().takeIf { it.isNotBlank() && it.length <= MAX_DEVICE_CHARS }
                ?: UUID.randomUUID().toString()
        val name = deviceName.trim().take(MAX_DEVICE_CHARS).ifBlank { defaultDeviceName() }

        return StoredIdentity(
            seed = WireBase64.encode(seedBytes),
            deviceId = id,
            deviceName = name,
        )
    }

    private fun StoredPeer.isValid(): Boolean =
        deviceId.isNotBlank() &&
            deviceId.length <= MAX_DEVICE_CHARS &&
            runCatching { WireBase64.decode(publicKey) }.getOrNull()?.size == Identity.PUBLIC_KEY_BYTES

    private fun StoredPeer.toPeer(): Peer =
        Peer(
            deviceId = deviceId,
            deviceName = deviceName.ifBlank { deviceId },
            platform = platform.ifBlank { PLATFORM_WINDOWS },
            publicKey = WireBase64.decode(publicKey),
        )

    private fun Peer.toStored(): StoredPeer =
        StoredPeer(
            deviceId = deviceId,
            deviceName = deviceName,
            platform = platform,
            publicKey = WireBase64.encode(publicKey),
        )

    private fun defaultDeviceName(): String {
        val computer = System.getenv("COMPUTERNAME").orEmpty().trim()
        if (computer.isNotEmpty()) return computer.take(MAX_DEVICE_CHARS)

        val host = runCatching { InetAddress.getLocalHost().hostName }.getOrNull().orEmpty().trim()
        if (host.isNotEmpty()) return host.take(MAX_DEVICE_CHARS)

        return "Windows PC"
    }

    companion object {
        /** Mirrors the wire's device id/name cap; both are trimmed there too. */
        private const val MAX_DEVICE_CHARS = 64
    }
}

@Serializable
internal data class StoredDevices(
    @SerialName("identity") val identity: StoredIdentity = StoredIdentity(),
    @SerialName("peers") val peers: List<StoredPeer> = emptyList(),
    @SerialName("failed_approvals") val failedApprovals: Map<String, Int> = emptyMap(),
)

@Serializable
internal data class StoredIdentity(
    @SerialName("seed") val seed: String = "",
    @SerialName("device_id") val deviceId: String = "",
    @SerialName("device_name") val deviceName: String = "",
)

@Serializable
internal data class StoredPeer(
    @SerialName("id") val deviceId: String,
    @SerialName("name") val deviceName: String = "",
    @SerialName("platform") val platform: String = PLATFORM_WINDOWS,
    @SerialName("key") val publicKey: String = "",
)
