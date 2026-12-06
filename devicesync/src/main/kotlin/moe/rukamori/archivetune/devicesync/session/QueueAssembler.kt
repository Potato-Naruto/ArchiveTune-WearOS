/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import moe.rukamori.archivetune.devicesync.wire.MAX_TRACKS_NEGOTIATED
import moe.rukamori.archivetune.devicesync.wire.QUEUE_CHUNK_TRACKS
import moe.rukamori.archivetune.devicesync.wire.State
import moe.rukamori.archivetune.devicesync.wire.TrackRef

/**
 * Rebuilds a queue from the `state` frames a player sends.
 *
 * Frames may arrive out of order, be duplicated, or be lost — the pipe is a socket, not a
 * transaction. The assembler therefore publishes only when every byte range of the current
 * snapshot version is present: a partial queue would let the controller tap a row and play a
 * different track on the peer, which is precisely the bug a queue mirror must not introduce.
 *
 * Not thread-safe; the session's receive loop is the only caller.
 */
class QueueAssembler {
    private var version: Int? = null
    private var total: Int = -1
    private val chunks = sortedMapOf<Int, List<TrackRef>>()

    /** Returns the complete queue once every chunk of the current version is present. */
    fun accept(state: State): List<TrackRef>? {
        val queue = state.queue ?: return null
        val start = state.queueStart ?: return null
        val total = state.queueTotal ?: return null
        val version = state.queueVersion ?: return null

        if (version < 0 || start < 0 || total < 0 || total > MAX_TRACKS_NEGOTIATED) return null
        if (queue.size > QUEUE_CHUNK_TRACKS) return null
        if (start + queue.size > total) return null

        val current = this.version
        when {
            current == null || version > current -> {
                this.version = version
                this.total = total
                chunks.clear()
            }

            version < current -> return null
            // A different total under the same version is malformed: a snapshot only changes
            // identity when its version changes.
            this.total != total -> return null
        }

        chunks[start] = queue
        return assemble()
    }

    fun reset() {
        version = null
        total = -1
        chunks.clear()
    }

    private fun assemble(): List<TrackRef>? {
        val size = total
        if (size < 0) return null
        if (size == 0) return emptyList()

        val result = ArrayList<TrackRef>(size)
        var cursor = 0
        while (cursor < size) {
            val chunk = chunks[cursor] ?: return null
            if (chunk.isEmpty()) return null
            result += chunk
            cursor += chunk.size
        }
        return if (result.size == size) result else null
    }
}
