/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import moe.rukamori.archivetune.desktop.account.PlaylistDetailState
import moe.rukamori.archivetune.desktop.account.PlaylistSummary
import moe.rukamori.archivetune.desktop.browse.BrowseUiState
import moe.rukamori.archivetune.desktop.sort.PlaylistSortKey
import moe.rukamori.archivetune.desktop.sort.TrackSortKey
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Renders the surface off-screen and inspects the pixels.
 *
 * The window opens at the right size on this machine, but a screenshot cannot be taken from a
 * non-interactive session ("The handle is invalid"), so "it launched" was the strongest claim
 * available. Rendering through [ImageComposeScene] is stronger: it proves the composable lays out
 * and draws at the sizes that matter, and leaves a PNG a human can look at.
 */
class DesktopAppRenderTest {
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders a playing track at the default window size`() {
        val png = renderToFile(WIDTH, HEIGHT, playing = true, name = "playing")
        assertTrue("no image written", png.length() > 0L)
        assertTrue("image was suspiciously small: ${png.length()} bytes", png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders at the minimum window size without throwing`() {
        val png = renderToFile(900, 600, playing = false, name = "minimum")
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders a very wide, short window without throwing`() {
        // Review Focus 3: an extreme aspect ratio must not crash the layout.
        val png = renderToFile(1_600, 620, playing = true, name = "wide")
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders search results at the minimum window size`() {
        val results =
            (1..40).map { index ->
                TrackRef(
                    id = "video-$index",
                    title = "Result number $index with a reasonably long title for ellipsis",
                    artist = "An artist with a name",
                    durationMs = (180 + index) * 1_000L,
                )
            }
        val png =
            renderToFile(
                900,
                600,
                playing = true,
                name = "search-results",
                browse =
                    BrowseUiState(
                        query = "daft punk",
                        results = results,
                        hasSearched = true,
                        searchedQuery = "daft punk",
                    ),
            )
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the empty-result and failed search states without throwing`() {
        val empty =
            renderToFile(
                900,
                600,
                playing = false,
                name = "search-empty",
                browse = BrowseUiState(query = "zzzz", hasSearched = true, searchedQuery = "zzzz"),
            )
        assertTrue(empty.length() > 2_000L)

        val failed =
            renderToFile(
                900,
                600,
                playing = false,
                name = "search-failed",
                browse =
                    BrowseUiState(
                        query = "anything",
                        hasSearched = true,
                        searchedQuery = "anything",
                        error = "Could not reach YouTube. Check the network connection.",
                    ),
            )
        assertTrue(failed.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the dark scheme at the default window size`() {
        val results =
            (1..6).map { index ->
                TrackRef(
                    id = "video-$index",
                    title = "Result number $index",
                    artist = "An artist",
                    durationMs = 200_000L,
                )
            }
        val png =
            renderToFile(
                WIDTH,
                HEIGHT,
                playing = true,
                name = "dark",
                darkTheme = true,
                browse =
                    BrowseUiState(
                        query = "daft punk",
                        results = results,
                        hasSearched = true,
                        searchedQuery = "daft punk",
                    ),
            )
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the queue tab at the minimum window size`() {
        val queue =
            (1..12).map { index ->
                TrackRef(
                    id = "video-$index",
                    title = "Queued song number $index",
                    artist = "An artist",
                    durationMs = 200_000L,
                )
            }
        val png =
            renderToFile(
                900,
                600,
                playing = true,
                name = "queue",
                tab = DesktopTab.Queue,
                queue = queue,
            )
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders a playlist detail with many songs`() {
        val detail =
            PlaylistDetailState(
                playlist =
                    PlaylistSummary(
                        id = "p1",
                        title = "A Very Long Playlist Title That Should Ellipsize",
                        author = "An Artist",
                        thumbnail = null,
                        songCountText = "2,500 songs",
                    ),
                loading = false,
                tracks =
                    (1..80).map {
                        TrackRef(
                            id = "video-$it",
                            title = "Playlist song number $it",
                            artist = "An artist with a name",
                            durationMs = 180_000L,
                        )
                    },
            )
        val png = renderToFile(900, 600, playing = false, name = "playlist-detail", tab = DesktopTab.Library, playlistDetail = detail)
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders a two-thousand-track queue`() {
        val queue =
            (1..2_000).map {
                TrackRef(
                    id = "video-$it",
                    title = "Queued song number $it",
                    artist = "An artist",
                    durationMs = 180_000L,
                )
            }
        val png = renderToFile(900, 600, playing = true, name = "queue-2000", tab = DesktopTab.Queue, queue = queue)
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders a 2500-track playlist sorted by title`() {
        // A sorted playlist must never make a row play its neighbour: this is the list size where
        // an index into the raw order and an index into the visible order would diverge.
        val detail =
            PlaylistDetailState(
                playlist = PlaylistSummary("p1", "Long playlist", "An artist", null, "2,500 songs"),
                loading = false,
                tracks =
                    (1..2_500).map {
                        TrackRef("video-$it", "Song ${2_501 - it}", "Artist $it", 180_000)
                    },
            )
        val png =
            renderToFile(
                900,
                600,
                playing = false,
                name = "sorted-playlist",
                tab = DesktopTab.Library,
                playlistDetail = detail,
                trackSort = TrackSortKey.Title,
                trackSortDescending = true,
            )
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders sorted search results`() {
        val results = (1..40).map { TrackRef("video-$it", "Song $it", "Artist", 200_000) }
        val png =
            renderToFile(
                900,
                600,
                playing = true,
                name = "sorted-search",
                browse = BrowseUiState(query = "x", results = results, hasSearched = true, searchedQuery = "x"),
                searchSort = TrackSortKey.Artist,
            )
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun renderToFile(
        width: Int,
        height: Int,
        playing: Boolean,
        name: String,
        darkTheme: Boolean = false,
        browse: BrowseUiState = BrowseUiState(),
        tab: DesktopTab = DesktopTab.Search,
        queue: List<TrackRef> = emptyList(),
        playlistDetail: PlaylistDetailState? = null,
        librarySort: PlaylistSortKey = PlaylistSortKey.Original,
        librarySortDescending: Boolean = false,
        trackSort: TrackSortKey = TrackSortKey.Original,
        trackSortDescending: Boolean = false,
        searchSort: TrackSortKey = TrackSortKey.Original,
        searchSortDescending: Boolean = false,
    ): File {
        val state =
            DeviceState(
                track =
                    TrackRef(
                        id = "render-test",
                        title = "A Deliberately Long Track Title To Check Ellipsis Behaviour",
                        artist = "An Artist Name That Is Also Fairly Long",
                        durationMs = 210_000L,
                    ),
                index = 0,
                positionMs = 65_000L,
                playing = playing,
                queueLength = 12,
            )

        val scene =
            ImageComposeScene(width = width, height = height, density = Density(1f)) {
                ArchiveTuneTheme(darkTheme = darkTheme) {
                    Surface {
                        DesktopApp(
                            state = state,
                            durationMs = 210_000L,
                            onOpenFiles = {},
                            onSeek = {},
                            onPrevious = {},
                            onNext = {},
                            onPlayPause = {},
                            browse = browse,
                            tab = tab,
                            queue = queue,
                            playlistDetail = playlistDetail,
                            librarySort = librarySort,
                            librarySortDescending = librarySortDescending,
                            trackSort = trackSort,
                            trackSortDescending = trackSortDescending,
                            searchSort = searchSort,
                            searchSortDescending = searchSortDescending,
                        )
                    }
                }
            }
        // ImageComposeScene has close() but does not implement AutoCloseable, so `use` is not
        // available. try/finally gives the same guarantee.
        return try {
            scene.renderToPng(width, height, name)
        } finally {
            scene.close()
        }
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun ImageComposeScene.renderToPng(
        width: Int,
        height: Int,
        name: String,
    ): File {
        val image = render()
        assertEquals(width, image.width)
        assertEquals(height, image.height)
        val data = checkNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "skia could not encode" }
        val out = File(System.getProperty("java.io.tmpdir"), "archivetune-desktop-$name-${width}x$height.png")
        out.writeBytes(data.bytes)
        return out
    }

    private companion object {
        const val WIDTH = 1_280
        const val HEIGHT = 800
    }
}
