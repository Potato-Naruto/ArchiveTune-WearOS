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
| Android adapter and picker UI | `app/.../devicesync/`, `app/.../ui/devicesync/` | Implemented, compiles, logic unit-tested |
| Desktop peer | `:desktop` | Window and local playback exist; **no sync peer yet** — see [desktop.md](desktop.md) |
| Cross-device pairing on real hardware | — | **Not verified** — checklist below |

## How the phone side is put together

- **`DeviceSyncManager`** — one process-lifetime singleton owning the mDNS advertisement, the TCP
  listener, the accepted sessions, and the single outgoing session used after a transfer. It is
  deliberately **not** a foreground service: the feature only means anything while someone is
  looking at the app, and a sync service would need its own foreground type and notification. The
  honest consequence is documented under Limitations.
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
- **UI** — `PlayOnSheetHost` (the picker) is opened from the player menu. `DeviceSyncDialogs` is
  hosted at the **root of `MainActivity`'s composition**, not inside the picker: a peer pushing
  playback to this phone has no idea which screen we are on, so an approval prompt buried in the
  menu would only appear in the one case where we already have our own picker open.

Discovery starts the first time the picker is opened and then stays up. It does not stop on dismiss:
the phone must keep advertising and accepting connections so the *other* device can hand playback
over while this device's picker is closed.

## Manual verification checklist (needs two real devices)

Nothing below has been run. The desktop peer now launches and plays local files, but it has no sync
peer yet, so every cross-device step still needs two devices and a build that speaks the protocol on
both ends. The Android-only half that can be checked on one phone is marked **[one phone]**.

1. **Sign-in and discovery [one phone]** — signed into the app, open Play on: the list shows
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

## Limitations, stated plainly

- **The phone answers only while its process is alive.** No foreground service means a transfer to a
  killed or force-stopped app cannot arrive. Reopening the app fixes it; there is no wake-up path.
- **No desktop sync peer yet.** `:devicesync` is platform-neutral and `PLATFORM_WINDOWS` is already part
  of the protocol, and the `:desktop` module now exists (Compose Multiplatform 1.13.0 alongside
  Kotlin 2.4.0, see [desktop.md](desktop.md)). What it does not have is a `PlaybackSink` wired to
  the protocol, so the other half of every transfer is still untested. Desktop playback is local
  files only until stream resolution lands.
- **LAN only, no TLS.** Track metadata is visible to anyone sniffing the network, and mDNS advertises
  the service. Devices on another account are filtered out of the UI, not hidden from the network.
- **One remote at a time.** Starting a second transfer replaces the first session.
- **Account filter needs a Google sign-in.** The group tag is derived from the account handle or
  email, so a build signed out of the account (or not using Google login) cannot pair and says so.

## Tests that back this

- `:devicesync:test` — framing and golden vectors, canonical JSON, unknown type/version rejection,
  Ed25519 identity, group tags, pairing-code MAC/verify, and 9 adversarial handshake cases (wrong
  code, expiry, attempt cap, tampered MAC, wrong account, replay), plus transfer ack ordering and
  command mapping. Also `ControlPlaybackSinkTest` (moved here from `:app`): pause/resume/skip/seek
  mapping and whole-queue transfer, so both platforms are held to one mapping.
- `app/src/test/.../ui/devicesync/PlayOnStateTest` — picker ordering, offline entries, code grouping
  and completeness.

What cannot be unit-tested here: `NsdManager`, the Android Keystore wrapping, and the actual socket
path — those are exercised by the checklist, not by JVM tests.
