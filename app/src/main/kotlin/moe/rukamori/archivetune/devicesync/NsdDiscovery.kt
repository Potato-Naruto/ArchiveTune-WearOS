/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import timber.log.Timber

/**
 * mDNS registration and browsing for `_archivetune._tcp`.
 *
 * Two Android-specific constraints shape this:
 *
 * 1. `NsdManager.resolveService` allows exactly one resolve in flight. Calling it again before
 *    the previous callback fires throws. So resolves are queued and drained one at a time.
 * 2. TXT attributes are only reliably present on a *resolved* service from API 34 up; below
 *    that `serviceInfo.attributes` can be empty after resolve. The device id is therefore
 *    encoded in the service name (`archivetune-<id>`), which always survives resolution, and
 *    the group tag is treated as absent rather than guessed when the TXT record is missing.
 */
class NsdDiscovery(
    private val context: Context,
) {
    private val nsdManager: NsdManager by lazy {
        context.getSystemService(Context.NSD_SERVICE) as NsdManager
    }

    private var registrationListener: NsdManager.RegistrationListener? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null

    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private val resolveLock = Any()

    fun register(
        serviceName: String,
        port: Int,
        attributes: Map<String, String>,
    ): Result<Unit> =
        runCatching {
            val info =
                NsdServiceInfo().apply {
                    this.serviceName = serviceName
                    this.serviceType = SERVICE_TYPE
                    this.port = port
                    attributes.forEach { (key, value) -> setAttribute(key, value) }
                }
            val listener =
                object : NsdManager.RegistrationListener {
                    override fun onServiceRegistered(info: NsdServiceInfo) {
                        Timber.tag(TAG).i("Registered %s", info.serviceName)
                    }

                    override fun onRegistrationFailed(
                        info: NsdServiceInfo,
                        errorCode: Int,
                    ) {
                        Timber.tag(TAG).w("Registration failed: %d", errorCode)
                    }

                    override fun onServiceUnregistered(info: NsdServiceInfo) = Unit

                    override fun onUnregistrationFailed(
                        info: NsdServiceInfo,
                        errorCode: Int,
                    ) = Unit
                }
            nsdManager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
            registrationListener = listener
        }

    fun discover(
        onFound: (NsdServiceInfo) -> Unit,
        onLost: (String) -> Unit,
        onFailure: (String) -> Unit,
    ) {
        if (discoveryListener != null) return
        val listener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {
                    Timber.tag(TAG).d("Discovery started")
                }

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    if (!serviceInfo.serviceType.contains(TYPE_LABEL)) return
                    enqueueResolve(serviceInfo, onFound)
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                    onLost(serviceInfo.serviceName)
                }

                override fun onDiscoveryStopped(serviceType: String) = Unit

                override fun onStartDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int,
                ) {
                    Timber.tag(TAG).w("Discovery failed to start: %d", errorCode)
                    onFailure("mDNS discovery could not start (code $errorCode)")
                }

                override fun onStopDiscoveryFailed(
                    serviceType: String,
                    errorCode: Int,
                ) {
                    Timber.tag(TAG).w("Discovery failed to stop: %d", errorCode)
                }
            }
        discoveryListener = listener
        runCatching { nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure {
                discoveryListener = null
                onFailure("mDNS discovery could not start: ${it.message}")
            }
    }

    fun stop() {
        discoveryListener?.let { listener ->
            runCatching { nsdManager.stopServiceDiscovery(listener) }
        }
        discoveryListener = null

        registrationListener?.let { listener ->
            runCatching { nsdManager.unregisterService(listener) }
        }
        registrationListener = null

        synchronized(resolveLock) {
            resolveQueue.clear()
            resolving = false
        }
    }

    private fun enqueueResolve(
        serviceInfo: NsdServiceInfo,
        onFound: (NsdServiceInfo) -> Unit,
    ) {
        val shouldStart =
            synchronized(resolveLock) {
                resolveQueue.addLast(serviceInfo)
                if (resolving) {
                    false
                } else {
                    resolving = true
                    true
                }
            }
        if (shouldStart) resolveNext(onFound)
    }

    private fun resolveNext(onFound: (NsdServiceInfo) -> Unit) {
        val next =
            synchronized(resolveLock) {
                resolveQueue.removeFirstOrNull().also { if (it == null) resolving = false }
            } ?: return

        runCatching {
            nsdManager.resolveService(
                next,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(
                        serviceInfo: NsdServiceInfo,
                        errorCode: Int,
                    ) {
                        Timber.tag(TAG).d("Resolve failed for %s: %d", serviceInfo.serviceName, errorCode)
                        resolveNext(onFound)
                    }

                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        onFound(serviceInfo)
                        resolveNext(onFound)
                    }
                },
            )
        }.onFailure {
            Timber.tag(TAG).d(it, "Could not request resolve")
            resolveNext(onFound)
        }
    }

    companion object {
        const val SERVICE_TYPE = "_archivetune._tcp."
        private const val TYPE_LABEL = "_archivetune._tcp"
        private const val TAG = "NsdDiscovery"
    }
}
