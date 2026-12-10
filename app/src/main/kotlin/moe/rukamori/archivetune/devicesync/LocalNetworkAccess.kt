/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/**
 * Android 17 gates every local-network operation behind `ACCESS_LOCAL_NETWORK` for apps that
 * target API 37: `NsdManager` registration and browsing, the sync listener, and the inbound and
 * outbound sockets the handshake uses. Without the grant the phone never advertises, which from
 * the other device looks exactly like discovery being broken rather than a missing permission.
 *
 * Below API 37 the permission does not exist — LAN access comes with `INTERNET` — and requesting
 * an unknown permission is answered with an immediate denial, so both helpers check the version
 * before they talk to the permission system.
 */
const val ACCESS_LOCAL_NETWORK: String = "android.permission.ACCESS_LOCAL_NETWORK"

/** The first API level where local network access is a runtime permission. */
private const val API_LOCAL_NETWORK = 37

fun localNetworkPermissionRequired(): Boolean = Build.VERSION.SDK_INT >= API_LOCAL_NETWORK

fun hasLocalNetworkAccess(context: Context): Boolean =
    !localNetworkPermissionRequired() ||
        ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
