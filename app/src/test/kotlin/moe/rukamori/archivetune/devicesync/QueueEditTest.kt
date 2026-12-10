/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.Assert.assertEquals
import org.junit.Test

class QueueEditTest {
    private fun track(id: String) = TrackRef(id = id, title = id, artist = "a", durationMs = 1_000L)

    @Test
    fun `play next goes straight behind the row that is playing`() {
        val current = listOf(track("a"), track("b"), track("c"))

        val merged = mergeQueueEdit(current, listOf(track("x")), currentIndex = 1, playNext = true)

        assertEquals(listOf("a", "b", "x", "c"), merged.map { it.id })
    }

    @Test
    fun `add to queue lands at the end`() {
        val current = listOf(track("a"), track("b"))

        val merged = mergeQueueEdit(current, listOf(track("x"), track("y")), currentIndex = 0, playNext = false)

        assertEquals(listOf("a", "b", "x", "y"), merged.map { it.id })
    }

    @Test
    fun `an index the mirror has outgrown does not throw`() {
        // The mirror and the player can be a heartbeat apart: a skip may already have shortened it.
        val merged = mergeQueueEdit(listOf(track("a")), listOf(track("x")), currentIndex = 9, playNext = true)
        assertEquals(listOf("a", "x"), merged.map { it.id })

        val intoEmpty = mergeQueueEdit(emptyList(), listOf(track("x")), currentIndex = 0, playNext = true)
        assertEquals(listOf("x"), intoEmpty.map { it.id })
    }

    @Test
    fun `a removal drops the rows it names and leaves the rest`() {
        val current = listOf(track("a"), track("b"), track("c"))

        assertEquals(listOf("a", "c"), mergeQueueRemoval(current, setOf("b")).map { it.id })
    }

    @Test
    fun `a removal the mirror does not hold changes nothing`() {
        // The mirror can be a heartbeat behind: a row it never had must not delete its neighbour.
        val current = listOf(track("a"), track("b"))

        assertEquals(current, mergeQueueRemoval(current, setOf("gone")))
    }

    @Test
    fun `a move anchors on the row that ends up behind the dragged one`() {
        val current = listOf(track("a"), track("b"), track("c"))

        // Dragging "a" onto "c"'s slot: it lands before "c", and "b" moves up.
        assertEquals(listOf("b", "a", "c"), mergeQueueMove(current, movedId = "a", beforeId = "c").map { it.id })
        assertEquals(listOf("c", "a", "b"), mergeQueueMove(current, movedId = "c", beforeId = "a").map { it.id })
        assertEquals(listOf("b", "c", "a"), mergeQueueMove(current, movedId = "a", beforeId = null).map { it.id })
    }

    @Test
    fun `a move of a row the mirror does not hold changes nothing`() {
        val current = listOf(track("a"), track("b"))

        assertEquals(current, mergeQueueMove(current, movedId = "gone", beforeId = "b"))
    }

    @Test
    fun `no tracks leaves the queue alone`() {
        val current = listOf(track("a"))

        assertEquals(current, mergeQueueEdit(current, emptyList(), currentIndex = 0, playNext = true))
    }
}
