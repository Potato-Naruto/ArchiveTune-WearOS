/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.sort

import moe.rukamori.archivetune.desktop.account.PlaylistSummary
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * Sorting is presentation only, so the rules that matter are the ones a listener can see: a
 * playlist sorted by title keeps two same-titled tracks in their original order, and a track whose
 * duration the library never reported does not jump to the top just because it counts as zero.
 */
class SortingTest {
    private val tracks =
        listOf(
            TrackRef("1", "banana", "Zed", 200_000),
            TrackRef("2", "Apple", "amy", 0),
            TrackRef("3", "cherry", "", 100_000),
            TrackRef("4", "apple", "Amy", 300_000),
        )
    private val playlists =
        listOf(
            PlaylistSummary("p1", "Road trip", "Zed", null, null),
            PlaylistSummary("p2", "ambient", "amy", null, null),
            PlaylistSummary("p3", "Focus", null, null, null),
        )

    @Test
    fun `original ignores descending`() {
        assertSame(tracks, tracks.sortedFor(TrackSortKey.Original, descending = true))
    }

    @Test
    fun `titles are compared case-insensitively and ties keep original order`() {
        val sorted = tracks.sortedFor(TrackSortKey.Title)
        assertEquals(listOf("Apple", "apple", "banana", "cherry"), sorted.map { it.title })
        assertEquals(listOf("2", "4"), sorted.take(2).map { it.id })
    }

    @Test
    fun `descending reverses values but keeps blank artists last`() {
        val sorted = tracks.sortedFor(TrackSortKey.Artist, descending = true)
        assertEquals(listOf("Zed", "amy", "Amy", ""), sorted.map { it.artist })
    }

    @Test
    fun `zero duration stays last in both directions`() {
        assertEquals(listOf("3", "1", "4", "2"), tracks.sortedFor(TrackSortKey.Duration).map { it.id })
        assertEquals(listOf("4", "1", "3", "2"), tracks.sortedFor(TrackSortKey.Duration, descending = true).map { it.id })
    }

    @Test
    fun `playlist authors sort with blanks last`() {
        val sorted = playlists.sortedFor(PlaylistSortKey.Author)
        assertEquals(listOf("amy", "Zed", null), sorted.map { it.author })
    }

    @Test
    fun `playlist titles are case-insensitive`() {
        val sorted = playlists.sortedFor(PlaylistSortKey.Title)
        assertEquals(listOf("ambient", "Focus", "Road trip"), sorted.map { it.title })
    }

    @Test
    fun `unknown stored keys fall back to original`() {
        assertEquals(TrackSortKey.Original, TrackSortKey.fromStorage("sideways"))
        assertEquals(PlaylistSortKey.Original, PlaylistSortKey.fromStorage(null))
        assertEquals(TrackSortKey.Title, TrackSortKey.fromStorage("TITLE"))
    }
}
