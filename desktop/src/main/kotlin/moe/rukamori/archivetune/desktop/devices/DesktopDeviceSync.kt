/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.desktop.devices

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.desktop.account.DesktopAccountStore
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
import moe.rukamori.archivetune.devicesync.session.PlayerControl
import moe.rukamori.archivetune.devicesync.session.StreamDevicePipe
import moe.rukamori.archivetune.devicesync.session.TransferOutcome
import moe.rukamori.archivetune.devicesync.wire.ACTION_PAUSE
import moe.rukamori.archivetune.devicesync.wire.ACTION_PLAY
import moe.rukamori.archivetune.devicesync.wire.ACTION_SEEK
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_NEXT
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_PREV
import moe.rukamori.archivetune.devicesync.wire.ACTION_SYNC_QUEUE
import moe.rukamori.archivetune.devicesync.wire.ERROR_TRANSFER_REJECTED
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_WINDOWS
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * The desktop's side of Devices sync.
 *
 * Mirrors `DeviceSyncManager` on the phone: one mDNS advertisement, one TCP listener, the sessions
 * it accepts, and the single outgoing session kept alive after a transfer so the transport here
 * can drive the other device. It is deliberately not a service: the desktop app is the process,
 * and closing it to the tray keeps this object alive with the window.
 *
 * Playback is never resolved on the sending side. A `googlevideo` URL is bound to the machine that
 * asked for it, so only `TrackRef.id` (a video id) crosses the wire and the receiving device
 * resolves it itself. [handoffBlockedReason] refuses the one case that cannot work: a queue of
 * local files.
 */
class DesktopDeviceSync(
    private val control: PlayerControl,
    private val store: DesktopDeviceStore = DesktopDeviceStore(),
    private val accountStore: DesktopAccountStore = DesktopAccountStore(),
    private val discovery: DeviceDiscovery = JmDnsDiscovery(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : AutoCloseable {
    private val sink = ControlPlaybackSink(control)

    private val _peers = MutableStateFlow<List<PeerInfo>>(emptyList())
    val peers: StateFlow<List<PeerInfo>> = _peers.asStateFlow()

    private val _discoveryError = MutableStateFlow<String?>(null)
    val discoveryError: StateFlow<String?> = _discoveryError.asStateFlow()

    // Replay is what keeps a prompt visible across a recomposition; one slot is enough because
    // pairing two devices at the same time is not a scenario worth designing for.
    private val _approvals = MutableSharedFlow<ApprovalRequest>(replay = 1, extraBufferCapacity = 8)
    val approvalRequests = _approvals.asSharedFlow()

    private val _codePrompts = MutableSharedFlow<PairingPrompt>(replay = 1, extraBufferCapacity = 8)
    val codePrompts = _codePrompts.asSharedFlow()

    /** The peer's playback while this desktop is the controller, or null when it is the player. */
    private val _remoteState = MutableStateFlow<DeviceState?>(null)
    val remoteState: StateFlow<DeviceState?> = _remoteState.asStateFlow()

    /** The peer's queue, rebuilt from its chunked `state` snapshots. */
    private val _remoteQueue = MutableStateFlow<List<TrackRef>>(emptyList())
    val remoteQueue: StateFlow<List<TrackRef>> = _remoteQueue.asStateFlow()

    /** The peer currently making sound, or null when this desktop is the player. */
    private val _activeDeviceId = MutableStateFlow<String?>(null)
    val activeDeviceId: StateFlow<String?> = _activeDeviceId.asStateFlow()

    @Volatile
    private var server: ServerSocket? = null

    @Volatile
    private var localGroupTag: String? = null

    private var acceptJob: Job? = null

    private val acceptedSockets = ConcurrentHashMap.newKeySet<Socket>()

    /** mDNS service name -> device id, so a lost advertisement can be matched back to its peer. */
    private val serviceNames = ConcurrentHashMap<String, String>()
    private val pendingApprovals = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val pendingCodes = ConcurrentHashMap<String, CompletableDeferred<String?>>()
    private val pullWaiters = ConcurrentHashMap<ActiveSender, CompletableDeferred<Boolean>>()

    /** Monotonic identity for queue edits pushed to the peer, so its assembler can tell them apart. */
    private val editVersion = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile
    private var activeSender: ActiveSender? = null

    /** The peer's playback while this desktop only watches it, or null. */
    data class MirroredPlayback(
        val deviceId: String,
        val deviceName: String,
        val state: DeviceState,
    )

    private val _mirrored = MutableStateFlow<MirroredPlayback?>(null)
    val mirrored: StateFlow<MirroredPlayback?> = _mirrored.asStateFlow()

    private val _mirroredQueue = MutableStateFlow<List<TrackRef>>(emptyList())
    val mirroredQueue: StateFlow<List<TrackRef>> = _mirroredQueue.asStateFlow()

    @Volatile
    private var mirror: MirrorSession? = null

    /**
     * A watch-only connection: authenticated like any other session, but no queue is ever offered
     * over it, so the phone keeps playing and this desktop just follows it.
     */
    private class MirrorSession(
        val peerId: String,
        val socket: Socket,
        val session: DeviceSession,
        val loop: Job,
    )

    /** One attempt per advertised endpoint: a peer that refused is not redialled every mDNS tick. */
    private val mirrorAttempts = ConcurrentHashMap.newKeySet<String>()

    val isMirroring: Boolean get() = mirror != null

    private class ActiveSender(
        val peerId: String,
        val socket: Socket,
        val session: DeviceSession,
        val heartbeat: Job,
        val controller: Job,
    )

    /** True when playback has been handed to a peer and this desktop is no longer the player. */
    val isRemoteActive: Boolean get() = _activeDeviceId.value != null

    val localDeviceName: String get() = store.deviceName

    /** Paired devices the store knows about that are not currently advertising. */
    fun pairedButAbsent(): List<Pair<String, String>> {
        val visible = _peers.value.map { it.deviceId }.toSet()
        return store.peerStore
            .all()
            .filterNot { it.deviceId in visible }
            .map { it.deviceId to it.deviceName }
    }

    // ---- lifecycle ---------------------------------------------------------

    suspend fun start(): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (server?.isClosed == false) return@withContext Result.success(Unit)

            val tag = resolveGroupTag()
            localGroupTag = tag
            if (tag == null) {
                val message = "Sign in to pair devices"
                _discoveryError.value = message
                return@withContext Result.failure(IllegalStateException(message))
            }

            // The preferred port is fixed so the endpoint the phone remembered stays valid across
            // launches; only a process already holding it moves us onto a random one.
            val fixed = bindOn(LISTEN_PORT).getOrNull()
            val listener =
                fixed ?: bindOn(0).getOrElse { error ->
                    _discoveryError.value = "Could not open a pairing port: ${error.message}"
                    return@withContext Result.failure(error)
                }
            if (fixed == null) {
                _discoveryError.value =
                    "Port $LISTEN_PORT was taken, so sync is on ${listener.localPort} instead. " +
                        "Another copy of ArchiveTune may be running."
            }
            server = listener

            discovery.start(
                port = listener.localPort,
                local = localDevice(tag),
                onFound = ::onServiceFound,
                onLost = ::onServiceLost,
                onError = { message -> _discoveryError.value = message },
            )

            acceptJob = scope.launch { acceptLoop(listener) }
            Result.success(Unit)
        }

    override fun close() {
        acceptJob?.cancel()
        acceptJob = null

        stopMirror()
        activeSender?.let(::closeSender)
        activeSender = null
        _activeDeviceId.value = null

        acceptedSockets.forEach { runCatching { it.close() } }
        acceptedSockets.clear()

        runCatching { server?.close() }
        server = null

        discovery.stop()
        pendingApprovals.clear()
        pendingCodes.clear()
        serviceNames.clear()
        pullWaiters.clear()
        _peers.value = emptyList()
        scope.cancel()
    }

    // ---- sending -----------------------------------------------------------

    /**
     * Hands the current queue to [deviceId] and keeps the connection so this desktop can still
     * drive the peer afterwards.
     */
    suspend fun offerTo(deviceId: String): TransferOutcome {
        val peer =
            _peers.value.firstOrNull { it.deviceId == deviceId }
                ?: return TransferOutcome.Rejected("unknown_peer", "that device is no longer visible")
        val snapshot =
            control.currentQueue()
                ?: return TransferOutcome.Rejected("nothing_to_transfer", "nothing is playing")

        handoffBlockedReason(snapshot.queue)?.let { reason ->
            return TransferOutcome.Rejected(ERROR_TRANSFER_REJECTED, reason)
        }

        if (server?.isClosed != false) start()
        closeActiveSender()

        return withContext(Dispatchers.IO) {
            val socket =
                runCatching {
                    // Bounded connect: an advertisement naming an interface this peer cannot be
                    // reached on would otherwise hang for the platform's default timeout.
                    Socket().apply {
                        connect(InetSocketAddress(peer.address, peer.port), CONNECT_TIMEOUT_MS)
                    }
                }.getOrElse { failure ->
                    // Same split as the phone: a silent timeout is dropped packets, a refusal is
                    // an app that is not listening. See DeviceSyncManager.offerTo.
                    val reason =
                        when (failure) {
                            is SocketTimeoutException ->
                                "${peer.deviceName} did not answer at ${peer.address}:${peer.port}. " +
                                    "Allow ArchiveTune through that device's firewall, and check both are on one network."

                            is ConnectException ->
                                "${peer.deviceName} refused the connection at ${peer.address}:${peer.port}. " +
                                    "Open ArchiveTune there, or reopen its Play on screen."

                            else -> "could not reach ${peer.deviceName} at ${peer.address}:${peer.port}"
                        }
                    return@withContext TransferOutcome.Rejected("unreachable", reason)
                }
            val pipe =
                runCatching { StreamDevicePipe(socket.getInputStream(), socket.getOutputStream()) }
                    .getOrElse {
                        runCatching { socket.close() }
                        return@withContext TransferOutcome.Rejected("unreachable", "could not open a stream")
                    }

            val handshake =
                Handshake(
                    localDevice = localDevice(),
                    identity = store.identity,
                    peerStore = store.peerStore,
                    onCodeRequired = ::requestCodeEntry,
                )
            val authenticated = handshake.run(pipe, HandshakeRole.INITIATOR)
            if (authenticated !is HandshakeResult.Authenticated) {
                runCatching { socket.close() }
                val rejected = authenticated as? HandshakeResult.Rejected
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
                    // The peer's advertised cap rather than the v1 default, which would refuse a
                    // long queue whose current track sits past index 499.
                    maxTracks = authenticated.peerMaxTracks,
                )

            if (outcome is TransferOutcome.Accepted) {
                // The list we just sent is already the peer's queue, so seed the mirror with it
                // rather than showing nothing until the peer's next heartbeat.
                attachSender(
                    peerId = peer.deviceId,
                    socket = socket,
                    session = session,
                    state = outcome.state,
                    queue = snapshot.queue.take(outcome.sentTracks),
                )
            } else {
                runCatching { socket.close() }
            }
            outcome
        }
    }

    suspend fun sendRemoteCommand(
        action: String,
        positionMs: Long? = null,
        index: Int? = null,
    ): Boolean {
        val sender = activeSender ?: return false
        return runCatching { sender.session.sendCommand(action, positionMs, index) }.isSuccess
    }

    suspend fun sendRemotePause(): Boolean = sendRemoteCommand(ACTION_PAUSE)

    suspend fun sendRemotePlay(): Boolean = sendRemoteCommand(ACTION_PLAY)

    suspend fun sendRemoteSkipNext(): Boolean = sendRemoteCommand(ACTION_SKIP_NEXT)

    suspend fun sendRemoteSkipPrevious(): Boolean = sendRemoteCommand(ACTION_SKIP_PREV)

    suspend fun sendRemoteSeek(positionMs: Long): Boolean = sendRemoteCommand(ACTION_SEEK, positionMs)

    /**
     * Plays [tracks] on the peer, starting at [index].
     *
     * False means the pick never reached the peer — no session, or the write failed — and the
     * caller is expected to fall back to playing it here rather than leaving the click dead.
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
     * Adds [tracks] to the peer's queue: at its end, or directly behind the row it is playing when
     * [playNext].
     *
     * The list is built from the mirror, not from this computer's queue, because the peer's list is
     * the one being heard; a frame built from a paused local queue would replace it. On success the
     * mirror is spliced too, so the Queue tab shows the row immediately and a second edit made
     * before the peer's next snapshot builds on this one instead of overwriting it.
     */
    suspend fun editRemoteQueue(
        tracks: List<TrackRef>,
        playNext: Boolean,
    ): Boolean {
        val sender = activeSender ?: return false
        val state = _remoteState.value ?: return false
        val current = _remoteQueue.value
        // An empty mirror would turn the edit into a one-track queue and wipe the peer's list.
        if (tracks.isEmpty() || current.isEmpty()) return false
        val merged = mergeRemoteEdit(current, tracks, state.index, playNext)
        val version = editVersion.incrementAndGet()
        val sent =
            runCatching {
                sender.session.sendQueueSet(state.copy(queueLength = merged.size), merged, version)
            }.isSuccess
        if (sent) _remoteQueue.value = merged
        return sent
    }

    /**
     * The same edit on a peer this desktop is only watching.
     *
     * The phone playing on its own is mirrored here rather than taken over, so its queue is the
     * one an "add to queue" or "play next" belongs in — this computer's paused list is not.
     */
    suspend fun editMirroredQueue(
        tracks: List<TrackRef>,
        playNext: Boolean,
    ): Boolean {
        val active = mirror ?: return false
        val shown = _mirrored.value ?: return false
        val current = _mirroredQueue.value
        // Same guard as the handed-off case: never replace a queue we have not mirrored yet.
        if (tracks.isEmpty() || current.isEmpty()) return false
        val merged = mergeRemoteEdit(current, tracks, shown.state.index, playNext)
        val version = editVersion.incrementAndGet()
        val sent =
            runCatching {
                active.session.sendQueueSet(shown.state.copy(queueLength = merged.size), merged, version)
            }.isSuccess
        if (sent) _mirroredQueue.value = merged
        return sent
    }

    /** Plays a row of the mirrored queue on the peer without replacing that queue. */
    suspend fun sendRemotePlayIndex(index: Int): Boolean =
        sendRemoteCommand(moe.rukamori.archivetune.devicesync.wire.ACTION_PLAY_INDEX, index = index)

    /**
     * Asks the peer to mirror its queue here again.
     *
     * The heartbeat already sends a snapshot every few seconds, so this is the manual catch-up for
     * a mirror that looks stale — after a burst of edits on the other device, or when a session was
     * re-established from an advertisement the peer had already replaced.
     */
    suspend fun requestQueueSync(): Boolean {
        val sender = activeSender ?: return false
        return runCatching { sender.session.sendQueueSync() }.isSuccess
    }

    /**
     * Asks the peer for the queue back and turns this desktop back into the player.
     *
     * Returns false when the peer refuses or does not answer; in that case it is still the player
     * and the session is left alone, because a failed switch must not stop the music.
     */
    suspend fun reclaimPlayback(): Boolean {
        val sender = activeSender ?: return false
        val waiter = CompletableDeferred<Boolean>()
        pullWaiters[sender] = waiter
        return try {
            sender.session.sendPull()
            val pulled = withTimeoutOrNull(PULL_TIMEOUT_MS) { waiter.await() } == true
            if (pulled) {
                _remoteState.value = null
                _remoteQueue.value = emptyList()
                _activeDeviceId.value = null
                closeSender(sender)
                if (activeSender === sender) activeSender = null
            }
            pulled
        } catch (cancellation: CancellationException) {
            throw cancellation
        } finally {
            pullWaiters.remove(sender)
        }
    }

    /** Ends the outgoing session without asking for the queue back: the user started new music here. */
    fun releaseRemote() = closeActiveSender()

    // ---- watching a peer ---------------------------------------------------

    /**
     * Watches a paired peer's playback without taking it over.
     *
     * This is what makes the phone's progress visible as soon as both apps are open: the phone
     * pushes a state frame every second to any authenticated peer, so a watch-only session needs
     * no protocol of its own. Only an already-pinned peer is dialled, so opening the app can never
     * raise a pairing prompt by itself — pairing stays an explicit act in the device picker — and a
     * failed attempt is remembered rather than retried on every discovery event.
     */
    private fun maybeMirror(device: DiscoveredDevice) {
        if (store.peerStore.pinned(device.deviceId) == null) return
        if (mirror != null || activeSender != null || acceptedSockets.isNotEmpty()) return
        if (!mirrorAttempts.add("${device.deviceId}@${device.address}:${device.port}")) return
        scope.launch { runCatching { mirrorTo(device) } }
    }

    private suspend fun mirrorTo(device: DiscoveredDevice) {
        val socket =
            withContext(Dispatchers.IO) {
                Socket().apply { connect(InetSocketAddress(device.address, device.port), CONNECT_TIMEOUT_MS) }
            }
        val pipe = StreamDevicePipe(socket.getInputStream(), socket.getOutputStream())
        val authenticated =
            Handshake(
                localDevice = localDevice(),
                identity = store.identity,
                peerStore = store.peerStore,
            ).run(pipe, HandshakeRole.INITIATOR)
        if (authenticated !is HandshakeResult.Authenticated) {
            runCatching { socket.close() }
            return
        }

        val session =
            DeviceSession(
                pipe = pipe,
                sink = sink,
                queueProvider = { control.currentQueue() },
                peerMaxTracks = authenticated.peerMaxTracks,
                nextSnapshotVersion = { editVersion.incrementAndGet() },
            )
        // Lazy so the session is registered before its first frame is published: an edit that
        // arrives while the loop is already running has to find the session it belongs to.
        val loop =
            scope.launch(start = CoroutineStart.LAZY) {
                session.runControllerLoop(
                    onState = { state ->
                        _mirrored.value = MirroredPlayback(device.deviceId, device.deviceName, state)
                    },
                    onQueue = { _mirroredQueue.value = it },
                )
                // The peer went away. Only clear the display if this is still the session behind
                // it; a newer connection may have replaced it while this one was closing.
                if (mirror?.session === session) {
                    mirror = null
                    _mirrored.value = null
                    _mirroredQueue.value = emptyList()
                    runCatching { socket.close() }
                }
            }
        mirror = MirrorSession(device.deviceId, socket, session, loop)
        loop.start()
    }

    /** Stops following the peer without disturbing its playback. */
    fun stopMirror() {
        val active = mirror ?: return
        mirror = null
        _mirrored.value = null
        _mirroredQueue.value = emptyList()
        active.loop.cancel()
        scope.launch { runCatching { active.session.sayGoodbye("mirror_stopped") } }
        runCatching { active.socket.close() }
    }

    /** Drives the watched device; the transport is the same one a transfer would have given. */
    suspend fun sendMirrorCommand(
        action: String,
        positionMs: Long? = null,
        index: Int? = null,
    ): Boolean {
        val active = mirror ?: return false
        return runCatching { active.session.sendCommand(action, positionMs, index) }.isSuccess
    }

    suspend fun sendMirrorPlay(): Boolean = sendMirrorCommand(ACTION_PLAY)

    suspend fun sendMirrorPause(): Boolean = sendMirrorCommand(ACTION_PAUSE)

    suspend fun sendMirrorSkipNext(): Boolean = sendMirrorCommand(ACTION_SKIP_NEXT)

    suspend fun sendMirrorSkipPrevious(): Boolean = sendMirrorCommand(ACTION_SKIP_PREV)

    suspend fun sendMirrorSeek(positionMs: Long): Boolean = sendMirrorCommand(ACTION_SEEK, positionMs)

    suspend fun sendMirrorPlayIndex(index: Int): Boolean =
        sendMirrorCommand(moe.rukamori.archivetune.devicesync.wire.ACTION_PLAY_INDEX, index = index)

    /**
     * Forgets every pairing and drops every open session, so the next connection has to be
     * approved again.
     *
     * The counterpart of the watch app's "Reset connection": stale approvals and half-dead
     * sessions are the state that makes a device look paired but silently refuse to connect, and
     * there was no way to clear it short of editing `devices.json`.
     */
    fun flush() {
        stopMirror()
        closeActiveSender()
        acceptedSockets.toList().forEach { runCatching { it.close() } }
        acceptedSockets.clear()
        store.peerStore.all().forEach { store.peerStore.forget(it.deviceId) }
        mirrorAttempts.clear()
        _peers.update { list -> list.map { it.copy(paired = false) } }
        _mirrored.value = null
        _mirroredQueue.value = emptyList()
        _discoveryError.value = null
    }

    fun forget(deviceId: String) {
        store.peerStore.forget(deviceId)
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
            scope.launch { serve(client) }
        }
    }

    private suspend fun serve(client: Socket) {
        try {
            client.tcpNoDelay = true
            val pipe = StreamDevicePipe(client.getInputStream(), client.getOutputStream())
            val handshake =
                Handshake(
                    localDevice = localDevice(),
                    identity = store.identity,
                    peerStore = store.peerStore,
                    onApprovalRequested = ::requestApproval,
                )

            when (val result = handshake.run(pipe, HandshakeRole.RESPONDER)) {
                is HandshakeResult.Authenticated -> {
                    markPaired(result.peer)
                    // Someone connecting means they are about to take over. Keeping an outgoing
                    // session would leave this window showing the old peer while the new one
                    // plays, and its transport buttons would drive the wrong device.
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
                    val heartbeat = scope.launch { heartbeatWhile(loop, session) }
                    loop.join()
                    heartbeat.cancelAndJoin()
                }

                is HandshakeResult.Rejected -> _discoveryError.value = result.message
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            // The peer leaving is normal; the socket is closed below either way.
        } finally {
            acceptedSockets -= client
            runCatching { client.close() }
        }
    }

    /**
     * Pushes playback and the queue to the controller.
     *
     * The queue is sent as a versioned snapshot: the controller can only offer "play this row"
     * when it holds the same list, and a partial queue would point at a different track.
     */
    private suspend fun heartbeatWhile(
        loop: Job,
        session: DeviceSession,
    ) {
        var tick = 0
        var lastShape: Triple<Int, Int, String?>? = null
        while (currentCoroutineContext().isActive && loop.isActive) {
            delay(HEARTBEAT_INTERVAL_MS)
            // The sender is blocked waiting for one ack during a transfer; an interleaved state
            // frame would be read as that ack.
            if (session.isSwitching) continue
            tick += 1

            val state = control.currentState() ?: continue
            // Position every second so the controller's progress bar moves; the whole list only
            // when its shape changed or the periodic slot comes round. Length, index and current
            // id are what an add, a removal or a skip look like from here, and they are free to
            // check compared with re-encoding the queue every second.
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
                    // One counter with the edit path and the sync replies: the controller rebuilds
                    // a list from frames carrying one version, and a repeat merges two lists.
                    runCatching {
                        session.sendQueueSnapshot(state, snapshot.queue, editVersion.incrementAndGet())
                    }
                } else {
                    runCatching { session.sendState(state) }
                }
            if (sent.isFailure) return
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
            list.map { if (it.deviceId == peer.deviceId) it.copy(paired = true) else it }
        }
    }

    // ---- controller ---------------------------------------------------------

    private fun attachSender(
        peerId: String,
        socket: Socket,
        session: DeviceSession,
        state: DeviceState,
        queue: List<TrackRef>,
    ) {
        _remoteState.value = state
        _remoteQueue.value = queue

        val heartbeat =
            scope.launch(start = CoroutineStart.LAZY) {
                var tick = 0
                // Seeded from the state and the list the transfer was accepted with, so an edit
                // made in the second before the first tick is still an edit. Starting these at
                // "unknown" made the heartbeat treat that first read as the initial list, and the
                // change was never sent: the two queues then disagreed until the next edit.
                var lastQueue: List<TrackRef>? = queue
                var lastLength = state.queueLength
                var lastIndex = state.index
                var lastCurrentId = state.track?.id
                while (currentCoroutineContext().isActive) {
                    delay(HEARTBEAT_INTERVAL_MS)
                    if (session.isSwitching) continue
                    tick += 1
                    val state = control.currentState() ?: continue
                    val currentId = state.track?.id
                    // One whole read a second is not free, so the queue is only read when its
                    // shape moved or on the periodic slot that catches a pure reorder.
                    val readQueue =
                        lastQueue == null ||
                            state.queueLength != lastLength ||
                            state.index != lastIndex ||
                            tick % QUEUE_SNAPSHOT_TICKS == 0
                    val localQueue = if (readQueue) control.currentQueue() else null
                    // An edit is this computer's own list changing under the same current track;
                    // a different current track is someone starting something here, which the
                    // player must not be forced to adopt.
                    val edited =
                        localQueue != null &&
                            lastQueue != null &&
                            localQueue.queue != lastQueue &&
                            currentId == lastCurrentId
                    val sent =
                        if (edited && localQueue != null) {
                            // The same counter the edit path uses. Both frames land in the peer's
                            // one assembler, and two snapshots sharing a version would be rebuilt
                            // into a single list made of chunks of both.
                            runCatching { session.sendQueueSet(state, localQueue.queue, editVersion.incrementAndGet()) }
                        } else {
                            runCatching { session.sendState(state) }
                        }
                    if (sent.isFailure) return@launch
                    lastLength = state.queueLength
                    lastIndex = state.index
                    lastCurrentId = currentId
                    if (localQueue != null) lastQueue = localQueue.queue
                }
            }
        val controller =
            scope.launch(start = CoroutineStart.LAZY) {
                session.runControllerLoop(
                    onState = { _remoteState.value = it },
                    onQueue = { _remoteQueue.value = it },
                    onTransfer = { applied ->
                        _remoteState.value = applied
                        activeSender?.let { sender -> pullWaiters[sender]?.complete(true) }
                    },
                    onFailure = { _, _ -> },
                )
                // The connection is over. Only clear the UI if this session is still the one the
                // app believes is in charge; a newer transfer may have replaced it already.
                if (activeSender?.session === session) {
                    activeSender = null
                    _activeDeviceId.value = null
                    _remoteState.value = null
                    _remoteQueue.value = emptyList()
                }
                runCatching { socket.close() }
            }

        val sender = ActiveSender(peerId, socket, session, heartbeat, controller)
        activeSender = sender
        _activeDeviceId.value = peerId
        heartbeat.start()
        controller.start()
    }

    private fun closeSender(sender: ActiveSender) {
        sender.heartbeat.cancel()
        sender.controller.cancel()
        scope.launch { runCatching { sender.session.sayGoodbye("replaced") } }
        runCatching { sender.socket.close() }
        pullWaiters.remove(sender)
    }

    private fun closeActiveSender() {
        val sender = activeSender ?: return
        activeSender = null
        _activeDeviceId.value = null
        closeSender(sender)
        _remoteState.value = null
        _remoteQueue.value = emptyList()
    }

    // ---- discovery ---------------------------------------------------------

    private fun onServiceFound(device: DiscoveredDevice) {
        serviceNames[device.serviceName] = device.deviceId
        val pinned = store.peerStore.pinned(device.deviceId) != null
        val peer =
            PeerInfo(
                deviceId = device.deviceId,
                deviceName = device.deviceName.ifBlank { device.deviceId },
                platform = device.platform,
                address = device.address,
                port = device.port,
                groupTag = device.groupTag,
                paired = pinned,
            )
        _peers.update { list -> list.filterNot { it.deviceId == device.deviceId } + peer }
        maybeMirror(device)
    }

    private fun onServiceLost(serviceName: String) {
        // The advertisement carries only the first eight characters of the id, so the full id
        // comes from the mapping recorded when the service was found.
        val lostId = serviceNames.remove(serviceName) ?: return
        _peers.update { list -> list.filterNot { it.deviceId == lostId } }
    }

    // ---- identity ----------------------------------------------------------

    private fun localDevice(tag: String? = localGroupTag): LocalDevice =
        LocalDevice(
            deviceId = store.deviceId,
            deviceName = store.deviceName,
            platform = PLATFORM_WINDOWS,
            groupTag = tag.orEmpty(),
        )

    /**
     * The account-stable string the group tag is derived from.
     *
     * Same rule as the phone: the handle when present, the email otherwise, never the cookie set
     * (both devices hold different cookies) and never the raw field on the wire.
     */
    private fun resolveGroupTag(): String? {
        val session = accountStore.loadSession()
        val key =
            session.accountHandle.takeIf { it.isNotBlank() }
                ?: session.accountEmail.takeIf { it.isNotBlank() }
                ?: return null
        return runCatching { groupTag(key) }.getOrNull()
    }

    internal companion object {
        /**
         * The port advertised over mDNS.
         *
         * Fixed rather than ephemeral: the phone stores whatever endpoint discovery gave it, and
         * Android's cache can replay the previous run's advertisement, so a port that changed per
         * launch produced transfers aimed at a closed port. 41234 sits below Windows' dynamic range
         * (49152-65535) so an outbound connection cannot hold it first.
         */
        const val LISTEN_PORT = 41234

        /**
         * Binds [port], or fails when something already holds it.
         *
         * `reuseAddress` is for the TIME_WAIT sockets the previous run's sessions leave behind: a
         * restart straight after a hand-off must not be pushed onto another port. On Windows the
         * JDK asks for exclusive use rather than SO_REUSEADDR, so a listener that is genuinely
         * running elsewhere still refuses us and the caller can fall back.
         */
        fun bindOn(port: Int): Result<ServerSocket> =
            runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress(port))
                }
            }

        /** One second: the other device's progress bar follows these. */
        const val HEARTBEAT_INTERVAL_MS = 1_000L

        /** Every fifth heartbeat also re-sends the queue, which is expensive and rarely changes. */
        const val QUEUE_SNAPSHOT_TICKS = 5

        const val CONNECT_TIMEOUT_MS = 3_000
        const val APPROVAL_WAIT_MS = 120_000L
        const val PULL_TIMEOUT_MS = 8_000L
    }
}

/**
 * Where an edit made here lands in the peer's queue: behind the playing row for "play next", at
 * the end for "add to queue".
 *
 * The same rule the phone applies to its own edits, so a swipe on either device lands the same
 * way. The index is clamped because the mirror can be one heartbeat behind the player.
 */
internal fun mergeRemoteEdit(
    current: List<TrackRef>,
    tracks: List<TrackRef>,
    currentIndex: Int,
    playNext: Boolean,
): List<TrackRef> {
    if (tracks.isEmpty()) return current
    val at = if (playNext) (currentIndex + 1).coerceIn(0, current.size) else current.size
    return current.toMutableList().apply { addAll(at, tracks) }
}
