# ArchiveTune Desktop (Windows)

A native Windows build of ArchiveTune in `:desktop`, sharing the data layer with the phone rather
than reimplementing it. This document covers **milestones 1–2 and the search/queue part of
milestone 4**: the module, the player, the window/tray lifecycle, YouTube stream resolution,
searching, and the queue. Design authority is
[`superpowers/specs/2026-12-03-desktop-app-design.md`](superpowers/specs/2026-12-03-desktop-app-design.md).

## Run it

Prerequisites:

- **JDK 21.** The Gradle wrapper is 9.6.1.
- **64-bit VLC 3.x**, installed in the standard location (`C:\Program Files\VideoLAN\VLC`). The app
  looks for VLC through vlcj's own discovery; a portable copy on another drive is not found yet.
- **The Android SDK.** `:desktop` does not depend on it, but Gradle configures every module in this
  repository, so `:app`'s plugin must resolve before any task runs — including `:desktop:run`.

```bash
./gradlew :desktop:run
./gradlew :desktop:test
```

## What works today

- A 1280×800 window (minimum 900×600) that resizes to any aspect ratio.
- **Search YouTube Music.** Type a query and press Enter or the button. Results are songs only;
  clicking one makes the whole result list the queue, so Next and Previous have somewhere to go.
  A corrected query supersedes the request already in flight, and a failure names the reason and
  offers a retry instead of leaving a spinner turning forever.
- Open local audio files, then play/pause, skip forward/back, and seek with a transport clock.
- **Play a YouTube video id.** It is resolved to an audio URL through `:core`'s InnerTube client
  and played by libvlc. A failure is shown under the artist line in the window, in words that name
  the video, rather than swallowed.
- **A queue you can see.** A second tab lists everything queued, marks where playback is, and plays
  from any row. It is the same list the engine walks — one entry point sets both — so the tab cannot
  drift from what Next will actually play.
- **Volume.** A slider with a mute toggle and a speaker glyph that changes with the level. libvlc
  answers `-1` (or refuses to change) on a machine with no audio output, so the level the user sets
  is what the slider shows; otherwise it would spring back after every drag.
- **Artwork.** Covers come from the `thumbnail` already carried on the wire's `TrackRef`, through
  Coil 3 with an explicit OkHttp fetcher. A track with no cover gets a drawn note glyph, so a
  missing image looks deliberate instead of like a broken row.
- The now-playing bar is pinned to the bottom, so the transport never moves when results arrive.
- The colour scheme is generated from the same seed as the phone (`#ED5564`, `TonalSpot`) through
  the same library, so the desktop is on-brand rather than Material 3 default purple.
- Minimising hides the window instead of sending it to the taskbar, so playback continues out of
  the way. The tray menu is the way back and carries Show / Play-Pause / Next / Previous / Quit.
- Closing hides to the tray **only when a tray exists**; otherwise it quits. Hiding with nowhere to
  hide would leave a process with no window and no icon.
- A machine without VLC gets a sentence naming VLC and what to install, not a stack trace.

## Stream resolution, and the one thing that makes it work

Resolution is `YouTube.player(...)` → pick a format → `NewPipeUtils.getStreamUrl(...)`, all from
`:core`, which is a plain `kotlin("jvm")` module and therefore cannot reference `android.*` at all.

**`YouTube.visitorData` must be set before the first player call.** This is not optional plumbing:
a bare JVM process has no visitor data, and YouTube answers *"Sign in to confirm you're not a bot"*
for almost every video. Measured: 1 of 6 videos resolved without it, 6 of 6 with it.

The clients are `VISIONOS` then `ANDROID_VR_1_65_10`, in that order, because they expose different
format sets and one can be refused where the other is not. **`WEB_REMIX`, `WEB`, `MWEB` and
`MOBILE` are deliberately absent**: they require a BotGuard PO token, which this fork mints inside
an Android WebView (`app/.../utils/potoken/BotGuardTokenGenerator.kt`) and which has no JVM
equivalent. They would only add latency before the same failure.

Two consequences worth knowing:

- **A track takes a network round trip before audio starts.** Measured at ~8.5 s on a cold process
  for the first track, faster afterwards because the visitor data and the URL cache are warm. The
  transport therefore shows the requested track while `playing` is still false; that is expected,
  not a stuck player.
- **Resolved URLs are IP-bound.** The `googlevideo` URL carries the requesting machine's address,
  so a URL resolved on the desktop cannot be handed to the phone, and vice versa. Cross-device
  "play on" has to resolve on the device that plays.

Cached URLs are discarded 60 s before they expire, and a stream with no expiry (a live stream) is
never treated as fresh, so an expired URL is re-resolved rather than handed to VLC to produce
silence or a 403 mid-track.

## What does not exist yet

| Missing | Consequence today |
|---|---|
| Browsing beyond search (home, library, album, artist, playlist) | Search works, but there is no home feed or library, and an album/artist row in the results opens nothing. |
| Devices-sync peer on real hardware | The desktop advertises, accepts and hands off (`DesktopDeviceSync`), but no transfer has been run between a real phone and a real PC yet. |
| Player surface (milestone 5) | No full-screen now-playing view, lyrics or mini-player; the mirrored UI is partial. |
| YouTube login | Anonymous playback only. Nothing is signed in, so an age-restricted or private video fails with the message the resolver produces. |

**Packaging**: `:desktop:packageMsi` writes
`desktop/build/compose/binaries/main/msi/ArchiveTune-<version>.msi`. It carries the app image,
which includes libvlc, so no separate VLC install is needed. The version comes from
`baseVersionName` in `app/build.gradle.kts`, or from `VERSION_NAME_OVERRIDE` when a CI build
stamps one, and the fixed `upgradeUuid` makes a newer MSI replace the installed copy in place
instead of sitting beside it. WiX Toolset 3.14 must be installed locally.
`.github/workflows/desktop.yml` builds only `:desktop:createDistributable` — the app image, not
the installer - so the MSI is packaged and attached to a release by hand.
`:desktop:verifyMsiInstall` re-installs the packaged MSI into a scratch directory and fails when
its jar is not the build just compiled.

## Verification status

Milestone 1 is not "done" because it compiles. This is what was actually run, and what was not.

**Verified**

| Behaviour | How |
|---|---|
| Window opens at 1280×800 | Launched `:desktop:run`; `MainWindowTitle == "ArchiveTune"`, rect 1280×800 |
| Layout at default, minimum and extreme aspect ratios | Rendered off-screen at 1280×800, 900×600 and 1600×620; images inspected, not just asserted non-empty |
| Playback actually plays | 8 integration tests against **real libvlc**: position advances, pause/resume takes effect, skip bounds at both ends, a 1.2 s start offset is honoured |
| Transfer offset is not silently dropped | Same suite — libvlc ignores `setTime` before playback starts, so the seek is polled, and the test proves the offset lands |
| Minimise leaves the taskbar | Win32: `IsWindowVisible` was `True` before `SW_MINIMIZE`, `False` after. A merely-minimised window keeps `WS_VISIBLE`, so this can only pass because the listener hid it |
| Missing VLC is explained | 5 tests, including that a throwing discovery never leaks its exception text to the user |
| Tray icon is visible | Rendered and pixel-checked at 32px and 16px (opacity and ≥2 colours, so a flat blob fails) |
| Packaging | `:desktop:packageMsi` builds an MSI that bundles libvlc; the installer is ~189 MB and its product version follows `baseVersionName` (16.3.1 at this writing) |
| A real video id resolves to a playable URL | `LiveResolutionTest`, network-gated: real InnerTube call, real `googlevideo` URL |
| A real video id actually plays | `LivePlaybackTest`, network-gated: real libvlc, position advances, ~8.5 s cold start |
| A token-gated client cannot poison format choice | `AudioFormatPickerTest`: a list where every url is null yields null, so the resolver tries the next client instead of failing on the first |
| A slow resolution cannot play over a newer one | `LatestRequestTest` plus the guard in `VlcPlayerControl` |
| Search returns real songs from the live service | `LiveSearchTest`, network-gated: real query, non-empty tracks with ids and titles. Measured 34.8 s on a cold process, most of it the visitor-data round trip |
| Results, empty and error states lay out at 900×600 | Off-screen renders in both light and dark schemes, images inspected |
| The scheme is the phone's scheme | Rendered dark PNG confirms the `#ED5564`-derived palette, not Material 3 default purple |
| A corrected query wins over the one in flight | `BrowseControllerTest`: an abandoned request answering late cannot overwrite newer results |
| Cover art really decodes and paints | `TrackArtworkTest`: a loopback HTTP server serves a magenta PNG through the same OkHttp fetcher `Main` registers, and the centre pixel is sampled on each render until it turns magenta. A `file:` probe failed first — Coil's JVM core has no file fetcher — which is why the test uses HTTP, the real path |
| The volume slider cannot spring back | `VlcPlayerControlTest` against real libvlc: a level that is set is the level read back, and out-of-range input clamps. This session has no audio output, so the engine-reported value is not usable — the test pins the contract the slider depends on |
| The queue tab lays out at 900×600 | `DesktopAppRenderTest` renders 12 queued rows with the current-track marker; image inspected |
| Packaging and bundled VLC | Built via `:desktop:packageMsi`; a 16.3.1 MSI installed over 16.3.0 with no uninstall step, leaving one registry entry — icon embedded, `upgradeUuid` unchanged |

The network tests are skipped, not failed, without the flag — a missing network is an environment
fact. To run them:

```bash
./gradlew :desktop:test -DARCHIVETUNE_NETWORK_TESTS=1
```

`ARCHIVETUNE_TEST_VIDEO_ID` overrides the default video. `-D` rather than a shell variable on
purpose: a long-lived Gradle daemon keeps the environment it was started with, so a shell variable
set afterwards never reaches the test worker. The build forwards the property explicitly.

**Not verified — run these by hand before trusting them**

1. **The close button.** Minimising was verified at the Win32 level; *closing* to the tray was not.
   Close the window and confirm the process survives, the tray icon remains, and Show brings it
   back at normal size rather than minimised.
2. **The tray menu itself.** `Tray` constructed without throwing and the icon draws, but no menu
   item has been clicked. Check that Play/Pause flips with playback state and that Quit exits.
3. **The tray icon in the real tray.** Pixel checks prove it renders; they do not prove Windows
   shows it at a legible size against your taskbar theme.
4. **Resizing by dragging.** Layout was rendered at three sizes; a live drag was not performed.
5. **A bundled-VLC image can run without an installed VLC.** The packaged MSI carries libvlc but I have
   only tested with the system install present so far; extract a portable VLC, set the property
   in the Gradle build to point at it, and verify playback from within that isolated directory.

## Search, and why the result list is the queue

Search runs `YouTube.search(query, SearchFilter.FILTER_SONG)` through the same `:core` client and
the same visitor-data gate as resolution (`ensureVisitorDataOnce`). That sharing is deliberate: a
search warms the session playback is about to use, and a JVM with no visitor data is what YouTube
treats as suspicious in the first place.

`toSongQueue()` keeps only `SongItem`s. Albums, artists and playlists are containers — queueing one
would hand the player a browse id and ask it to resolve that as a video id, which fails with a
confusing message in place of opening the album.

`BrowseController` owns ordering: one request at a time, a changed query cancels the request in
flight, and a late answer from the abandoned request is dropped. Pressing Enter twice on unchanged
text is a no-op rather than a second round trip.

| File | Responsibility |
|---|---|
| `browse/SearchRepository.kt` | `YouTube.search` behind `SongSearch`, visitor-data gate, page → tracks |
| `browse/SongQueue.kt` | Pure: `List<YTItem>` → `List<TrackRef>`, seconds → milliseconds |
| `browse/BrowseController.kt` | Search state machine: one request, last query wins, failures as messages |
| `ui/DesktopApp.kt` | The shell: search bar, results, pinned transport |
| `ui/SearchPane.kt` | Search field (Enter submits) and the result list |
| `ui/ArchiveTuneTheme.kt` | The phone's scheme from the phone's seed |

## Why VLCJ

- It is the only maintained Java binding that demuxes the DASH/HLS streams the extractors produce
  without reimplementing a demuxer.
- `vlcj` is GPL-3.0, the same licence as this project.
- Pinned to **4.12.1**: 5.0.0 is still a milestone. `vlcj-natives` is pulled transitively at
  4.12.0 — there is no 4.12.1 release of it, so declaring it explicitly fails to resolve.

## How the module is put together

- `:desktop` is a plain `kotlin("jvm")` module with Compose Multiplatform 1.13.0. It is
  **outside the Android flavour matrix** and `:app` never depends on it.
- The player contract is `PlayerControl`, which lives in **`:devicesync`**, not here. The phone and
  the desktop implement one interface, so a wrong command mapping is wrong identically on both
  instead of drifting.
- `VlcPlayerControl` keeps the queue in Kotlin rather than in libvlc's media list, because
  `currentState()` has to report `index` and `queueLength` in the wire's terms.
- `DesktopDeviceSync` mirrors the phone's manager: one mDNS advertisement per usable IPv4
  interface (JmDNS, since Windows has no `NsdManager`), one listener, and one outgoing session that
  stays open after a handoff so the transport can keep driving the peer. One instance per
  interface matters on a typical Windows machine, where a VPN, Tailscale or Wi-Fi Direct adapter
  otherwise wins the interface race and the phone is advertised on a network nobody shares. While that session is active the window shows the peer's
  state and queue; selecting *This computer* in **Play on** sends `pull` and becomes the player
  again.
- `DesktopApp` is a pure function of `DeviceState`; `Main` owns the polling. That split is what
  makes the UI renderable off-screen, which is how the layout was checked without a display.

A few constraints worth knowing before editing:

- **`:core` is a git submodule (vossgraves/core), consumed but not modified.** Everything in it is
  JVM-usable by construction because it cannot reference `android.*`. Visitor data goes in through
  its public `YouTube.visitorData` setter, so no submodule change was needed. If one is ever
  needed, commit and push inside the submodule first, then pin the gitlink.
- **`ImageBitmap(w, h)` throws outside a running Compose scene** ("No Compose UI graphics
  implementation is registered"). That is why the tray icon is a `DrawScope` extension rather than
  a bitmap — a bitmap icon would have been both untestable and fragile at startup.
- **`ImageComposeScene` does not implement `AutoCloseable`**, so `use { }` does not apply; close it
  in a `finally`.
- **Writing `video/*` inside a KDoc closes the comment early.** The `*/` is a terminator wherever it
  appears; the format picker's comments were reworded after the compiler reported an unclosed
  comment at end of file.

Stream resolution lives in `desktop/.../stream/`:

| File | Responsibility |
|---|---|
| `StreamResolver.kt` | `StreamResolver`, `ResolvedStream`, `StreamResolveException`, `isFresh`, `DESKTOP_CLIENTS` |
| `InnerTubeStreamResolver.kt` | Visitor data bootstrap, client order, expiry-aware cache |
| `AudioFormatPicker.kt` | Pure: playable-and-audio, original track, audio-only, bitrate |
| `LatestRequest.kt` | Pure: newest request wins |

`VlcPlayerControl` takes an optional `StreamResolver`. When it is null every id is played directly,
which is how the local-file tests keep working unchanged; `isDirectMedia` decides per track whether
an id is a path/URL or a video id.
