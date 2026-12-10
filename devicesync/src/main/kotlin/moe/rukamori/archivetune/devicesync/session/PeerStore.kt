/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

/** This device, as advertised in a `hello`. */
data class LocalDevice(
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val groupTag: String,
)

/**
 * A peer we have met. [publicKey] is the whole of the trust relationship: once pinned, a
 * reconnect only has to prove possession of the matching private key.
 */
class Peer(
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val publicKey: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Peer) return false
        return deviceId == other.deviceId &&
            deviceName == other.deviceName &&
            platform == other.platform &&
            publicKey.contentEquals(other.publicKey)
    }

    override fun hashCode(): Int {
        var result = deviceId.hashCode()
        result = 31 * result + deviceName.hashCode()
        result = 31 * result + platform.hashCode()
        result = 31 * result + publicKey.contentHashCode()
        return result
    }

    override fun toString(): String = "Peer($deviceId, $deviceName, $platform)"
}

/**
 * Pinned peers and the approval-failure counter that throttles pairing attempts.
 *
 * The counter belongs here rather than in the handshake because it has to survive the failed
 * connection: a per-connection counter resets with every reconnect and throttles nothing.
 * Implementations must persist both halves (Android Keystore-backed DataStore, DPAPI on
 * Windows).
 */
interface PeerStore {
    fun pinned(deviceId: String): Peer?

    fun pin(peer: Peer)

    fun forget(deviceId: String)

    fun all(): List<Peer> = emptyList()

    fun failedApprovals(deviceId: String): Int = 0

    fun recordFailedApproval(deviceId: String) {}

    fun clearFailedApprovals(deviceId: String) {}
}

/** In-memory store for tests and for the first run before a platform store is wired. */
class InMemoryPeerStore(
    initial: List<Peer> = emptyList(),
) : PeerStore {
    private val peers = LinkedHashMap<String, Peer>()
    private val failures = HashMap<String, Int>()

    init {
        initial.forEach { peers[it.deviceId] = it }
    }

    override fun pinned(deviceId: String): Peer? = peers[deviceId]

    override fun pin(peer: Peer) {
        peers[peer.deviceId] = peer
    }

    override fun forget(deviceId: String) {
        peers.remove(deviceId)
        failures.remove(deviceId)
    }

    override fun all(): List<Peer> = peers.values.toList()

    override fun failedApprovals(deviceId: String): Int = failures[deviceId] ?: 0

    override fun recordFailedApproval(deviceId: String) {
        failures[deviceId] = (failures[deviceId] ?: 0) + 1
    }

    override fun clearFailedApprovals(deviceId: String) {
        failures.remove(deviceId)
    }
}
