# ArchiveTune Desktop Release Notes v16.1.0

## What's New

### Appearance — parity with the phone
- **Navigation rail** — Search, Library, Queue, plus Account and Settings at the bottom
- **Theme mode** — System, Light, Dark
- **Palette presets** — ArchiveTune (#ED5564), Ocean, Forest, Amber, Violet, Rose, all generated
  with the same Material 3 `TonalSpot` scheme the phone uses
- **Compact rows** — fits more songs per screen
- **Settings dialog** — Account, Theme, Color palette, Lists

### Google account and playlists
- **Sign in with Google** — the browser flow opens music.youtube.com; the session cookie is pasted
  once to complete it. This is exactly the credential the phone's WebView login creates, and it is
  the only one YouTube Music accepts for the library.
- **Library tab** — the account's playlists with artwork and song counts; click to queue
- **Device-code sign-in** — available as a playback-only alternative, labelled as such
- **Sign out** — best-effort grant revocation and local session removal

### Sync
- **Playlists** belong to the Google account: the same account on phone and desktop shows the same
  lists, with no upload step
- **Volume, tab, theme, palette and row density** persist per computer in
  `%APPDATA%\ArchiveTune\settings.json`
- **Session** persists in `%APPDATA%\ArchiveTune\session.json`; nothing is sent anywhere else

### Carried over from 16.0.0
- Bundled libvlc + plugins (no separate VLC install)
- Tray icon with Show / Play-Pause / Next / Previous / Quit
- Queue tab, now-playing bar, seek, volume
- Coil 3 artwork with fallback glyphs

## System Requirements
- Windows 10/11 x64
- 2 GHz dual-core CPU, 4 GB RAM recommended
- ~200 MB free disk space

## Installation
Run `ArchiveTune-16.1.0.msi`. The upgrade UUID is unchanged, so it replaces 16.0.0 in place and
keeps the Start Menu entry.

## Getting Started
1. Launch ArchiveTune
2. Search for a song, or open the Library tab and sign in
3. Click a result to build the queue; the bottom bar controls playback
4. Open Settings (rail, bottom) to change theme, palette or row density

## Troubleshooting
### The cookie is rejected
Sign in at music.youtube.com in the same browser, then copy the full `cookie` request header —
including `SID`, `HSID`, `SSID`, `APISID` and `SAPISID`. Cookies copied from another Google site
will not work.

### Playlists are empty after signing in with a device code
That path signs in playback only. Paste the web session cookie as well; the Library tab explains
this state directly.

### No audio output
The bundled build should not need VLC. If the window reports libvlc missing, reinstall from the MSI.

## Technical
- Compose Multiplatform desktop UI, shared `:core` InnerTube client with the phone
- `WEB_REMIX` browse with cookie + SAPISIDHASH and the account's channel `datasyncId`
- 170 JVM tests (106 desktop, 64 device-sync); 3 network-gated tests skipped by default

## License
ArchiveTune — GPL-3.0. Portions © vossgraves, © Rukamori.
