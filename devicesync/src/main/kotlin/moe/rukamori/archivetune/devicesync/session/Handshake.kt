/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import moe.rukamori.archivetune.devicesync.identity.Identity
import moe.rukamori.archivetune.devicesync.identity.PairingCode
import moe.rukamori.archivetune.devicesync.identity.matchesGroupTag
import moe.rukamori.archivetune.devicesync.wire.Approve
import moe.rukamori.archivetune.devicesync.wire.Auth
import moe.rukamori.archivetune.devicesync.wire.Challenge
import moe.rukamori.archivetune.devicesync.wire.DEFAULT_MAX_TRACKS
import moe.rukamori.archivetune.devicesync.wire.DeviceMessage
import moe.rukamori.archivetune.devicesync.wire.ERROR_APPROVAL_TIMEOUT
import moe.rukamori.archivetune.devicesync.wire.ERROR_AUTH_FAILED
import moe.rukamori.archivetune.devicesync.wire.ERROR_INTERNAL
import moe.rukamori.archivetune.devicesync.wire.ERROR_PROTOCOL_UNSUPPORTED
import moe.rukamori.archivetune.devicesync.wire.ErrorMessage
import moe.rukamori.archivetune.devicesync.wire.Hello
import moe.rukamori.archivetune.devicesync.wire.MAX_TRACKS_NEGOTIATED
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_ANDROID
import moe.rukamori.archivetune.devicesync.wire.PLATFORM_WINDOWS
import moe.rukamori.archivetune.devicesync.wire.WireBase64
import java.security.SecureRandom

enum class HandshakeRole { INITIATOR, RESPONDER }

sealed interface HandshakeResult {
    data class Authenticated(
        val peer: Peer,
        val newlyPaired: Boolean,
        val peerMaxTracks: Int = DEFAULT_MAX_TRACKS,
    ) : HandshakeResult

    data class Rejected(
        val code: String,
        val message: String,
    ) : HandshakeResult
}

/**
 * Mutual authentication over one connection.
 *
 * Order (initiator view): hello → hello → challenge → [approve] → auth → challenge → auth.
 * Each side signs the *other* side's fresh nonce, so neither can be impersonated by replay,
 * and the pairing code is bound to the initiating device's key plus the approver's nonce.
 *
 * @param onCodeRequired initiator side: ask the human to type the code shown on the peer.
 * @param onApprovalRequested responder side: generate and display a code; null denies.
 */
class Handshake(
    private val localDevice: LocalDevice,
    private val identity: Identity,
    private val peerStore: PeerStore,
    private val random: SecureRandom = SecureRandom(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val onCodeRequired: suspend (Peer) -> String? = { null },
    private val onApprovalRequested: suspend (Peer) -> String? = { null },
) {
    suspend fun run(
        pipe: DevicePipe,
        role: HandshakeRole,
    ): HandshakeResult =
        try {
            withTimeout(HANDSHAKE_TIMEOUT_MS) {
                when (role) {
                    HandshakeRole.INITIATOR -> runInitiator(pipe)
                    HandshakeRole.RESPONDER -> runResponder(pipe)
                }
            }
        } catch (timeout: TimeoutCancellationException) {
            HandshakeResult.Rejected(ERROR_APPROVAL_TIMEOUT, "handshake timed out")
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            HandshakeResult.Rejected(ERROR_INTERNAL, error.message ?: "handshake failed")
        }

    private suspend fun runInitiator(pipe: DevicePipe): HandshakeResult {
        pipe.send(helloFor())
        val hello = when (val step = pipe.expect<Hello>()) {
            is Step.Ok -> step.value
            is Step.Err -> return step.result
        }
        val peer = peerFrom(hello) ?: return reject(pipe, ERROR_PROTOCOL_UNSUPPORTED, "malformed hello")
        // The group tag only *filters* the picker; it authenticates nothing, and it is derived
        // from a mutable account field. So a peer we have already pinned by key must survive a
        // tag change (a channel-handle rename would otherwise silently lock the user out of
        // their own second device). A stranger still cannot get past this: they fail later.
        if (!matchesGroupTag(hello.groupTag, localDevice.groupTag) && !isKnownKey(peer)) {
            return reject(pipe, ERROR_AUTH_FAILED, "peer is on a different account")
        }

        val challenge = when (val step = pipe.expect<Challenge>()) {
            is Step.Ok -> step.value
            is Step.Err -> return step.result
        }
        val peerNonce = decodeOrNull(challenge.nonce)
            ?: return reject(pipe, ERROR_PROTOCOL_UNSUPPORTED, "malformed nonce")

        var newlyPaired = false
        if (challenge.approveRequired == true) {
            val code = onCodeRequired(peer)
                ?: return HandshakeResult.Rejected("approval_denied", "no pairing code entered")
            if (!PairingCode.isValidFormat(code)) {
                return HandshakeResult.Rejected("approval_denied", "malformed pairing code")
            }
            // The MAC covers the *initiator's* key (identity.publicKey), not the responder's:
            // the responder verifies it against the key it learned from our hello. Using
            // `peer.publicKey` here would MAC the wrong device's identity — the bug reads
            // symmetric on both sides but is not, because `peer` means the other device.
            pipe.send(Approve(codeMac = WireBase64.encode(PairingCode.mac(identity.publicKey, peerNonce, code))))
            newlyPaired = true
        }

        pipe.send(Auth(sig = WireBase64.encode(identity.sign(peerNonce))))

        val localNonce = newNonce()
        pipe.send(Challenge(nonce = WireBase64.encode(localNonce)))
        val peerAuth = when (val step = pipe.expect<Auth>()) {
            is Step.Ok -> step.value
            is Step.Err -> return step.result
        }
        val signature = decodeOrNull(peerAuth.sig)
            ?: return reject(pipe, ERROR_PROTOCOL_UNSUPPORTED, "malformed signature")
        if (!Identity.verify(peer.publicKey, localNonce, signature)) {
            peerStore.recordFailedApproval(peer.deviceId)
            return reject(pipe, ERROR_AUTH_FAILED, "peer signature did not verify")
        }

        if (newlyPaired) {
            peerStore.pin(peer)
            peerStore.clearFailedApprovals(peer.deviceId)
        }
        return HandshakeResult.Authenticated(peer, newlyPaired, negotiatedMaxTracks(hello))
    }

    private suspend fun runResponder(pipe: DevicePipe): HandshakeResult {
        val hello = when (val step = pipe.expect<Hello>()) {
            is Step.Ok -> step.value
            is Step.Err -> return step.result
        }
        val peer = peerFrom(hello) ?: return reject(pipe, ERROR_PROTOCOL_UNSUPPORTED, "malformed hello")
        if (!matchesGroupTag(hello.groupTag, localDevice.groupTag) && !isKnownKey(peer)) {
            return reject(pipe, ERROR_AUTH_FAILED, "peer is on a different account")
        }
        pipe.send(helloFor())

        if (peerStore.failedApprovals(peer.deviceId) >= PairingCode.MAX_ATTEMPTS) {
            return reject(pipe, ERROR_APPROVAL_TIMEOUT, "too many failed pairing attempts")
        }

        val pinned = peerStore.pinned(peer.deviceId)
        val needApproval = pinned == null || !pinned.publicKey.contentEquals(peer.publicKey)
        // The code is issued when it is shown, so the TTL starts at the approval prompt,
        // not when the challenge happens to be sent.
        val issuedAt = clock()
        val code = if (needApproval) onApprovalRequested(peer) else null
        if (needApproval && code == null) {
            return reject(pipe, ERROR_AUTH_FAILED, "pairing was not approved")
        }

        val localNonce = newNonce()
        pipe.send(
            Challenge(
                nonce = WireBase64.encode(localNonce),
                approveRequired = if (needApproval) true else null,
            ),
        )

        if (needApproval) {
            val approve = when (val step = pipe.expect<Approve>()) {
                is Step.Ok -> step.value
                is Step.Err -> return step.result
            }
            val provided = decodeOrNull(approve.codeMac)
            if (provided == null ||
                clock() - issuedAt > PairingCode.TTL_MS ||
                !PairingCode.verify(peer.publicKey, localNonce, code!!, provided)
            ) {
                peerStore.recordFailedApproval(peer.deviceId)
                return reject(pipe, ERROR_AUTH_FAILED, "pairing code did not match")
            }
        }

        val peerAuth = when (val step = pipe.expect<Auth>()) {
            is Step.Ok -> step.value
            is Step.Err -> return step.result
        }
        val signature = decodeOrNull(peerAuth.sig)
            ?: return reject(pipe, ERROR_PROTOCOL_UNSUPPORTED, "malformed signature")
        if (!Identity.verify(peer.publicKey, localNonce, signature)) {
            peerStore.recordFailedApproval(peer.deviceId)
            return reject(pipe, ERROR_AUTH_FAILED, "peer signature did not verify")
        }

        val peerChallenge = when (val step = pipe.expect<Challenge>()) {
            is Step.Ok -> step.value
            is Step.Err -> return step.result
        }
        val peerNonce = decodeOrNull(peerChallenge.nonce)
            ?: return reject(pipe, ERROR_PROTOCOL_UNSUPPORTED, "malformed nonce")
        pipe.send(Auth(sig = WireBase64.encode(identity.sign(peerNonce))))

        if (needApproval) {
            peerStore.pin(peer)
            peerStore.clearFailedApprovals(peer.deviceId)
        }
        return HandshakeResult.Authenticated(peer, needApproval, negotiatedMaxTracks(hello))
    }

    private fun helloFor(): Hello =
        Hello(
            deviceId = localDevice.deviceId,
            deviceName = localDevice.deviceName,
            platform = localDevice.platform,
            groupTag = localDevice.groupTag,
            pubKey = identity.publicKeyWire,
            nonce = WireBase64.encode(newNonce()),
            maxTracks = MAX_TRACKS_NEGOTIATED,
        )

    private fun newNonce(): ByteArray = ByteArray(NONCE_BYTES).also(random::nextBytes)

    private fun decodeOrNull(value: String): ByteArray? = runCatching { WireBase64.decode(value) }.getOrNull()

    /** True when this exact key is already pinned for that device id. */
    private fun isKnownKey(peer: Peer): Boolean =
        peerStore.pinned(peer.deviceId)?.publicKey?.contentEquals(peer.publicKey) == true

    private fun peerFrom(hello: Hello): Peer? {
        val key = decodeOrNull(hello.pubKey) ?: return null
        if (key.size != Identity.PUBLIC_KEY_BYTES) return null
        if (hello.deviceId.isBlank() || hello.deviceName.isBlank()) return null
        val platform =
            when (hello.platform) {
                PLATFORM_ANDROID, PLATFORM_WINDOWS -> hello.platform
                else -> return null
            }
        return Peer(
            deviceId = hello.deviceId.take(MAX_DEVICE_ID_CHARS),
            deviceName = hello.deviceName.take(MAX_DEVICE_NAME_CHARS),
            platform = platform,
            publicKey = key,
        )
    }

    private suspend fun reject(
        pipe: DevicePipe,
        code: String,
        message: String,
    ): HandshakeResult.Rejected {
        runCatching { pipe.send(ErrorMessage(code = code, message = message)) }
        return HandshakeResult.Rejected(code, message)
    }

    private sealed interface Step<out T> {
        data class Ok<T>(val value: T) : Step<T>

        data class Err(val result: HandshakeResult.Rejected) : Step<Nothing>
    }

    private suspend inline fun <reified T : DeviceMessage> DevicePipe.expect(): Step<T> {
        val message = receive()
        if (message is T) return Step.Ok(message)
        if (message is ErrorMessage) return Step.Err(HandshakeResult.Rejected(message.code, message.message))
        return Step.Err(
            HandshakeResult.Rejected(
                ERROR_PROTOCOL_UNSUPPORTED,
                "expected ${T::class.simpleName}, got ${message::class.simpleName}",
            ),
        )
    }

    companion object {
        /**
         * Covers the whole conversation, the human step included.
         *
         * A cap shorter than the pairing prompt is what broke first-time pairing: the responder
         * abandoned the session while the person was still typing the code, and the initiator
         * (which is blocked on a socket read and cannot be interrupted) then reported a timeout
         * for a prompt that had already been answered. Both callers give the prompt 120 s, so the
         * deadline has to outlast it; the pinned-peer path never waits here at all.
         */
        const val HANDSHAKE_TIMEOUT_MS = 150_000L
        const val NONCE_BYTES = 32
        const val MAX_DEVICE_ID_CHARS = 64
        const val MAX_DEVICE_NAME_CHARS = 64
    }
}

/**
 * How many tracks this peer may be sent.
 *
 * An absent `maxTracks` is a v1 peer, which only ever accepted 500. A silly value is treated as
 * absent, and anything above [MAX_TRACKS_NEGOTIATED] is clamped rather than trusted: the cap is a
 * memory bound on both sides, not a suggestion.
 */
internal fun negotiatedMaxTracks(hello: Hello): Int {
    val advertised = hello.maxTracks ?: return DEFAULT_MAX_TRACKS
    if (advertised <= 0) return DEFAULT_MAX_TRACKS
    return advertised.coerceAtMost(MAX_TRACKS_NEGOTIATED)
}
