/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Minimize
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import moe.rukamori.archivetune.desktop.account.AccountState
import moe.rukamori.archivetune.desktop.account.LibraryState
import moe.rukamori.archivetune.desktop.account.PlaylistDetailState
import moe.rukamori.archivetune.desktop.account.PlaylistSummary
import moe.rukamori.archivetune.desktop.browse.BrowseUiState
import moe.rukamori.archivetune.desktop.download.DownloadEntry
import moe.rukamori.archivetune.desktop.lyrics.LyricsMatch
import moe.rukamori.archivetune.desktop.lyrics.LyricsSearchState
import moe.rukamori.archivetune.desktop.lyrics.LyricsUiState
import moe.rukamori.archivetune.desktop.sort.PlaylistSortKey
import moe.rukamori.archivetune.desktop.sort.TrackSortKey
import moe.rukamori.archivetune.desktop.sort.sortedFor
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import kotlin.math.roundToInt

/** Which pane the middle of the window shows. Hoisted so the choice survives hide-to-tray. */
enum class DesktopTab {
    Search,
    Library,
    Queue,
    Lyrics,
    Downloads,
    ;

    companion object {
        /**
         * Reads the stored tab name. Case-insensitive because the first release wrote lowercase
         * names into `settings.json`; an unknown value falls back to Search rather than throwing
         * on a preferences file the user cannot reasonably repair.
         */
        fun fromStorage(raw: String): DesktopTab =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: Search
    }
}

/** Sort choices for track lists; [SortMenu] reads the first entry as the unsorted order. */
private val TRACK_SORT_CHOICES =
    listOf(
        TrackSortKey.Original to "Original order",
        TrackSortKey.Title to "Title",
        TrackSortKey.Artist to "Artist",
        TrackSortKey.Duration to "Duration",
    )

/**
 * Sort choices inside one playlist.
 *
 * "Date added" belongs here and not in [TRACK_SORT_CHOICES]: a playlist keeps its entries in
 * addition order, while search results have no such order to read.
 */
private val PLAYLIST_TRACK_SORT_CHOICES =
    TRACK_SORT_CHOICES + (TrackSortKey.DateAdded to "Date added")

/** Sort choices for the playlist list; unsorted stays first for the same reason. */
private val PLAYLIST_SORT_CHOICES =
    listOf(
        PlaylistSortKey.Original to "Original order",
        PlaylistSortKey.Title to "Title",
        PlaylistSortKey.Author to "Author",
        PlaylistSortKey.DateAdded to "Date added",
    )

/**
 * The application surface: search on top, content in the middle, transport pinned to the bottom.
 *
 * A pure function of its inputs — no polling, no engine reference. The caller owns the poll (see
 * `Main`), which keeps this composable renderable off-screen for layout verification and stops a
 * second copy of "is it playing" from drifting away from the engine's answer.
 */
@Composable
fun DesktopApp(
    state: DeviceState?,
    durationMs: Long,
    onOpenFiles: () -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPlayPause: () -> Unit,
    resolveError: String? = null,
    /** True while libvlc is still loading: the surface is usable, playback is not yet. */
    startingEngine: Boolean = false,
    browse: BrowseUiState = BrowseUiState(),
    onQueryChange: (String) -> Unit = {},
    onSearch: () -> Unit = {},
    onPlayResult: (List<TrackRef>, Int) -> Unit = { _, _ -> },
    tab: DesktopTab = DesktopTab.Search,
    onTabChange: (DesktopTab) -> Unit = {},
    queue: List<TrackRef> = emptyList(),
    onPlayQueueItem: (Int) -> Unit = {},
    volume: Int = 80,
    onVolumeChange: (Int) -> Unit = {},
    library: LibraryState = LibraryState(),
    accountName: String? = null,
    onOpenAccount: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onRefreshLibrary: () -> Unit = {},
    playlistDetail: PlaylistDetailState? = null,
    onOpenPlaylist: (PlaylistSummary) -> Unit = {},
    onClosePlaylist: () -> Unit = {},
    onRetryPlaylist: () -> Unit = {},
    onPlayAllPlaylist: (List<TrackRef>) -> Unit = {},
    onEnqueuePlaylist: (List<TrackRef>) -> Unit = {},
    onPlayPlaylistTrack: (List<TrackRef>, Int) -> Unit = { _, _ -> },
    librarySort: PlaylistSortKey = PlaylistSortKey.Original,
    librarySortDescending: Boolean = false,
    onLibrarySortChange: (PlaylistSortKey, Boolean) -> Unit = { _, _ -> },
    trackSort: TrackSortKey = TrackSortKey.Original,
    trackSortDescending: Boolean = false,
    onTrackSortChange: (TrackSortKey, Boolean) -> Unit = { _, _ -> },
    searchSort: TrackSortKey = TrackSortKey.Original,
    searchSortDescending: Boolean = false,
    onSearchSortChange: (TrackSortKey, Boolean) -> Unit = { _, _ -> },
    compactRows: Boolean = false,
    /** Swipe behaviour for track rows; null leaves rows as plain click targets. */
    swipeActions: TrackSwipeActions? = null,
    devicesLabel: String? = null,
    devicesRemote: Boolean = false,
    onOpenDevices: () -> Unit = {},
    lyrics: LyricsUiState = LyricsUiState.Idle,
    onRetryLyrics: () -> Unit = {},
    lyricsSearch: LyricsSearchState = LyricsSearchState.Idle,
    onSearchLyrics: (String) -> Unit = {},
    onOpenLyricsMatch: (LyricsMatch) -> Unit = {},
    onCloseLyricsSearch: () -> Unit = {},
    /** Shift applied to the provider's lyric timing, in milliseconds. */
    lyricsOffsetMs: Long = 0L,
    onLyricsOffsetChange: (Long) -> Unit = {},
    /** Files downloaded this session, newest first. */
    downloads: List<DownloadEntry> = emptyList(),
    /** Where downloads land, shown in the pane so the file can be found afterwards. */
    downloadFolder: String = "",
    /** Null hides the per-row arrow; the Downloads pane still offers the playing song. */
    onDownloadTrack: ((TrackRef) -> Unit)? = null,
    /** Bulk save for a playlist; null hides the playlist header's button. */
    onDownloadPlaylist: ((List<TrackRef>) -> Unit)? = null,
    onDownloadNowPlaying: () -> Unit = {},
    onChooseDownloadFolder: () -> Unit = {},
    onOpenDownloadFolder: () -> Unit = {},
    onClearDownloads: () -> Unit = {},
    /** Collapses the whole window into the small popout player. */
    onMinimizePlayer: () -> Unit = {},
) {
    Row(modifier = Modifier.fillMaxSize()) {
        ArchiveNavigationRail(
            tab = tab,
            onTabChange = onTabChange,
            queueSize = queue.size,
            accountName = accountName,
            onOpenAccount = onOpenAccount,
            onOpenSettings = onOpenSettings,
        )
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
            TopBar(
                browse = browse,
                onQueryChange = onQueryChange,
                onSearch = onSearch,
                onOpenFiles = onOpenFiles,
                devicesLabel = devicesLabel,
                devicesRemote = devicesRemote,
                onOpenDevices = onOpenDevices,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // Behind the list: every other palette composes nothing here.
                CinnamorollStickers(Modifier.matchParentSize())
                when (tab) {
                    DesktopTab.Search ->
                        BrowseContent(
                            browse = browse,
                            nowPlayingId = state?.track?.id,
                            onPlayResult = onPlayResult,
                            onRetry = onSearch,
                            compactRows = compactRows,
                            searchSort = searchSort,
                            searchSortDescending = searchSortDescending,
                            onSearchSortChange = onSearchSortChange,
                            swipeActions = swipeActions,
                            onDownload = onDownloadTrack,
                        )

                    DesktopTab.Library ->
                        LibraryContent(
                            library = library,
                            detail = playlistDetail,
                            nowPlayingId = state?.track?.id,
                            compactRows = compactRows,
                            onOpenAccount = onOpenAccount,
                            onRefresh = onRefreshLibrary,
                            onOpenPlaylist = onOpenPlaylist,
                            onClosePlaylist = onClosePlaylist,
                            onRetryPlaylist = onRetryPlaylist,
                            onPlayAllPlaylist = onPlayAllPlaylist,
                            onEnqueuePlaylist = onEnqueuePlaylist,
                            onPlayPlaylistTrack = onPlayPlaylistTrack,
                            librarySort = librarySort,
                            librarySortDescending = librarySortDescending,
                            onLibrarySortChange = onLibrarySortChange,
                            trackSort = trackSort,
                            trackSortDescending = trackSortDescending,
                            onTrackSortChange = onTrackSortChange,
                            swipeActions = swipeActions,
                            onDownload = onDownloadTrack,
                            onDownloadPlaylist = onDownloadPlaylist,
                        )

                    DesktopTab.Queue ->
                        QueueContent(
                            queue = queue,
                            currentIndex = state?.index ?: -1,
                            nowPlayingId = state?.track?.id,
                            onPlayQueueItem = onPlayQueueItem,
                            compactRows = compactRows,
                            onDownload = onDownloadTrack,
                        )

                    DesktopTab.Lyrics ->
                        LyricsContent(
                            lyrics = lyrics,
                            positionMs = state?.positionMs ?: 0L,
                            onRetry = onRetryLyrics,
                            searchState = lyricsSearch,
                            searchSeed = state?.track?.let { "${it.title} ${it.artist}".trim() }.orEmpty(),
                            onSearch = onSearchLyrics,
                            onOpenMatch = onOpenLyricsMatch,
                            onCloseSearch = onCloseLyricsSearch,
                            offsetMs = lyricsOffsetMs,
                            onOffsetChange = onLyricsOffsetChange,
                            // The same routing the transport uses, so a line clicked while the
                            // phone is playing seeks the phone.
                            onSeek = onSeek,
                        )

                    DesktopTab.Downloads ->
                        DownloadsContent(
                            entries = downloads,
                            folder = downloadFolder,
                            nowPlaying = state?.track,
                            onDownloadNowPlaying = onDownloadNowPlaying,
                            onChooseFolder = onChooseDownloadFolder,
                            onOpenFolder = onOpenDownloadFolder,
                            onClearDownloads = onClearDownloads,
                        )
                }
            }

            NowPlayingBar(
                state = state,
                durationMs = durationMs,
                resolveError = resolveError,
                startingEngine = startingEngine,
                volume = volume,
                onVolumeChange = onVolumeChange,
                onSeek = onSeek,
                onPrevious = onPrevious,
                onNext = onNext,
                onPlayPause = onPlayPause,
                onMinimize = onMinimizePlayer,
            )
        }
    }
}

/**
 * The rail the phone draws as its bottom bar: Search, Library, Queue, with the account and
 * settings at the bottom where a desktop user looks for them.
 */
@Composable
private fun ArchiveNavigationRail(
    tab: DesktopTab,
    onTabChange: (DesktopTab) -> Unit,
    queueSize: Int,
    accountName: String?,
    onOpenAccount: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxHeight(),
    ) {
        Spacer(Modifier.height(12.dp))
        NavigationRailItem(
            selected = tab == DesktopTab.Search,
            onClick = { onTabChange(DesktopTab.Search) },
            icon = { Icon(Icons.Rounded.Search, contentDescription = "Search") },
            label = { Text("Search") },
        )
        NavigationRailItem(
            selected = tab == DesktopTab.Library,
            onClick = { onTabChange(DesktopTab.Library) },
            icon = { Icon(Icons.Rounded.LibraryMusic, contentDescription = "Library") },
            label = { Text("Library") },
        )
        NavigationRailItem(
            selected = tab == DesktopTab.Queue,
            onClick = { onTabChange(DesktopTab.Queue) },
            icon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Queue") },
            label = { Text(if (queueSize > 0) "Queue ($queueSize)" else "Queue") },
        )
        NavigationRailItem(
            selected = tab == DesktopTab.Lyrics,
            onClick = { onTabChange(DesktopTab.Lyrics) },
            icon = { Icon(Icons.Rounded.Lyrics, contentDescription = "Lyrics") },
            label = { Text("Lyrics") },
        )
        NavigationRailItem(
            selected = tab == DesktopTab.Downloads,
            onClick = { onTabChange(DesktopTab.Downloads) },
            icon = { Icon(Icons.Rounded.Download, contentDescription = "Downloads") },
            label = { Text("Downloads") },
        )
        Spacer(Modifier.weight(1f))
        NavigationRailItem(
            selected = false,
            onClick = onOpenAccount,
            icon = {
                Icon(
                    Icons.Rounded.AccountCircle,
                    contentDescription = if (accountName != null) "Account" else "Sign in",
                )
            },
            label = { Text(if (accountName != null) "Account" else "Sign in") },
        )
        NavigationRailItem(
            selected = false,
            onClick = onOpenSettings,
            icon = { Icon(Icons.Rounded.Settings, contentDescription = "Settings") },
            label = { Text("Settings") },
        )
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun TopBar(
    browse: BrowseUiState,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onOpenFiles: () -> Unit,
    devicesLabel: String?,
    devicesRemote: Boolean,
    onOpenDevices: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "ArchiveTune",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        SearchField(
            query = browse.query,
            onQueryChange = onQueryChange,
            onSearch = onSearch,
            enabled = !browse.searching,
            modifier = Modifier.widthIn(min = 240.dp, max = 420.dp).width(360.dp),
        )
        Spacer(Modifier.width(12.dp))
        TextButton(onClick = onOpenFiles) {
            Icon(Icons.Rounded.FolderOpen, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text("Open files…")
        }
        Spacer(Modifier.width(4.dp))
        // One control states the routing and opens the picker: a separate "Play on" button next to
        // a state chip made the header say both things at once.
        Row(
            modifier =
                Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (devicesRemote) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                    ).clickable(onClick = onOpenDevices)
                    .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Rounded.Devices,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint =
                    if (devicesRemote) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = devicesLabel ?: "Play on",
                style = MaterialTheme.typography.labelLarge,
                color =
                    if (devicesRemote) {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
    }
}

@Composable
private fun BrowseContent(
    browse: BrowseUiState,
    nowPlayingId: String?,
    onPlayResult: (List<TrackRef>, Int) -> Unit,
    onRetry: () -> Unit,
    compactRows: Boolean,
    searchSort: TrackSortKey,
    searchSortDescending: Boolean,
    onSearchSortChange: (TrackSortKey, Boolean) -> Unit,
    swipeActions: TrackSwipeActions?,
    onDownload: ((TrackRef) -> Unit)?,
) {
    when {
        browse.searching && browse.results.isEmpty() -> CenteredMessage {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text("Searching…", style = MaterialTheme.typography.bodyMedium)
        }

        browse.error != null -> CenteredMessage {
            Text(
                text = "Search failed",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                text = browse.error,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRetry) { Text("Try again") }
        }

        browse.results.isNotEmpty() -> {
            // Sorting is a view, not a re-query: the results arrive in relevance order and stay
            // that way, so an old index can never be applied to a different search's list.
            val visibleResults =
                remember(browse.results, searchSort, searchSortDescending) {
                    browse.results.sortedFor(searchSort, searchSortDescending)
                }
            Column(modifier = Modifier.fillMaxSize()) {
                // Re-searching keeps the previous list on screen; a thin bar says work is happening
                // without replacing results the user may still be reading.
                if (browse.searching) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = songCountLabel(visibleResults.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    SortMenu(
                        selected = searchSort,
                        choices = TRACK_SORT_CHOICES,
                        descending = searchSortDescending,
                        canReverse = searchSort != TrackSortKey.Original,
                        onSelected = { onSearchSortChange(it, searchSortDescending) },
                        onDescendingChange = { onSearchSortChange(searchSort, it) },
                    )
                }
                TrackList(
                    tracks = visibleResults,
                    onPlay = { index -> onPlayResult(visibleResults, index) },
                    nowPlayingId = nowPlayingId,
                    compact = compactRows,
                    swipeActions = swipeActions,
                    onDownload = onDownload,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }

        browse.hasSearched -> CenteredMessage {
            Icon(
                imageVector = Icons.Rounded.SearchOff,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Text("No songs found", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Nothing matched “${browse.searchedQuery}”.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }

        else -> CenteredMessage {
            Icon(
                imageVector = Icons.Rounded.MusicNote,
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(16.dp))
            Text("Search YouTube Music", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "Type a song, artist or album above. You can also open audio files from this computer.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
    }
}

/**
 * The account's playlists. Signed out, this is the place to say so and offer the account screen:
 * an empty library with no explanation reads as a sync bug.
 */
@Composable
private fun LibraryContent(
    library: LibraryState,
    detail: PlaylistDetailState?,
    nowPlayingId: String?,
    compactRows: Boolean,
    onOpenAccount: () -> Unit,
    onRefresh: () -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onClosePlaylist: () -> Unit,
    onRetryPlaylist: () -> Unit,
    onPlayAllPlaylist: (List<TrackRef>) -> Unit,
    onEnqueuePlaylist: (List<TrackRef>) -> Unit,
    onPlayPlaylistTrack: (List<TrackRef>, Int) -> Unit,
    librarySort: PlaylistSortKey,
    librarySortDescending: Boolean,
    onLibrarySortChange: (PlaylistSortKey, Boolean) -> Unit,
    trackSort: TrackSortKey,
    trackSortDescending: Boolean,
    onTrackSortChange: (TrackSortKey, Boolean) -> Unit,
    swipeActions: TrackSwipeActions?,
    onDownload: ((TrackRef) -> Unit)?,
    onDownloadPlaylist: ((List<TrackRef>) -> Unit)?,
) {
    when {
        detail != null ->
            PlaylistDetailContent(
                detail = detail,
                nowPlayingId = nowPlayingId,
                compactRows = compactRows,
                onBack = onClosePlaylist,
                onRetry = onRetryPlaylist,
                onPlayAll = onPlayAllPlaylist,
                onEnqueue = onEnqueuePlaylist,
                onPlayTrack = onPlayPlaylistTrack,
                trackSort = trackSort,
                trackSortDescending = trackSortDescending,
                onTrackSortChange = onTrackSortChange,
                swipeActions = swipeActions,
                onDownload = onDownload,
                onDownloadPlaylist = onDownloadPlaylist,
            )

        library.needsCookie -> CenteredMessage {
            Icon(
                imageVector = Icons.Rounded.LibraryMusic,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(16.dp))
            Text("Playlists need the web session", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "You are signed in for playback. YouTube Music serves its playlists only to the music.youtube.com session, so choose Sign in with Google in Account once to bring them over.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 460.dp),
            )
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = onOpenAccount) { Text("Open account") }
        }

        library.signedOut -> CenteredMessage {
            Icon(
                imageVector = Icons.Rounded.LibraryMusic,
                contentDescription = null,
                modifier = Modifier.size(48.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.height(16.dp))
            Text("Sign in to see your playlists", style = MaterialTheme.typography.headlineSmall)
            Text(
                text = "Playlists live on your YouTube Music account. Sign in with the same account the phone uses and they appear here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 440.dp),
            )
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = onOpenAccount) { Text("Open account") }
        }

        library.loading && library.playlists.isEmpty() -> CenteredMessage {
            CircularProgressIndicator()
            Spacer(Modifier.height(16.dp))
            Text("Loading playlists…", style = MaterialTheme.typography.bodyMedium)
        }

        library.error != null -> CenteredMessage {
            Text("Could not load playlists", style = MaterialTheme.typography.titleMedium)
            Text(
                text = library.error,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRefresh) { Text("Try again") }
        }

        library.playlists.isEmpty() -> CenteredMessage {
            Icon(
                imageVector = Icons.Rounded.LibraryMusic,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Text("No playlists yet", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Playlists you create or save on YouTube Music show up here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onRefresh) { Text("Refresh") }
        }

        else -> {
            val visiblePlaylists =
                remember(library.playlists, librarySort, librarySortDescending) {
                    library.playlists.sortedFor(librarySort, librarySortDescending)
                }
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = playlistCountLabel(visiblePlaylists.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    SortMenu(
                        selected = librarySort,
                        choices = PLAYLIST_SORT_CHOICES,
                        descending = librarySortDescending,
                        canReverse = librarySort != PlaylistSortKey.Original,
                        onSelected = { onLibrarySortChange(it, librarySortDescending) },
                        onDescendingChange = { onLibrarySortChange(librarySort, it) },
                    )
                    TextButton(onClick = onRefresh) { Text("Refresh") }
                }
                LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    items(visiblePlaylists, key = { it.id }) { playlist ->
                        PlaylistRow(
                            playlist = playlist,
                            onOpen = { onOpenPlaylist(playlist) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistRow(
    playlist: PlaylistSummary,
    onOpen: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackArtwork(url = playlist.thumbnail, size = 48.dp)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(playlist.author, playlist.songCountText).joinToString(" · ")
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * One playlist, in place, without touching the queue.
 *
 * The header's buttons are the only things that change playback, and they do so explicitly: a
 * click on the row used to queue the whole playlist, which made browsing destructive. Loading
 * every page is a deliberate wait, so the loading copy says so instead of looking stuck.
 */
@Composable
private fun PlaylistDetailContent(
    detail: PlaylistDetailState,
    nowPlayingId: String?,
    compactRows: Boolean,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPlayAll: (List<TrackRef>) -> Unit,
    onEnqueue: (List<TrackRef>) -> Unit,
    onPlayTrack: (List<TrackRef>, Int) -> Unit,
    trackSort: TrackSortKey,
    trackSortDescending: Boolean,
    onTrackSortChange: (TrackSortKey, Boolean) -> Unit,
    swipeActions: TrackSwipeActions?,
    onDownload: ((TrackRef) -> Unit)?,
    onDownloadPlaylist: ((List<TrackRef>) -> Unit)?,
) {
    // The visible list is the played list: "Play all" and a row click both take this exact
    // snapshot, so sorting can never make a row play the track that used to sit at its index.
    val visibleTracks =
        remember(detail.tracks, trackSort, trackSortDescending) {
            detail.tracks.sortedFor(trackSort, trackSortDescending)
        }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, end = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back to playlists",
                )
            }
            Text("Playlist", style = MaterialTheme.typography.labelLarge)
        }

        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
            TrackArtwork(url = detail.playlist.thumbnail, size = 112.dp)
            Spacer(Modifier.width(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = detail.playlist.title,
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle =
                    listOfNotNull(
                        detail.playlist.author,
                        detail.playlist.songCountText
                            ?: detail.tracks.takeIf { it.isNotEmpty() }?.let { songCountLabel(it.size) },
                    ).joinToString(" · ")
                if (subtitle.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(16.dp))
                // Four controls no longer fit one line at the minimum window width, so they wrap
                // rather than clipping the last one.
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SortMenu(
                        selected = trackSort,
                        choices = PLAYLIST_TRACK_SORT_CHOICES,
                        descending = trackSortDescending,
                        canReverse = trackSort != TrackSortKey.Original,
                        onSelected = { onTrackSortChange(it, trackSortDescending) },
                        onDescendingChange = { onTrackSortChange(trackSort, it) },
                    )
                    FilledTonalButton(
                        onClick = { onPlayAll(visibleTracks) },
                        enabled = visibleTracks.isNotEmpty() && !detail.loading,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Play all")
                    }
                    OutlinedButton(
                        onClick = { onEnqueue(visibleTracks) },
                        enabled = visibleTracks.isNotEmpty() && !detail.loading,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlaylistAdd,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Add to queue")
                    }
                    if (onDownloadPlaylist != null) {
                        OutlinedButton(
                            onClick = { onDownloadPlaylist(visibleTracks) },
                            enabled = visibleTracks.isNotEmpty() && !detail.loading,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Download all")
                        }
                    }
                }
            }
        }

        when {
            detail.loading ->
                CenteredMessage {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(16.dp))
                    Text("Loading playlist…", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Long playlists can take a moment while every song is fetched.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }

            detail.error != null ->
                CenteredMessage {
                    Text("Could not load this playlist", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = detail.error,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onRetry) { Text("Try again") }
                }

            detail.tracks.isEmpty() ->
                CenteredMessage {
                    Text(
                        text = "This playlist has no playable songs.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

            else ->
                TrackList(
                    tracks = visibleTracks,
                    onPlay = { index -> onPlayTrack(visibleTracks, index) },
                    nowPlayingId = nowPlayingId,
                    compact = compactRows,
                    swipeActions = swipeActions,
                    onDownload = onDownload,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
        }
    }
}

@Composable
private fun QueueContent(
    queue: List<TrackRef>,
    currentIndex: Int,
    nowPlayingId: String?,
    onPlayQueueItem: (Int) -> Unit,
    compactRows: Boolean,
    onDownload: ((TrackRef) -> Unit)?,
) {
    if (queue.isEmpty()) {
        CenteredMessage {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            Text("Nothing queued yet", style = MaterialTheme.typography.titleMedium)
            Text(
                text = "Play a search result and the songs around it become the queue.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        val position = if (currentIndex in queue.indices) " · ${currentIndex + 1} of ${queue.size}" else ""
        Text(
            text = songCountLabel(queue.size) + position,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, top = 12.dp, bottom = 4.dp),
        )
        TrackList(
            tracks = queue,
            onPlay = onPlayQueueItem,
            nowPlayingId = nowPlayingId,
            compact = compactRows,
            onDownload = onDownload,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}

@Composable
private fun CenteredMessage(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        content()
    }
}

/**
 * The transport bar.
 *
 * It stays visible with nothing playing rather than appearing on first play: a control surface
 * that materialises out of nowhere moves everything above it, and the disabled slider is an
 * honest "there is nothing to seek yet".
 */
@Composable
private fun NowPlayingBar(
    state: DeviceState?,
    durationMs: Long,
    resolveError: String?,
    startingEngine: Boolean,
    volume: Int,
    onVolumeChange: (Int) -> Unit,
    onSeek: (Long) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPlayPause: () -> Unit,
    onMinimize: () -> Unit,
) {
    val playing = state?.playing == true
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TrackArtwork(url = state?.track?.thumbnail, size = 48.dp)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text =
                            state?.track?.title
                                ?: if (startingEngine) "Starting the audio engine…" else "Nothing playing",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val artist = state?.track?.artist.orEmpty()
                    if (artist.isNotBlank()) {
                        Text(
                            text = artist,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (resolveError != null) {
                        Text(
                            text = resolveError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TransportButtons(
                    playing = playing,
                    enabled = !startingEngine,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onPlayPause = onPlayPause,
                )
                IconButton(onClick = onMinimize) {
                    Icon(Icons.Rounded.Minimize, contentDescription = "Compact player")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatTime(state?.positionMs ?: 0L),
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(48.dp),
                )
                // Disabled rather than hidden while the length is unknown: a slider that silently
                // does nothing is worse than one that shows it cannot act yet.
                Slider(
                    value = (state?.positionMs ?: 0L).coerceIn(0L, maxOf(durationMs, 1L)).toFloat(),
                    onValueChange = { onSeek(it.toLong()) },
                    valueRange = 0f..maxOf(durationMs, 1L).toFloat(),
                    enabled = durationMs > 0L,
                    modifier = Modifier.weight(1f).padding(horizontal = 12.dp),
                )
                Text(
                    text = formatTime(durationMs),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.width(48.dp),
                )
                Spacer(Modifier.width(12.dp))
                IconButton(onClick = { onVolumeChange(if (volume > 0) 0 else MUTE_RESTORE) }) {
                    Icon(
                        imageVector = volumeIcon(volume),
                        contentDescription = if (volume > 0) "Mute" else "Unmute",
                    )
                }
                Slider(
                    value = volume.coerceIn(0, 100).toFloat(),
                    onValueChange = { onVolumeChange(it.roundToInt()) },
                    valueRange = 0f..100f,
                    modifier = Modifier.width(110.dp),
                )
            }
        }
    }
}

@Composable
private fun TransportButtons(
    playing: Boolean,
    enabled: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onPlayPause: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IconButton(onClick = onPrevious, enabled = enabled) {
            Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous")
        }
        FilledIconButton(onClick = onPlayPause, enabled = enabled, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (playing) "Pause" else "Play",
            )
        }
        IconButton(onClick = onNext, enabled = enabled) {
            Icon(Icons.Rounded.SkipNext, contentDescription = "Next")
        }
    }
}

@Composable
fun MissingVlc(message: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Audio is unavailable", style = MaterialTheme.typography.headlineSmall)
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

/** Which speaker glyph matches [volume], so the icon itself says where the slider is. */
internal fun volumeIcon(volume: Int): androidx.compose.ui.graphics.vector.ImageVector =
    when {
        volume <= 0 -> Icons.Rounded.VolumeOff
        volume < 50 -> Icons.Rounded.VolumeDown
        else -> Icons.Rounded.VolumeUp
    }

/**
 * "1 song" rather than "1 songs". The list is the only thing on screen, so a wrong plural is the
 * kind of detail that makes an app read as unfinished.
 */
internal fun songCountLabel(count: Int): String = if (count == 1) "1 song" else "$count songs"

/** Same rule for playlists. */
internal fun playlistCountLabel(count: Int): String = if (count == 1) "1 playlist" else "$count playlists"

internal fun filesToTracks(files: List<File>): List<TrackRef> =
    files.map { file ->
        TrackRef(
            id = file.absolutePath,
            title = file.nameWithoutExtension,
            artist = "",
            // Unknown until the engine opens it; the slider stays disabled rather than lying.
            durationMs = 0L,
        )
    }

internal fun formatTime(ms: Long): String {
    // Clamped because libvlc reports a small negative time before the media is open.
    val totalSeconds = (ms / 1_000).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600
    val minutes = (totalSeconds % 3_600) / 60
    val seconds = totalSeconds % 60
    // A third field only past the hour: "120:00" is not a time anyone reads as a time.
    return if (hours > 0L) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%d:%02d".format(minutes, seconds)
    }
}

internal fun chooseAudioFiles(): List<File> {
    val dialog = FileDialog(null as Frame?, "Open audio files", FileDialog.LOAD)
    dialog.isMultipleMode = true
    dialog.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS }
    dialog.isVisible = true
    return dialog.files?.toList().orEmpty()
}

private const val MUTE_RESTORE = 80

private val AUDIO_EXTENSIONS = setOf("mp3", "flac", "m4a", "aac", "opus", "ogg", "wav", "webm")
