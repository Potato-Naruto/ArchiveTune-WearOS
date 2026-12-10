/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.devices

import moe.rukamori.archivetune.devicesync.session.PeerInfo

/** Marker for "play here", so the picker's selection is one id space like the phone's. */
const val LOCAL_DEVICE_ID = "__local__"

enum class DeviceChoiceStatus {
    PLAYING_HERE,
    PLAYING_THERE,
    PAIRED,
    NOT_PAIRED,
    OFFLINE,
}

data class DeviceChoice(
    val deviceId: String,
    val name: String,
    val status: DeviceChoiceStatus,
    val selectable: Boolean,
)

/**
 * The header chip's text: where a click on a song will actually play.
 *
 * Derived from the same three facts the routing itself uses, so it cannot drift from it: whether
 * a peer holds playback, the name that peer is known by, and whether any other device exists at
 * all. The last case keeps the chip saying "Play on" — an offer, not a state — before pairing.
 */
fun playOnIndicator(
    remoteActive: Boolean,
    remoteName: String?,
    hasKnownDevices: Boolean,
): String =
    when {
        remoteActive -> "Playing on ${remoteName ?: "another device"}"
        hasKnownDevices -> "Playing here"
        else -> "Play on"
    }

/**
 * The picker's contents, kept out of Compose so the ordering rules are testable.
 *
 * Same order as the phone's picker: this computer first, then trusted peers, then unpaired ones,
 * then paired devices that are known but not advertising. The absent ones stay visible and
 * disabled rather than disappearing, because a device the user paired vanishing looks like pairing
 * was lost.
 */
fun deviceChoices(
    localName: String,
    discovered: List<PeerInfo>,
    pairedButAbsent: List<Pair<String, String>>,
    activeDeviceId: String?,
): List<DeviceChoice> {
    val choices = mutableListOf<DeviceChoice>()

    choices +=
        DeviceChoice(
            deviceId = LOCAL_DEVICE_ID,
            name = localName,
            status = if (activeDeviceId == null) DeviceChoiceStatus.PLAYING_HERE else DeviceChoiceStatus.PAIRED,
            selectable = true,
        )

    discovered
        .sortedWith(compareByDescending<PeerInfo> { it.paired }.thenBy { it.deviceName.lowercase() })
        .forEach { peer ->
            choices +=
                DeviceChoice(
                    deviceId = peer.deviceId,
                    name = peer.deviceName,
                    status =
                        when {
                            peer.deviceId == activeDeviceId -> DeviceChoiceStatus.PLAYING_THERE
                            peer.paired -> DeviceChoiceStatus.PAIRED
                            else -> DeviceChoiceStatus.NOT_PAIRED
                        },
                    selectable = true,
                )
        }

    pairedButAbsent
        .filter { (id, _) -> discovered.none { it.deviceId == id } }
        .sortedBy { (_, name) -> name.lowercase() }
        .forEach { (id, name) ->
            choices +=
                DeviceChoice(
                    deviceId = id,
                    name = name,
                    status = DeviceChoiceStatus.OFFLINE,
                    selectable = false,
                )
        }

    return choices
}
