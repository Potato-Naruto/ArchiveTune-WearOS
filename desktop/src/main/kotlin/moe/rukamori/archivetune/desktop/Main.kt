/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.desktop.account.AccountController
import moe.rukamori.archivetune.desktop.account.DesktopAccountStore
import moe.rukamori.archivetune.desktop.account.DesktopSettings
import moe.rukamori.archivetune.desktop.account.LibraryRepository
import moe.rukamori.archivetune.desktop.account.PlaylistDetailController
import moe.rukamori.archivetune.desktop.browse.BrowseController
import moe.rukamori.archivetune.desktop.browse.SearchRepository
import moe.rukamori.archivetune.desktop.devices.DesktopDeviceSync
import moe.rukamori.archivetune.desktop.devices.LOCAL_DEVICE_ID
import moe.rukamori.archivetune.desktop.devices.deviceChoices
import moe.rukamori.archivetune.desktop.devices.handoffBlockedReason
import moe.rukamori.archivetune.desktop.devices.playOnIndicator
import moe.rukamori.archivetune.desktop.download.SongDownloader
import moe.rukamori.archivetune.desktop.download.YtDlp
import moe.rukamori.archivetune.desktop.download.fetchToFile
import moe.rukamori.archivetune.desktop.download.fetchWithYtDlp
import moe.rukamori.archivetune.desktop.download.isYtDlpStream
import moe.rukamori.archivetune.desktop.download.ytDlpStream
import moe.rukamori.archivetune.desktop.download.downloadDirectory
import moe.rukamori.archivetune.desktop.lyrics.DesktopLyricsController
import moe.rukamori.archivetune.desktop.lyrics.AiLyricsConfig
import moe.rukamori.archivetune.desktop.lyrics.DesktopLyricsAi
import moe.rukamori.archivetune.desktop.lyrics.DesktopLyricsProvider
import moe.rukamori.archivetune.desktop.player.VlcPlayerControl
import moe.rukamori.archivetune.desktop.player.WindowsMediaKeys
import moe.rukamori.archivetune.desktop.player.openVlcPlayer
import moe.rukamori.archivetune.desktop.sort.PlaylistSortKey
import moe.rukamori.archivetune.desktop.sort.TrackSortKey
import moe.rukamori.archivetune.desktop.stream.InnerTubeStreamResolver
import moe.rukamori.archivetune.desktop.stream.pickDownloadFormat
import moe.rukamori.archivetune.desktop.ui.AccountPane
import moe.rukamori.archivetune.desktop.ui.ArchiveTuneTheme
import moe.rukamori.archivetune.desktop.ui.CloseAction
import moe.rukamori.archivetune.desktop.ui.CompactPlayerWindow
import moe.rukamori.archivetune.desktop.ui.DesktopApp
import moe.rukamori.archivetune.desktop.ui.DeviceApprovalDialog
import moe.rukamori.archivetune.desktop.ui.DevicePickerDialog
import moe.rukamori.archivetune.desktop.ui.PairingCodeDialog
import moe.rukamori.archivetune.desktop.ui.DesktopTab
import moe.rukamori.archivetune.desktop.ui.MissingVlc
import moe.rukamori.archivetune.desktop.ui.SettingsDialog
import moe.rukamori.archivetune.desktop.ui.ThemeMode
import moe.rukamori.archivetune.desktop.ui.TrackSwipeActions
import moe.rukamori.archivetune.desktop.ui.TrayIconPainter
import moe.rukamori.archivetune.desktop.ui.accountDisplayName
import moe.rukamori.archivetune.desktop.ui.chooseAudioFiles
import moe.rukamori.archivetune.desktop.ui.chooseDownloadFolder
import moe.rukamori.archivetune.desktop.ui.closeAction
import moe.rukamori.archivetune.desktop.ui.filesToTracks
import moe.rukamori.archivetune.desktop.ui.openDownloadFolder
import moe.rukamori.archivetune.desktop.ui.playPauseLabel
import moe.rukamori.archivetune.desktop.ui.prefetchColorScheme
import moe.rukamori.archivetune.desktop.ui.settingsSeed
import moe.rukamori.archivetune.desktop.ui.StickerDensity
import moe.rukamori.archivetune.devicesync.session.ApprovalRequest
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.session.PairingPrompt
import moe.rukamori.archivetune.devicesync.session.PeerInfo
import moe.rukamori.archivetune.devicesync.session.TransferOutcome
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import java.awt.Dimension
import java.awt.Frame
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.SystemTray
import kotlin.concurrent.thread

fun main(args: Array<String>) {
    // The installer starts this same launcher with --quit before it deletes the app directory:
    // nothing else can ask a window that is busy playing to close in a way Windows Installer can
    // wait for, and without it the uninstall silently kept every file it could not delete.
    if (args.contains(QUIT_RUNNING_FLAG)) {
        quitRunningInstance()
        return
    }

    // libvlc is loaded on its own thread, and only once the first frame is on screen: the runtime
    // is hundreds of DLLs, and loading it beside Compose's own initialisation stretched the
    // window's startup by about a second in practice. The window does not wait for it either —
    // the surface is usable while the engine loads, and a failure still lands in the window as a
    // sentence rather than a stack trace on the way up.
    val engine = CompletableDeferred<Result<VlcPlayerControl>>()
    fun startEngine() {
        thread(name = "archivetune-engine", isDaemon = true) {
            engine.complete(openVlcPlayer(InnerTubeStreamResolver()))
        }
    }

    // The theme's scheme costs about a tenth of a second to generate and is needed during the
    // first frame. Generating it here, while Compose is still starting up, keeps it off the
    // window's path; the saved seed is read directly so the colours in use are the ones warmed,
    // and a failure only means the first composition generates it as before.
    thread(name = "archivetune-palette", isDaemon = true) {
        runCatching {
            val saved = DesktopAccountStore().loadSettings().seedColor
            prefetchColorScheme(settingsSeed(saved))
        }
    }

    // Sized from the screen rather than fixed: 1280x800 dp is 2240x1400 physical pixels at 175%
    // scaling, which is taller than a 1080p laptop's usable area, so the transport bar opened
    // below the screen edge.
    val windowSizes = defaultWindowSizes()

    application {
        // Registered explicitly rather than relying on service-loader discovery: a missing network
        // fetcher would leave every cover permanently blank with no error to notice.
        setSingletonImageLoaderFactory { context ->
            ImageLoader.Builder(context)
                .components { add(OkHttpNetworkFetcherFactory()) }
                .build()
        }

        // The uninstaller's helper leaves a request file; this is the window that answers it and
        // exits through the normal shutdown path before the helper falls back to a terminate.
        LaunchedEffect(Unit) {
            while (true) {
                if (QuitRequest.consume()) {
                    exitApplication()
                    return@LaunchedEffect
                }
                delay(QUIT_REQUEST_POLL_MS)
            }
        }

        // null while the engine thread is still loading libvlc; settled with a Result once it answers.
        val opened by produceState<Result<VlcPlayerControl>?>(initialValue = null) { value = engine.await() }
        val control = opened?.getOrNull()
        // The peer lives for the whole process, like the phone's singleton: closing to the tray
        // must not stop this computer from accepting a transfer from the phone.
        val deviceSync = remember(control) { control?.let { DesktopDeviceSync(it) } }

        // Playback state is hoisted to application scope rather than living in the window, because
        // the tray menu reads it too: a tray that says "Play" while music is playing is the exact
        // bug a second copy of this state would introduce.
        val state = remember { mutableStateOf<DeviceState?>(null) }
        val duration = remember { mutableLongStateOf(0L) }
        // The queue is not on the wire's DeviceState (only its length and the current index are),
        // so the UI keeps the list it handed to the engine. It is the same list the engine walks.
        val queue = remember { mutableStateOf<List<TrackRef>>(emptyList()) }
        val tab = remember { mutableStateOf(DesktopTab.Search) }
        val volume = remember { mutableIntStateOf(80) }
        val showAccount = remember { mutableStateOf(false) }
        val showSettings = remember { mutableStateOf(false) }
        val showDevices = remember { mutableStateOf(false) }
        var deviceMessage by remember { mutableStateOf<String?>(null) }
        // True while the app is the small popout window and the full window is hidden.
        var compactPlayer by remember { mutableStateOf(false) }

        val scope = rememberCoroutineScope()

        // Placeholders keep the collectAsState calls unconditional when VLC is missing; the
        // manager itself is only built when there is an engine to drive.
        val noPeers = remember { MutableStateFlow<List<PeerInfo>>(emptyList()) }
        val noRemoteState = remember { MutableStateFlow<DeviceState?>(null) }
        val noRemoteQueue = remember { MutableStateFlow<List<TrackRef>>(emptyList()) }
        val noActiveDevice = remember { MutableStateFlow<String?>(null) }
        val noDiscoveryError = remember { MutableStateFlow<String?>(null) }
        val noMirrored = remember { MutableStateFlow<DesktopDeviceSync.MirroredPlayback?>(null) }
        val peers by (deviceSync?.peers ?: noPeers).collectAsState()
        val remoteState by (deviceSync?.remoteState ?: noRemoteState).collectAsState()
        val remoteQueue by (deviceSync?.remoteQueue ?: noRemoteQueue).collectAsState()
        val activeDeviceId by (deviceSync?.activeDeviceId ?: noActiveDevice).collectAsState()
        val discoveryError by (deviceSync?.discoveryError ?: noDiscoveryError).collectAsState()
        val mirrored by (deviceSync?.mirrored ?: noMirrored).collectAsState()
        val mirrorQueue by (deviceSync?.mirroredQueue ?: noRemoteQueue).collectAsState()

        var approvalRequest by remember { mutableStateOf<ApprovalRequest?>(null) }
        var pairingPrompt by remember { mutableStateOf<PairingPrompt?>(null) }
        LaunchedEffect(deviceSync) {
            val sync = deviceSync ?: return@LaunchedEffect
            launch { sync.approvalRequests.collect { approvalRequest = it } }
            launch { sync.codePrompts.collect { pairingPrompt = it } }
        }
        LaunchedEffect(deviceSync) { deviceSync?.start() }
        DisposableEffect(deviceSync) { onDispose { deviceSync?.close() } }

        val store = remember { DesktopAccountStore() }
        val libraryRepository = remember { LibraryRepository() }
        val playlistDetail =
            remember {
                PlaylistDetailController(
                    loadSongs = { playlistId -> libraryRepository.songs(playlistId) },
                    scope = scope,
                )
            }
        // The saved volume is applied when the engine exists; reading it here keeps the slider at
        // the user's last level rather than at the engine's default for one frame.
        val accountController =
            remember {
                AccountController(store = store, scope = scope, library = libraryRepository).also { controller ->
                    volume.intValue = controller.settings.volume
                    tab.value = DesktopTab.fromStorage(controller.settings.tab)
                    // Off the composition thread: restore sets the shared InnerTube client up, and
                    // that class tree has not been loaded yet at this point. The window paints the
                    // starting placeholder either way, so the wait belongs here, not in front of it.
                    scope.launch(Dispatchers.IO) { controller.restore() }
                }
            }

        // Read once per composition so the window and the setters agree on what is currently
        // stored; every write still goes through `accountController.settings` for the freshest copy.
        val settings = accountController.settings
        // Song-keyed lyric offsets, read once per process: the map is what makes a correction stick
        // to the recording it was made for instead of to whatever plays next.
        val lyricOffsets = remember { mutableStateOf(store.loadLyricOffsets()) }
        // Its own resolver: downloads ask for MP4, the only container the tag writer can put
        // title, artist, album and cover art into.
        val downloadResolver = remember { InnerTubeStreamResolver(pickFormat = ::pickDownloadFormat) }
        val downloader =
            remember {
                // yt-dlp first: resolving a URL and fetching it is what YouTube answers with
                // "server answered 403" once the URL's client is stale. ffmpeg is checked by
                // yt-dlp itself so that a missing one is named in the row, rather than the 403
                // the old path would produce instead.
                //
                // Decided per song, not once at startup: `ensure` fetches yt-dlp into the tools
                // folder the first time a download needs it, so the song after that install
                // still takes the yt-dlp path instead of needing a restart.
                SongDownloader(
                    scope = scope,
                    resolveStream = { videoId ->
                        if (YtDlp.ensure() != null) ytDlpStream(videoId)
                        else downloadResolver.resolve(videoId)
                    },
                    fetch = { url, into, onProgress ->
                        if (isYtDlpStream(url)) fetchWithYtDlp(url, into, onProgress)
                        else fetchToFile(url, into, onProgress)
                    },
                    directory = { downloadDirectory(accountController.settings.downloadFolder) },
                )
            }
        val downloads by downloader.entries.collectAsState()
        // Both windows take their palette from here, so the popout cannot drift out of the theme
        // the full window is wearing.
        val themeMode = ThemeMode.fromStorage(settings.darkTheme)
        val themeSeed = settingsSeed(settings.seedColor)

        // The playlists a signed-in account owns are fetched once at restore; the Library tab's
        // Refresh button calls the same entry point.
        val persistSettings: (DesktopSettings) -> Unit = { next ->
            accountController.updateSettings(next.copy(tab = tab.value.name, volume = volume.intValue))
        }

        // One entry point for "play this list from here", so the queue the UI shows can never
        // disagree with the queue the engine walks.
        val playQueue: (List<TrackRef>, Int) -> Unit = { tracks, index ->
            val player = control
            if (player != null && tracks.isNotEmpty()) {
                val sync = deviceSync
                // The device already making sound keeps making sound. A pick the player cannot
                // fetch (a local file) is the one case that has to come back here, because the
                // alternative is a click that plays nothing.
                if (sync != null && sync.isRemoteActive && handoffBlockedReason(tracks) == null) {
                    scope.launch {
                        if (!sync.sendRemotePlayQueue(tracks, index)) {
                            // The peer went away or refused the queue; starting it here is the
                            // only way this click still does something.
                            sync.releaseRemote()
                            queue.value = tracks
                            player.playQueue(tracks = tracks, index = index, positionMs = 0L, title = null)
                        }
                    }
                } else {
                    sync?.takeIf { it.isRemoteActive }?.releaseRemote()
                    queue.value = tracks
                    player.playQueue(tracks = tracks, index = index, positionMs = 0L, title = null)
                }
            }
        }

        // While a peer is the player, every transport action and the queue view describe the
        // peer's playback, not this computer's paused one.
        val remoteActive = activeDeviceId != null
        // The phone playing while this computer is idle is mirrored, not taken over: the bar shows
        // its song and position as soon as both apps are open, and the transport drives the phone.
        val mirroredPlayback =
            mirrored?.takeIf { !remoteActive && it.state.track != null && state.value?.track == null }
        val mirrorActive = mirroredPlayback != null
        // "Add to queue" and "play next" act on the device that is making sound: a row added to
        // this computer's paused list while a phone plays is a row nobody hears. Both the handed-off
        // case and the mirrored one edit the peer's own queue, so the row survives its next snapshot.
        val editQueue: (List<TrackRef>, Boolean) -> Unit = { tracks, playNext ->
            val player = control
            if (player != null && tracks.isNotEmpty()) {
                val sync = deviceSync
                when {
                    sync != null && remoteActive && handoffBlockedReason(tracks) == null ->
                        scope.launch { sync.editRemoteQueue(tracks, playNext) }

                    sync != null && mirrorActive && handoffBlockedReason(tracks) == null ->
                        scope.launch { sync.editMirroredQueue(tracks, playNext) }

                    else -> {
                        // Local files cannot travel, and with nothing playing elsewhere the engine
                        // is the only place the edit can land.
                        sync?.takeIf { it.isRemoteActive }?.releaseRemote()
                        if (playNext) {
                            val started = player.insertNext(tracks)
                            queue.value = if (started) tracks else player.currentQueue()?.queue ?: queue.value
                        } else {
                            val started = player.appendToQueue(tracks)
                            queue.value = if (started) tracks else queue.value + tracks
                        }
                    }
                }
            }
        }
        val enqueueTracks: (List<TrackRef>) -> Unit = { tracks -> editQueue(tracks, false) }
        val shownState =
            when {
                remoteActive -> remoteState
                mirroredPlayback != null -> mirroredPlayback.state
                else -> state.value
            }
        val shownQueue =
            when {
                remoteActive -> remoteQueue
                mirroredPlayback != null -> mirrorQueue
                else -> queue.value
            }
        // The peer's length comes with its track (the wire's state frame has no duration field),
        // so the slider follows the remote progress bar instead of sitting disabled at 0.
        val shownDuration =
            when {
                remoteActive -> remoteState?.track?.durationMs ?: 0L
                mirroredPlayback != null -> mirroredPlayback.state.track?.durationMs ?: 0L
                else -> duration.longValue
            }
        // One place decides where a transport click goes, so the bar, the tray and the compact
        // player cannot each answer "which device is playing" differently.
        val seekShown: (Long) -> Unit = { position ->
            when {
                remoteActive -> scope.launch { deviceSync?.sendRemoteSeek(position) }
                mirrorActive -> scope.launch { deviceSync?.sendMirrorSeek(position) }
                else -> control?.seekTo(position)
            }
        }
        val skipShownPrevious: () -> Unit = {
            when {
                remoteActive -> scope.launch { deviceSync?.sendRemoteSkipPrevious() }
                mirrorActive -> scope.launch { deviceSync?.sendMirrorSkipPrevious() }
                else -> control?.skipPrevious()
            }
        }
        val skipShownNext: () -> Unit = {
            when {
                remoteActive -> scope.launch { deviceSync?.sendRemoteSkipNext() }
                mirrorActive -> scope.launch { deviceSync?.sendMirrorSkipNext() }
                else -> control?.skipNext()
            }
        }
        val toggleShownPlayback: () -> Unit = {
            when {
                remoteActive ->
                    scope.launch {
                        if (shownState?.playing == true) deviceSync?.sendRemotePause() else deviceSync?.sendRemotePlay()
                    }

                mirrorActive ->
                    scope.launch {
                        if (shownState?.playing == true) deviceSync?.sendMirrorPause() else deviceSync?.sendMirrorPlay()
                    }

                shownState?.playing == true -> control?.pause()
                else -> control?.resume()
            }
        }
        // The media key is registered once for the whole process, so the action it runs is read
        // from a holder refreshed every composition: registering the lambda itself would bake in
        // the playback state of the frame it was created in, and a press would then toggle the
        // device that was playing back then.
        val mediaKeyPlayPause = remember { mutableStateOf<() -> Unit>({}) }
        SideEffect { mediaKeyPlayPause.value = toggleShownPlayback }
        LaunchedEffect(Unit) { WindowsMediaKeys.start { mediaKeyPlayPause.value() } }

        val lyricsProvider = DesktopLyricsProvider.fromStorage(settings.lyricsProvider)
        val lyrics =
            remember {
                DesktopLyricsController(
                    scope = scope,
                    // Read at lookup time, so the picker in Settings applies without a restart.
                    provider = { DesktopLyricsProvider.fromStorage(accountController.settings.lyricsProvider) },
                    romanizationEnabled = { accountController.settings.romanizeLyrics },
                    romanizer = { lines ->
                        DesktopLyricsAi.romanize(AiLyricsConfig.fromSettings(accountController.settings), lines)
                    },
                )
            }
        val lyricsState by lyrics.state.collectAsState()
        val lyricsSearch by lyrics.searchState.collectAsState()
        // A display preference, not a different song: the toggle applies to the lyrics already on
        // screen instead of refetching the track it just paid a network round trip for.
        LaunchedEffect(accountController.settings.romanizeLyrics) { lyrics.refreshRomanization() }
        // Keyed on the provider as well as the track: choosing another provider has to refetch
        // rather than leave the previous one's answer on screen.
        LaunchedEffect(shownState?.track?.id, lyricsProvider) { lyrics.show(shownState?.track) }
        // The header states where the next click will play, from the same facts the routing uses,
        // so it cannot promise something the click then does differently.
        val devicesLabel =
            playOnIndicator(
                remoteActive = remoteActive || mirrorActive,
                remoteName =
                    if (mirrorActive) {
                        mirroredPlayback.deviceName
                    } else {
                        peers.firstOrNull { it.deviceId == activeDeviceId }?.deviceName
                    },
                // Only advertising peers: `pairedButAbsent()` reads the peer store, and this is
                // recomputed on every state poll. A paired device that is not here cannot be the
                // destination anyway.
                hasKnownDevices = peers.isNotEmpty(),
            )
        val windowRef = remember { mutableStateOf<ComposeWindow?>(null) }
        // Search lives at application scope for the same reason playback state does: the window
        // can be hidden to the tray and shown again, and the results should still be there.
        val browse = remember { BrowseController(SearchRepository(), scope) }
        val traySupported =
            remember {
                // Headless sessions have no tray; isSupported() reports false rather than throwing
                // there, but the runCatching keeps an exotic AWT failure from killing startup.
                runCatching { SystemTray.isSupported() }.getOrDefault(false)
            }

        if (control != null) {
            LaunchedEffect(control) {
                // The engine opens at its own default, which is not the saved level; apply the
                // restored setting once, after which the slider is the only thing that moves it.
                control.setVolume(volume.intValue)
            }
            LaunchedEffect(control) {
                while (true) {
                    state.value = control.currentState()
                    // A transfer from a peer replaces the engine's queue without going through
                    // this window's playQueue, so the Queue tab reads the engine rather than
                    // the last list the UI happened to hand over.
                    control.currentQueue()?.let { snapshot -> queue.value = snapshot.queue }
                    delay(STATE_POLL_MS)
                }
            }
            LaunchedEffect(control) {
                while (true) {
                    duration.longValue = control.durationMs()
                    delay(DURATION_POLL_MS)
                }
            }
            DisposableEffect(control) {
                onDispose { control.close() }
            }
        }

        // The red dot on the popout is a close button, so it does what closing the full window
        // does: hide to the tray while music keeps playing, or quit when there is no tray.
        val closePlayerWindow: () -> Unit = {
            when (closeAction(traySupported && control != null, installerIsRunning())) {
                CloseAction.HideToTray -> {
                    compactPlayer = false
                    windowRef.value?.isVisible = false
                }

                CloseAction.Quit -> exitApplication()
            }
        }

        val showWindow: () -> Unit = {
            // The popout is the same app collapsed, so "show ArchiveTune" expands it again.
            compactPlayer = false
            windowRef.value?.let { window ->
                // Deiconify before showing: a window that is still ICONIFIED reappears in the
                // taskbar minimised instead of coming back, which looks like the menu did nothing.
                window.extendedState = Frame.NORMAL
                window.isVisible = true
                window.toFront()
                window.requestFocus()
            }
        }

        Window(
            onCloseRequest = {
                // No tray is composed until the engine exists, so hiding to one before then would
                // leave a running app with no way back.
                when (closeAction(traySupported && control != null, installerIsRunning())) {
                    CloseAction.HideToTray -> windowRef.value?.isVisible = false
                    CloseAction.Quit -> exitApplication()
                }
            },
            title = "ArchiveTune",
            icon = TrayIconPainter,
            state = rememberWindowState(size = windowSizes.default),
        ) {
            LaunchedEffect(Unit) {
                // Deferred to here rather than started before the window for the reason above:
                // the first frame is the thing the user is waiting for.
                startEngine()
            }
            LaunchedEffect(window, traySupported) {
                windowRef.value = window
                window.minimumSize = windowSizes.minimum
                if (traySupported) {
                    // Minimising hides the window instead of sending it to the taskbar, so
                    // playback continues out of the way. Restoring is the tray menu's job.
                    window.addWindowStateListener { event ->
                        if (event.newState and Frame.ICONIFIED != 0) window.isVisible = false
                    }
                }
            }

            ArchiveTuneTheme(
                mode = themeMode,
                seed = themeSeed,
                stickers = StickerDensity.fromStorage(settings.stickerDensity),
            ) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    // A Result that resolved to an exception is the one case that cannot show the
                    // app: there is no engine to give the transport. Everything else draws now,
                    // with the transport disabled until the engine answers.
                    val engineFailure = opened?.exceptionOrNull()
                    if (engineFailure != null) {
                        MissingVlc(engineFailure.message ?: "VLC could not be started.")
                    } else {
                        Box(modifier = Modifier.fillMaxSize()) {
                            if (showAccount.value) {
                                AccountPane(
                                    controller = accountController,
                                    onBack = { showAccount.value = false },
                                )
                            } else {
                                DesktopApp(
                                    state = shownState,
                                    durationMs = shownDuration,
                                    onOpenFiles = {
                                        val files = chooseAudioFiles()
                                        if (files.isNotEmpty()) playQueue(filesToTracks(files), 0)
                                    },
                                    onSeek = seekShown,
                                    onPrevious = skipShownPrevious,
                                    onNext = skipShownNext,
                                    onPlayPause = toggleShownPlayback,
                                    resolveError = control?.lastResolveError,
                                    startingEngine = control == null,
                                    browse = browse.state,
                                    onQueryChange = browse::onQueryChange,
                                    onSearch = browse::search,
                                    onPlayResult = { tracks, index -> playQueue(tracks, index) },
                                    tab = tab.value,
                                    onTabChange = { next ->
                                        tab.value = next
                                        persistSettings(accountController.settings)
                                    },
                                    queue = shownQueue,
                                    onPlayQueueItem = { index ->
                                        when {
                                            remoteActive -> scope.launch { deviceSync?.sendRemotePlayIndex(index) }
                                            mirrorActive -> scope.launch { deviceSync?.sendMirrorPlayIndex(index) }
                                            else -> playQueue(queue.value, index)
                                        }
                                    },
                                    volume = volume.intValue,
                                    onVolumeChange = {
                                        volume.intValue = it
                                        control?.setVolume(it)
                                        persistSettings(accountController.settings)
                                    },
                                    library = accountController.libraryState,
                                    accountName = accountDisplayName(accountController.account),
                                    onOpenAccount = {
                                        playlistDetail.close()
                                        showAccount.value = true
                                    },
                                    onOpenSettings = { showSettings.value = true },
                                    onRefreshLibrary = accountController::refreshLibrary,
                                    playlistDetail = playlistDetail.state,
                                    onOpenPlaylist = playlistDetail::open,
                                    onClosePlaylist = playlistDetail::close,
                                    onRetryPlaylist = playlistDetail::retry,
                                    onPlayAllPlaylist = { tracks -> playQueue(tracks, 0) },
                                    onEnqueuePlaylist = { tracks -> enqueueTracks(tracks) },
                                    onPlayPlaylistTrack = { tracks, index -> playQueue(tracks, index) },
                                    librarySort = PlaylistSortKey.fromStorage(settings.librarySort),
                                    librarySortDescending = settings.librarySortDescending,
                                    onLibrarySortChange = { key, descending ->
                                        persistSettings(
                                            accountController.settings.copy(
                                                librarySort = key.storageKey,
                                                librarySortDescending = descending,
                                            ),
                                        )
                                    },
                                    trackSort = TrackSortKey.fromStorage(settings.trackSort),
                                    trackSortDescending = settings.trackSortDescending,
                                    onTrackSortChange = { key, descending ->
                                        persistSettings(
                                            accountController.settings.copy(
                                                trackSort = key.storageKey,
                                                trackSortDescending = descending,
                                            ),
                                        )
                                    },
                                    searchSort = TrackSortKey.fromStorage(settings.searchSort),
                                    searchSortDescending = settings.searchSortDescending,
                                    onSearchSortChange = { key, descending ->
                                        persistSettings(
                                            accountController.settings.copy(
                                                searchSort = key.storageKey,
                                                searchSortDescending = descending,
                                            ),
                                        )
                                    },
                                    compactRows = settings.compactRows,
                                    swipeActions =
                                        TrackSwipeActions(
                                            addToQueue = { track -> editQueue(listOf(track), false) },
                                            playNext = { track -> editQueue(listOf(track), true) },
                                            reversed = settings.swipeActionsReversed,
                                        ),
                                    devicesLabel = devicesLabel,
                                    devicesRemote = remoteActive || mirrorActive,
                                    onOpenDevices = { showDevices.value = true },
                                    lyrics = lyricsState,
                                    onRetryLyrics = lyrics::reload,
                                    lyricsSearch = lyricsSearch,
                                    onSearchLyrics = lyrics::search,
                                    onOpenLyricsMatch = lyrics::openMatch,
                                    onCloseLyricsSearch = lyrics::closeSearch,
                                    // This recording's stored correction, or the global default for a
                                    // song nobody has nudged yet.
                                    lyricsOffsetMs =
                                        (
                                            shownState?.track?.id?.let { id -> lyricOffsets.value[id] }
                                                ?: settings.lyricsOffsetMs
                                        ).toLong(),
                                    onLyricsOffsetChange = { offsetMs ->
                                        val trackId = shownState?.track?.id
                                        if (trackId != null) {
                                            val next = lyricOffsets.value + (trackId to offsetMs.toInt())
                                            lyricOffsets.value = next
                                            store.saveLyricOffsets(next)
                                        } else {
                                            // Nothing playing: the pane is showing a search hit, so the
                                            // correction can only be stored as the default.
                                            persistSettings(
                                                accountController.settings.copy(lyricsOffsetMs = offsetMs.toInt()),
                                            )
                                        }
                                    },
                                    downloads = downloads,
                                    downloadFolder = downloadDirectory(settings.downloadFolder).absolutePath,
                                    onDownloadTrack = downloader::download,
                                    onDownloadPlaylist = downloader::downloadAll,
                                    onDownloadNowPlaying = { shownState?.track?.let(downloader::download) },
                                    onChooseDownloadFolder = {
                                        chooseDownloadFolder(settings.downloadFolder)?.let { folder ->
                                            persistSettings(
                                                accountController.settings.copy(downloadFolder = folder.absolutePath),
                                            )
                                        }
                                    },
                                    onOpenDownloadFolder = {
                                        openDownloadFolder(downloadDirectory(settings.downloadFolder))
                                    },
                                    onClearDownloads = downloader::clearFinished,
                                    onMinimizePlayer = {
                                        compactPlayer = true
                                        windowRef.value?.isVisible = false
                                    },
                                )
                            }
                        }
                    }
                }

                // Inside the theme: an AlertDialog composed next to it would use Compose's default
                // scheme and appear in the wrong colours.
                if (showSettings.value) {
                    SettingsDialog(
                        settings = accountController.settings,
                        accountName = accountDisplayName(accountController.account),
                        onSettingsChange = { next -> persistSettings(next) },
                        onOpenAccount = {
                            showSettings.value = false
                            showAccount.value = true
                        },
                        onDismiss = { showSettings.value = false },
                    )
                }

                if (showDevices.value) {
                    val localName = deviceSync?.localDeviceName ?: "This computer"
                    DevicePickerDialog(
                        localName = localName,
                        choices =
                            deviceChoices(
                                localName = localName,
                                discovered = peers,
                                pairedButAbsent = deviceSync?.pairedButAbsent().orEmpty(),
                                activeDeviceId = activeDeviceId,
                            ),
                        discoveryError = discoveryError,
                        message = deviceMessage,
                        // Only while a peer is the player: there is no mirror to refresh otherwise.
                        onResync =
                            if (remoteActive) {
                                { scope.launch { deviceSync?.requestQueueSync() } }
                            } else {
                                null
                            },
                        onSelect = { choice ->
                            val sync = deviceSync
                            if (sync != null) {
                                if (choice.deviceId == LOCAL_DEVICE_ID) {
                                    // "Play here" while only watching the phone means stop watching;
                                    // there is nothing to pull back, the desktop was never the player.
                                    if (sync.isMirroring) {
                                        sync.stopMirror()
                                        showDevices.value = false
                                        deviceMessage = null
                                    } else {
                                        scope.launch {
                                            if (sync.reclaimPlayback()) {
                                                showDevices.value = false
                                                deviceMessage = null
                                            } else {
                                                deviceMessage = "Could not take playback back from that device."
                                            }
                                        }
                                    }
                                } else {
                                    scope.launch {
                                        when (val outcome = sync.offerTo(choice.deviceId)) {
                                            is TransferOutcome.Accepted -> {
                                                showDevices.value = false
                                                deviceMessage = null
                                            }

                                            is TransferOutcome.Rejected -> deviceMessage = outcome.message
                                        }
                                    }
                                }
                            }
                        },
                        onFlush = { deviceSync?.flush() },
                        onDismiss = {
                            showDevices.value = false
                            deviceMessage = null
                        },
                    )
                }

                approvalRequest?.let { request ->
                    DeviceApprovalDialog(
                        request = request,
                        onAllow = {
                            deviceSync?.respondToApproval(request.id, true)
                            approvalRequest = null
                        },
                        onDeny = {
                            deviceSync?.respondToApproval(request.id, false)
                            approvalRequest = null
                        },
                    )
                }

                pairingPrompt?.let { prompt ->
                    PairingCodeDialog(
                        prompt = prompt,
                        onSubmit = { code ->
                            deviceSync?.submitCode(prompt.id, code)
                            pairingPrompt = null
                        },
                        onCancel = {
                            deviceSync?.cancelCode(prompt.id)
                            pairingPrompt = null
                        },
                    )
                }
            }
        }

        // The popout is a second window rather than a shorter bar: minimising hides the full
        // window and leaves this card, the way the reference player behaves. Both routes back out
        // (its close dot and its expand button) restore the full window.
        CompactPlayerWindow(
            visible = compactPlayer,
            state = shownState,
            durationMs = shownDuration,
            mode = themeMode,
            seed = themeSeed,
            stickers = StickerDensity.fromStorage(settings.stickerDensity),
            onPlayPause = toggleShownPlayback,
            onPrevious = skipShownPrevious,
            onNext = skipShownNext,
            onClose = closePlayerWindow,
            onExpand = showWindow,
        )

        if (control != null && traySupported) {
            Tray(
                icon = TrayIconPainter,
                state = rememberTrayState(),
                tooltip = "ArchiveTune",
                onAction = showWindow,
                menu = {
                    Item("Show ArchiveTune", onClick = showWindow)
                    Separator()
                    Item(
                        text = playPauseLabel(shownState?.playing == true),
                        onClick = toggleShownPlayback,
                    )
                    Item("Next", onClick = skipShownNext)
                    Item("Previous", onClick = skipShownPrevious)
                    Separator()
                    Item("Quit", onClick = { exitApplication() })
                },
            )
        }
    }
}

/**
 * True while Windows Installer is the thing asking the app to close.
 *
 * jpackage's MSI registers with WiX's Restart Manager, which shuts a running app down through an
 * ordinary close request — which this app treats as "hide to tray". Hiding left every jar and DLL
 * locked, so RemoveFiles could not delete them and the uninstaller reported success with the whole
 * install still on disk. Looking for msiexec separates that request from a user clicking the X.
 */
private fun installerIsRunning(): Boolean =
    runCatching {
        ProcessHandle.allProcesses().anyMatch { process ->
            val name =
                process
                    .info()
                    .command()
                    .orElse("")
                    .substringAfterLast('\\')
                    .substringAfterLast('/')
            name.equals("msiexec.exe", ignoreCase = true) || name.equals("msiexec", ignoreCase = true)
        }
    }.getOrDefault(false)

/** How often the running window looks for the installer's quit request. */
private const val QUIT_REQUEST_POLL_MS = 500L

private const val QUIT_RUNNING_FLAG = "--quit"

/**
 * Asks a running ArchiveTune to exit on behalf of the installer.
 *
 * The request is a file the window polls, so the exit goes through the app's own shutdown path
 * instead of a terminate. If no instance is running there is nothing to wait for, and an instance
 * that ignores the request for the grace period is terminated rather than holding the uninstall
 * up — Windows Installer already treats a running app as an obstacle it must remove.
 */
private fun quitRunningInstance() {
    val self = ProcessHandle.current().pid()
    val helperStarted = ProcessHandle.current().info().startInstant().orElse(null) ?: return

    fun appInstances(): List<ProcessHandle> =
        ProcessHandle
            .allProcesses()
            .filter { handle -> handle.pid() != self && handle.isAlive }
            .filter { handle ->
                handle
                    .info()
                    .command()
                    .orElse("")
                    .lowercase()
                    .endsWith("archivetune.exe")
            }
            // jpackage's launcher starts its JVM after this helper starts, so a process that began
            // later belongs to the helper, not to the app being closed. This is what a name-based
            // scan alone cannot tell apart, and it made the helper wait on itself.
            .filter { handle ->
                handle
                    .info()
                    .startInstant()
                    .map { instant -> instant.isBefore(helperStarted) }
                    .orElse(false)
            }.toList()

    // A fresh install has nothing to close.
    if (appInstances().isEmpty()) return

    val request = QuitRequest.write()
    val deadline = System.nanoTime() + QUIT_TIMEOUT_NANOS
    // The window deletes the request as it exits, so a missing file means the exit happened.
    while (System.nanoTime() < deadline && request.isFile) {
        Thread.sleep(250)
    }
    request.delete()

    // The window still exists, so it either ignored the request or is shutting down slowly. The
    // uninstaller's job is to remove the files: anything still holding them is ended rather than
    // left to make RemoveFiles fail silently again.
    appInstances().forEach { it.destroy() }
    Thread.sleep(1_000)
    appInstances().forEach { it.destroyForcibly() }
}

private const val QUIT_TIMEOUT_NANOS = 15_000_000_000L

private const val STATE_POLL_MS = 400L
private const val DURATION_POLL_MS = 700L

private const val DEFAULT_WINDOW_WIDTH_DP = 1280
private const val DEFAULT_WINDOW_HEIGHT_DP = 800
private const val MIN_WINDOW_WIDTH_DP = 900
private const val MIN_WINDOW_HEIGHT_DP = 600

/** Room for the title bar, window borders and a taskbar-height strip of breathing space. */
private const val WINDOW_SCREEN_MARGIN_DP = 64

/**
 * Default and minimum window sizes for this screen.
 *
 * The JVM reports AWT sizes in user-space pixels, which is what dp maps to one-for-one, so these
 * numbers are comparable to [DEFAULT_WINDOW_WIDTH_DP]. `maximumWindowBounds` is the usable area
 * with the taskbar already excluded.
 */
internal class WindowSizes(val default: DpSize, val minimum: Dimension)

private fun defaultWindowSizes(): WindowSizes =
    windowSizesFor(
        runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds }.getOrNull(),
    )

internal fun windowSizesFor(usable: Rectangle?): WindowSizes {
    val screenWidth = usable?.width ?: (DEFAULT_WINDOW_WIDTH_DP + WINDOW_SCREEN_MARGIN_DP)
    val screenHeight = usable?.height ?: (DEFAULT_WINDOW_HEIGHT_DP + WINDOW_SCREEN_MARGIN_DP)
    // No floor of its own: on a screen smaller than the app's minimum a window that fits is
    // still more useful than one whose transport bar is off the edge.
    val width = (screenWidth - WINDOW_SCREEN_MARGIN_DP).coerceIn(1, DEFAULT_WINDOW_WIDTH_DP)
    val height = (screenHeight - WINDOW_SCREEN_MARGIN_DP).coerceIn(1, DEFAULT_WINDOW_HEIGHT_DP)
    // A minimum bigger than the default is how Windows grows a window past the screen: it would
    // undo the sizing above and put the transport bar back off the bottom edge.
    return WindowSizes(
        default = DpSize(width.dp, height.dp),
        minimum = Dimension(minOf(MIN_WINDOW_WIDTH_DP, width), minOf(MIN_WINDOW_HEIGHT_DP, height)),
    )
}
