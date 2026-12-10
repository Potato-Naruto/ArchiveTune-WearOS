# ArchiveTune Desktop (Windows) — design

Status: **approved direction** (approach A: mirrored UI, shared data layer).
Target: Windows 10/11 x86-64. Near-identical look to the Android app, resizable to any aspect
ratio, background playback with tray + media keys, and a working `:devicesync` peer.

## Milestones

Ordered so that the riskiest unknown dies first and the unverified feature becomes verifiable
early.

| # | Milestone | Proves | Rough size |
|---|---|---|---|
| 0 | Toolchain spike | CMP 1.13.0 + Kotlin 2.4.0 + Gradle 9.6.1 + AGP 9.2.1 coexist | ½ day |
| 1 | Module + player core | A window plays an audio file, tray works | days |
| 2 | Stream resolution | YouTube audio resolves and plays on JVM | days |
| 3 | **Sync peer** | The 12-step checklist in `docs/devices-sync.md` becomes runnable | days |
| 4 | Browsing UI | home, library, search, album, artist, playlist | weeks |
| 5 | Player surface | player, queue, lyrics, mini-player | days |
| 6 | Packaging | installable Windows artifact | days |

Milestone 3 is the reason this project starts now rather than after the UI: it is the only way to
test the protocol that currently has 56 unit tests and zero real-world handshakes.

## Module layout

```
:desktop   kotlin("jvm") + org.jetbrains.compose
           -> :core          InnerTube metadata, MusicBackend, NewPipe page parser
           -> :devicesync    wire protocol, identity, handshake, session
           -> :lyrics:*      providers
           -> :spotifycore   catalog metadata
```

`:desktop` is **not** in the Android flavor matrix and does not depend on `:app`. `:app` keeps
owning Media3, Hilt, AndroidX Compose and the Android UI. Nothing in `:app` changes except where a
shared seam already exists.

## Reuse ledger

| Need | Reused from | Notes |
|---|---|---|
| Search, home, library, album, artist, playlist, charts | `:core` `MusicBackend` | interface already covers every browsing screen |
| Innertube request plumbing, auth state, PO tokens | `:core` `InnerTube`, `YouTube`, `MusicBackend` | pure JVM, zero `import android.` |
| Player page parsing | `:core` `pages/NewPipe.kt` (`NewPipeUtils`) | |
| Track/album/artist models | `:core` `innertube.models` | |
| Stream URL resolution (first tier) | innertubex 0.7.0 `innertubex-desktop` | publishes a `jvm`/`standard-jvm` variant, so `:desktop` resolves it; the "android only" note in `core/build.gradle.kts` is stale |
| Device pairing, handshake, transfer | `:devicesync` | already has `PLATFORM_WINDOWS` |
| Lyrics | `:lyrics:*` | pure JVM |
| Spotify catalog | `:spotifycore` | pure JVM |

Written new:

- Compose Desktop UI (a mirror, not a port — see below)
- VLCJ playback adapter behind the existing `PlaybackSink`/`PlayerControl` shape
- A desktop `StreamUrlExtractor` tier: innertubex's `desktop` variant first, NewPipeExtractor as
  the fallback, mirroring `:app`'s tier order
- JmDNS discovery adapter (the Android side uses `NsdManager`; `:devicesync` takes an interface)
- Tray icon and media-key handling

## Decisions and why

**Compose Multiplatform 1.13.0, not a KMP conversion of `:app`.** CMP 1.13.0 (2026-12-01) supports
Windows 10 x86-64 and JetBrains states the latest CMP tracks the latest Kotlin, so Kotlin 2.4.0 is
fine. Converting `:app` to KMP would mean expect/actual-ing Hilt, Media3, `NsdManager`, the Keystore
identity store and the whole flavor matrix — it would destabilise the app users install today to
save UI duplication. Rejected.

**The UI is mirrored, not shared.** `:app` is AndroidX Compose 1.12.0-beta02; CMP 1.13.0 is a
different artifact set. Shared UI is only possible after a KMP conversion, which is out of scope.
The cost is honest: every screen is written twice. The benefit is that neither app can break the
other's build.

**VLCJ 4.12.1 for playback.** Latest stable (5.0.0 is still milestone). It decodes the DASH/HLS
streams the extractor produces, without reimplementing a demuxer. Requires a VLC runtime: bundled
as `vlcj-natives` for the installer, or the system VLC for development.

**innertubex first, NewPipeExtractor as the fallback tier.** The comment in `core/build.gradle.kts`
claims innertubex publishes only `android` and `common` variants; that is **stale**. Version 0.7.0
(the pinned one) publishes `desktopApiElements-published` with `platform.type = jvm` and
`jvm.environment = standard-jvm`, so `:desktop` resolves it and gets the same first-tier extractor
the phone uses. `:app`'s `NewPipeStreamRepository` stays the model for the fallback tier, which
desktop will also need because the two platforms fail differently.

**`jpackage` for packaging.** Present on this machine (JDK 21.0.7). `--type app-image` works today;
`--type msi`/`exe` needs WiX Toolset 3.14, which is **not** installed. Ship a zipped app-image
first, MSI once WiX is available.

**No foreground service equivalent.** The desktop app is a normal window app with a tray icon; the
process stays alive while minimised to tray. That is the desktop analogue of the phone's
documented limitation and it is strictly better there — closing to tray keeps the sync peer
answerable, which the phone cannot do once its process dies.

## Player seam

`:devicesync` already talks to `PlaybackSink` and `PlayerControl`, both Media3-free. The desktop
implements the same interfaces over VLCJ. That means:

- `DeviceSession` (ack-before-pause, five action mappings) is reused unchanged and stays covered by
  its 11 existing tests.
- The desktop sink is testable on a plain JVM the same way `AndroidPlaybackSinkTest` is.
- If the mapping is wrong, it is wrong identically on both platforms — one bug, not two.

## Sync integration

- `DeviceSyncManager` logic (approvals, pending codes, outgoing session) is Android-shaped because
  of `NsdManager`. On desktop the equivalent is written against JmDNS, reusing `Handshake`,
  `DeviceSession`, `PeerStore` and `Identity` from `:devicesync`.
- Identity seed on desktop: file in `%APPDATA%\ArchiveTune\` with restrictive ACLs. The Android
  Keystore wrapper has no desktop equivalent; a DPAPI wrapper is the analogue and is a later
  hardening step, not a milestone-3 requirement.
- Group tag source on desktop: the same account handle/email the app derives, read from `:core`'s
  `AccountInfo` after cookie login.

## UI parity

Default window 16:10 (1280×800), freely resizable, minimum 900×600. M3 Expressive theme with the
same colour roles as the Android build. Navigation mirrors the phone: home / library / search, with
the player as an expandable bottom bar that opens a full-screen now-playing surface. Settings is a
desktop-appropriate list, not a port of the phone's nested screens.

Lyrics, queue and the mini-player follow the Android layout so the two apps read as one product.

## Non-goals for v1

- Downloads and offline mode
- Podcasts, video, canvas
- Listen Together (the LAN sync in `listentogether/` stays phone-only)
- Telegram, Deezer, Qobuz, Tidal, JioSaavn sources
- Wear
- Account switching beyond one signed-in account
- Auto-update

## Risks

| Risk | Mitigation |
|---|---|
| CMP 1.13.0 + Kotlin 2.4.0 + AGP 9.2.1 conflict in one build | Milestone 0 spike, before any real code |
| Desktop YouTube playback hits PO-token/throttling walls the phone avoids | **Measured 2026-12-03, resolved.** The wall was visitor data, not PO tokens: a bare JVM sends none and is refused. With `YouTube.visitorData` set, `VISIONOS` and `ANDROID_VR_1_65_10` resolve 6/6 tested videos. The PO-token clients are excluded, not worked around — this build cannot mint tokens (WebView-only), and does not need to. |
| VLC runtime bundling bloats the installer | Measure at milestone 6; system-VLC fallback for dev |
| Stream resolution differs enough that `:app`'s tier order is wrong on desktop | Keep the desktop extractor behind the same interface, so tiers stay swappable |
| Scope creep into the phone's full settings surface | Non-goals list above is the contract |

## Verification

- Milestone 0: `./gradlew :desktop:run` opens a window.
- Milestone 2: **done 2026-12-03.** A real track resolves and plays; the logged URL is a real
  `googlevideo` one, not a mock (`LiveResolutionTest`, `LivePlaybackTest`, both network-gated).
- Milestone 3: the `docs/devices-sync.md` checklist, run against a real phone on the same Wi-Fi.
- Milestone 4+: JVM unit tests for view models and formatting logic, matching the phone's
  `PlayOnStateTest` approach; UI checked by running it.
- Packaging: install the produced artifact on a clean Windows profile and launch it.

No claim of "works" is made for any milestone that has not been run.
