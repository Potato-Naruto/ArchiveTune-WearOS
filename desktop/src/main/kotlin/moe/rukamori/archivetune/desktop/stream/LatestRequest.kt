/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.stream

import java.util.concurrent.atomic.AtomicInteger

/**
 * Makes the newest request win.
 *
 * Queue changes are synchronous but resolution is not. Pressing next while track A is still
 * resolving would otherwise let A's URL arrive late and start playing over B, which looks like a
 * skip that went backwards. Call [begin] when a track is requested and [isCurrent] before acting
 * on the result.
 *
 * Atomic rather than a plain counter because a resolution completes on a background dispatcher
 * while the request arrives on the UI thread.
 */
internal class LatestRequest {
    private val counter = AtomicInteger(0)

    fun begin(): Int = counter.incrementAndGet()

    fun isCurrent(token: Int): Boolean = counter.get() == token
}
