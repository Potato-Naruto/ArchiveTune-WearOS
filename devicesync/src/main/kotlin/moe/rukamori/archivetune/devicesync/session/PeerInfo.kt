/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

/**
 * A device visible on the LAN. Discovery fills [address]/[port]/[groupTag]; the pinned state
 * comes from the [PeerStore], never from the advertisement — an mDNS TXT record is unauthenticated,
 * so "paired" must not be inferred from anything a stranger can write.
 */
data class PeerInfo(
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val address: String,
    val port: Int,
    val groupTag: String,
    val paired: Boolean,
)

/** What a transfer needs from the sending device's queue. */
data class QueueSnapshot(
    val queue: List<moe.rukamori.archivetune.devicesync.wire.TrackRef>,
    val index: Int,
    val positionMs: Long,
    val playing: Boolean,
)

/**
 * A first-contact approval the human has to answer.
 *
 * [code] is generated here and shown on the *approving* device; the other device types it.
 * [id] is an opaque handle for [respond] — deliberately not the device id, so a stale dialog
 * cannot approve a different connection that reused the same id.
 */
data class ApprovalRequest(
    val id: String,
    val peer: Peer,
    val code: String,
)

/**
 * The other half of approval: this device must type the code that the peer is displaying.
 * [id] is a per-prompt handle so a stale dialog cannot answer a later connection.
 */
data class PairingPrompt(
    val id: String,
    val peerName: String,
)
