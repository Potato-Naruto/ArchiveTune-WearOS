/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.media3.common.MediaItem
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.devicesync.identity.PairingCode
import moe.rukamori.archivetune.devicesync.identity.groupTag
import moe.rukamori.archivetune.devicesync.session.ApprovalRequest
import moe.rukamori.archivetune.devicesync.session.ControlPlaybackSink
import moe.rukamori.archivetune.devicesync.session.DeviceSession
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.session.Handshake
import moe.rukamori.archivetune.devicesync.session.HandshakeResult
import moe.rukamori.archivetune.devicesync.session.HandshakeRole
import moe.rukamori.archivetune.devicesync.session.LocalDevice
import moe.rukamori.archivetune.devicesync.session.PairingPrompt
import moe.rukamori.archivetune.devicesync.session.Peer
import moe.rukamori.archivetune.devicesync.session.PeerInfo
import moe.rukamori.archivetune.devicesync.session.StreamDevicePipe
import moe.rukamori.archivetune.devicesync.session.TransferOutcome
import moe.rukamori.archivetune.devicesync.wire.ACTION_PAUSE
import moe.rukamori.archivetune.devicesync.wire.ACTION_PLAY
import moe.rukamori.archivetune.devicesync.wire.ACTION_PLAY_INDEX
import moe.rukamori.archivetune.devicesync.wire.ACTION_SEEK
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_NEXT
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_PREV
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_ANDROID
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.playback.MusicService
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.playback.PlayerConnectionHolder
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.playback.seekToSongOnScreen
import timber.log.Timber
import java.net.ConnectException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.NetworkInterface
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One stage of discovery, pairing or transfer, kept for the in-app log.
 *
 * Timestamps are epoch millis rather than formatted text because the formatter belongs to the
 * screen, and [DeviceSyncManager] writes these from several threads.
 */
data class SyncLogEntry(
    val at: Long,
    val message: String,
)

/**
 * One place a peer advertised itself.
 *
 * The desktop binds port 0, so its port is different after every launch, and a peer can be
 * reachable on exactly one of the endpoints this session has seen.
 */
private data class SyncEndpoint(
    val address: String,
    val port: Int,
) {
    override fun toString() = "$address:$port"
}

/** Dialling outcome, carrying the endpoint the last attempt went to so the failure can name it. */
private sealed interface ConnectOutcome {
    data class Connected(val socket: Socket) : ConnectOutcome

    data class Failed(
        val endpoint: SyncEndpoint,
        val error: Throwable,
    ) : ConnectOutcome
}

/**
 * Owns the phone's side of Devices sync: one mDNS advertisement, one TCP listener, the sessions
 * it accepts, and the one outgoing session used after a transfer.
 *
 * Deliberately **not** a foreground service of its own: the playback service already exists, and
 * a second one would need its own foreground type and notification. What it does own is a player
 * connection for the time the activity has none (see [ownedConnection]), because `MainActivity`
 * disposes its own on stop and a session is meant to outlive the screen. The phone still answers
 * only while its process is alive. See docs/devices-sync.md.
 */
@Singleton
class DeviceSyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val identityStore: AndroidDeviceIdentityStore,
    private val peerStore: KeystorePeerStore,
    private val database: MusicDatabase,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Main-dispatched, unlike [scope]: the connection it backs touches the player, which Media3
     * only allows on the application thread. Handing it the IO scope crashed the app on the first
     * player promotion ("Player is accessed on the wrong thread") while sync was running.
     */
    private val playerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * A player connection this singleton binds for itself while the activity has none.
     *
     * Nothing else in the app keeps a player across `onStop`: MainActivity disposes its connection
     * and unbinds the service there, while a session is meant to outlive the screen on purpose.
     */
    private val ownedConnection = AtomicReference<PlayerConnection?>(null)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var ownedBindingRequested = false

    @Volatile
    private var isStarted = false

    @Volatile
    private var hostActivityGone = false

    /** Sessions open in either direction; the hold is taken on the first and dropped on the last. */
    private val liveSessions = AtomicInteger(0)

    private val _sessionActive = MutableStateFlow(false)
    private val nsd = NsdDiscovery(context)
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val control =
        PlayerConnectionControl(
            connectionProvider = ::playerConnection,
            seekToPosition = { position ->
                playerConnection()?.let { seekToSongOnScreen(it, position) }
            },
        )
    private val sink = ControlPlaybackSink(control)

    init {
        // Installed here, not in the service: the manager exists exactly while a session can, and
        // the seam answers "not mine" until one does.
        DevicePlayRouter.install(play = ::routeQueueToPeer, edit = ::routeQueueEdit)
    }

    private val _peers = MutableStateFlow<List<PeerInfo>>(emptyList())
    val peers: StateFlow<List<PeerInfo>> = _peers.asStateFlow()

    private val _discoveryError = MutableStateFlow<String?>(null)
    val discoveryError: StateFlow<String?> = _discoveryError.asStateFlow()

    // Newest last, bounded: a session that reconnects for hours must not grow this without end.
    private val _syncLog = MutableStateFlow<List<SyncLogEntry>>(emptyList())
    val syncLog: StateFlow<List<SyncLogEntry>> = _syncLog.asStateFlow()

    // `replay = 1` so a prompt survives a configuration change: the root dialog host is
    // recomposed from scratch on rotation, and without a replay the peer would sit through the
    // full approval timeout waiting for a dialog that had already been shown once. One slot is
    // enough — pairing two devices at once is not a scenario worth designing for.
    private val _approvals = MutableSharedFlow<ApprovalRequest>(replay = 1, extraBufferCapacity = 8)
    val approvalRequests = _approvals.asSharedFlow()

    private val _codePrompts = MutableSharedFlow<PairingPrompt>(replay = 1, extraBufferCapacity = 8)
    val codePrompts = _codePrompts.asSharedFlow()

    @Volatile
    private var server: ServerSocket? = null

    @Volatile
    private var localGroupTag: String? = null

    private var acceptJob: Job? = null

    private val acceptedSockets = ConcurrentHashMap.newKeySet<Socket>()

    /** serviceName -> deviceId, so a lost advertisement can be matched back to the peer it was. */
    private val serviceNames = ConcurrentHashMap<String, String>()

    /**
     * Every endpoint a peer advertised during this session, newest first.
     *
     * Android's mDNS cache can report the port from the desktop's *previous* run after it has
     * already reported the current one, so the latest resolve is not automatically the right one.
     * Keeping the history is what lets a tap survive that: the dead port times out and the next
     * candidate is tried, instead of the user being told the peer did not answer.
     */
    private val peerEndpoints = ConcurrentHashMap<String, List<SyncEndpoint>>()
    private val pendingApprovals = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val pendingCodes = ConcurrentHashMap<String, CompletableDeferred<String?>>()

    @Volatile
    private var activeSender: ActiveSender? = null

    /**
     * Monotonic identity for the frames that carry a queue this device owns the edit of.
     *
     * Shared with the heartbeat on purpose: both send `queueSet` frames into the same assembler on
     * the peer, and two counters starting at 1 would let an edit and a heartbeat edit arrive under
     * the same version — the peer would then rebuild one list out of chunks of both.
     */
    private val editVersion = AtomicInteger(0)

    private data class ActiveSender(
        val peerId: String,
        val socket: Socket,
        val session: DeviceSession,
        val heartbeat: Job,
        val controller: Job,
    )

    /** Set while a switch back to this phone is waiting for the peer's queue. */
    @Volatile
    private var pullWaiter: CompletableDeferred<Boolean>? = null

    /**
     * The peer's playback while this phone is the controller, or null when this phone is the
     * player. Fed by [DeviceSession.runControllerLoop], so the picker shows the music that is
     * actually coming out of the other device instead of this phone's paused queue.
     */
    private val _remoteState = MutableStateFlow<DeviceState?>(null)
    val remoteState: StateFlow<DeviceState?> = _remoteState.asStateFlow()

    /** The peer's queue, rebuilt from its chunked `state` snapshots. */
    private val _remoteQueue = MutableStateFlow<List<TrackRef>>(emptyList())
    val remoteQueue: StateFlow<List<TrackRef>> = _remoteQueue.asStateFlow()

    /** The peer currently making sound, or null when this phone is the player. */
    private val _activeDeviceId = MutableStateFlow<String?>(null)
    val activeDeviceId: StateFlow<String?> = _activeDeviceId.asStateFlow()

    /** True when this device has handed playback to a peer and is no longer the player. */
    val isRemoteActive: Boolean get() = _activeDeviceId.value != null

    init {
        // The session lives in this process, and while the peer is the player this phone makes no
        // sound — so nothing keeps Android from killing the half that answers pause, skip and the
        // hand-back. Playing normally holds a foreground service already; this holds the same one
        // for every live session, including the one where this phone is the player and the screen
        // simply went off.
        scope.launch {
            combine(_activeDeviceId, _sessionActive) { id, session -> id != null || session }
                .distinctUntilChanged()
                .collect(::applySessionHold)
        }
    }

    val localDeviceName: String get() = identityStore.deviceName()

    /** Paired devices the store knows about that are not currently advertising. */
    fun pairedButAbsent(): List<Pair<String, String>> {
        val visible = _peers.value.map { it.deviceId }.toSet()
        return peerStore.all()
            .filterNot { it.deviceId in visible }
            .map { it.deviceId to it.deviceName }
    }

    // ---- lifecycle ---------------------------------------------------------

    suspend fun start(): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (server?.isClosed == false) return@withContext Result.success(Unit)

            // Backstop for every caller: with Android 17's grant missing, NsdManager and the
            // listener are blocked by the network stack, so starting would leave the phone
            // silently invisible instead of telling anyone why.
            if (!hasLocalNetworkAccess(context)) {
                val message = context.getString(R.string.devices_local_network_needed)
                _discoveryError.value = message
                logSync("start failed: no local network access")
                return@withContext Result.failure(IllegalStateException(message))
            }

            localGroupTag = resolveGroupTag()
            if (localGroupTag == null) {
                val message = "Sign in to pair devices"
                _discoveryError.value = message
                logSync("start failed: no account, so no group tag")
                return@withContext Result.failure(IllegalStateException(message))
            }

            val listener =
                runCatching { ServerSocket(0) }.getOrElse { error ->
                    logSync("start failed: could not open a port (${error.message})")
                    _discoveryError.value = "Could not open a pairing port: ${error.message}"
                    return@withContext Result.failure(error)
                }
            server = listener

            nsd.register(
                serviceName = "$SERVICE_PREFIX${identityStore.deviceId().take(8)}",
                port = listener.localPort,
                attributes =
                    mapOf(
                        "v" to "1",
                        "group" to localGroupTag.orEmpty(),
                        "id" to identityStore.deviceId(),
                        "name" to identityStore.deviceName(),
                        "platform" to PLATFORM_ANDROID,
                    ),
            ).onFailure {
                // A peer can still reach us by address; only the picker suffers. Not fatal.
                logSync("advertise failed: ${it.message}")
                _discoveryError.value = "Could not advertise: ${it.message}"
            }
            logSync("listening on ${listener.localPort}, advertising as ${identityStore.deviceName()}")
            // "Both devices on one Wi-Fi" cannot be checked from the picker otherwise, and a VPN
            // that owns this phone's default route is the usual reason a same-subnet peer cannot
            // be reached. The addresses make both cases visible in one line.
            logSync("this phone: ${localNetworkAddresses().joinToString().ifBlank { "no IPv4 address" }}")

            nsd.discover(
                onFound = ::onServiceFound,
                onLost = ::onServiceLost,
                onFailure = {
                    logSync("discovery failed: $it")
                    _discoveryError.value = it
                },
                // Worth saying out loud: a service that advertises and then cannot be resolved is
                // otherwise invisible here, and the peer simply never appears as reachable.
                onUnresolved = { serviceName ->
                    logSync("unresolved: ${serviceName.removePrefix(SERVICE_PREFIX)}")
                    _discoveryError.value =
                        context.getString(R.string.devices_unresolved, serviceName.removePrefix(SERVICE_PREFIX))
                },
            )

            logSync("discovering peers")
            acceptJob = scope.launch { acceptLoop(listener) }
            isStarted = true
            Result.success(Unit)
        }

    fun stop() {
        logSync("stopped")
        acceptJob?.cancel()
        acceptJob = null

        activeSender?.let { sender ->
            sender.heartbeat.cancel()
            sender.controller.cancel()
            scope.launch { runCatching { sender.session.sayGoodbye() } }
            runCatching { sender.socket.close() }
        }
        activeSender = null
        pullWaiter = null
        _activeDeviceId.value = null
        _remoteState.value = null
        _remoteQueue.value = emptyList()

        acceptedSockets.forEach { runCatching { it.close() } }
        acceptedSockets.clear()

        runCatching { server?.close() }
        server = null

        nsd.stop()
        isStarted = false
        hostActivityGone = false
        liveSessions.set(0)
        _sessionActive.value = false
        releaseOwnedConnection()
        pendingApprovals.clear()
        pendingCodes.clear()
        serviceNames.clear()
        peerEndpoints.clear()
        _peers.value = emptyList()
    }

    // ---- background player access ------------------------------------------

    /**
     * The player a session talks to, whether or not any screen is up.
     *
     * The activity publishes its own [PlayerConnection] on start and disposes it on stop, so a
     * session that outlived the screen used to read null here: heartbeats stopped and a peer's
     * pause or skip landed on nothing, which is what made sync look foreground-only. The binding
     * below is taken while the app is in the background so both devices stay in step.
     */
    private fun playerConnection(): PlayerConnection? {
        val owned = ownedConnection.get()
        PlayerConnectionHolder.current?.let { published ->
            // The activity owns the player again; a second connection would only be a second
            // listener on the same service.
            if (owned != null) releaseOwnedConnection()
            return published
        }
        if (owned != null) {
            // Taken again after the activity cleared its own on stop, so the control seam, the
            // picker and the router all keep seeing one connection.
            PlayerConnectionHolder.publish(owned)
            return owned
        }
        if (isStarted) ensureOwnedConnection()
        return null
    }

    private fun ensureOwnedConnection() {
        if (ownedConnection.get() != null || ownedBindingRequested) return
        ownedBindingRequested = true
        mainHandler.post {
            if (ownedConnection.get() != null) return@post
            val bound =
                runCatching {
                    // No action, like MainActivity's binding: with one, Media3 answers with its own
                    // session binder and the cast to [MusicService.MusicBinder] fails.
                    context.bindService(
                        Intent(context, MusicService::class.java),
                        ownedServiceConnection,
                        Context.BIND_AUTO_CREATE,
                    )
                }.getOrDefault(false)
            if (!bound) {
                ownedBindingRequested = false
                logSync("could not hold the player in the background")
            }
        }
    }

    private val ownedServiceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName?,
                service: IBinder?,
            ) {
                val binder = service as? MusicService.MusicBinder ?: return
                if (ownedConnection.get() != null) return
                val connection = PlayerConnection(context, binder, database, playerScope)
                ownedConnection.set(connection)
                if (PlayerConnectionHolder.current == null) PlayerConnectionHolder.publish(connection)
                logSync("holding the player in the background")
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                releaseOwnedConnection()
            }
        }

    /** Drops the background binding; the caller has established that nothing needs it. */
    private fun releaseOwnedConnection() {
        val connection = ownedConnection.getAndSet(null) ?: return
        ownedBindingRequested = false
        if (PlayerConnectionHolder.current === connection) PlayerConnectionHolder.clear(connection)
        runCatching { connection.dispose() }
        mainHandler.post { runCatching { context.unbindService(ownedServiceConnection) } }
    }

    /**
     * Told by `MainActivity.onStop`: the player a session needs must outlive the activity's own
     * connection, which is disposed there.
     */
    fun onAppBackgrounded() {
        hostActivityGone = false
        if (isStarted) ensureOwnedConnection()
    }

    /** `MainActivity.onStart`: its fresh connection owns the player again. */
    fun onAppForegrounded() {
        hostActivityGone = false
        releaseOwnedConnection()
    }

    /** `MainActivity.onDestroy`: only a live session still justifies holding a player. */
    fun onAppDestroyed() {
        hostActivityGone = true
        if (liveSessions.get() == 0) releaseOwnedConnection()
    }

    /**
     * Keeps [MusicService] in the foreground while any session is open, in either direction.
     *
     * A session that is not making sound is a silent process, and a silent process is one Android
     * may kill — which stopped the peer from being able to pause, skip or hand the queue back until
     * the app was reopened. `holdSyncSession` is idempotent, so a duplicate call costs nothing.
     */
    private fun applySessionHold(hold: Boolean) {
        // Only a raise may create a connection: a release after the last session ended must not
        // bind a player just to tell it to let go.
        val connection =
            if (hold) {
                playerConnection()
            } else {
                PlayerConnectionHolder.current ?: ownedConnection.get()
            } ?: return
        mainHandler.post {
            runCatching { if (hold) connection.holdSyncSession() else connection.releaseSyncSession() }
        }
    }

    private fun enterSession() {
        if (PlayerConnectionHolder.current == null) ensureOwnedConnection()
        if (liveSessions.incrementAndGet() == 1) _sessionActive.value = true
    }

    private fun leaveSession() {
        val remaining = liveSessions.updateAndGet { count -> (count - 1).coerceAtLeast(0) }
        if (remaining > 0) return
        _sessionActive.value = false
        applySessionHold(hold = false)
        if (hostActivityGone) releaseOwnedConnection()
    }

    // ---- sending -----------------------------------------------------------

    /**
     * Hands the current queue to [deviceId] and keeps the authenticated connection open so
     * transport buttons on this device can drive the peer afterwards.
     */
    suspend fun offerTo(deviceId: String): TransferOutcome {
        val peer = _peers.value.firstOrNull { it.deviceId == deviceId }
            ?: return TransferOutcome.Rejected("unknown_peer", "that device is no longer visible")
                .also { logSync("offer: ${deviceId.take(8)} is no longer visible") }
        val snapshot = control.currentQueue()
            ?: return TransferOutcome.Rejected("nothing_to_transfer", "nothing is playing")
                .also { logSync("offer to ${peer.deviceName}: nothing to transfer") }

        logSync("offer to ${peer.deviceName} at ${peer.address}:${peer.port}")

        if (server == null) start()

        closeActiveSender()

        return withContext(Dispatchers.IO) {
            val socket =
                when (val attempt = connectToPeer(peer)) {
                    is ConnectOutcome.Connected -> attempt.socket
                    is ConnectOutcome.Failed -> {
                        val failure = attempt.error
                        val endpoint = attempt.endpoint
                        logSync("connect failed: ${failure::class.simpleName} ${failure.message.orEmpty()}")
                        // Silence and a refusal mean different things: a refusal is a port with
                        // nothing listening, while silence is a port whose SYN is dropped — a
                        // firewall ahead of a closed port, or an endpoint the peer no longer
                        // holds. Every candidate has already been tried, so the three strings
                        // only have to say which of these the user is looking at.
                        val reason =
                            when (failure) {
                                is SocketTimeoutException ->
                                    context.getString(
                                        R.string.devices_unreachable_silent,
                                        peer.deviceName,
                                        endpoint.address,
                                        endpoint.port,
                                    )

                                is ConnectException ->
                                    context.getString(
                                        R.string.devices_unreachable_refused,
                                        peer.deviceName,
                                        endpoint.address,
                                        endpoint.port,
                                    )

                                else ->
                                    context.getString(
                                        R.string.devices_unreachable,
                                        peer.deviceName,
                                        endpoint.address,
                                        endpoint.port,
                                    )
                            }
                        return@withContext TransferOutcome.Rejected("unreachable", reason)
                    }
                }
            val pipe =
                runCatching { StreamDevicePipe(socket.getInputStream(), socket.getOutputStream()) }
                    .getOrElse { error ->
                        logSync("stream setup failed: ${error.message}")
                        runCatching { socket.close() }
                        return@withContext TransferOutcome.Rejected("unreachable", "could not open a stream")
                    }

            val handshake =
                Handshake(
                    localDevice = localDevice(),
                    identity = identityStore.identity(),
                    peerStore = peerStore,
                    onCodeRequired = ::requestCodeEntry,
                )
            logSync("connected, handshaking")
            val authenticated = handshake.run(pipe, HandshakeRole.INITIATOR)

            if (authenticated !is HandshakeResult.Authenticated) {
                runCatching { socket.close() }
                val rejected = authenticated as? HandshakeResult.Rejected
                logSync("handshake rejected: ${rejected?.code ?: "auth_failed"} ${rejected?.message.orEmpty()}")
                return@withContext TransferOutcome.Rejected(
                    rejected?.code ?: "auth_failed",
                    rejected?.message ?: "the other device did not accept the pairing",
                )
            }

            val session =
                DeviceSession(
                    pipe = pipe,
                    sink = sink,
                    queueProvider = { control.currentQueue() },
                    peerMaxTracks = authenticated.peerMaxTracks,
                    nextSnapshotVersion = { editVersion.incrementAndGet() },
                )
            val outcome =
                session.offerTransfer(
                    queue = snapshot.queue,
                    index = snapshot.index,
                    positionMs = snapshot.positionMs,
                    playing = snapshot.playing,
                    // The peer's own cap, not the v1 default: using 500 here rejected any queue
                    // whose current track sat past index 499, which is an ordinary long playlist.
                    maxTracks = authenticated.peerMaxTracks,
                )

            logSync(
                when (outcome) {
                    is TransferOutcome.Accepted -> "transfer accepted"
                    is TransferOutcome.Rejected -> "transfer rejected: ${outcome.code} ${outcome.message}"
                },
            )

            if (outcome is TransferOutcome.Accepted) {
                enterSession()
                // Show the accepted track and the list just handed over: the peer's own snapshot
                // only arrives on its next heartbeat, and an empty panel during that gap reads as
                // a failure while also hiding that both queues are the same list.
                _remoteState.value = outcome.state
                _remoteQueue.value = snapshot.queue.take(outcome.sentTracks)
                _activeDeviceId.value = peer.deviceId
                val heartbeat = scope.launch(start = CoroutineStart.LAZY) {
                    var tick = 0
                    // Seeded from the state and the list the transfer was accepted with, so an
                    // edit made in the second before the first tick is still an edit. Starting
                    // these at "unknown" made that first read look like the initial list and the
                    // change was never sent.
                    var lastQueue: List<TrackRef>? = snapshot.queue.take(outcome.sentTracks)
                    var lastLength = outcome.state.queueLength
                    var lastIndex = outcome.state.index
                    var lastCurrentId = outcome.state.track?.id
                    while (currentCoroutineContext().isActive) {
                        delay(HEARTBEAT_INTERVAL_MS)
                        if (session.isSwitching) continue
                        tick += 1
                        val state = control.currentState() ?: continue
                        val currentId = state.track?.id
                        // Reading the whole queue every second is not free, so it is read when its
                        // shape moved or on the periodic slot that catches a pure reorder.
                        val readQueue =
                            lastQueue == null ||
                                state.queueLength != lastLength ||
                                state.index != lastIndex ||
                                tick % QUEUE_SNAPSHOT_TICKS == 0
                        val local = if (readQueue) control.currentQueue() else null
                        // An edit is this device's own list changing under the same current track:
                        // a row added, removed or moved. A different current track means someone
                        // started something here, which is not an edit to impose on the player.
                        val edited =
                            local != null &&
                                lastQueue != null &&
                                local.queue != lastQueue &&
                                currentId == lastCurrentId
                        if (edited && local != null) {
                            runCatching { session.sendQueueSet(state, local.queue, editVersion.incrementAndGet()) }
                                .onFailure { return@launch }
                        } else {
                            runCatching { session.sendState(state) }.onFailure { return@launch }
                        }
                        lastLength = state.queueLength
                        lastIndex = state.index
                        lastCurrentId = currentId
                        if (local != null) lastQueue = local.queue
                    }
                }
                // The peer pushes its state and queue to the controller. Without a reader those
                // frames fill the socket buffer and eventually block the peer's heartbeat, so
                // this loop also owns the transfer that a switch-back asks for.
                val controller =
                    scope.launch(start = CoroutineStart.LAZY) {
                        try {
                            session.runControllerLoop(
                                onState = { _remoteState.value = it },
                                onQueue = { _remoteQueue.value = it },
                                onTransfer = { applied ->
                                    _remoteState.value = applied
                                    pullWaiter?.complete(true)
                                },
                                // An old peer answers `pull` with an error; fail the switch promptly
                                // instead of leaving the user waiting for the full timeout.
                                onFailure = { code, message ->
                                    logSync("peer reported $code: $message")
                                    pullWaiter?.complete(false)
                                },
                            )
                            logSync("remote session ended")
                            if (activeSender?.session === session) {
                                activeSender = null
                                _activeDeviceId.value = null
                                _remoteState.value = null
                                _remoteQueue.value = emptyList()
                                pullWaiter?.complete(false)
                                pullWaiter = null
                            }
                        } finally {
                            // Cancelling the controller (take-back, a second transfer) skips the body
                            // above, and a session that is gone must still drop its hold.
                            leaveSession()
                            runCatching { socket.close() }
                        }
                    }
                val sender = ActiveSender(peer.deviceId, socket, session, heartbeat, controller)
                activeSender = sender
                heartbeat.start()
                controller.start()
                _peers.update { list ->
                    list.map { if (it.deviceId == peer.deviceId) it.copy(paired = true) else it }
                }
            } else {
                runCatching { socket.close() }
            }
            outcome
        }
    }

    /**
     * Dials [peer], moving on to the next known endpoint whenever one goes silent.
     *
     * Windows drops a SYN aimed at a port with no listener instead of refusing it, so a dead
     * endpoint always costs a whole timeout. That is why every attempt is bounded and why the
     * full budget is spent only on the last one: on a LAN an accept is immediate, and a probe
     * that waits three seconds for a port nobody holds just makes the tap feel broken.
     */
    private suspend fun connectToPeer(peer: PeerInfo): ConnectOutcome {
        val attempts = candidateEndpoints(peer)
        if (attempts.isEmpty()) {
            return ConnectOutcome.Failed(
                SyncEndpoint(peer.address, peer.port),
                IllegalStateException("no endpoint to dial"),
            )
        }
        var failure: Throwable = IllegalStateException("could not connect")
        var last = attempts.last()
        attempts.forEachIndexed { index, endpoint ->
            last = endpoint
            val timeout = if (index == attempts.lastIndex) CONNECT_TIMEOUT_MS else CONNECT_PROBE_TIMEOUT_MS
            val result =
                runCatching {
                    // Bounded: a peer whose advertisement names an interface it cannot be reached
                    // on (a VPN or Hyper-V adapter is the usual one) would otherwise block here
                    // for the platform's full connect timeout and the tap would look like nothing.
                    Socket().apply {
                        connect(InetSocketAddress(endpoint.address, endpoint.port), timeout)
                    }
                }
            result.getOrNull()?.let { socket ->
                // Only worth a line when the first candidate was not the live one: that is the
                // case a reader needs in order to understand why the tap took a moment.
                if (index > 0) logSync("connected to $endpoint")
                return ConnectOutcome.Connected(socket)
            }
            failure = result.exceptionOrNull() ?: failure
            attempts.getOrNull(index + 1)?.let { next ->
                logSync("no answer at $endpoint, trying $next")
                delay(CONNECT_RETRY_DELAY_MS)
            }
        }
        return ConnectOutcome.Failed(last, failure)
    }

    private fun rememberEndpoint(
        deviceId: String,
        address: String,
        port: Int,
    ) {
        val endpoint = SyncEndpoint(address, port)
        peerEndpoints.compute(deviceId) { _, known ->
            (listOf(endpoint) + known.orEmpty().filterNot { it == endpoint }).take(MAX_REMEMBERED_ENDPOINTS)
        }
    }

    /**
     * The endpoints to dial, in the order they are tried.
     *
     * The endpoint discovery currently holds goes first because it is the likeliest to be live;
     * the remembered ones follow. The list repeats while attempts remain so a peer with a single
     * endpoint still gets the second chance a transiently dropped SYN needs.
     */
    private fun candidateEndpoints(peer: PeerInfo): List<SyncEndpoint> {
        val endpoints =
            buildList {
                _peers.value.firstOrNull { it.deviceId == peer.deviceId }
                    ?.let { add(SyncEndpoint(it.address, it.port)) }
                add(SyncEndpoint(peer.address, peer.port))
                addAll(peerEndpoints[peer.deviceId].orEmpty())
            }.distinct()
        if (endpoints.isEmpty()) return emptyList()
        return List(MAX_CONNECT_ATTEMPTS) { endpoints[it % endpoints.size] }
    }

    suspend fun sendRemoteCommand(
        action: String,
        positionMs: Long? = null,
    ): Boolean {
        val sender = activeSender ?: return false
        return runCatching { sender.session.sendCommand(action, positionMs) }.isSuccess
    }

    suspend fun sendRemotePause() = sendRemoteCommand(ACTION_PAUSE)

    suspend fun sendRemotePlay() = sendRemoteCommand(ACTION_PLAY)

    suspend fun sendRemoteSkipNext() = sendRemoteCommand(ACTION_SKIP_NEXT)

    suspend fun sendRemoteSkipPrevious() = sendRemoteCommand(ACTION_SKIP_PREV)

    suspend fun sendRemoteSeek(positionMs: Long) = sendRemoteCommand(ACTION_SEEK, positionMs)

    /** Plays a row of the mirrored queue on the peer without replacing that queue. */
    suspend fun sendRemotePlayIndex(index: Int): Boolean {
        val sender = activeSender ?: return false
        return runCatching { sender.session.sendPlayIndex(index) }.isSuccess
    }

    /**
     * Hands [tracks] to the peer, starting at [index].
     *
     * False means nothing was written — no session, or the socket refused — and the caller is
     * expected to fall back to the local player rather than leave the tap dead.
     */
    suspend fun sendRemotePlayQueue(
        tracks: List<TrackRef>,
        index: Int,
    ): Boolean {
        val sender = activeSender ?: return false
        if (tracks.isEmpty()) return false
        return runCatching { sender.session.sendPlayQueue(tracks, index) }.isSuccess
    }

    /**
     * Routes a just-picked queue to the peer that is already playing, instead of this phone.
     *
     * True means the tap has been answered elsewhere and the local player must stay untouched. A
     * queue the peer could never open (local files) or one that fails to resolve is played here,
     * so the tap always produces sound. Resolution runs off the caller's thread because every
     * [Queue] resolves lazily and the tap must not block on it.
     */
    private fun routeQueueToPeer(queue: Queue): Boolean {
        val sender = activeSender ?: return false
        if (_activeDeviceId.value == null) return false
        scope.launch {
            val status =
                runCatching {
                    withContext(Dispatchers.IO) { queue.getInitialStatus() }
                }.getOrNull()
            val items = status?.items.orEmpty()
            val tracks = items.mapNotNull { it.toWireTrack() }
            if (status == null || items.isEmpty() || tracks.size != items.size || tracks.any { isLocalOnlyId(it.id) }) {
                logSync("pick kept here: no track in it can be fetched by the peer")
                playLocallyAfterRouting(queue)
                return@launch
            }
            val index = status.mediaItemIndex.coerceIn(tracks.indices)
            val sent = sendRemotePlayQueue(tracks, index)
            logSync(
                if (sent) {
                    "pick sent to ${sender.peerId.take(8)} (${tracks.size} tracks)"
                } else {
                    "pick not delivered, playing here"
                },
            )
            if (!sent) playLocallyAfterRouting(queue)
        }
        return true
    }

    /**
     * Routes "play next" or "add to queue" to the peer that is already playing.
     *
     * The edit is applied to the peer's list rather than this one because the list that matters is
     * the one being heard: a song queued here while the peer plays would otherwise be added to a
     * list nobody is listening to, and the two queues would stop matching. A queue the peer could
     * never open (local files) is added here instead, and so is one whose write fails.
     */
    private fun routeQueueEdit(
        edit: QueueEdit,
        applyLocally: () -> Unit,
    ): Boolean {
        if (activeSender == null || _activeDeviceId.value == null) return false
        val label =
            when (edit) {
                is QueueEdit.Insert -> "add"
                is QueueEdit.Remove -> "remove"
                is QueueEdit.Move -> "move"
            }
        val merged =
            when (edit) {
                is QueueEdit.Insert -> {
                    val tracks = edit.items.toRemoteTracks()
                    val state = _remoteState.value
                    if (tracks.isNullOrEmpty() || state == null) {
                        logSync("queue edit kept here: no track in it can be fetched by the peer")
                        return false
                    }
                    mergeQueueEdit(_remoteQueue.value, tracks, state.index, edit.playNext)
                }

                is QueueEdit.Remove ->
                    mergeQueueRemoval(_remoteQueue.value, setOfNotNull(edit.item.remoteId()))

                is QueueEdit.Move ->
                    mergeQueueMove(
                        current = _remoteQueue.value,
                        movedId = edit.item.remoteId() ?: return false,
                        beforeId = edit.before?.remoteId(),
                    )
            }
        // Nothing the mirror holds was touched — a row it never had, or a drop onto the same row:
        // sending the same list back would cost a round trip and change nothing.
        if (merged == _remoteQueue.value) return false
        scope.launch {
            val sent = sendQueueEdit(merged)
            // Applied here as well, not only when the write fails. This phone's paused queue is the
            // list its own Queue screen reads, so a peer-only edit left that screen showing a row
            // the peer had already dropped and a count that disagreed with what is playing.
            withContext(Dispatchers.Main) { applyLocally() }
            if (sent) {
                logSync("queue edit sent: $label, ${merged.size} track(s)")
            } else {
                logSync("queue $label not delivered, applying it here")
            }
        }
        return true
    }

    /**
     * Turns queued items into ids the peer can fetch, all or nothing.
     *
     * Half an edit would leave both queues the same length and holding different songs, so a single
     * local-only row sends nothing and lets the caller apply the edit here instead.
     */
    private fun List<MediaItem>.toRemoteTracks(): List<TrackRef>? {
        val tracks = mapNotNull { it.toWireTrack() }
        return tracks.takeIf { it.size == size && it.none { track -> isLocalOnlyId(track.id) } }
    }

    private fun MediaItem.remoteId(): String? = toWireTrack()?.id?.takeUnless(::isLocalOnlyId)

    /**
     * Replaces the peer's queue with [merged], keeping the track it is playing.
     *
     * Every edit — insert, removal, reorder — travels as the same `queueSet` frame, which the player
     * applies by looking for its current track in the new list. False means nothing was written,
     * and the caller is expected to apply the edit here rather than drop it.
     */
    private suspend fun sendQueueEdit(merged: List<TrackRef>): Boolean {
        val sender = activeSender ?: return false
        val state = _remoteState.value ?: return false
        if (merged.isEmpty()) return false
        val sent =
            runCatching {
                sender.session.sendQueueSet(state.copy(queueLength = merged.size), merged, editVersion.incrementAndGet())
            }.isSuccess
        if (sent) {
            // The mirror is spliced too, so an edit made again before the peer's next snapshot
            // builds on this one instead of overwriting it with a list that never had it.
            _remoteQueue.value = merged
        }
        return sent
    }

    /** Back on the main thread: [MusicService.playQueue] touches the player, which is thread-confined. */
    private suspend fun playLocallyAfterRouting(queue: Queue) {
        withContext(Dispatchers.Main) {
            playerConnection()?.playQueueLocally(queue)
        }
    }

    /**
     * Asks the peer for the queue back, making this phone the player again.
     *
     * `pull` is what makes a switch symmetric: the peer hands the queue over and pauses only
     * after the ack, so a refused or lost switch leaves playback where it was instead of silence
     * on both devices. A peer that does not know `pull` answers with an error and the session
     * still ends cleanly.
     */
    suspend fun reclaimPlayback(): Boolean {
        val sender = activeSender ?: return false
        logSync("taking playback back")
        val waiter = CompletableDeferred<Boolean>()
        pullWaiter = waiter
        sender.heartbeat.cancel()

        val tookOver =
            runCatching {
                withTimeoutOrNull(PULL_TIMEOUT_MS) {
                    sender.session.sendPull()
                    waiter.await()
                }
            }.getOrNull() == true

        // The controller loop already applied the transfer (and acknowledged it) before
        // completing the waiter, so cancelling it here cannot leave a half-switched queue.
        sender.controller.cancelAndJoin()
        pullWaiter = null
        if (activeSender === sender) {
            activeSender = null
            _activeDeviceId.value = null
            _remoteState.value = null
            _remoteQueue.value = emptyList()
        }
        logSync(if (tookOver) "playback taken back" else "take-back failed: peer never sent its queue")
        runCatching { sender.session.sayGoodbye(if (tookOver) "reclaimed" else "switch_failed") }
        runCatching { sender.socket.close() }
        return tookOver
    }

    fun forget(deviceId: String) {
        logSync("forgot ${deviceId.take(8)}")
        peerStore.forget(deviceId)
        _peers.update { list -> list.filterNot { it.deviceId == deviceId } }
    }

    // ---- approval prompts --------------------------------------------------

    fun respondToApproval(
        id: String,
        allow: Boolean,
    ) {
        pendingApprovals.remove(id)?.complete(allow)
    }

    fun submitCode(
        id: String,
        code: String,
    ) {
        pendingCodes.remove(id)?.complete(code)
    }

    fun cancelCode(id: String) {
        pendingCodes.remove(id)?.complete(null)
    }

    // ---- in-app log --------------------------------------------------------

    /**
     * Records one stage of discovery, pairing or transfer so the picker can say which stage
     * failed. Deliberately terse and technical: these lines exist to be read while diagnosing,
     * and they name things the UI otherwise hides (addresses, ports, refusal codes).
     */
    fun logSync(message: String) {
        Timber.tag(TAG).i("%s", message)
        _syncLog.update { entries ->
            (entries + SyncLogEntry(System.currentTimeMillis(), message)).takeLast(MAX_LOG_ENTRIES)
        }
    }

    fun clearSyncLog() {
        _syncLog.value = emptyList()
    }

    // ---- accepting ---------------------------------------------------------

    private suspend fun acceptLoop(listener: ServerSocket) {
        while (currentCoroutineContext().isActive && !listener.isClosed) {
            val client =
                try {
                    listener.accept()
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (_: Exception) {
                    return
                }
            acceptedSockets += client
            logSync("incoming connection from ${client.inetAddress?.hostAddress}:${client.port}")
            scope.launch { serve(client) }
        }
    }

    private suspend fun serve(client: Socket) {
        var entered = false
        try {
            client.tcpNoDelay = true
            val pipe = StreamDevicePipe(client.getInputStream(), client.getOutputStream())
            val handshake =
                Handshake(
                    localDevice = localDevice(),
                    identity = identityStore.identity(),
                    peerStore = peerStore,
                    onApprovalRequested = ::requestApproval,
                )

            when (val result = handshake.run(pipe, HandshakeRole.RESPONDER)) {
                is HandshakeResult.Authenticated -> {
                    logSync("incoming handshake accepted: ${result.peer.deviceName}")
                    markPaired(result.peer)
                    entered = true
                    enterSession()
                    // An inbound connection is a device taking over. Dropping any outgoing
                    // session keeps this phone from showing one remote while another plays.
                    closeActiveSender()
                    val session =
                        DeviceSession(
                            pipe = pipe,
                            sink = sink,
                            queueProvider = { control.currentQueue() },
                            peerMaxTracks = result.peerMaxTracks,
                            nextSnapshotVersion = { editVersion.incrementAndGet() },
                        )
                    val loop = scope.launch { session.runRemoteLoop() }
                    val heartbeat = scope.launch {
                        var version = 0
                        var tick = 0
                        var lastShape: Triple<Int, Int, String?>? = null
                        while (currentCoroutineContext().isActive && loop.isActive) {
                            delay(HEARTBEAT_INTERVAL_MS)
                            // The peer may be waiting on an ack; an interleaved state would be
                            // read as that ack and desynchronise the transfer.
                            if (session.isSwitching) continue
                            tick += 1
                            val state = control.currentState() ?: continue
                            // The position drives the controller's progress bar, so it goes out
                            // every tick; a whole snapshot only when the queue's shape changed or
                            // the periodic slot comes round, because encoding thousands of refs
                            // each second for a list the peer already holds is the expensive
                            // mistake. Length, current index and current id are what an add, a
                            // removal or a skip look like from here; a pure reorder waits for the
                            // next slot.
                            val shape = Triple(state.queueLength, state.index, state.track?.id)
                            val snapshot =
                                if (tick == 1 || shape != lastShape || tick % QUEUE_SNAPSHOT_TICKS == 0) {
                                    control.currentQueue()
                                } else {
                                    null
                                }
                            val sent =
                                if (snapshot != null) {
                                    lastShape = shape
                                    version += 1
                                    runCatching { session.sendQueueSnapshot(state, snapshot.queue, version) }
                                } else {
                                    runCatching { session.sendState(state) }
                                }
                            if (sent.isFailure) return@launch
                        }
                    }
                    loop.join()
                    heartbeat.cancelAndJoin()
                }

                is HandshakeResult.Rejected -> logSync("incoming handshake rejected: ${result.code}")
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            logSync("incoming session failed: ${error::class.simpleName} ${error.message.orEmpty()}")
        } finally {
            if (entered) leaveSession()
            acceptedSockets -= client
            runCatching { client.close() }
        }
    }

    private suspend fun requestApproval(peer: Peer): String? {
        val id = UUID.randomUUID().toString()
        val code = PairingCode.newCode()
        val deferred = CompletableDeferred<Boolean>()
        pendingApprovals[id] = deferred
        _approvals.emit(ApprovalRequest(id = id, peer = peer, code = code))
        return try {
            val allowed = withTimeoutOrNull(APPROVAL_WAIT_MS) { deferred.await() } == true
            if (allowed) code else null
        } finally {
            pendingApprovals.remove(id)
            // Nobody can answer this prompt after the wait ends, so drop it from the replay cache
            // as well — otherwise a request the peer already gave up on could surface much later.
            clearApprovalReplay()
        }
    }

    private suspend fun requestCodeEntry(peer: Peer): String? {
        val id = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<String?>()
        pendingCodes[id] = deferred
        _codePrompts.emit(PairingPrompt(id = id, peerName = peer.deviceName))
        return try {
            withTimeoutOrNull(APPROVAL_WAIT_MS) { deferred.await() }
        } finally {
            pendingCodes.remove(id)
            clearCodePromptReplay()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun clearApprovalReplay() = _approvals.resetReplayCache()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun clearCodePromptReplay() = _codePrompts.resetReplayCache()

    private fun markPaired(peer: Peer) {
        _peers.update { list ->
            list.map {
                if (it.deviceId == peer.deviceId) it.copy(paired = true) else it
            }
        }
    }

    // ---- discovery ---------------------------------------------------------

    private fun onServiceFound(info: NsdServiceInfo) {
        val host = info.host?.hostAddress ?: return
        if (info.port <= 0) return

        val attributes = runCatching { info.attributes }.getOrDefault(emptyMap())
        fun attribute(key: String): String? = attributes[key]?.toString(Charsets.UTF_8)?.takeIf { it.isNotBlank() }

        val deviceId =
            attribute("id")
                ?: info.serviceName.removePrefix(SERVICE_PREFIX).takeIf { it.isNotBlank() }
                ?: return
        if (deviceId == identityStore.deviceId()) return

        val pinned = peerStore.pinned(deviceId)
        val advertisedTag = attribute("group").orEmpty()
        // Only a device that positively advertises a *different* account is hidden. A missing
        // TXT record is common below API 34 and must not hide a device we could otherwise pair
        // with: the handshake still rejects the wrong account, so showing it costs UI noise at
        // worst, while hiding it would make first-time pairing impossible on those devices.
        val tagKnown = advertisedTag.isNotEmpty()
        val sameAccount = advertisedTag == localGroupTag
        if (tagKnown && !sameAccount && pinned == null) return

        serviceNames[info.serviceName] = deviceId
        rememberEndpoint(deviceId, host, info.port)
        val label = attribute("name") ?: deviceId.take(8)
        val previous = _peers.value.firstOrNull { it.deviceId == deviceId }
        // mDNS reports the same service repeatedly; logging each report would bury the stages that
        // actually matter under a wall of "found". A *changed* endpoint is the exception: that is
        // the line that shows a stale resolve arriving after the live one.
        if (previous == null) {
            logSync("found $label${if (pinned != null) " (paired)" else ""} at $host:${info.port}")
        } else if (previous.address != host || previous.port != info.port) {
            logSync("$label now advertises $host:${info.port} (was ${previous.address}:${previous.port})")
        }

        val peer =
            PeerInfo(
                deviceId = deviceId,
                deviceName = attribute("name") ?: info.serviceName,
                platform = attribute("platform") ?: PLATFORM_ANDROID,
                address = host,
                port = info.port,
                groupTag = advertisedTag,
                paired = pinned != null,
            )
        _peers.update { list -> list.filterNot { it.deviceId == deviceId } + peer }
    }

    private fun onServiceLost(serviceName: String) {
        // The advertised name only carries the first 8 characters of the device id, so it cannot
        // be compared with the full id. Remember the mapping from when the service was found.
        val lostId = serviceNames.remove(serviceName) ?: return
        logSync("lost ${lostId.take(8)}")
        _peers.update { list -> list.filterNot { it.deviceId == lostId } }
    }

    // ---- identity ----------------------------------------------------------

    /** This phone's own non-loopback IPv4 addresses, so the log can show the network it is on. */
    private fun localNetworkAddresses(): List<String> =
        runCatching {
            NetworkInterface.getNetworkInterfaces()
                ?.toList()
                .orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .flatMap { network -> network.inetAddresses.toList().map { network.name to it } }
                .filter { (_, address) -> address is Inet4Address && !address.isLoopbackAddress && !address.isLinkLocalAddress }
                .map { (name, address) -> "$name=${address.hostAddress}" }
        }.getOrDefault(emptyList())

    private fun localDevice(): LocalDevice =
        LocalDevice(
            deviceId = identityStore.deviceId(),
            deviceName = identityStore.deviceName(),
            platform = PLATFORM_ANDROID,
            groupTag = localGroupTag.orEmpty(),
        )

    /**
     * The account-stable string the group tag is derived from.
     *
     * There is no channel id in the account menu (`AccountInfo` carries name, email, handle and
     * photo only), so the handle is used when present and the email otherwise. Both devices read
     * the same fields from the same endpoint, so they derive the same tag; neither field is ever
     * put on the wire — only the derived tag is.
     */
    private suspend fun resolveGroupTag(): String? {
        val cached = prefs.getString(KEY_GROUP_TAG, null)
        val account = runCatching { YouTube.accountInfo() }.getOrNull()?.getOrNull()
        val source =
            account?.channelHandle?.takeIf { it.isNotBlank() }
                ?: account?.email?.takeIf { it.isNotBlank() }
        if (source == null) return cached

        val tag = groupTag(source)
        if (tag != cached) prefs.edit().putString(KEY_GROUP_TAG, tag).apply()
        return tag
    }

    private fun closeActiveSender() {
        val sender = activeSender ?: return
        activeSender = null
        pullWaiter?.complete(false)
        pullWaiter = null
        _activeDeviceId.value = null
        _remoteState.value = null
        _remoteQueue.value = emptyList()
        sender.heartbeat.cancel()
        sender.controller.cancel()
        scope.launch { runCatching { sender.session.sayGoodbye("replaced") } }
        runCatching { sender.socket.close() }
    }

    private companion object {
        const val TAG = "DeviceSync"
        const val PREFS_NAME = "archivetune_devicesync"
        const val KEY_GROUP_TAG = "group_tag_v1"
        const val SERVICE_PREFIX = "archivetune-"

        /** One second: the controller's progress bar follows these, so it must not visibly stutter. */
        const val HEARTBEAT_INTERVAL_MS = 1_000L

        /** Every fifth heartbeat also re-sends the queue, which is expensive and rarely changes. */
        const val QUEUE_SNAPSHOT_TICKS = 5

        const val MAX_LOG_ENTRIES = 80
        const val CONNECT_TIMEOUT_MS = 3_000

        /** Short budget for a candidate that is not the last hope: a LAN peer accepts at once. */
        const val CONNECT_PROBE_TIMEOUT_MS = 1_200
        const val MAX_CONNECT_ATTEMPTS = 3
        const val MAX_REMEMBERED_ENDPOINTS = 4
        const val CONNECT_RETRY_DELAY_MS = 700L
        const val APPROVAL_WAIT_MS = 120_000L
        const val PULL_TIMEOUT_MS = 8_000L
    }
}
