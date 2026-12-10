/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import moe.rukamori.archivetune.devicesync.identity.Identity
import moe.rukamori.archivetune.devicesync.identity.groupTag
import moe.rukamori.archivetune.devicesync.wire.Auth
import moe.rukamori.archivetune.devicesync.wire.DEFAULT_MAX_TRACKS
import moe.rukamori.archivetune.devicesync.wire.DeviceMessage
import moe.rukamori.archivetune.devicesync.wire.ERROR_APPROVAL_TIMEOUT
import moe.rukamori.archivetune.devicesync.wire.ERROR_AUTH_FAILED
import moe.rukamori.archivetune.devicesync.wire.Hello
import moe.rukamori.archivetune.devicesync.wire.MAX_TRACKS_NEGOTIATED
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_ANDROID
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_WINDOWS
import moe.rukamori.archivetune.devicesync.wire.WireBase64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandshakeTest {
    private val tag = groupTag("UCtestChannel")
    private val identityA = Identity.fromSeed(seed(1))
    private val identityB = Identity.fromSeed(seed(2))

    private val deviceA = LocalDevice("dev-a", "Pixel 9", PLATFORM_ANDROID, tag)
    private val deviceB = LocalDevice("dev-b", "DESKTOP-7F2", PLATFORM_WINDOWS, tag)

    private val peerA = Peer("dev-a", "Pixel 9", PLATFORM_ANDROID, identityA.publicKey)
    private val peerB = Peer("dev-b", "DESKTOP-7F2", PLATFORM_WINDOWS, identityB.publicKey)

    // ---- happy path -------------------------------------------------------

    @Test
    fun `unknown peer triggers approval then pins both sides`() {
        val storeA = InMemoryPeerStore()
        val storeB = InMemoryPeerStore()
        var shownCode: String? = null

        val (initiatorResult, responderResult) =
            runPair(
                initiator = handshake(deviceA, identityA, storeA, code = { "482913" }),
                responder =
                    handshake(deviceB, identityB, storeB, approval = {
                        shownCode = "482913"
                        "482913"
                    }),
            )

        assertTrue("initiator=$initiatorResult responder=$responderResult", initiatorResult is HandshakeResult.Authenticated)
        assertTrue("initiator=$initiatorResult responder=$responderResult", responderResult is HandshakeResult.Authenticated)
        assertTrue((initiatorResult as HandshakeResult.Authenticated).newlyPaired)
        assertTrue((responderResult as HandshakeResult.Authenticated).newlyPaired)
        assertEquals("482913", shownCode)

        assertArrayEquals(peerB.publicKey, checkNotNull(storeA.pinned("dev-b")).publicKey)
        assertArrayEquals(peerA.publicKey, checkNotNull(storeB.pinned("dev-a")).publicKey)
    }

    @Test
    fun `known peer authenticates without approval`() {
        val storeA = InMemoryPeerStore(listOf(peerB))
        val storeB = InMemoryPeerStore(listOf(peerA))
        var approvalCalls = 0
        var codeCalls = 0

        val (initiatorResult, responderResult) =
            runPair(
                initiator =
                    handshake(deviceA, identityA, storeA, code = {
                        codeCalls++
                        "111111"
                    }),
                responder =
                    handshake(deviceB, identityB, storeB, approval = {
                        approvalCalls++
                        "111111"
                    }),
            )

        assertTrue(initiatorResult is HandshakeResult.Authenticated)
        assertTrue(responderResult is HandshakeResult.Authenticated)
        assertTrue(!(initiatorResult as HandshakeResult.Authenticated).newlyPaired)
        assertTrue(!(responderResult as HandshakeResult.Authenticated).newlyPaired)
        assertEquals("known peers must not be re-approved", 0, approvalCalls)
        assertEquals("known peers must not re-enter a code", 0, codeCalls)
    }

    // ---- adversarial ------------------------------------------------------

    @Test
    fun `wrong pairing code rejects and pins nothing`() {
        val storeA = InMemoryPeerStore()
        val storeB = InMemoryPeerStore()

        val (initiatorResult, responderResult) =
            runPair(
                initiator = handshake(deviceA, identityA, storeA, code = { "000000" }),
                responder = handshake(deviceB, identityB, storeB, approval = { "482913" }),
            )

        assertTrue(initiatorResult is HandshakeResult.Rejected)
        assertTrue(responderResult is HandshakeResult.Rejected)
        assertEquals(ERROR_AUTH_FAILED, (responderResult as HandshakeResult.Rejected).code)
        assertNull(storeB.pinned("dev-a"))
        assertEquals(1, storeB.failedApprovals("dev-a"))
    }

    @Test
    fun `denied approval rejects and pins nothing`() {
        val storeA = InMemoryPeerStore()
        val storeB = InMemoryPeerStore()

        val (initiatorResult, responderResult) =
            runPair(
                initiator = handshake(deviceA, identityA, storeA, code = { "482913" }),
                responder = handshake(deviceB, identityB, storeB, approval = { null }),
            )

        assertTrue(initiatorResult is HandshakeResult.Rejected)
        assertTrue(responderResult is HandshakeResult.Rejected)
        assertNull(storeB.pinned("dev-a"))
    }

    @Test
    fun `approval expires after two minutes`() {
        val storeA = InMemoryPeerStore()
        val storeB = InMemoryPeerStore()
        var now = 1_000_000L

        val (initiatorResult, responderResult) =
            runPair(
                initiator = handshake(deviceA, identityA, storeA, code = { "482913" }),
                responder =
                    handshake(
                        deviceB,
                        identityB,
                        storeB,
                        clock = { now },
                        approval = {
                            now += 120_001
                            "482913"
                        },
                    ),
            )

        assertTrue(initiatorResult is HandshakeResult.Rejected)
        assertTrue(responderResult is HandshakeResult.Rejected)
        assertNull(storeB.pinned("dev-a"))
    }

    @Test
    fun `too many failed attempts requires a new code`() {
        val storeA = InMemoryPeerStore()
        val storeB = InMemoryPeerStore()
        repeat(5) { storeB.recordFailedApproval("dev-a") }

        val (initiatorResult, responderResult) =
            runPair(
                initiator = handshake(deviceA, identityA, storeA, code = { "482913" }),
                responder = handshake(deviceB, identityB, storeB, approval = { "482913" }),
            )

        assertTrue(initiatorResult is HandshakeResult.Rejected)
        assertTrue(responderResult is HandshakeResult.Rejected)
        assertEquals(ERROR_APPROVAL_TIMEOUT, (responderResult as HandshakeResult.Rejected).code)
        assertNull(storeB.pinned("dev-a"))
    }

    @Test
    fun `tampered signature rejects and pins nothing`() {
        val storeA = InMemoryPeerStore()
        val storeB = InMemoryPeerStore()

        val (initiatorResult, responderResult) =
            runPair(
                initiator = handshake(deviceA, identityA, storeA, code = { "482913" }),
                responder = handshake(deviceB, identityB, storeB, approval = { "482913" }),
                wrapInitiator = { TamperingPipe(it) },
            )

        assertTrue(initiatorResult is HandshakeResult.Rejected)
        assertTrue(responderResult is HandshakeResult.Rejected)
        assertNull(storeB.pinned("dev-a"))
    }

    @Test
    fun `pinned peer survives an account tag change`() {
        val storeA = InMemoryPeerStore(listOf(peerB))
        val storeB = InMemoryPeerStore(listOf(peerA))
        // The peer's advertised tag changed (a channel-handle rename) but its key did not.
        val renamed = deviceB.copy(groupTag = groupTag("UChandleWasRenamed"))

        val (initiatorResult, responderResult) =
            runPair(
                initiator = handshake(deviceA, identityA, storeA),
                responder = handshake(renamed, identityB, storeB),
            )

        assertTrue(
            "a renamed handle must not lock a paired device out: initiator=$initiatorResult",
            initiatorResult is HandshakeResult.Authenticated,
        )
        assertTrue("responder=$responderResult", responderResult is HandshakeResult.Authenticated)
    }

    @Test
    fun `different account is rejected at hello`() {
        val otherAccountDevice = deviceB.copy(groupTag = groupTag("UCsomeoneElse"))
        val storeA = InMemoryPeerStore()
        val storeB = InMemoryPeerStore()

        val (initiatorResult, responderResult) =
            runPair(
                initiator = handshake(deviceA, identityA, storeA, code = { "482913" }),
                responder = handshake(otherAccountDevice, identityB, storeB, approval = { "482913" }),
            )

        assertTrue(initiatorResult is HandshakeResult.Rejected)
        assertTrue(responderResult is HandshakeResult.Rejected)
        assertNull(storeB.pinned("dev-a"))
    }

    @Test
    fun `an old hello without a maximum negotiates five hundred`() {
        assertEquals(DEFAULT_MAX_TRACKS, negotiatedMaxTracks(hello()))
        assertEquals("a zero is not a negotiation", DEFAULT_MAX_TRACKS, negotiatedMaxTracks(hello(maxTracks = 0)))
    }

    @Test
    fun `a maximum is clamped to five thousand`() {
        assertEquals(MAX_TRACKS_NEGOTIATED, negotiatedMaxTracks(hello(maxTracks = 99_999)))
        assertEquals(1_234, negotiatedMaxTracks(hello(maxTracks = 1_234)))
    }

    @Test
    fun `authenticated results carry the peer maximum`() {
        val storeA = InMemoryPeerStore(listOf(peerB))
        val storeB = InMemoryPeerStore(listOf(peerA))

        val (initiatorResult, responderResult) =
            runPair(
                initiator = handshake(deviceA, identityA, storeA),
                responder = handshake(deviceB, identityB, storeB),
            )

        assertEquals(
            MAX_TRACKS_NEGOTIATED,
            (initiatorResult as HandshakeResult.Authenticated).peerMaxTracks,
        )
        assertEquals(
            MAX_TRACKS_NEGOTIATED,
            (responderResult as HandshakeResult.Authenticated).peerMaxTracks,
        )
    }

    // ---- helpers ----------------------------------------------------------

    private fun hello(maxTracks: Int? = null) =
        Hello(
            deviceId = "dev-b",
            deviceName = "DESKTOP-7F2",
            platform = PLATFORM_WINDOWS,
            groupTag = tag,
            pubKey = WireBase64.encode(identityB.publicKey),
            nonce = WireBase64.encode(ByteArray(Handshake.NONCE_BYTES)),
            maxTracks = maxTracks,
        )

    private fun handshake(
        local: LocalDevice,
        identity: Identity,
        store: PeerStore,
        code: suspend (Peer) -> String? = { null },
        approval: suspend (Peer) -> String? = { null },
        clock: () -> Long = System::currentTimeMillis,
    ) = Handshake(
        localDevice = local,
        identity = identity,
        peerStore = store,
        clock = clock,
        onCodeRequired = code,
        onApprovalRequested = approval,
    )

    private fun runPair(
        initiator: Handshake,
        responder: Handshake,
        wrapInitiator: (DevicePipe) -> DevicePipe = { it },
    ): Pair<HandshakeResult, HandshakeResult> =
        runBlocking {
            val (initiatorPipe, responderPipe) = inMemoryPipePair()
            val responderJob = async(Dispatchers.Default) { responder.run(responderPipe, HandshakeRole.RESPONDER) }
            val initiatorResult = initiator.run(wrapInitiator(initiatorPipe), HandshakeRole.INITIATOR)
            initiatorResult to responderJob.await()
        }

    private fun seed(value: Int): ByteArray = ByteArray(Identity.SEED_BYTES) { (value * 7 + it).toByte() }

    /** Flips one bit in every signature the wrapped pipe sends. */
    private class TamperingPipe(
        private val delegate: DevicePipe,
    ) : DevicePipe {
        override suspend fun send(message: DeviceMessage) {
            delegate.send(
                if (message is Auth) {
                    val bytes = WireBase64.decode(message.sig)
                    bytes[bytes.lastIndex] = (bytes.last().toInt() xor 0x01).toByte()
                    Auth(sig = WireBase64.encode(bytes))
                } else {
                    message
                },
            )
        }

        override suspend fun receive(): DeviceMessage = delegate.receive()

        override suspend fun close() = delegate.close()
    }
}
