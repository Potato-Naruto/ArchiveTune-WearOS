/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.ui.devicesync

import moe.rukamori.archivetune.devicesync.session.PeerInfo

/** Marker used for "play here", so the picker's selection state is one id space. */
const val LOCAL_DEVICE_ID = "__local__"

enum class PlayOnStatus {
    PLAYING_HERE,
    PLAYING_THERE,
    PAIRED,
    NOT_PAIRED,
    OFFLINE,
}

data class PlayOnEntry(
    val deviceId: String,
    val name: String,
    val status: PlayOnStatus,
    val selectable: Boolean,
)

/**
 * The picker's contents, kept out of Compose so the ordering rules are testable without a
 * rendering harness.
 *
 * Order is deliberate: this device first (it is the answer nine times out of ten), then peers
 * we already trust, then unpaired ones, then paired devices that are known but not currently
 * advertising — those last ones are shown disabled rather than hidden, because silently
 * dropping a device the user paired looks like pairing was lost.
 */
fun playOnEntries(
    localName: String,
    discovered: List<PeerInfo>,
    pairedButAbsent: List<Pair<String, String>>,
    activeDeviceId: String?,
): List<PlayOnEntry> {
    val entries = mutableListOf<PlayOnEntry>()

    entries +=
        PlayOnEntry(
            deviceId = LOCAL_DEVICE_ID,
            name = localName,
            status = if (activeDeviceId == null) PlayOnStatus.PLAYING_HERE else PlayOnStatus.PAIRED,
            selectable = true,
        )

    discovered
        .sortedWith(compareByDescending<PeerInfo> { it.paired }.thenBy { it.deviceName.lowercase() })
        .forEach { peer ->
            entries +=
                PlayOnEntry(
                    deviceId = peer.deviceId,
                    name = peer.deviceName,
                    status =
                        when {
                            peer.deviceId == activeDeviceId -> PlayOnStatus.PLAYING_THERE
                            peer.paired -> PlayOnStatus.PAIRED
                            else -> PlayOnStatus.NOT_PAIRED
                        },
                    selectable = true,
                )
        }

    pairedButAbsent
        .filter { (id, _) -> discovered.none { it.deviceId == id } }
        .sortedBy { (_, name) -> name.lowercase() }
        .forEach { (id, name) ->
            entries +=
                PlayOnEntry(
                    deviceId = id,
                    name = name,
                    status = PlayOnStatus.OFFLINE,
                    selectable = false,
                )
        }

    return entries
}

/**
 * `"482913"` -> `"482 913"`: the pairing dialog shows six digits in two groups of three so it can
 * be read aloud and compared against the other screen without losing your place.
 */
fun groupedPairingCode(code: String): String {
    val digits = code.filter { it.isDigit() }.take(6)
    if (digits.length <= 3) return digits
    return "${digits.substring(0, 3)} ${digits.substring(3)}"
}

/** True only for a complete six-digit code, so the Allow button stays disabled until then. */
fun isCompletePairingCode(input: String): Boolean = input.count { it.isDigit() } == 6
