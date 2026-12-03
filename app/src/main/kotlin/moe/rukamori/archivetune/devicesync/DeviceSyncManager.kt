/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync

import android.content.Context
import android.net.nsd.NsdServiceInfo
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import moe.rukamori.archivetune.devicesync.identity.PairingCode
import moe.rukamori.archivetune.devicesync.identity.groupTag
import moe.rukamori.archivetune.devicesync.session.ApprovalRequest
import moe.rukamori.archivetune.devicesync.session.ControlPlaybackSink
import moe.rukamori.archivetune.devicesync.session.DeviceSession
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
import moe.rukamori.archivetune.devicesync.wire.ACTION_SEEK
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_NEXT
import moe.rukamori.archivetune.devicesync.wire.ACTION_SKIP_PREV
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_ANDROID
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.playback.PlayerConnectionHolder
import moe.rukamori.archivetune.playback.seekToSongOnScreen
import timber.log.Timber
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the phone's side of Devices sync: one mDNS advertisement, one TCP listener, the sessions
 * it accepts, and the one outgoing session used after a transfer.
 *
 * Deliberately **not** a foreground service. The feature only means anything while someone is
 * looking at the app (you pick "play on" from a player screen), and a sync service would need its
 * own foreground type and notification. The consequence is honest and documented: the phone
 * answers a transfer only while the app process is alive. See docs/devices-sync.md.
 */
@Singleton
class DeviceSyncManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val identityStore: AndroidDeviceIdentityStore,
    private val peerStore: KeystorePeerStore,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsd = NsdDiscovery(context)
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val control =
        PlayerConnectionControl(
            connectionProvider = { PlayerConnectionHolder.current },
            seekToPosition = { position ->
                PlayerConnectionHolder.current?.let { seekToSongOnScreen(it, position) }
            },
        )
    private val sink = ControlPlaybackSink(control)

    private val _peers = MutableStateFlow<List<PeerInfo>>(emptyList())
    val peers: StateFlow<List<PeerInfo>> = _peers.asStateFlow()

    private val _discoveryError = MutableStateFlow<String?>(null)
    val discoveryError: StateFlow<String?> = _discoveryError.asStateFlow()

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
    private val pendingApprovals = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val pendingCodes = ConcurrentHashMap<String, CompletableDeferred<String?>>()

    @Volatile
    private var activeSender: ActiveSender? = null

    private data class ActiveSender(
        val peerId: String,
        val socket: Socket,
        val session: DeviceSession,
        val heartbeat: Job,
    )

    /** True when this device has handed playback to a peer and is no longer the player. */
    val isRemoteActive: Boolean get() = activeSender != null

    /** The device currently making sound, or null when that is this phone. */
    val activeDeviceId: String? get() = activeSender?.peerId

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

            localGroupTag = resolveGroupTag()
            if (localGroupTag == null) {
                val message = "Sign in to pair devices"
                _discoveryError.value = message
                return@withContext Result.failure(IllegalStateException(message))
            }

            val listener =
                runCatching { ServerSocket(0) }.getOrElse { error ->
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
                _discoveryError.value = "Could not advertise: ${it.message}"
            }

            nsd.discover(
                onFound = ::onServiceFound,
                onLost = ::onServiceLost,
                onFailure = { _discoveryError.value = it },
            )

            acceptJob = scope.launch { acceptLoop(listener) }
            Result.success(Unit)
        }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null

        activeSender?.let { sender ->
            sender.heartbeat.cancel()
            scope.launch { runCatching { sender.session.sayGoodbye() } }
            runCatching { sender.socket.close() }
        }
        activeSender = null

        acceptedSockets.forEach { runCatching { it.close() } }
        acceptedSockets.clear()

        runCatching { server?.close() }
        server = null

        nsd.stop()
        pendingApprovals.clear()
        pendingCodes.clear()
        serviceNames.clear()
        _peers.value = emptyList()
    }

    // ---- sending -----------------------------------------------------------

    /**
     * Hands the current queue to [deviceId] and keeps the authenticated connection open so
     * transport buttons on this device can drive the peer afterwards.
     */
    suspend fun offerTo(deviceId: String): TransferOutcome {
        val peer = _peers.value.firstOrNull { it.deviceId == deviceId }
            ?: return TransferOutcome.Rejected("unknown_peer", "that device is no longer visible")
        val snapshot = control.currentQueue()
            ?: return TransferOutcome.Rejected("nothing_to_transfer", "nothing is playing")

        if (server == null) start()

        closeActiveSender()

        return withContext(Dispatchers.IO) {
            val socket =
                runCatching { Socket(peer.address, peer.port) }.getOrElse {
                    return@withContext TransferOutcome.Rejected("unreachable", "could not reach ${peer.deviceName}")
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
                    identity = identityStore.identity(),
                    peerStore = peerStore,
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

            val session = DeviceSession(pipe, sink)
            val outcome =
                session.offerTransfer(
                    queue = snapshot.queue,
                    index = snapshot.index,
                    positionMs = snapshot.positionMs,
                    playing = snapshot.playing,
                )

            if (outcome is TransferOutcome.Accepted) {
                val heartbeat = scope.launch {
                    while (currentCoroutineContext().isActive) {
                        delay(HEARTBEAT_INTERVAL_MS)
                        val state = control.currentState() ?: continue
                        runCatching { session.sendState(state) }.onFailure { return@launch }
                    }
                }
                activeSender = ActiveSender(peer.deviceId, socket, session, heartbeat)
                _peers.update { list ->
                    list.map { if (it.deviceId == peer.deviceId) it.copy(paired = true) else it }
                }
            } else {
                runCatching { socket.close() }
            }
            outcome
        }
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

    /** Gives playback back to this device and ends the outgoing session. */
    suspend fun reclaimPlayback() {
        val sender = activeSender ?: return
        activeSender = null
        sender.heartbeat.cancel()
        runCatching { sender.session.sayGoodbye("reclaimed") }
        runCatching { sender.socket.close() }
    }

    fun forget(deviceId: String) {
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
                    identity = identityStore.identity(),
                    peerStore = peerStore,
                    onApprovalRequested = ::requestApproval,
                )

            when (val result = handshake.run(pipe, HandshakeRole.RESPONDER)) {
                is HandshakeResult.Authenticated -> {
                    markPaired(result.peer)
                    val session = DeviceSession(pipe, sink)
                    val loop = scope.launch { session.runRemoteLoop() }
                    val heartbeat = scope.launch {
                        while (currentCoroutineContext().isActive && loop.isActive) {
                            delay(HEARTBEAT_INTERVAL_MS)
                            val state = control.currentState() ?: continue
                            runCatching { session.sendState(state) }.onFailure { return@launch }
                        }
                    }
                    loop.join()
                    heartbeat.cancelAndJoin()
                }

                is HandshakeResult.Rejected -> Timber.tag(TAG).i("Refused a peer: %s", result.code)
            }
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            Timber.tag(TAG).d(error, "Session ended")
        } finally {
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
        _peers.update { list -> list.filterNot { it.deviceId == lostId } }
    }

    // ---- identity ----------------------------------------------------------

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
        sender.heartbeat.cancel()
        scope.launch { runCatching { sender.session.sayGoodbye("replaced") } }
        runCatching { sender.socket.close() }
    }

    private companion object {
        const val TAG = "DeviceSync"
        const val PREFS_NAME = "archivetune_devicesync"
        const val KEY_GROUP_TAG = "group_tag_v1"
        const val SERVICE_PREFIX = "archivetune-"
        const val HEARTBEAT_INTERVAL_MS = 5_000L
        const val APPROVAL_WAIT_MS = 120_000L
    }
}
