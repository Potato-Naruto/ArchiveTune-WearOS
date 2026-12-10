/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.browse

import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The boundary between a search page and a queue.
 *
 * Everything asserted here is a value the player will act on later, so the tests use the exact
 * units and the exact wire type rather than a looser intermediate.
 */
class SongQueueTest {
    @Test
    fun `duration is converted from seconds to milliseconds`() {
        val track = song(duration = 213).toTrackRef()

        assertEquals(213_000L, track.durationMs)
    }

    @Test
    fun `an unknown duration becomes zero rather than a negative`() {
        val track = song(duration = null).toTrackRef()

        assertEquals(0L, track.durationMs)
    }

    @Test
    fun `several credited artists are joined instead of dropped`() {
        val track =
            song(artists = listOf(Artist("Daft Punk", null), Artist("Pharrell Williams", null)))
                .toTrackRef()

        assertEquals("Daft Punk, Pharrell Williams", track.artist)
    }

    @Test
    fun `the video id is carried through unchanged`() {
        val track = song(id = "dQw4w9WgXcQ").toTrackRef()

        assertEquals("dQw4w9WgXcQ", track.id)
        assertTrue(track.title.isNotBlank())
    }

    @Test
    fun `albums are containers, not queue entries`() {
        val album =
            AlbumItem(
                browseId = "MPREb_album",
                playlistId = "OLAK5uy_album",
                title = "Discovery",
                artists = listOf(Artist("Daft Punk", "UC_artist")),
                thumbnail = "https://example.invalid/cover.jpg",
            )

        val queue = listOf<YTItem>(album, song(id = "song-1")).toSongQueue()

        // One song survives; the album must not be queued as if its browse id were a video id.
        assertEquals(listOf("song-1"), queue.map { it.id })
    }

    private fun song(
        id: String = "song-1",
        duration: Int? = 210,
        artists: List<Artist> = listOf(Artist("An Artist", null)),
    ) = SongItem(
        id = id,
        title = "A Title",
        artists = artists,
        duration = duration,
        thumbnail = "https://example.invalid/thumb.jpg",
    )
}
