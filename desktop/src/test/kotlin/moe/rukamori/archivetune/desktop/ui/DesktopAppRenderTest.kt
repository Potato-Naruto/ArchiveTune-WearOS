/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import moe.rukamori.archivetune.desktop.account.PlaylistDetailState
import moe.rukamori.archivetune.desktop.account.PlaylistSummary
import moe.rukamori.archivetune.desktop.browse.BrowseUiState
import moe.rukamori.archivetune.desktop.download.DownloadEntry
import moe.rukamori.archivetune.desktop.download.DownloadPhase
import moe.rukamori.archivetune.desktop.lyrics.LyricLine
import moe.rukamori.archivetune.desktop.lyrics.LyricsUiState
import moe.rukamori.archivetune.desktop.sort.PlaylistSortKey
import moe.rukamori.archivetune.desktop.sort.TrackSortKey
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

/**
 * Renders the surface off-screen and inspects the pixels.
 *
 * The window opens at the right size on this machine, but a screenshot cannot be taken from a
 * non-interactive session ("The handle is invalid"), so "it launched" was the strongest claim
 * available. Rendering through [ImageComposeScene] is stronger: it proves the composable lays out
 * and draws at the sizes that matter, and leaves a PNG a human can look at.
 */
/**
 * Height of the search bar, provider caption and offset row above the lyric list at density 1.
 *
 * The list itself is what the sung line is centred in, so the tests that measure its position have
 * to allow for the header the pane gained with lyrics search and with the offset control (a 32 px
 * row under the caption).
 */
private const val SEARCH_HEADER_PX = 133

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
    fun `renders the downloads pane with a saved and a running download`() {
        val entries =
            listOf(
                DownloadEntry(
                    track = TrackRef(id = "video-done", title = "A Saved Song", artist = "An Artist", durationMs = 200_000L),
                    phase = DownloadPhase.Done,
                    progress = 1f,
                ),
                DownloadEntry(
                    track = TrackRef(id = "video-running", title = "A Song In Flight", artist = "An Artist", durationMs = 200_000L),
                    phase = DownloadPhase.Downloading,
                    progress = 0.42f,
                ),
            )
        val png =
            renderToFile(900, 600, playing = true, name = "downloads", tab = DesktopTab.Downloads, downloads = entries)
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the downloads pane with nothing downloaded`() {
        val png = renderToFile(900, 600, playing = false, name = "downloads-empty", tab = DesktopTab.Downloads)
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the downloads pane at the default window size`() {
        val entries =
            listOf(
                DownloadEntry(
                    track = TrackRef(id = "video-done", title = "A Saved Song", artist = "An Artist", durationMs = 200_000L),
                    phase = DownloadPhase.Done,
                    progress = 1f,
                    message = "A Saved Song.m4a",
                ),
                DownloadEntry(
                    track =
                        TrackRef(
                            id = "video-long",
                            title = "A Song Title That Runs Long Enough To Want An Ellipsis",
                            artist = "An Artist With A Fairly Long Name",
                            durationMs = 200_000L,
                        ),
                    phase = DownloadPhase.Failed,
                    progress = -1f,
                    message = "The stream ended before the file was complete.",
                ),
                DownloadEntry(
                    track = TrackRef(id = "video-running", title = "A Song In Flight", artist = "An Artist", durationMs = 200_000L),
                    phase = DownloadPhase.Downloading,
                    progress = 0.42f,
                ),
            )
        val png =
            renderToFile(WIDTH, HEIGHT, playing = true, name = "downloads-wide", tab = DesktopTab.Downloads, downloads = entries)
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
    fun `renders the Cinnamoroll palette`() {
        val png =
            renderToFile(
                1_280,
                800,
                playing = true,
                name = "cinnamoroll",
                seed = themePresets.first { it.label == "Cinnamoroll" }.seed,
                browse =
                    BrowseUiState(
                        query = "cinnamoroll",
                        results = (1..8).map { TrackRef("video-$it", "Song $it", "Artist", 200_000) },
                        hasSearched = true,
                        searchedQuery = "cinnamoroll",
                    ),
            )
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the Cinnamoroll palette in dark mode`() {
        val png =
            renderToFile(
                1_280,
                800,
                playing = true,
                name = "cinnamoroll-dark",
                darkTheme = true,
                seed = themePresets.first { it.label == "Cinnamoroll" }.seed,
                browse =
                    BrowseUiState(
                        query = "cinnamoroll",
                        results = (1..8).map { TrackRef("video-$it", "Song $it", "Artist", 200_000) },
                        hasSearched = true,
                        searchedQuery = "cinnamoroll",
                    ),
            )
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the Cinnamoroll palette with the stickers off`() {
        val png =
            renderToFile(
                1_280,
                800,
                playing = true,
                name = "cinnamoroll-stickers-off",
                seed = themePresets.first { it.label == "Cinnamoroll" }.seed,
                stickers = StickerDensity.Off,
            )
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the Cinnamoroll palette with full stickers`() {
        val png =
            renderToFile(
                1_280,
                800,
                playing = true,
                name = "cinnamoroll-stickers-full",
                seed = themePresets.first { it.label == "Cinnamoroll" }.seed,
                stickers = StickerDensity.Full,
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
    fun `renders a playlist header with its download-all button at the minimum size`() {
        // Four controls in the header: this is the width where they have to wrap rather than clip.
        val detail =
            PlaylistDetailState(
                playlist = PlaylistSummary("p1", "A Playlist To Save", "An Artist", null, "40 songs"),
                loading = false,
                tracks =(1..40).map { TrackRef("video-$it", "Song number $it", "An artist", 180_000L) },
            )
        val png =
            renderToFile(
                900,
                600,
                playing = false,
                name = "playlist-download-all",
                tab = DesktopTab.Library,
                playlistDetail = detail,
                downloadPlaylist = true,
            )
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
    @Test
    fun `renders synced lyrics with the sung line highlighted`() {
        val lines =
            listOf(
                "We were dancing in the kitchen light",
                "You said the night was ours to keep",
                "And the radio was playing something slow",
                "I remember every word of it",
                "So play it back, play it back again",
                "Every chorus lands a little harder",
                "Than the one before it did",
                "And we never wanted it to end",
            ).mapIndexed { index, text -> LyricLine(index * 20_000L, text) }
        val png =
            renderToFile(
                1_280,
                800,
                playing = true,
                name = "lyrics",
                tab = DesktopTab.Lyrics,
                lyrics = LyricsUiState.Loaded(lines),
            )
        assertTrue(png.length() > 2_000L)
    }

    /**
     * The centring offset once lived in the list's top padding, which parked the sung line 24 px
     * below the middle of the pane. Every other lyric test still passes in that state: the list
     * scrolls and the highlight moves, only its resting place is wrong. So this measures the
     * highlighted band in the rendered image instead of trusting the layout.
     */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `the sung lyric line is centred in the pane`() {
        val width = 800
        val height = 600
        val lines = (1..24).map { LyricLine(it * 10_000L, "Lyric line number $it") }
        val sung = 12
        var primary = Color.Unspecified
        val scene =
            ImageComposeScene(width = width, height = height, density = Density(1f)) {
                ArchiveTuneTheme(darkTheme = false) {
                    primary = MaterialTheme.colorScheme.primary
                    Surface {
                        LyricsContent(
                            lyrics = LyricsUiState.Loaded(lines),
                            positionMs = lines[sung].atMs + 500L,
                            onRetry = {},
                            onSeek = {},
                        )
                    }
                }
            }
        val band =
            try {
                // Centring is an animated scroll, so advance the scene's clock: the frame the pane
                // opens on still has the sung line low in the list.
                val start = System.nanoTime()
                scene.render(start)
                var image = scene.render(start)
                repeat(90) { frame -> image = scene.render(start + (frame + 1) * 16_000_000L) }
                highlightedBand(image, primary, width, height)
            } finally {
                scene.close()
            }

        checkNotNull(band) { "no pixel matched the highlight colour $primary, so the sung line did not draw" }
        val centre = (band.first + band.last) / 2
        // The list no longer fills the tab: the search bar and the provider caption sit above it,
        // so the sung line centres on the middle of the list, which is that much lower.
        val listCentre = height / 2 + SEARCH_HEADER_PX / 2
        // A row is 60 px, and the old padding error moved the centre by 24, so 8 px still fails on
        // it while allowing for post-bar geometry and font ascent/descent differences.
        assertTrue(
            "sung line occupies rows ${band.first}..${band.last}, centring at $centre instead of $listCentre",
            abs(centre - listCentre) <= 8,
        )
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the lyrics tab without a match`() {
        val png =
            renderToFile(
                900,
                600,
                playing = true,
                name = "lyrics-none",
                tab = DesktopTab.Lyrics,
                lyrics = LyricsUiState.None,
            )
        assertTrue(png.length() > 2_000L)
    }

    /**
     * The popout is its own window, so its *card* is what gets rendered: a transparent scene the
     * size of the window, with the card laid out inside it exactly as the window does.
     */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the compact popout card`() {
        assertTrue(renderPopout("compact-popout") { ArchiveTuneTheme(darkTheme = true) { it() } }.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the compact popout card in the Cinnamoroll theme`() {
        val seed = themePresets.first { it.label == "Cinnamoroll" }.seed
        val png = renderPopout("compact-popout-cinnamoroll") { ArchiveTuneTheme(darkTheme = false, seed = seed) { it() } }
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `renders the compact popout card in the dark Cinnamoroll theme`() {
        val seed = themePresets.first { it.label == "Cinnamoroll" }.seed
        val png = renderPopout("compact-popout-cinnamoroll-dark") { ArchiveTuneTheme(darkTheme = true, seed = seed) { it() } }
        assertTrue(png.length() > 2_000L)
    }

    @OptIn(ExperimentalComposeUiApi::class)
    private fun renderPopout(
        name: String,
        theme: @Composable (content: @Composable () -> Unit) -> Unit,
    ): File {
        val state =
            DeviceState(
                track =
                    TrackRef(
                        id = "render-test",
                        title = "It All Comes Back to You",
                        artist = "Remote Places",
                        durationMs = 210_000L,
                    ),
                index = 0,
                positionMs = 65_000L,
                playing = true,
                queueLength = 12,
            )
        val scene =
            ImageComposeScene(width = 308, height = 390, density = Density(1f)) {
                theme {
                    CompactPlayerCard(
                        state = state,
                        durationMs = 210_000L,
                        onPlayPause = {},
                        onPrevious = {},
                        onNext = {},
                        onClose = {},
                        onExpand = {},
                    )
                }
            }
        return try {
            scene.renderToPng(308, 390, name)
        } finally {
            scene.close()
        }
    }

    /**
     * A click on a lyric line has to reach the panel's seek callback carrying that line's own
     * timestamp. Which line is under the pointer depends on the layout, so the assertion is about
     * the value being one of the lines' times — that is what proves the row, not the pane, was hit.
     */
    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `clicking a lyric line seeks to that line`() {
        val lines =
            (1..8).map { index -> LyricLine(index * 20_000L, "Lyric line number $index") }
        val seeks = mutableListOf<Long>()
        val scene =
            ImageComposeScene(width = 1_280, height = 800, density = Density(1f)) {
                ArchiveTuneTheme {
                    Surface {
                        DesktopApp(
                            state =
                                DeviceState(
                                    track = TrackRef("click-test", "A song", "An artist", 210_000L),
                                    index = 0,
                                    positionMs = 65_000L,
                                    playing = true,
                                    queueLength = 1,
                                ),
                            durationMs = 210_000L,
                            onOpenFiles = {},
                            onSeek = { seeks += it },
                            onPrevious = {},
                            onNext = {},
                            onPlayPause = {},
                            tab = DesktopTab.Lyrics,
                            lyrics = LyricsUiState.Loaded(lines),
                        )
                    }
                }
            }
        try {
            scene.render()
            // Beside the rail, below the top bar and the lyrics search bar: the first rows of the
            // lyric list.
            val target = Offset(600f, 167f + SEARCH_HEADER_PX.toFloat())
            scene.sendPointerEvent(PointerEventType.Press, target)
            scene.sendPointerEvent(PointerEventType.Release, target)
            scene.render()
        } finally {
            scene.close()
        }

        assertEquals("expected exactly one seek, got $seeks", 1, seeks.size)
        assertTrue(
            "seeked to ${seeks.single()}, which is not a lyric line's time: ${lines.map { it.atMs }}",
            seeks.single() in lines.map { it.atMs },
        )
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `swiping right adds a song to the queue`() {
        val tracks = (1..4).map { TrackRef("left-$it", "Song $it", "Artist", 180_000L) }
        val (added, next) = swipe(tracks, TrackSwipeActions(addToQueue = {}, playNext = {}), dx = 260f)

        assertEquals("right swipe queued ${added.map { it.title }}", listOf(tracks.first()), added)
        assertTrue("right swipe also played next: $next", next.isEmpty())
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `swiping left plays a song next`() {
        val tracks = (1..4).map { TrackRef("right-$it", "Song $it", "Artist", 180_000L) }
        val (added, next) = swipe(tracks, TrackSwipeActions(addToQueue = {}, playNext = {}), dx = -260f)

        assertEquals("left swipe played next ${next.map { it.title }}", listOf(tracks.first()), next)
        assertTrue("left swipe also queued: $added", added.isEmpty())
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun `reversed swipes swap the two actions`() {
        val tracks = (1..4).map { TrackRef("reversed-$it", "Song $it", "Artist", 180_000L) }
        val actions = TrackSwipeActions(addToQueue = {}, playNext = {}, reversed = true)
        val (added, next) = swipe(tracks, actions, dx = 260f)

        assertEquals("reversed right swipe should play next, got queue=$added next=$next", listOf(tracks.first()), next)
        assertTrue(added.isEmpty())
    }

    /**
     * Drags the first row by [dx] pixels and reports which action ran. Frames are rendered between
     * moves because the row's offset is an [Animatable] fed by a coroutine, not by the drag itself.
     */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun swipe(
        tracks: List<TrackRef>,
        actions: TrackSwipeActions,
        dx: Float,
    ): Pair<List<TrackRef>, List<TrackRef>> {
        val added = mutableListOf<TrackRef>()
        val next = mutableListOf<TrackRef>()
        val scene =
            ImageComposeScene(width = 800, height = 400, density = Density(1f)) {
                ArchiveTuneTheme(darkTheme = false) {
                    Surface {
                        TrackList(
                            tracks = tracks,
                            onPlay = {},
                            swipeActions = actions.copy(addToQueue = { added += it }, playNext = { next += it }),
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        try {
            scene.render()
            val y = 30f
            scene.sendPointerEvent(PointerEventType.Press, Offset(400f, y))
            repeat(10) { step ->
                scene.sendPointerEvent(PointerEventType.Move, Offset(400f + dx * (step + 1) / 10f, y))
                scene.render()
            }
            scene.sendPointerEvent(PointerEventType.Release, Offset(400f + dx, y))
            scene.render()
            scene.render()
        } finally {
            scene.close()
        }
        return added to next
    }

    /**
     * Rows whose colour matches the highlight closely enough to be text rather than an antialiased
     * edge, from the topmost to the bottommost. Two hits per row keeps stray pixels out.
     */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun highlightedBand(
        image: Image,
        primary: Color,
        width: Int,
        height: Int,
    ): IntRange? {
        val data = checkNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "skia could not encode" }
        val bitmap = ImageIO.read(ByteArrayInputStream(data.bytes)) ?: return null
        val red = (primary.red * 255).toInt()
        val green = (primary.green * 255).toInt()
        val blue = (primary.blue * 255).toInt()
        var first = -1
        var last = -1
        for (y in 0 until height) {
            var hits = 0
            for (x in 0 until width) {
                val argb = bitmap.getRGB(x, y)
                val r = (argb shr 16) and 0xFF
                val g = (argb shr 8) and 0xFF
                val b = argb and 0xFF
                if (abs(r - red) <= 8 && abs(g - green) <= 8 && abs(b - blue) <= 8) hits++
            }
            if (hits >= 2) {
                if (first < 0) first = y
                last = y
            }
        }
        return if (first < 0) null else first..last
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
        lyrics: LyricsUiState = LyricsUiState.Idle,
        downloads: List<DownloadEntry> = emptyList(),
        downloadPlaylist: Boolean = false,
        seed: Color = DefaultThemeColor,
        stickers: StickerDensity = StickerDensity.Subtle,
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
                ArchiveTuneTheme(darkTheme = darkTheme, seed = seed, stickers = stickers) {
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
                            lyrics = lyrics,
                            downloads = downloads,
                            downloadFolder = "C:\\Users\\me\\Music\\ArchiveTune",
                            onDownloadTrack = {},
                            onDownloadPlaylist = if (downloadPlaylist) ({}) else null,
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
