# ArchiveTune v16.3.3

Two things this build adds to the Windows app: the keyboard's play/pause key now works, and the
lyrics can be nudged when a provider's timing is off.

## Lyrics offset

- **Shift the timing by 2 seconds at a time** — the Lyrics tab has a `−2s` / `+2s` pair under the
  provider caption. The value is shown next to it (`0s`, `+2s`, `−4s`) and is highlighted once it is
  no longer zero.
- **The shift is applied to the provider's timestamps**, not to the player: the highlight moves,
  and clicking a line still seeks to where that line is highlighted.
- It steps up to ±20 seconds, which is past any real drift, and is remembered in `settings.json`
  (`lyrics_offset_ms`) so it survives a restart.

## Windows media keys

- **The keyboard's play/pause key toggles playback**, whether or not the window is focused — while
  it sits in the tray, while the desktop app is casting to the phone, and while the popout player is
  up. It goes through the same transport routing as the on-screen button, so the key pauses whatever
  is actually making sound.
- Registered with Windows (`RegisterHotKey`) rather than through the window, because a Java window
  never sees the hardware key. If another app already owns the key, the registration simply fails
  and the window's transport keeps working.

## Verified

- The desktop lyric chain was exercised against the live providers with the network tests on:
  LrcLib lookup, the Musixmatch token/subtitle path, the provider fall-through, and the free-text
  search all resolved a real track with timings.
- New unit coverage for the offset: the highlight moves both ways, and the buttons clamp at the
  limit.

## Known limitations

- **Only play/pause is bound.** The keyboard's previous/next-track keys are not, and the media
  overlay Windows shows for other players (title, cover, scrubber) is not published by this app.
- **YouLyPlus on the desktop** is still unusable: its published mirrors were answering with an
  upstream error at the time of this release. Provider fallback and search cover for it.
- **The offset is desktop-only.** The phone's lyric screens have no such control yet.

## Installing

| Platform | File |
|---|---|
| Phone | `ArchiveTune-phone-gms-universal-release.apk` (also `foss` in the workspace build) |
| Android TV | `app-gms-tv-universal-release.apk` |
| Windows | `ArchiveTune-16.3.3.msi` |

The phone updater takes `ArchiveTune-phone-gms-universal-release.apk` for this release. The APKs
are signed with the rotating release key, so they install over 16.3.2 without uninstalling.

## Technical

- Media keys: `desktop/.../player/WindowsMediaKeys.kt` maps `VK_MEDIA_PLAY_PAUSE` through JNA and
  reads the thread's message queue with `GetMessageW`; the callback is marshalled onto the AWT event
  thread and reads the current transport action from a holder refreshed every composition, so it
  cannot toggle the device that was playing when the key was registered.
- Offset: `shiftLyricsOffset` / `currentLineIndex(offsetMs)` in `desktop/.../lyrics/DesktopLyrics.kt`,
  drawn in `LyricsPane`, stored as `lyrics_offset_ms` in `DesktopSettings`.
- The phone APK carries only the version bump; nothing on the Android side changed.

---

<details>
<summary>Full changelog (commit subjects)</summary>

## Features

- feat(desktop): shift the lyric timing two seconds each way
- feat(desktop): handle the keyboard's play/pause media key

## Other changes

- test(desktop): cover the lyric offset and the live free-text search
- chore(release): 16.3.3

</details>
