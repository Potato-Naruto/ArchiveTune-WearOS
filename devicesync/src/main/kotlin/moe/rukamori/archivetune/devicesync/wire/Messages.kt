/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.wire

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Not `@Serializable`: a sealed-hierarchy discriminator would be emitted before `v`, and the
 * canonical form requires `v` then `type`. [MessageCodec] dispatches explicitly instead.
 */
sealed interface DeviceMessage

@Serializable
data class Hello(
    val v: Int = PROTOCOL_VERSION,
    val type: String = TYPE_HELLO,
    val deviceId: String,
    val deviceName: String,
    val platform: String,
    val groupTag: String,
    val pubKey: String,
    val nonce: String,
    val maxTracks: Int? = null,
) : DeviceMessage

@Serializable
data class Challenge(
    val v: Int = PROTOCOL_VERSION,
    val type: String = TYPE_CHALLENGE,
    val nonce: String,
    val approveRequired: Boolean? = null,
) : DeviceMessage

@Serializable
data class Auth(
    val v: Int = PROTOCOL_VERSION,
    val type: String = TYPE_AUTH,
    val sig: String,
) : DeviceMessage

@Serializable
data class Approve(
    val v: Int = PROTOCOL_VERSION,
    val type: String = TYPE_APPROVE,
    val codeMac: String,
) : DeviceMessage

@Serializable
data class State(
    val v: Int = PROTOCOL_VERSION,
    val type: String = TYPE_STATE,
    val track: TrackRef? = null,
    val index: Int,
    val positionMs: Long,
    val playing: Boolean,
    val queueLength: Int,
    val queue: List<TrackRef>? = null,
    val queueStart: Int? = null,
    val queueTotal: Int? = null,
    val queueVersion: Int? = null,
    /**
     * When true the receiver must *adopt* the snapshot instead of mirroring it.
     *
     * Optional, so a v1 peer that has never seen it either ignores the flag or treats the frame
     * as the heartbeat it is otherwise shaped like. See [PROTOCOL_VERSION]'s rule for why this
     * does not bump the version.
     */
    val queueSet: Boolean? = null,
) : DeviceMessage

@Serializable
data class Cmd(
    val v: Int = PROTOCOL_VERSION,
    val type: String = TYPE_CMD,
    val action: String,
    val positionMs: Long? = null,
    val index: Int? = null,
    /**
     * The queue for a `play_queue` command, else absent.
     *
     * Optional like every other later field: a peer that predates it ignores the field, and its
     * answer to the unknown action is an error frame, not a broken session.
     */
    val queue: List<TrackRef>? = null,
) : DeviceMessage

@Serializable
data class Transfer(
    val v: Int = PROTOCOL_VERSION,
    val type: String = TYPE_TRANSFER,
    val queue: List<TrackRef>,
    val index: Int,
    val positionMs: Long,
    val playing: Boolean,
) : DeviceMessage

@Serializable
data class Bye(
    val v: Int = PROTOCOL_VERSION,
    val type: String = TYPE_BYE,
    val reason: String,
) : DeviceMessage

@Serializable
data class ErrorMessage(
    val v: Int = PROTOCOL_VERSION,
    val type: String = TYPE_ERROR,
    val code: String,
    val message: String,
) : DeviceMessage

object MessageCodec {
    fun encode(message: DeviceMessage): String =
        when (message) {
            is Hello -> deviceJson.encodeToString(Hello.serializer(), message)
            is Challenge -> deviceJson.encodeToString(Challenge.serializer(), message)
            is Auth -> deviceJson.encodeToString(Auth.serializer(), message)
            is Approve -> deviceJson.encodeToString(Approve.serializer(), message)
            is State -> deviceJson.encodeToString(State.serializer(), message)
            is Cmd -> deviceJson.encodeToString(Cmd.serializer(), message)
            is Transfer -> deviceJson.encodeToString(Transfer.serializer(), message)
            is Bye -> deviceJson.encodeToString(Bye.serializer(), message)
            is ErrorMessage -> deviceJson.encodeToString(ErrorMessage.serializer(), message)
        }

    /**
     * Fails closed on an unknown `type`: a silently dropped `transfer` or `cmd` is worse
     * than a visible protocol error.
     */
    fun decode(text: String): DeviceMessage {
        val obj = deviceJson.parseToJsonElement(text).jsonObject
        val version = obj["v"]?.let { (it as? JsonPrimitive)?.intOrNull }
        if (version != PROTOCOL_VERSION) throw UnsupportedProtocolVersionException(version ?: -1)

        val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
        return when (type) {
            TYPE_HELLO -> deviceJson.decodeFromJsonElement(Hello.serializer(), obj)
            TYPE_CHALLENGE -> deviceJson.decodeFromJsonElement(Challenge.serializer(), obj)
            TYPE_AUTH -> deviceJson.decodeFromJsonElement(Auth.serializer(), obj)
            TYPE_APPROVE -> deviceJson.decodeFromJsonElement(Approve.serializer(), obj)
            TYPE_STATE -> deviceJson.decodeFromJsonElement(State.serializer(), obj)
            TYPE_CMD -> deviceJson.decodeFromJsonElement(Cmd.serializer(), obj)
            TYPE_TRANSFER -> deviceJson.decodeFromJsonElement(Transfer.serializer(), obj)
            TYPE_BYE -> deviceJson.decodeFromJsonElement(Bye.serializer(), obj)
            TYPE_ERROR -> deviceJson.decodeFromJsonElement(ErrorMessage.serializer(), obj)
            else -> throw UnknownMessageTypeException(type)
        }
    }
}
