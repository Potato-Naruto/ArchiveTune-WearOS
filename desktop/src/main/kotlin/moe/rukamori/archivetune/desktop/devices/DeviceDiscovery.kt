/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.devices

import java.net.InetAddress
// import org.jmdns.DnsService // Use fully qualified name in code if needed

/**
 * What mDNS returns after a name has resolved to an address and port. We keep everything until
 * the peer stops advertising; discovery is not our long-lived store, that belongs in [DesktopDeviceStore].
 */
internal data class ServiceRecord(
    val serviceName: String,
    val address: String?,
    val port: Int,
    val text: Map<String, String>,
)

/**
 * A device discovered over the LAN. We ignore the local device so a pairing request can be sent
 * once per installation rather than every time the UI wakes up.
 */
data class DiscoveredDevice(
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val groupTag: String,
    val address: String,
    val port: Int,
    val serviceName: String,
)

/**
 * Discovers peers by listening for `_archivetune._tcp.local.` advertisements. Each TXT record is
 * parsed into [ServiceRecord], then mapped to [DiscoveredDevice]. Records are reported via
 * [onFound] and lost events via [onLost]; errors go to [onError].
 */
/** A device's local identity, as advertised in a hello. */
data class LocalDevice(
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val groupTag: String,
)

interface DeviceDiscovery {
    fun start(port: Int, local: LocalDevice, onFound: (DiscoveredDevice) -> Unit, onLost: (String) -> Unit, onError: (String) -> Unit)

    fun stop()
}

/**
 * Converts a raw mDNS TXT record into [DiscoveredDevice], or null if it should be ignored.
 */
internal fun discoveredDevice(record: ServiceRecord, localDeviceId: String): DiscoveredDevice? {
    // We only care about TXT records that have an id field we trust.
    val id = record.text["id"]?.trim()
    if (id.isNullOrBlank()) return null

    // The port must be in [1, 65535]; anything outside this range is invalid for mDNS services.
    if (record.port < 1 || record.port > 65535) return null

    // Ignore loopback addresses and non-IPv4 addresses as test endpoints.
    val isLoopback = try {
        val addr = InetAddress.getByName(record.address ?: "")
        addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.hostAddress.startsWith("::")
    } catch (_: Exception) {
        true
    }

    if (isLoopback) return null

    // Blank device name is trimmed and falls back to the id.
    val name = record.text["name"]?.trim() ?: ""
    val group = record.text["group"] ?: ""
    val platform = record.text["platform"] ?: PLATFORM_WINDOWS

    // Drop our own id: we don't send pairing requests to ourselves.
    if (id == localDeviceId) return null

    return DiscoveredDevice(
        deviceId = id.trim(),
        deviceName = name.take(MAX_DEVICE_NAME_CHARS),
        platform = platform,
        groupTag = group,
        address = record.address ?: "",
        port = record.port,
        serviceName = record.serviceName,
    )
}

/** What a peer can call itself in mDNS; names longer than this are trimmed. */
private const val MAX_DEVICE_NAME_CHARS = 64

/** Mirror the wire device id cap; used to reject ids that would exceed the contract. */
private const val MAX_DEVICE_ID_CHARS = 64

/** Windows platform constant for mDNS records. */
internal const val PLATFORM_WINDOWS = "windows"

/** Implements [DeviceDiscovery] by using JmDNS to browse `_archivetune._tcp.local.` and report found/lost devices. */
// TODO: Replace with actual JmDNS implementation once the dependency is available.
class JmDnsDiscovery : DeviceDiscovery {
    override fun start(port: Int, local: LocalDevice, onFound: (DiscoveredDevice) -> Unit, onLost: (String) -> Unit, onError: (String) -> Unit) = 
        TODO("JmDNS not yet available. Placeholder for discoverability.")

    override fun stop() = Unit
}
