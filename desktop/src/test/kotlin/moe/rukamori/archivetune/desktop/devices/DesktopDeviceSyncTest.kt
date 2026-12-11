/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.desktop.devices

import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.desktop.account.DesktopAccountStore
import moe.rukamori.archivetune.desktop.account.StoredSession
import moe.rukamori.archivetune.devicesync.identity.Identity
import moe.rukamori.archivetune.devicesync.identity.groupTag
import moe.rukamori.archivetune.devicesync.session.ControlPlaybackSink
import moe.rukamori.archivetune.devicesync.session.DeviceSession
import moe.rukamori.archivetune.devicesync.session.DeviceState
import moe.rukamori.archivetune.devicesync.session.Handshake
import moe.rukamori.archivetune.devicesync.session.HandshakeResult
import moe.rukamori.archivetune.devicesync.session.HandshakeRole
import moe.rukamori.archivetune.devicesync.session.InMemoryPeerStore
import moe.rukamori.archivetune.devicesync.session.LocalDevice
import moe.rukamori.archivetune.devicesync.session.Peer
import moe.rukamori.archivetune.devicesync.session.PlayerControl
import moe.rukamori.archivetune.devicesync.session.QueueSnapshot
import moe.rukamori.archivetune.devicesync.session.StreamDevicePipe
import moe.rukamori.archivetune.devicesync.session.TransferOutcome
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_ANDROID
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_WINDOWS
import moe.rukamori.archivetune.devicesync.wire.TrackRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Drives the desktop's *receiving* half over a real loopback socket, the way the phone does when
 * "Play on" points at the PC. This direction had no test at all: the sender side is covered by
 * `:devicesync`'s session tests, but nothing proved that a phone-initiated handshake + transfer is
 * approved, applied to the desktop's player and acked.
 */
class DesktopDeviceSyncTest {
    @Test
    fun `a transfer from the phone is applied on the desktop and acked`() =
        runBlocking {
            val root = Files.createTempDirectory("archivetune-desktop-sync").toFile()
            try {
                val accountStore =
                    DesktopAccountStore(root).apply {
                        saveSession(StoredSession(cookie = "cookie", accountHandle = ACCOUNT_HANDLE))
                    }
                val store = DesktopDeviceStore(root)
                // The desktop already has music of its own in the engine: its heartbeat therefore
                // keeps pushing `state` frames for a *different* track while the phone's transfer
                // is in flight, which is exactly the race that used to swallow the ack.
                val desktopPlayer = FakePlayerControl(oldTrack = track("oldtrack"))
                val phonePlayer = FakePlayerControl(oldTrack = null)
                val discovery = RecordingDiscovery()
                val sync = DesktopDeviceSync(
                    control = desktopPlayer,
                    store = store,
                    accountStore = accountStore,
                    discovery = discovery,
                )
                sync.start().getOrThrow()

                val code = CompletableDeferred<String>()
                // Off the runBlocking thread: the phone half below blocks on socket reads, and a
                // collector sharing that thread could never answer the approval prompt.
                val approval =
                    launch(Dispatchers.Default) {
                        sync.approvalRequests.collect { request ->
                            code.complete(request.code)
                            sync.respondToApproval(request.id, allow = true)
                        }
                    }

                val (socket, authenticated) =
                    withContext(Dispatchers.IO) {
                        val socket =
                            Socket().apply { connect(InetSocketAddress("127.0.0.1", discovery.port), 5_000) }
                        val pipe = StreamDevicePipe(socket.getInputStream(), socket.getOutputStream())
                        val handshake =
                            Handshake(
                                localDevice =
                                    LocalDevice(
                                        deviceId = "phone-1",
                                        deviceName = "Pixel",
                                        platform = PLATFORM_ANDROID,
                                        groupTag = groupTag(ACCOUNT_HANDLE),
                                    ),
                                identity = Identity.generate(),
                                peerStore = InMemoryPeerStore(),
                                onCodeRequired = { code.await() },
                            )
                        socket to handshake.run(pipe, HandshakeRole.INITIATOR)
                    }
                assertTrue("handshake was refused: $authenticated", authenticated is HandshakeResult.Authenticated)
                authenticated as HandshakeResult.Authenticated

                val outcome =
                    withContext(Dispatchers.IO) {
                        val session =
                            DeviceSession(
                                pipe = StreamDevicePipe(socket.getInputStream(), socket.getOutputStream()),
                                sink = ControlPlaybackSink(phonePlayer),
                                peerMaxTracks = authenticated.peerMaxTracks,
                            )
                        session.offerTransfer(
                            queue = listOf(track("aaaa"), track("bbbb")),
                            index = 1,
                            positionMs = 42_000L,
                            playing = true,
                            maxTracks = authenticated.peerMaxTracks,
                        )
                    }

                assertTrue("transfer was not accepted: $outcome", outcome is TransferOutcome.Accepted)
                assertEquals(listOf("aaaa", "bbbb"), desktopPlayer.queue.map { it.id })
                assertEquals(1, desktopPlayer.index)

                approval.cancel()
                runCatching { socket.close() }
                sync.close()
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun `an edit made on the controller reaches the playing peer`() =
        runBlocking {
            val root = Files.createTempDirectory("archivetune-desktop-edit").toFile()
            val peerServer = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
            val peerSocket = java.util.concurrent.atomic.AtomicReference<Socket?>(null)
            var peerJob: Job? = null
            var codeWatcher: Job? = null
            var sync: DesktopDeviceSync? = null
            try {
                val accountStore =
                    DesktopAccountStore(root).apply {
                        saveSession(StoredSession(cookie = "cookie", accountHandle = ACCOUNT_HANDLE))
                    }
                // The peer is the player: it holds the queue the transfer installs and it is the
                // one that must follow an edit made here.
                val peerPlayer = FakePlayerControl(oldTrack = null)
                // The socket is closed in teardown: a coroutine parked in a blocking read ignores
                // cancellation, and runBlocking would wait for it forever.
                peerJob =
                    launch(Dispatchers.IO) {
                        val client = peerServer.accept()
                        peerSocket.set(client)
                        val pipe = StreamDevicePipe(client.getInputStream(), client.getOutputStream())
                        val handshake =
                            Handshake(
                                localDevice =
                                    LocalDevice(
                                        deviceId = "phone-1",
                                        deviceName = "Pixel",
                                        platform = PLATFORM_ANDROID,
                                        groupTag = groupTag(ACCOUNT_HANDLE),
                                    ),
                                identity = Identity.generate(),
                                peerStore = InMemoryPeerStore(),
                                // The phone shows this code; the controller's user types it.
                                onApprovalRequested = { APPROVAL_CODE },
                            )
                        val result = handshake.run(pipe, HandshakeRole.RESPONDER)
                        if (result !is HandshakeResult.Authenticated) return@launch
                        DeviceSession(
                            pipe = pipe,
                            sink = ControlPlaybackSink(peerPlayer),
                            queueProvider = { peerPlayer.currentQueue() },
                            peerMaxTracks = result.peerMaxTracks,
                        ).runRemoteLoop()
                    }

                val desktopPlayer = FakePlayerControl(oldTrack = track("aaaa"))
                val discovery = RecordingDiscovery()
                val deviceSync =
                    DesktopDeviceSync(
                        control = desktopPlayer,
                        store = DesktopDeviceStore(root),
                        accountStore = accountStore,
                        discovery = discovery,
                    )
                sync = deviceSync
                deviceSync.start().getOrThrow()
                discovery.announce(
                    DiscoveredDevice(
                        deviceId = "phone-1",
                        deviceName = "Pixel",
                        platform = PLATFORM_ANDROID,
                        groupTag = groupTag(ACCOUNT_HANDLE),
                        address = "127.0.0.1",
                        port = peerServer.localPort,
                        serviceName = "archivetune-phone",
                    ),
                )
                codeWatcher =
                    launch(Dispatchers.Default) {
                        deviceSync.codePrompts.collect { prompt -> deviceSync.submitCode(prompt.id, APPROVAL_CODE) }
                    }

                val outcome = deviceSync.offerTo("phone-1")
                assertTrue("transfer was not accepted: $outcome", outcome is TransferOutcome.Accepted)
                assertEquals(listOf("aaaa"), peerPlayer.queue.map { it.id })

                // "Play next" swiped on this window: the row has to land behind the row the phone
                // is playing, and the queue tab has to show it before the phone's next snapshot.
                assertTrue(deviceSync.editRemoteQueue(listOf(track("bbbb")), playNext = true))
                assertEquals(listOf("aaaa", "bbbb"), deviceSync.remoteQueue.value.map { it.id })
                assertTrue(
                    "the peer did not adopt the added row",
                    waitUntil(5_000) { peerPlayer.queue.map { it.id } == listOf("aaaa", "bbbb") },
                )
                assertEquals("the phone must keep playing its row", 0, peerPlayer.index)

                // A row added on the controller under the same current track: the player must
                // adopt the new list without restarting the track it is on.
                desktopPlayer.replaceQueue(listOf(track("aaaa"), track("cccc")))
                val deadline = System.currentTimeMillis() + 10_000
                while (System.currentTimeMillis() < deadline &&
                    peerPlayer.queue.map { it.id } != listOf("aaaa", "cccc")
                ) {
                    kotlinx.coroutines.delay(100)
                }
                assertEquals(listOf("aaaa", "cccc"), peerPlayer.queue.map { it.id })
                assertEquals(0, peerPlayer.index)

                // A pick the peer does not have yet (a search result) belongs on the device that
                // is making sound. The controller sends the queue; it does not take playback back.
                assertTrue(
                    "the pick never reached the peer",
                    deviceSync.sendRemotePlayQueue(listOf(track("dddd"), track("eeee")), 1),
                )
                assertTrue(
                    "the peer did not adopt the picked queue",
                    waitUntil(5_000) {
                        peerPlayer.queue.map { it.id } == listOf("dddd", "eeee") && peerPlayer.index == 1
                    },
                )
            } finally {
                // Everything is released even when an assertion above failed: a peer left parked
                // in a read would keep runBlocking waiting until the runner gives up.
                codeWatcher?.cancel()
                peerSocket.get()?.let { runCatching { it.close() } }
                peerJob?.cancel()
                sync?.close()
                runCatching { peerServer.close() }
                root.deleteRecursively()
            }
        }

    @Test
    fun `queue edits follow a mirrored phone that is playing on its own`() =
        withMirroredPhone { deviceSync, phonePlayer ->
            // "Play next" swiped here while the phone plays on its own: the row belongs behind
            // the phone's current row, and the queue view has to show it.
            assertTrue(deviceSync.editMirroredQueue(listOf(track("cccc")), playNext = true))
            assertTrue(
                "the mirror did not show the added row",
                waitUntil(5_000) {
                    deviceSync.mirroredQueue.value.map { it.id } == listOf("aaaa", "bbbb", "cccc")
                },
            )
            assertTrue(
                "the phone did not adopt the row",
                waitUntil(5_000) { phonePlayer.queue.map { it.id } == listOf("aaaa", "bbbb", "cccc") },
            )
            assertEquals("play next must not move the row the phone is playing", 1, phonePlayer.index)
        }

    @Test
    fun `add to queue on a mirrored phone lands at the end of its list`() =
        withMirroredPhone { deviceSync, phonePlayer ->
            assertTrue(deviceSync.editMirroredQueue(listOf(track("dddd")), playNext = false))
            assertTrue(
                "the row did not land at the end of the phone's queue",
                waitUntil(5_000) {
                    phonePlayer.queue.map { it.id } == listOf("aaaa", "bbbb", "dddd")
                },
            )
            assertTrue(
                "the queue view did not show the added row",
                deviceSync.mirroredQueue.value.map { it.id } == listOf("aaaa", "bbbb", "dddd"),
            )
            assertEquals("adding to the queue must not move the phone's row", 1, phonePlayer.index)
        }

    /**
     * A desktop mirroring a phone that plays on its own.
     *
     * Pinned both ways, which is the only state in which the desktop dials a peer by itself: an
     * unpinned pair would need a prompt the watch-only path has no way to show. The phone answers
     * with what its heartbeat sends while playing — a state frame, then the queue.
     */
    private fun withMirroredPhone(body: suspend (DesktopDeviceSync, FakePlayerControl) -> Unit) =
        runBlocking {
            val root = Files.createTempDirectory("archivetune-desktop-mirror").toFile()
            val peerServer = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
            val peerSocket = java.util.concurrent.atomic.AtomicReference<Socket?>(null)
            var peerJob: Job? = null
            var sync: DesktopDeviceSync? = null
            try {
                val accountStore =
                    DesktopAccountStore(root).apply {
                        saveSession(StoredSession(cookie = "cookie", accountHandle = ACCOUNT_HANDLE))
                    }
                val store = DesktopDeviceStore(root)
                val phoneIdentity = Identity.generate()
                store.peerStore.pin(
                    Peer(
                        deviceId = "phone-1",
                        deviceName = "Pixel",
                        platform = PLATFORM_ANDROID,
                        publicKey = phoneIdentity.publicKey,
                    ),
                )
                val phonePeers =
                    InMemoryPeerStore(
                        listOf(
                            Peer(
                                deviceId = store.deviceId,
                                deviceName = store.deviceName,
                                platform = PLATFORM_WINDOWS,
                                publicKey = store.identity.publicKey,
                            ),
                        ),
                    )
                // The phone is the player and was never handed anything: its own queue, its own index.
                val phonePlayer =
                    FakePlayerControl(oldTrack = null).apply {
                        playQueue(listOf(track("aaaa"), track("bbbb")), index = 1, positionMs = 30_000L, title = null)
                    }
                peerJob =
                    launch(Dispatchers.IO) {
                        val client = peerServer.accept()
                        peerSocket.set(client)
                        val pipe = StreamDevicePipe(client.getInputStream(), client.getOutputStream())
                        val result =
                            Handshake(
                                localDevice =
                                    LocalDevice(
                                        deviceId = "phone-1",
                                        deviceName = "Pixel",
                                        platform = PLATFORM_ANDROID,
                                        groupTag = groupTag(ACCOUNT_HANDLE),
                                    ),
                                identity = phoneIdentity,
                                peerStore = phonePeers,
                            ).run(pipe, HandshakeRole.RESPONDER)
                        if (result !is HandshakeResult.Authenticated) return@launch
                        val session =
                            DeviceSession(
                                pipe = pipe,
                                sink = ControlPlaybackSink(phonePlayer),
                                queueProvider = { phonePlayer.currentQueue() },
                                peerMaxTracks = result.peerMaxTracks,
                            )
                        var version = 0
                        launch {
                            while (true) {
                                val snapshot = phonePlayer.currentQueue() ?: break
                                val state =
                                    DeviceState(
                                        track = snapshot.queue[snapshot.index],
                                        index = snapshot.index,
                                        positionMs = snapshot.positionMs,
                                        playing = true,
                                        queueLength = snapshot.queue.size,
                                    )
                                session.sendState(state)
                                session.sendQueueSnapshot(state, snapshot.queue, ++version)
                                kotlinx.coroutines.delay(300)
                            }
                        }
                        session.runRemoteLoop()
                    }

                val discovery = RecordingDiscovery()
                val deviceSync =
                    DesktopDeviceSync(
                        control = FakePlayerControl(oldTrack = null),
                        store = store,
                        accountStore = accountStore,
                        discovery = discovery,
                    )
                sync = deviceSync
                deviceSync.start().getOrThrow()
                discovery.announce(
                    DiscoveredDevice(
                        deviceId = "phone-1",
                        deviceName = "Pixel",
                        platform = PLATFORM_ANDROID,
                        groupTag = groupTag(ACCOUNT_HANDLE),
                        address = "127.0.0.1",
                        port = peerServer.localPort,
                        serviceName = "archivetune-phone",
                    ),
                )

                assertTrue(
                    "the phone's playback was never mirrored",
                    waitUntil(10_000) {
                        deviceSync.isMirroring &&
                            deviceSync.mirrored.value != null &&
                            deviceSync.mirroredQueue.value.size == 2
                    },
                )
                assertEquals("a mirror must not take playback over", null, deviceSync.activeDeviceId.value)

                body(deviceSync, phonePlayer)
            } finally {
                peerSocket.get()?.let { runCatching { it.close() } }
                peerJob?.cancel()
                sync?.close()
                runCatching { peerServer.close() }
                root.deleteRecursively()
            }
        }

    @Test
    fun `the preferred port is bound when it is free`() {
        // A random free port rather than 41234, so a running copy of the app cannot fail this.
        val preferred = ServerSocket(0).use { it.localPort }
        DesktopDeviceSync.bindOn(preferred).getOrThrow().use { bound ->
            assertEquals(preferred, bound.localPort)
        }
    }

    @Test
    fun `a taken port is refused so the caller can fall back`() {
        ServerSocket(0).use { taken ->
            val refused = DesktopDeviceSync.bindOn(taken.localPort)
            assertTrue("binding an occupied port reported success", refused.isFailure)
            DesktopDeviceSync.bindOn(0).getOrThrow().use { fallback ->
                assertNotEquals(taken.localPort, fallback.localPort)
                assertTrue(fallback.localPort > 0)
            }
        }
    }

    private suspend fun waitUntil(
        timeoutMs: Long,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            kotlinx.coroutines.delay(50)
        }
        return condition()
    }

    private fun track(id: String) =
        TrackRef(
            id = id,
            title = "Track $id",
            artist = "Artist",
            durationMs = 180_000L,
            thumbnail = null,
            album = null,
        )

    private class FakePlayerControl(
        oldTrack: TrackRef?,
    ) : PlayerControl {
        var queue: List<TrackRef> = listOfNotNull(oldTrack)
            private set
        var index: Int = if (oldTrack == null) -1 else 0
            private set

        override fun pause() = Unit

        override fun resume() = Unit

        override fun skipNext() = Unit

        override fun skipPrevious() = Unit

        override fun seekTo(positionMs: Long) = Unit

        override fun playQueue(
            tracks: List<TrackRef>,
            index: Int,
            positionMs: Long,
            title: String?,
        ) {
            queue = tracks
            this.index = index
        }

        override fun insertIntoQueue(
            tracks: List<TrackRef>,
            index: Int,
        ) {
            if (queue.isEmpty()) return
            val at = index.coerceIn(0, queue.size)
            queue = queue.take(at) + tracks + queue.drop(at)
            if (at <= this.index) this.index += tracks.size
        }

        /** An edit from the UI: a new list under the same current track, the way the queue panel does it. */
        fun replaceQueue(tracks: List<TrackRef>) {
            val current = queue.getOrNull(index)?.id
            queue = tracks
            index = tracks.indexOfFirst { it.id == current }.takeIf { it >= 0 } ?: 0
        }

        override fun currentState(): DeviceState? {
            val track = queue.getOrNull(index) ?: return null
            return DeviceState(track = track, index = index, positionMs = 0L, playing = true, queueLength = queue.size)
        }

        override fun currentQueue(): QueueSnapshot? {
            val track = queue.getOrNull(index) ?: return null
            return QueueSnapshot(queue = queue, index = index, positionMs = 0L, playing = true)
        }
    }

    private class RecordingDiscovery : DeviceDiscovery {
        @Volatile
        var port: Int = 0
            private set

        @Volatile
        private var found: ((DiscoveredDevice) -> Unit)? = null

        /** Stands in for mDNS finding the phone, without multicast on a test machine. */
        fun announce(device: DiscoveredDevice) {
            found?.invoke(device)
        }

        override fun start(
            port: Int,
            local: LocalDevice,
            onFound: (DiscoveredDevice) -> Unit,
            onLost: (String) -> Unit,
            onError: (String) -> Unit,
        ) {
            this.port = port
            found = onFound
        }

        override fun stop() = Unit
    }

    private companion object {
        const val ACCOUNT_HANDLE = "tester"
        const val APPROVAL_CODE = "123456"
    }
}
