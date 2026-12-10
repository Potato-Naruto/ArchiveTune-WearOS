/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata as WireMetadata
import moe.rukamori.archivetune.models.MediaMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackRefMappingTest {
    private val song =
        MediaMetadata(
            id = "dQw4w9WgXcQ",
            title = "Song",
            artists =
                listOf(
                    MediaMetadata.Artist(id = null, name = "Artist One"),
                    MediaMetadata.Artist(id = null, name = "Artist Two"),
                ),
            duration = 213,
            thumbnailUrl = "https://img.example/c.jpg",
        )

    // media3 drops a tag on an item that has no URI (it lives in LocalConfiguration), and a URI
    // needs the Android framework, so the mapping is exercised through wireTrack() directly.
    private val noPlayerMetadata = WireMetadata.Builder().build()

    @Test
    fun `a tagged item keeps its identity, artist and length`() {
        val wire = wireTrack(song.id, song, noPlayerMetadata, 0L)!!

        assertEquals(song.id, wire.id)
        assertEquals("Song", wire.title)
        assertEquals("Artist One, Artist Two", wire.artist)
        // The tag carries seconds; the wire carries millis so the peer can draw progress.
        assertEquals(213_000L, wire.durationMs)
        assertEquals("https://img.example/c.jpg", wire.thumbnail)
    }

    @Test
    fun `an untagged item falls back to the player metadata`() {
        val playerMetadata =
            WireMetadata
                .Builder()
                .setTitle("Wire Title")
                .setArtist("Wire Artist")
                .setAlbumTitle("Wire Album")
                .build()

        val wire = wireTrack(song.id, null, playerMetadata, 0L)!!

        assertEquals("Wire Title", wire.title)
        assertEquals("Wire Artist", wire.artist)
        assertEquals("Wire Album", wire.album)
    }

    @Test
    fun `a measured duration wins over the tag`() {
        val wire = wireTrack(song.id, song, noPlayerMetadata, durationMs = 5_000L)!!

        assertEquals(5_000L, wire.durationMs)
    }

    @Test
    fun `an item without an id has nothing to send`() {
        assertNull(wireTrack("", song, noPlayerMetadata, 0L))
        assertNull(MediaItem.Builder().setTag(song).build().toWireTrack())
        assertNull("a blank id cannot name a track on the peer", MediaItem.Builder().setMediaId("  ").build().toWireTrack())
    }

    @Test
    fun `local ids are recognised`() {
        assertTrue(isLocalOnlyId("content://media/external/audio/1"))
        assertTrue(isLocalOnlyId("file:///storage/emulated/0/Music/a.mp3"))
        assertTrue(isLocalOnlyId("android.resource://moe.rukamori.archivetune/1"))
        assertTrue(isLocalOnlyId("/storage/emulated/0/Music/a.mp3"))
        assertTrue(isLocalOnlyId("C:\\Music\\a.mp3"))
        assertTrue(isLocalOnlyId("\\\\nas\\Music\\a.mp3"))
    }

    @Test
    fun `anything the peer can fetch itself is not local`() {
        assertFalse(isLocalOnlyId("dQw4w9WgXcQ"))
        assertFalse(isLocalOnlyId("https://example.com/a.mp3"))
        assertFalse(isLocalOnlyId(""))
    }
}
