/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.devices

import java.io.File
import moe.rukamori.archivetune.devicesync.wire.TrackRef

/**
 * Guards against handing a queue over the wire that contains tracks only one device can play.
 *
 * A local file is stored on this computer and cannot be read by a phone or another PC. An
 * `https://` URL is fine because the receiving device can fetch it itself, and a YouTube id is
 * always handoffable: the receiver resolves it, which is also why a resolved `googlevideo` URL is
 * never what we would prefer to send (those are bound to the resolving machine's address).
 */
fun handoffBlockedReason(queue: List<TrackRef>): String? {
    val blocked = queue.count { isLocalPathId(it.id) }
    return if (blocked == 0) {
        null
    } else {
        "Cannot hand off a queue with $blocked local file(s): only this computer can play local paths."
    }
}

/**
 * True when [id] names a file on this machine rather than something the peer can fetch.
 *
 * Deliberately not `File(id).isAbsolute`: that answers differently depending on which OS runs the
 * check, and the peer's inability to read `C:\\music` does not change because this build ran on
 * Linux. A drive letter, a POSIX root, a UNC share and a `file:` URL are all local by definition.
 */
internal fun isLocalPathId(id: String): Boolean {
    val trimmed = id.trim()
    if (trimmed.isEmpty()) return false
    if (trimmed.startsWith("file:", ignoreCase = true)) return true
    if (trimmed.startsWith("\\\\") || trimmed.startsWith("//")) return true
    if (trimmed.startsWith("/") || trimmed.startsWith("\\")) return true
    return trimmed.length >= 3 &&
        trimmed[0].isLetter() &&
        trimmed[1] == ':' &&
        (trimmed[2] == '\\' || trimmed[2] == '/')
}
