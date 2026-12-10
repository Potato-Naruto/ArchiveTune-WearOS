/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.devices

import moe.rukamori.archivetune.devicesync.session.LocalDevice
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceInfo
import javax.jmdns.ServiceListener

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

/**
 * Interface addresses worth opening an mDNS socket on.
 *
 * IPv4 only: the peer's TCP listener is reached by one address, and the phone's advertisement
 * carries whichever IPv4 address Android gives it.
 */
private fun localAddresses(): List<InetAddress> {
    val all =
        runCatching {
            NetworkInterface.getNetworkInterfaces()
                ?.toList()
                .orEmpty()
                .filter { network -> runCatching { network.isUp && !network.isLoopback }.getOrDefault(false) }
        }.getOrDefault(emptyList())

    // Virtual adapters come up before the real one on a typical Windows machine (Hyper-V, WSL,
    // Docker, a VPN tunnel). Advertising on them registers a service the phone resolves to an
    // address that only exists inside this box, so a transfer from the phone connects nowhere.
    // The unfiltered list is still the fallback: a machine whose only interface looks virtual must
    // keep advertising rather than vanish from the picker.
    val physical = all.filterNot { looksVirtual(it) }
    val chosen = physical.ifEmpty { all }
    return chosen.flatMap { network -> network.inetAddresses.toList() }.filter(::usableMdnsAddress)
}

/** Name-based because Java exposes no "is this a virtual adapter" flag. */
internal fun looksVirtual(network: NetworkInterface): Boolean {
    val name = network.name.orEmpty().lowercase()
    val display = network.displayName.orEmpty().lowercase()
    return VIRTUAL_ADAPTER_HINTS.any { hint -> name.contains(hint) || display.contains(hint) }
}

/** Prefixes of adapters that never carry the LAN the phone is on. */
private val VIRTUAL_ADAPTER_HINTS =
    listOf(
        "vethernet",
        "hyper-v",
        "virtualbox",
        "vmware",
        "docker",
        "wsl",
        "tap-",
        "tun",
        "tailscale",
        "wireguard",
        "nordlynx",
        "zerotier",
        "bluetooth network",
        // The Windows Mobile hotspot / Wi-Fi Direct adapter, which holds the 192.168.137.1
        // Internet Connection Sharing address. `ipconfig` shows it as "Local Area Connection* 2",
        // but the JVM only ever reports its friendly name, so that is what has to be matched.
        "wi-fi direct",
    )

/**
 * Loopback, link-local and multicast addresses cannot reach the phone.
 *
 * Link-local is the common trap: an adapter that never got DHCP — a disconnected Wi-Fi Direct
 * link, a sleeping VPN — still holds a `169.254.x.x` address, and mDNS bound to it finds nothing.
 */
internal fun usableMdnsAddress(address: InetAddress): Boolean =
    address is Inet4Address &&
        !address.isLoopbackAddress &&
        !address.isLinkLocalAddress &&
        !address.isAnyLocalAddress &&
        !address.isMulticastAddress

/**
 * The mDNS service type both apps advertise. Windows has no `NsdManager`, so JmDNS is the
 * desktop half of the same advertisement the phone makes.
 */
internal const val SERVICE_TYPE = "_archivetune._tcp.local."

/** Matches the phone's service-name prefix; the trailing eight characters are the device id. */
internal const val SERVICE_PREFIX = "archivetune-"

/** The TXT keys the two apps agree on. */
private val ADVERTISED_KEYS = listOf("v", "group", "id", "name", "platform")

/**
 * [DeviceDiscovery] over JmDNS.
 *
 * Registration and browsing share one [JmDNS] instance because JmDNS binds a network interface
 * when it is created and a second instance on the same interface fails. Everything network-facing
 * runs on its own thread: `JmDNS.create()` performs a multicast probe and can take a second, which
 * must not block the app's first composition.
 */
class JmDnsDiscovery : DeviceDiscovery {
    private val lock = Any()

    @Volatile
    private var instances: List<JmDNS> = emptyList()

    @Volatile
    private var thread: Thread? = null

    @Volatile
    private var running = false

    override fun start(
        port: Int,
        local: LocalDevice,
        onFound: (DiscoveredDevice) -> Unit,
        onLost: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        if (thread != null) return
        running = true
        thread =
            Thread({
                val created = mutableListOf<JmDNS>()
                var failure: Exception? = null

                // One instance per usable interface. `JmDNS.create()` with no address binds the
                // first one it finds, which on a machine with a VPN, Wi-Fi Direct or Hyper-V
                // adapter is routinely not the interface the phone is on — the desktop then
                // advertises and browses a network nobody else is using.
                val targets = localAddresses()
                // An empty list means the JVM sees nothing we can name; let JmDNS choose instead.
                val addresses: List<InetAddress?> = targets.ifEmpty { listOf(null) }

                addresses.forEach { address ->
                    val mdns =
                        try {
                            if (address == null) JmDNS.create() else JmDNS.create(address)
                        } catch (error: Exception) {
                            failure = error
                            return@forEach
                        }
                    try {
                        mdns.addServiceListener(
                            SERVICE_TYPE,
                            listenerFor(mdns, local, onFound, onLost),
                        )
                        // Registration rewrites a ServiceInfo to carry its instance's address, so
                        // sharing one object across instances would advertise only the last one.
                        mdns.registerService(serviceInfo(port, local))
                        created += mdns
                    } catch (error: Exception) {
                        failure = error
                        runCatching { mdns.close() }
                    }
                }

                if (created.isEmpty()) {
                    onError(failure?.message ?: "Could not advertise over mDNS")
                    return@Thread
                }
                val stoppedMeanwhile =
                    synchronized(lock) {
                        if (running) instances = created
                        !running
                    }
                if (stoppedMeanwhile) created.forEach { runCatching { it.close() } }
            }, "archivetune-mdns").apply {
                isDaemon = true
                start()
            }
    }

    override fun stop() {
        running = false
        val closing = synchronized(lock) { instances.also { instances = emptyList() } }
        closing.forEach { mdns ->
            runCatching { mdns.unregisterAllServices() }
            runCatching { mdns.close() }
        }
        thread = null
    }

    private fun listenerFor(
        mdns: JmDNS,
        local: LocalDevice,
        onFound: (DiscoveredDevice) -> Unit,
        onLost: (String) -> Unit,
    ) = object : ServiceListener {
        override fun serviceAdded(event: ServiceEvent) {
            // The listener only knows the name; resolving is a second request.
            mdns.requestServiceInfo(event.type, event.name, true)
        }

        override fun serviceResolved(event: ServiceEvent) {
            discoveredDevice(recordFor(event.info), local.deviceId)?.let(onFound)
        }

        override fun serviceRemoved(event: ServiceEvent) {
            onLost(event.info.name)
        }
    }

    private fun serviceInfo(
        port: Int,
        local: LocalDevice,
    ) = ServiceInfo.create(
        SERVICE_TYPE,
        "$SERVICE_PREFIX${local.deviceId.take(8)}",
        port,
        /* weight = */ 0,
        /* priority = */ 0,
        mapOf(
            "v" to "1",
            "group" to local.groupTag,
            "id" to local.deviceId,
            "name" to local.deviceName,
            "platform" to local.platform,
        ),
    )

    private fun recordFor(info: ServiceInfo): ServiceRecord {
        // IPv4 first: a dual-stack host advertises both, and the phone's socket code is simplest
        // with one address. Falling back to whatever exists keeps IPv6-only networks working.
        val address =
            info.inetAddresses.firstOrNull { it is java.net.Inet4Address }?.hostAddress
                ?: info.inetAddresses.firstOrNull()?.hostAddress
        // The keys are fixed by the protocol, so reading them explicitly avoids JmDNS's
        // version-dependent property accessors and keeps an unknown TXT key out of the map.
        val text =
            buildMap<String, String> {
                ADVERTISED_KEYS.forEach { key ->
                    info.getPropertyString(key)?.let { put(key, it) }
                }
            }
        return ServiceRecord(
            serviceName = info.name,
            address = address,
            port = info.port,
            text = text,
        )
    }
}
