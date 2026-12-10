# Devices sync — wire protocol (v1, frozen)

Status: **frozen**. `PROTOCOL_VERSION = 1`. Android implements all of it and is covered by unit
tests; a desktop peer does not exist yet, so nothing here has been exercised cross-platform.

This is the contract between two installs of ArchiveTune that share one account and want playback
to move between them. Changing a field name, type or meaning is a version bump. Adding an optional
field that old peers can ignore is not.

The implementation is the `:devicesync` Gradle module — pure JVM, no Android or Media3 types — so
both `:app` and a future `:desktop` compile against one copy of this contract instead of two
diverging ones.

## Design constraints that shaped it

- **LAN only.** No relay, no cloud, no fallback. If both devices are not on the same network, the
  feature does not work, and it says so instead of silently tunnelling somewhere.
- **No TLS.** The transport is plain TCP. Authentication is at the message layer (Ed25519 signatures
  plus a pairing-code MAC), and there is no confidentiality: track titles and artist names are
  visible to anyone sniffing the LAN. That is the same exposure as an unencrypted DLNA renderer,
  and it is a deliberate trade for not shipping a certificate story.
- **`listentogether/` is not reused.** That codec is built around a different trust model (a hosted
  server, chat relay, protobuf on one host) and coupling the two would have forced this feature
  through decisions it does not share.

## Transport and framing

TCP, default port chosen by the OS (`ServerSocket(0)`) and advertised over mDNS. Each frame is:

```
[ 4 bytes, big-endian unsigned length ][ length bytes of UTF-8 JSON ]
```

- A frame longer than `MAX_FRAME_BYTES` (4 MiB) is a protocol error, not a large payload.
- The payload is canonical JSON, produced by one `Json` instance:
  - `encodeDefaults = true` — keeps `v` and `type` on the wire.
  - `explicitNulls = false` — an absent optional field is omitted, not `null`.
  - field order is declaration order, which is why every message declares `v` then `type` first.
- `MessageCodec.decode` **fails closed**: an unknown `type`, or any `v` that is not exactly 1,
  throws. A silently dropped `transfer` or `cmd` desynchronises the conversation and the next frame
  is read as the wrong type.
- `src/test/resources/vectors.json` pins the canonical encodings (frame bytes and message JSON) so
  a serializer upgrade cannot quietly change the wire.

All strings are trimmed and truncated to `MAX_STRING_LENGTH` (512) by `sanitizeWireString` before
they are sent. `TrackRef.normalized()` applies it to every field.

## Messages

| `type` | Fields | Purpose |
|---|---|---|
| `hello` | `deviceId`, `deviceName`, `platform`, `groupTag`, `pubKey`, `nonce` | First frame each way. `nonce` is 32 random bytes, fresh per connection. |
| `challenge` | `nonce`, `approveRequired?` | Responder challenges the initiator. `approveRequired = true` means a pairing code is needed. |
| `auth` | `sig` | Ed25519 signature over the *other* side's nonce. |
| `approve` | `codeMac` | `HMAC-SHA256(code, initiatorPubKey ‖ responderNonce)`. Present only when `approveRequired`. |
| `state` | `track?`, `index`, `positionMs`, `playing`, `queueLength` | Heartbeat, transfer ack, and status. |
| `cmd` | `action`, `positionMs?` | `play`, `pause`, `skip_next`, `skip_prev`, `seek`. |
| `transfer` | `queue`, `index`, `positionMs`, `playing` | Whole-queue handoff. |
| `bye` | `reason` | Clean end. |
| `error` | `code`, `message` | Refusal or protocol error. |

`platform` is `android` or `windows`; anything else is a malformed hello. `deviceId` and
`deviceName` are capped at 64 chars during handshake parsing.

`TrackRef` is the only track representation that crosses the wire: `id`, `title`, `artist`,
`durationMs`, `thumbnail?`, `album?`. Each side rebuilds its own media objects from it; an Android
`MediaItem` and a desktop track are never shared.

### Transfer semantics (the ordering is the design)

1. Sender validates the queue and index, truncates to `MAX_TRACKS_PER_TRANSFER` (500), sends
   `transfer`, and waits up to `TRANSFER_ACK_TIMEOUT_MS` (5 s) for a reply.
2. Receiver validates, replaces its queue atomically, starts the track at the given index and
   position, applies `pause()` if `playing` was false, and only **then** replies with `state`.
3. Sender treats that `state` as the ack. A `state` with no track, a negative index or a
   `queueLength` of zero is a **refusal**, not a success.
4. Sender pauses local playback only after a valid ack. Pausing first leaves the user in silence
   when the transfer fails; pausing "eventually" while the peer already started produces two devices
   playing the same song a few hundred milliseconds apart.
5. On any failure path the sender's sink is untouched.

A transfer is all-or-nothing because a half-applied queue plays the wrong song at the wrong offset,
which is harder to recover from than a visible refusal.

### Heartbeat

Both sides push `state` every 5 s while a session is open. An inbound `state` carries no action and
must be ignored rather than treated as unexpected — treating it as a protocol error would tear down
every idle session. `runRemoteLoop` therefore maps `state → Unit`, `transfer → receive`, `cmd →
apply`, `bye`/`error` → end, and anything else to an `error` frame followed by a close.

## Identity

- Ed25519 key pair per install, generated in-app. `:devicesync` uses BouncyCastle
  (`org.bouncycastle:bcprov-jdk18on`), declared explicitly rather than relied on transitively.
- Android stores the 32-byte seed **wrapped by an AES-GCM key in the Android Keystore**, so
  `adb pull` of app data yields ciphertext. Keystore only offers Ed25519 signing from API 33, and
  this app supports far below that, which is why signing happens in BouncyCastle.
- Losing the seed is not catastrophic: the peer loses its pin and re-pairs with a code. Leaking it
  is, which is why it is never written unwrapped.
- `deviceId` is a random UUID per install. It is not `ANDROID_ID`, which is a device-scoped
  advertising identifier and would link installs across apps.

## Group tag: identifies, never authenticates

```
groupTag = base64url( SHA-256("archivetune-group-v1" ‖ source)[0..12] )
```

The source is the account handle when present, otherwise the email. It is **not** a channel id:
`AccountInfo` in `core/src/main/kotlin/.../innertube/models/response/AccountMenuResponse.kt` carries
name, email, handle and photo only. Both devices read the same fields from the same endpoint, so they
derive the same tag; only the derived tag goes on the wire, never the source.

This cannot be a credential. Two devices on one account hold **different** cookies (SAPISID rotates,
`dataSyncId`/`visitorData` are minted per device), so the cookie set is not a shared secret. The
channel id would be shared but is public. The tag therefore only filters the device picker; it
authenticates nothing. Trust comes from the pairing code.

Because the source is a *mutable* account field, the tag can change (a handle rename). Both sides
therefore apply the same rule: a tag mismatch rejects only an **unpinned** peer. A peer already
pinned by key survives the change, so a rename cannot lock a user out of their own second device. A
stranger gains nothing from the relaxation — they still have to pass the signature check.

## Pairing: trust on first use

The approving device generates the code and displays it; the initiating device types it.

- 6 digits, `PairingCode.TTL_MS = 120 s` counted **from the moment the prompt is shown**, not from
  when the challenge happened to be sent.
- `MAX_ATTEMPTS = 5` failed approvals per device id, persisted, so the limit survives a restart.
- The code is bound to the initiating device's public key and the responder's fresh nonce:

  ```
  codeMac = HMAC-SHA256( key = code , message = initiatorPubKey ‖ responderNonce )
  ```

  A code observed on the network is useless without that device's private key; a man in the middle
  cannot replay it onto a different key.
- **The initiator MACs its own key** (`identity.publicKey`), because the responder verifies against
  the key it learned from that hello. This was a real bug during implementation: MAC-ing
  `peer.publicKey` reads symmetric on both sides but is not, because `peer` means the other device.

### Sequence

```
initiator                                   responder
   hello ─────────────────────────────────────▶
   ◀──────────────────────────────────── hello
   ◀────────────────────── challenge(nonce_N)      [approveRequired if unpinned]
   approve( HMAC(code, P_init ‖ nonce_N) ) ────▶   [only if required]
   auth( sign(nonce_N) ) ─────────────────────▶
   ◀──────────────────────── auth( sign(nonce_I) )
   ◀───────────────────── (pinned now, both sides)
```

Both sides sign a nonce they generated themselves and received from the other side, so neither can
be impersonated by replay. The whole handshake runs under `HANDSHAKE_TIMEOUT_MS = 150 s`,
because the `challenge → approve` leg is waited out by a person reading a code off one screen and
typing it into the other; both clients give that prompt 120 s, so a shorter cap abandoned pairing
mid-prompt and read as a timeout to the initiator.

### Rejection codes

| Code | Meaning |
|---|---|
| `auth_failed` | Different account (unpinned), wrong code, failed signature, or pairing denied. |
| `approval_timeout` | Handshake exceeded 150 s, or the device hit the 5-failure cap. |
| `approval_required` | Reserved for the approval-required path. |
| `protocol_unsupported` | Unknown version/type, malformed hello, nonce or signature. |
| `transfer_rejected` | Queue empty, index out of range, above the 500-track cap, or no ack in 5 s. |
| `internal` | Unexpected failure while running the handshake. |

Errors are also sent as an `error` frame before the socket closes, so the peer can show a reason
instead of "connection reset".

## Security properties

Proven by construction and unit tests:

- A peer cannot be authenticated without either a pinned key or the displayed code.
- A recorded handshake cannot be replayed: nonces are fresh per connection and both sides sign the
  other's.
- A code captured on the wire cannot be reused against a different key.
- Wrong code, expired code, exceeded attempt cap, tampered MAC and wrong account are all rejected
  (adversarial tests in `:devicesync`).

Not provided, by design:

- Confidentiality. Track metadata is plaintext on the LAN.
- Hiding the device list from other LAN hosts: mDNS advertises the service. Peers on another account
  are filtered from the UI, but the advertisement itself is visible.
- Anything beyond one peer at a time in the UI, and no group playback: this moves playback, it does
  not synchronise two speakers.

## Versioning

Bump `PROTOCOL_VERSION` for any change to a field name, type or meaning. Never for an optional
addition an older peer can ignore. `MessageCodec.decode` rejects any version it does not know, and
the golden vectors must be regenerated in the same commit as an intentional change.
