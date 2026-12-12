/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop

import moe.rukamori.archivetune.desktop.account.DesktopAccountStore
import java.io.File

/**
 * A quit request from the installer's helper instance to the running window.
 *
 * A file rather than a socket: the helper is a second copy of this app that only lives for the
 * length of an uninstall, so it must not need the sync port or the device protocol to say four
 * bytes. The request is written where the running instance already looks for its settings, and the
 * running instance deletes it as it handles it — which is also the helper's signal that the exit
 * actually happened, not just that the request was delivered.
 */
internal object QuitRequest {
    private fun file(root: File): File = File(root, "quit.request")

    fun write(root: File = DesktopAccountStore.defaultRoot()): File =
        file(root).also { request ->
            request.parentFile?.mkdirs()
            request.writeText(System.currentTimeMillis().toString())
        }

    fun consume(root: File = DesktopAccountStore.defaultRoot()): Boolean {
        val request = file(root)
        if (!request.isFile) return false
        request.delete()
        return true
    }
}
