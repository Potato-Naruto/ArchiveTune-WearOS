/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

package moe.rukamori.archivetune.devicesync.wire

import kotlinx.serialization.json.Json

/**
 * The frozen wire contract. Bump [PROTOCOL_VERSION] for any change to a field name,
 * type or meaning — never for adding an optional field that older peers may ignore.
 * See docs/superpowers/specs/2026-12-03-devices-sync-protocol.md.
 */
const val PROTOCOL_VERSION = 1

/** A frame larger than this is a protocol error, not a big payload. */
const val MAX_FRAME_BYTES = 4 * 1024 * 1024

/** Transfer size cap. Both sides enforce it; the sender truncates, the receiver rejects. */
const val MAX_TRACKS_PER_TRANSFER = 500

/** What a peer that never advertises `hello.maxTracks` may receive. */
const val DEFAULT_MAX_TRACKS = 500

/** The largest transfer a modern peer may negotiate. */
const val MAX_TRACKS_NEGOTIATED = 5_000

/** One `state` frame carries at most this many tracks when mirroring a queue. */
const val QUEUE_CHUNK_TRACKS = 200

/** Every string on the wire is trimmed to this many characters. */
const val MAX_STRING_LENGTH = 512

const val TYPE_HELLO = "hello"
const val TYPE_CHALLENGE = "challenge"
const val TYPE_AUTH = "auth"
const val TYPE_APPROVE = "approve"
const val TYPE_STATE = "state"
const val TYPE_CMD = "cmd"
const val TYPE_TRANSFER = "transfer"
const val TYPE_BYE = "bye"
const val TYPE_ERROR = "error"

const val PLATFORM_ANDROID = "android"
const val PLATFORM_WINDOWS = "windows"

const val ACTION_PLAY = "play"
const val ACTION_PAUSE = "pause"
const val ACTION_SKIP_NEXT = "skip_next"
const val ACTION_SKIP_PREV = "skip_prev"
const val ACTION_SEEK = "seek"

/** Ask the player to hand its queue back to this device. */
const val ACTION_PULL = "pull"

/** Play the queue entry at `cmd.index` without replacing the queue. */
const val ACTION_PLAY_INDEX = "play_index"

/**
 * Replace the player's queue with `cmd.queue` and start `cmd.index`.
 *
 * Sent by the controlling device when the user picks something that is not in the player's mirror
 * (a search result, a playlist row): the device making sound is where it should play. A peer that
 * does not know the action answers `unknown action`, which leaves the session usable.
 */
const val ACTION_PLAY_QUEUE = "play_queue"

/**
 * Ask the player to send its queue again, without taking playback back.
 *
 * The controller already receives a snapshot every few heartbeats; this is the manual catch-up for
 * a mirror that drifted and is the only frame here that changes nothing on the receiving side.
 */
const val ACTION_SYNC_QUEUE = "sync_queue"

const val ERROR_AUTH_FAILED = "auth_failed"
const val ERROR_APPROVAL_REQUIRED = "approval_required"
const val ERROR_APPROVAL_TIMEOUT = "approval_timeout"
const val ERROR_PROTOCOL_UNSUPPORTED = "protocol_unsupported"
const val ERROR_TRANSFER_REJECTED = "transfer_rejected"
const val ERROR_BUSY = "busy"
const val ERROR_INTERNAL = "internal"

/**
 * Canonical encoding.
 *
 * Field order is declaration order, which is why every message declares `v` then `type`
 * first. `explicitNulls = false` is what makes "omit when absent" true for the optional
 * fields, and `encodeDefaults = true` is what keeps `v`/`type` on the wire. The golden
 * vectors in `src/test/resources/vectors.json` pin all three choices.
 */
internal val deviceJson: Json =
    Json {
        encodeDefaults = true
        explicitNulls = false
        ignoreUnknownKeys = true
        isLenient = false
    }

class UnsupportedProtocolVersionException(
    val found: Int,
) : IllegalArgumentException("unsupported protocol version: $found")

class UnknownMessageTypeException(
    val found: String,
) : IllegalArgumentException("unknown message type: $found")

fun sanitizeWireString(value: String): String =
    value
        .trim()
        .take(MAX_STRING_LENGTH)
