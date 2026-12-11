# Devices sync — "Play on"

Move playback from this phone to another ArchiveTune install on the same Wi-Fi, and keep driving it
from the phone. The phone stays the remote; the other device makes the sound.

Entry point: **player → overflow menu → Play on**. The wire contract is in
[`superpowers/specs/2026-12-03-devices-sync-protocol.md`](superpowers/specs/2026-12-03-devices-sync-protocol.md).

## What exists today

| Piece | Where | State |
|---|---|---|
| Protocol, identity, handshake, session | `:devicesync` (pure JVM) | Implemented, unit-tested |
| Playback seam and sink | `devicesync/.../session/` | Implemented, unit-tested; shared by phone and desktop |
| Android adapter, picker UI and peer mirror | `app/.../devicesync/`, `app/.../ui/devicesync/` | Implemented, compiles, logic unit-tested |
| Desktop peer | `:desktop/.../devices/` | Implemented: advertises, accepts, hands off, drives the peer and switches back; JVM-tested |
| Cross-device pairing on real hardware | — | **Not verified** — checklist below |

## How the phone side is put together

- **`DeviceSyncManager`** — one process-lifetime singleton owning the mDNS advertisement, the TCP
  listener, the accepted sessions, and the single outgoing session used after a transfer. It is
  deliberately **not** a foreground service of its own — the playback service already exists and
  a second one would need its own foreground type and notification. Instead it binds
  `MusicService` itself whenever the app is in the background (`onAppBackgrounded`), because
  `MainActivity.onStop` disposes the activity's `PlayerConnection` and clears
  `PlayerConnectionHolder`: without that fallback a session outliving the screen had no player,
  so heartbeats stopped and a peer's pause or skip landed on nothing. `onAppForegrounded`
  releases the extra binding again, and `onAppDestroyed` keeps it only while a session is open.
- **`PlayerControl` / `PlayerConnectionControl`** — Media3-free seam so the command mapping is
  testable on a plain JVM. The interface lives in `:devicesync` so the desktop implements the same
  contract rather than a second one that drifts; the Media3 adapter is the untested-at-unit-level
  half.
- **`ControlPlaybackSink`** — maps `transfer`/`cmd` onto `PlayerControl`. Sequencing lives one layer
  up in `DeviceSession`, so nothing here is clever about ordering. It was `AndroidPlaybackSink`
  before the move into `:devicesync`: nothing about it was ever Android-specific.
- **`PlayerConnectionHolder`** — the live `PlayerConnection`, published by `MainActivity` when the
  service binds and cleared before it is disposed. `ImmersivePlayerRepository` is
  `@ViewModelScoped`, so a singleton cannot inject it (Dagger rejects the scope edge outright);
  this one-reference holder is the narrow seam instead. Publishing here rather than from the
  immersive player view model is deliberate: that view model only binds when the immersive player
  screen is composed, which is false in Apple Music interface style.
- **`AndroidDeviceIdentityStore`** — Ed25519 seed wrapped by an AES-GCM Android Keystore key;
  ciphertext in preferences. See the spec for why signing is done by BouncyCastle.
- **`KeystorePeerStore`** — pinned peers and the failed-approval counter, plain JSON in app-private
  preferences. A pinned public key is public; the one secret is the seed, and it is elsewhere.
- **`NsdDiscovery`** — registration and browsing for `_archivetune._tcp.`. Two Android constraints
  shape it: `NsdManager.resolveService` allows exactly one resolve in flight (so resolves are
  queued and drained one at a time), and TXT attributes are only reliable on a resolved service
  from API 34 up (so the device id is also encoded in the service name, `archivetune-<id8>`).
  A failed resolve is retried three times, 1.5 s apart, before the service is dropped: Android
  stops answering for a service after a resolve failure until the peer re-announces, so a single
  failure used to hide a paired computer for the rest of the session — it showed up as an
  untappable *Offline* row, which reads as "this phone cannot play on that computer". Once the
  retries are exhausted the picker is told, rather than staying silently short one device.
- **`remoteState` / `remoteQueue` / `activeDeviceId`** — while the phone is the controller, the
  controller loop's `state` and chunked queue snapshots are published as flows, so the picker shows
  what the other device is actually playing instead of this phone's paused queue. The desktop keeps
  the same three flows for the same reason; before this the mirror only existed in one direction.
- **UI** — `PlayOnSheetHost` (the picker) is opened from the player menu. It renders the peer's
  now-playing track, its mirror of the queue (tapping a row sends `play_index`) and local
  pause/play/skip buttons while a peer is the player. `DeviceSyncDialogs` is
  hosted at the **root of `MainActivity`'s composition**, not inside the picker: a peer pushing
  playback to this phone has no idea which screen we are on, so an approval prompt buried in the
  menu would only appear in the one case where we already have our own picker open.
- **`syncLog`** — the stages this phone went through (listen port, discovery, resolve, found/lost,
  incoming connection, connect, handshake, transfer ack, session end), bounded to 80 lines and
  shown collapsed at the bottom of the picker, newest first, with Copy. It exists because a failed
  hand-off left no trace without logcat, and the single error line the picker shows does not say
  *which* stage stopped: "unreachable" and "auth_failed" look the same to someone holding a phone.
  The same lines still go to Timber under the `DeviceSync` tag; the list is process-lifetime only.
- **A fixed desktop port** — the desktop listens on 41234 (`LISTEN_PORT` in
  `DesktopDeviceSync`), chosen below Windows' dynamic range so an outbound connection cannot hold
  it first. It used to bind port 0, which gave every launch a new endpoint: the phone then dialled
  a port the app had itself already replaced, and since Android's mDNS cache can report the
  *previous* run's port after the current one, the retry could never succeed. A fixed port makes
  the endpoint the phone stored still correct next time. Only a process already holding 41234 — a
  second copy of the desktop app — moves us onto a random port, and the picker says so, because
  that is the case where the phone will be left dialling the old address.
- **Endpoints, not one address** — every endpoint a peer advertises is remembered for the session
  and a silent timeout moves on to the next candidate, which is the safety net for that fallback
  port or a cached advertisement. The current endpoint is tried first, only the last attempt spends
  the full timeout (Windows drops a SYN aimed at a closed port instead of refusing it, so a dead
  endpoint always costs a whole one), and a refusal is not retried.

`DeviceSyncDialogs` also starts discovery the first time `MainActivity` composes, so the phone is
advertising before anyone opens the picker. It never stops: the phone must keep advertising and
accepting connections so the *other* device can list it and hand playback over while this device's
picker is closed. Starting only when the picker opened made the phone invisible on the desktop
until someone happened to open that sheet.

**Android 17 local-network permission.** This app targets API 37, where every LAN operation —
`NsdManager` registration and browsing, the sync listener, and the sockets the handshake uses — is
blocked by the network stack until `ACCESS_LOCAL_NETWORK` is granted. The failure is silent on the
wire: a phone with no grant simply never advertises, so the desktop shows an empty device list.
`StartDeviceSync` requests the permission at the activity root and again from the picker, and
`DeviceSyncManager.start` refuses to run without it (reporting `devices_local_network_needed`) so a
caller cannot bypass the check. Below API 37 the permission does not exist and LAN access comes
with `INTERNET`, so it is neither checked nor requested there.

## Manual verification checklist (needs two real devices)

Nothing below has been run. Both ends now speak the protocol — the phone through `DeviceSyncManager`
and the desktop through `DesktopDeviceSync` — so the cross-device steps are executable, but they
still need two real devices on one network. The Android-only half that can be checked on one phone
is marked **[one phone]**.

1. **Sign-in and discovery [one phone]** — on Android 17 the first launch asks for nearby devices
   access; granting it is enough for the phone to advertise. Signed into the app, open Play on: the list shows
   *This device* and the "no other devices" line (or, with a second install on the same account, that
   device within a few seconds). Signed out: "Sign in to pair devices" instead of a broken list.
2. **Picker ordering [one phone]** — this device first, then paired peers alphabetically, then
   unpaired peers; a paired device that is not advertising appears as *Offline* and cannot be tapped.
3. **First transfer, approval direction** — on the phone: Play on → the other device. The other
   device shows a dialog titled "Allow <phone> to control playback?" with a six-digit code (grouped
   three and three) and Allow / Deny. Denying leaves the phone playing and shows a message. Allowing
   starts the song on that device, and only then does the phone go silent.
4. **First transfer, code-entry direction** — started from the other device: the phone shows "Enter
   the code shown on <device>", the Allow button stays disabled until six digits are typed, and the
   dialog disappears on submit.
5. **Failure is visible, not silent** — with the other device's process killed, choosing it fails with
   a message and the phone keeps playing. Nothing is half-applied.
6. **Pinned thereafter** — a second transfer to the same device shows no code prompt in either
   direction, and works after killing and relaunching both apps.
7. **Exactly one device makes sound** — during and after a transfer, there is no window where both are
   audible on the same song.
8. **Wrong code is rejected** — type five digits of the code correctly and one wrong: the transfer is
   refused with a message. Repeat five times: further attempts are refused until the peer is
   forgotten.
9. **Handle rename does not lock you out** — after a successful pair, change the account handle; the
   paired device still connects (the tag changed, but the key is pinned).
10. **Rotation during a prompt** — rotate while an approval dialog is up: the dialog survives.
11. **Reclaim** — selecting *This device* in the picker ends the remote session and playback stops on
    the other device.
12. **Remote transport** — the phone's pause / play / next / previous / seek act on the other device
    while it is the one playing.
13. **Mirror in both directions** — while the desktop is the player, reopening Play on shows
    "Playing on <desktop>", that device's current track, its queue, and pause/play/skip which act on
    the desktop. Both screens hold the same list the instant playback moves, because the sender
    seeds its mirror with the queue it just handed over instead of waiting for the peer's first
    heartbeat. From then on the list is the player's: an add, a removal or a skip changes its shape
    and is published on the next beat (1 s), a pure reorder within five, and the position frame
    that drives the progress bar goes out on every beat.
    Tapping a mirrored queue row plays that row on the desktop, not on the phone.
14. **An edit reaches the player** — with the desktop playing and the phone controlling, add a
    track to the phone's own queue (or remove one) and reorder a row: within a heartbeat the
    desktop's queue is the phone's list, still playing the same track at the same position. The
    reverse direction works the same way. Removing the *playing* row on the controller leaves the
    player on the top of the new list instead of silently skipping. The controller starts from the
    list it just handed over, so an edit made in the first second after the switch counts as an
    edit too rather than being mistaken for the initial state.

## Limitations, stated plainly

- **The phone answers while its process is alive.** Two things keep the background half working.
  The manager holds its own player binding while the app is not in the foreground, so a session
  that outlives the screen keeps reading the player (state frames, pause, skip, seek, queue
  edits) instead of going silent when `MainActivity` disposes its connection. And any live
  session — in either direction, not only when the peer is playing — keeps the phone's player
  service in the foreground (`holdSyncSession`), so the process is not killed while the screen is
  off. The hold is released when the last session ends or the phone is the player again. A
  force-stopped or swiped-away app still cannot be reached — reopening it is the only wake-up
  path.
- **The desktop answers only while its process is alive.** Same rule as the phone: closing
  ArchiveTune to the tray keeps the peer up, quitting it does not.
- **A queue of local files cannot be handed off.** `TrackRef.id` is either a YouTube id, an
  `https://` URL or a path on one machine. The path case is refused before connecting, because the
  other device cannot read it; the desktop's video ids are always handoffable.
- **The other device must accept an inbound connection.** The sender dials the peer's advertised
  port, so a desktop whose firewall blocks ArchiveTune (or whose network profile is Public with no
  rule for it) refuses every transfer *to* it, while a transfer *from* it still works. The two cases
  read differently on purpose: "did not answer" is dropped packets, "refused the connection" is an
  app that is not listening — a stale advertisement from a closed process, or two copies of the
  desktop app running at once, each advertising the same device id on its own port.
  Windows keys the permit to the *program path*, so a build run from a dev image stays blocked even
  when an installed copy of ArchiveTune is already allowed; the rule has to name the exe that is
  actually running.
- **LAN only, no TLS.** Track metadata is visible to anyone sniffing the network, and mDNS advertises
  the service. Devices on another account are filtered out of the UI, not hidden from the network.
- **A pick made while the other device is playing continues on that device.** Tapping a search
  result, a playlist row or "play all" on the device that is *not* making sound sends the new queue
  as a `play_queue` command (`cmd.queue` + `cmd.index`); the player adopts the list and starts the
  chosen entry, and the tapping device stays the controller. Taking playback back is now only for
  what the peer cannot play — a queue of local files — or when the command cannot be written, so a
  click is never a no-op. A peer that predates the action answers `unknown action` and the session
  survives, which is why the field is optional and `PROTOCOL_VERSION` is unchanged.
  The phone does the same in reverse through `DevicePlayRouter`, the seam `MusicService.playQueue`
  consults before it loads anything: while a peer holds playback, a queue is resolved off the UI
  thread and sent there instead. Three cases fall back to the phone's own player, because the tap
  has to produce sound either way — a track only this phone can open (`isLocalOnlyId`), a queue
  that resolves to nothing sendable, or a write that fails. Applying a peer's queue always calls
  `playQueueLocally`, which skips the seam, so a list the peer sent is never bounced back.
- **The header says where a click will play.** The chip in the desktop's top bar reads `Playing on
  <device>` while a peer holds playback, `Playing here` once another device is known, and `Play on`
  before that; it is derived from the same facts the routing uses (`playOnIndicator`) and clicking
  it opens the picker.
- **A queue edit is propagated, not merged.** Adding, removing or reordering on the device that is
  not playing replaces the player's queue wholesale (`queue_set`, a `state` frame with the flag
  set), and the player keeps the track it is on when the edit left that track in the list, at its
  current position. A *different* current track on the editing device is not pushed: that is
  someone starting a song there, not an edit. Two edits racing on both devices are last-writer
  wins, and nothing tracks which device owns which row.
  On the phone the edit leaves through the same `DevicePlayRouter` seam a pick does
  (`insertUserQueued` consults it before touching the local player): "play next" inserts behind the
  mirrored current row and "add to queue" appends, then the whole list goes out as `queue_set`.
  A routed edit is applied to the phone's own paused queue as well, because that list is what its
  Queue screen reads: a peer-only edit used to leave the screen showing a row the peer had already
  dropped, with a count that disagreed with what was playing. An edit carrying a local file, or one
  whose write fails, is likewise applied here instead of disappearing, and a peer that predates the
  flag simply ignores it.
  Removals and drag-reorders take the same road: the queue surfaces call
  `MusicService.removeQueueItem`/`moveQueueItem` instead of the raw player (the undo snackbar still
  restores locally), a removal drops the
  named rows by id, and a move anchors on the row that ends up behind the dragged one — so an index
  taken from a mirror a heartbeat behind cannot delete or move the wrong song. An edit the mirror
  does not contain is a no-op rather than a resend.
- **The mirror can be refreshed by hand.** While a peer holds playback the desktop's Play on dialog
  offers "Re-sync queue": it sends `sync_queue`, and the player answers with its current queue as a
  `queue_set` snapshot. The player changes nothing; the controller rebuilds its mirror. The reply
  carries the same counter as the player's heartbeat, because the controller's assembler rebuilds
  one list per version and a repeated version would merge two.
- **One remote at a time.** Starting a second transfer replaces the first session.
- **Account filter needs a Google sign-in.** The group tag is derived from the account handle or
  email, so a build signed out of the account (or not using Google login) cannot pair and says so.

## Tests that back this

- `:devicesync:test` — framing and golden vectors, canonical JSON, unknown type/version rejection,
  Ed25519 identity, group tags, pairing-code MAC/verify, and 9 adversarial handshake cases (wrong
  code, expiry, attempt cap, tampered MAC, wrong account, replay), plus transfer ack ordering
  (including a stale heartbeat `state` arriving before the ack, which must not be mistaken for it)
  and command mapping. Also `ControlPlaybackSinkTest` (moved here from `:app`): pause/resume/skip/seek
  mapping and whole-queue transfer, so both platforms are held to one mapping. `DeviceSessionTest`
  covers how a `queue_set` is applied: the current track and its position survive an edit around it,
  a chunked edit is applied once and whole, an empty edit never silences the player, a plain
  heartbeat snapshot is ignored by the player, and a `sync_queue` request is answered with the
  player's own list.
- `:desktop:test` — `DesktopDeviceSyncTest` drives the receiving half over a real loopback socket
  (handshake, approval, transfer, ack), and drives the *controlling* half end to end: a queue edit
  made in the desktop's own player reaches the peer's player with its current track and index, and
  a pick the peer does not have arrives as a queue the peer starts on. The edit case is the one
  that caught the first-tick edit being dropped.
- `app/src/test/.../ui/devicesync/PlayOnStateTest` — picker ordering, offline entries, code grouping
- `app/src/test/.../devicesync/TrackRefMappingTest` — queue item → `TrackRef` (artist, seconds to
  millis, measured duration winning), the local-id guard the reverse routing refuses on
  and completeness.
- `app/src/test/.../devicesync/QueueEditTest` — where a routed edit lands in the mirrored list:
  `play next` behind the current row, `add to queue` at the end, an index the mirror has outgrown
  clamped instead of throwing, a removal that drops only the rows it names, and a move anchored on
  the row that ends up behind the dragged one.
- `:desktop:test` — picker ordering (`DeviceChoicesTest`), mDNS TXT mapping (`DeviceDiscoveryTest`),
  and the local-file refusal (`HandoffGuardTest`). `VlcPlayerControlTest` covers the player half,
  including that a queue becomes handoffable once it is playing.

What cannot be unit-tested here: `NsdManager`, the Android Keystore wrapping, and the actual socket
path — those are exercised by the checklist, not by JVM tests.
