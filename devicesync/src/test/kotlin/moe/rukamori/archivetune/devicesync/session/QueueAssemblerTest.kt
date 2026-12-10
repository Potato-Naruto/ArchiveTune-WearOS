/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import moe.rukamori.archivetune.devicesync.wire.QUEUE_CHUNK_TRACKS
import moe.rukamori.archivetune.devicesync.wire.State
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The controller rebuilds a queue from `state` chunks, which can arrive in any order and can be
 * lost. Publishing a half-built queue would show the user a queue that does not match the player's,
 * and selecting a row would play the wrong track — so "never publish unless every chunk is present"
 * is the rule these tests pin.
 */
class QueueAssemblerTest {
    private val tracks = (1..2_000).map { TrackRef("v$it", "T$it", "A", 1_000) }

    @Test
    fun `assembles two thousand tracks from ten chunks`() {
        val assembler = QueueAssembler()
        var complete: List<TrackRef>? = null
        (0 until 2_000 step QUEUE_CHUNK_TRACKS).forEach { start ->
            complete = assembler.accept(state(tracks, start, 2_000, version = 1)) ?: complete
        }
        assertEquals(tracks, complete)
    }

    @Test
    fun `out of order chunks still assemble`() {
        val starts = (0 until 2_000 step QUEUE_CHUNK_TRACKS).toList().reversed()
        val assembler = QueueAssembler()
        var complete: List<TrackRef>? = null
        starts.forEach { start ->
            complete = assembler.accept(state(tracks, start, 2_000, version = 1)) ?: complete
        }
        assertEquals(tracks, complete)
    }

    @Test
    fun `a duplicate chunk is idempotent`() {
        val assembler = QueueAssembler()
        var complete: List<TrackRef>? = null
        (0 until 2_000 step QUEUE_CHUNK_TRACKS).forEach { start ->
            if (start == 0) complete = assembler.accept(state(tracks, 0, 2_000, version = 1)) ?: complete
            complete = assembler.accept(state(tracks, start, 2_000, version = 1)) ?: complete
        }
        assertEquals(tracks, complete)
        assertEquals(2_000, complete?.size)
    }

    @Test
    fun `a newer version discards the partial queue`() {
        val newer = tracks.map { it.copy(title = "N${it.title}") }
        val assembler = QueueAssembler()
        // Half of version 1.
        listOf(0, 200, 400).forEach { start ->
            assertNull(assembler.accept(state(tracks, start, 2_000, version = 1)))
        }
        // Version 2 starts over; only the new snapshot may be published.
        var complete: List<TrackRef>? = null
        (0 until 2_000 step QUEUE_CHUNK_TRACKS).forEach { start ->
            complete = assembler.accept(state(newer, start, 2_000, version = 2)) ?: complete
        }
        assertEquals(newer, complete)
    }

    @Test
    fun `an older version is ignored`() {
        val assembler = QueueAssembler()
        assembler.accept(state(tracks, 0, 2_000, version = 5))
        assertNull(assembler.accept(state(tracks, 200, 2_000, version = 4)))
    }

    @Test
    fun `a missing chunk never publishes`() {
        val assembler = QueueAssembler()
        val starts = (0 until 2_000 step QUEUE_CHUNK_TRACKS).filter { it != 1_000 }
        starts.forEach { start ->
            assertNull(assembler.accept(state(tracks, start, 2_000, version = 1)))
        }
    }

    @Test
    fun `malformed fields are ignored`() {
        val assembler = QueueAssembler()
        val base = state(tracks, 0, 2_000, version = 1)

        assertNull("missing total", assembler.accept(base.copy(queueTotal = null)))
        assertNull("missing start", assembler.accept(base.copy(queueStart = null)))
        assertNull("missing version", assembler.accept(base.copy(queueVersion = null)))
        assertNull("missing queue", assembler.accept(base.copy(queue = null)))
        assertNull("negative start", assembler.accept(base.copy(queueStart = -1)))
        assertNull("total above the cap", assembler.accept(base.copy(queueTotal = 5_001)))
        assertNull(
            "chunk larger than the chunk size",
            assembler.accept(base.copy(queue = tracks.take(QUEUE_CHUNK_TRACKS + 1), queueTotal = 2_000)),
        )
        assertNull("chunk runs past the total", assembler.accept(base.copy(queueTotal = 100)))
    }

    @Test
    fun `an empty queue publishes an empty list`() {
        val assembler = QueueAssembler()
        assertEquals(emptyList<TrackRef>(), assembler.accept(state(emptyList(), 0, 0, version = 1)))
    }

    private fun state(
        source: List<TrackRef>,
        start: Int,
        total: Int,
        version: Int,
    ): State {
        val end = minOf(start + QUEUE_CHUNK_TRACKS, total)
        return State(
            track = source.getOrNull(start),
            index = start,
            positionMs = 0,
            playing = false,
            queueLength = total,
            queue = source.subList(start, minOf(end, source.size)),
            queueStart = start,
            queueTotal = total,
            queueVersion = version,
        )
    }
}
