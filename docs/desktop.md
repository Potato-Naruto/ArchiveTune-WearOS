# ArchiveTune Desktop (Windows)

A native Windows build of ArchiveTune in `:desktop`, sharing the data layer with the phone rather
than reimplementing it. This document covers **milestone 1** only: the module, the player, and the
window/tray lifecycle. Design authority is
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
- Open local audio files, then play/pause, skip forward/back, and seek with a transport clock.
- Minimising hides the window instead of sending it to the taskbar, so playback continues out of
  the way. The tray menu is the way back and carries Show / Play-Pause / Next / Previous / Quit.
- Closing hides to the tray **only when a tray exists**; otherwise it quits. Hiding with nowhere to
  hide would leave a process with no window and no icon.
- A machine without VLC gets a sentence naming VLC and what to install, not a stack trace.

## What does not exist yet

| Missing | Consequence today |
|---|---|
| Browsing UI (home, search, library, album, artist, playlist) | The app makes **no network calls at all**. |
| Stream resolution | Playback is **local files only**. A YouTube id cannot be turned into audio yet. |
| Devices-sync peer | The phone cannot "play on" the desktop. `:devicesync` is linked and the player implements the shared `PlayerControl`, but nothing speaks the protocol over the network. |
| Packaging | No `jpackage` task, no MSI/EXE. `--type app-image` works on this machine; MSI/EXE needs WiX Toolset 3.14, which is not installed. |
| Mobile-matching look | Material 3 defaults only. The mirrored UI is milestone 4–5. |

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

**Not verified — run these by hand before trusting them**

1. **The close button.** Minimising was verified at the Win32 level; *closing* to the tray was not.
   Close the window and confirm the process survives, the tray icon remains, and Show brings it
   back at normal size rather than minimised.
2. **The tray menu itself.** `Tray` constructed without throwing and the icon draws, but no menu
   item has been clicked. Check that Play/Pause flips with playback state and that Quit exits.
3. **The tray icon in the real tray.** Pixel checks prove it renders; they do not prove Windows
   shows it at a legible size against your taskbar theme.
4. **Resizing by dragging.** Layout was rendered at three sizes; a live drag was not performed.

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
- `DesktopApp` is a pure function of `DeviceState`; `Main` owns the polling. That split is what
  makes the UI renderable off-screen, which is how the layout was checked without a display.

Two constraints worth knowing before editing:

- **`ImageBitmap(w, h)` throws outside a running Compose scene** ("No Compose UI graphics
  implementation is registered"). That is why the tray icon is a `DrawScope` extension rather than
  a bitmap — a bitmap icon would have been both untestable and fragile at startup.
- **`ImageComposeScene` does not implement `AutoCloseable`**, so `use { }` does not apply; close it
  in a `finally`.
