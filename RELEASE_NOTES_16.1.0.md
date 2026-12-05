# ArchiveTune Desktop v16.1.0

The desktop build catches up with the phone: the Material 3 Expressive appearance settings are
now real settings, and the app can sign in to a Google account so the Windows library shows the
same YouTube Music playlists as the phone.

## What's new

### Material 3 Expressive appearance
- **Navigation rail** — Search, Library and Queue sit in a desktop rail, with Account and Settings
  pinned at the bottom, mirroring the phone's bottom bar.
- **Theme mode** — System, Light or Dark, selected in Settings and applied immediately.
- **Palette presets** — ArchiveTune (the phone's `#ED5564` seed), Ocean, Forest, Amber, Violet and
  Rose. Both platforms generate their scheme with material-kolor `TonalSpot`, so the same seed
  produces the same colours.
- **Compact rows** — a settings switch that fits more songs on screen.
- **Settings window** — a Material 3 dialog with Account, Theme, Color palette and Lists sections.
  Every control writes straight to disk; there is no Apply button.

### Google account and playlists
- **Sign in with Google** — opens `music.youtube.com` in the system browser and completes the
  sign-in by pasting the session cookie once. This is the same credential the phone's WebView login
  produces, and it is what unlocks playlists: YouTube Music serves the library only to the
  `WEB_REMIX` web session, using cookie + SAPISIDHASH and the account's channel id.
- **Playlists in the Library tab** — the account's playlists, with artwork, author and song count.
  Clicking one queues its songs.
- **Playback-only device code** — the phone's alternative Google login is available under "Use a
  device code instead"; the screen is explicit that it authenticates playback, not the library.
- **Sign out** — revokes the grant where one exists and clears the stored session.

### Sync semantics, stated plainly
- **Playlists** live on the Google account. Sign the desktop into the same account as the phone and
  both see one set of playlists; there is no upload step and nothing is duplicated locally.
- **Appearance and playback settings** (volume, last tab, theme, palette, compact rows) are stored
  per computer in `%APPDATA%\ArchiveTune\settings.json`. They are not uploaded anywhere.
- **Session** credentials are stored in `%APPDATA%\ArchiveTune\session.json` and never leave the
  machine.

## Unchanged from 16.0.0
- Bundled libvlc and plugins; the MSI runs without a separate VLC install.
- Tray integration: close or minimise hides to the tray; the menu restores, pauses, skips and quits.
- Search, queue tab, now-playing bar with seek and volume.
- Album artwork through Coil 3.

## System requirements
- Windows 10/11 x64
- 2 GHz dual-core CPU, 4 GB RAM recommended
- ~350 MB disk space (bundled libvlc)

## Install
Run `ArchiveTune-16.1.0.msi`. The upgrade UUID is unchanged, so it replaces 15.x/16.0.0 in place.

## Notes
- First search after a cold start performs the visitor-data handshake and can take a few seconds.
- The Google device-code path uses YouTube's public OAuth client; if Google rotates it, the code
  path stops working while cookie sign-in continues to.
- 170 JVM tests pass (106 desktop, 64 device-sync), with 3 network-gated tests skipped by default.
  Run them with `./gradlew :desktop:test :devicesync:test`.

## License
ArchiveTune — GPL-3.0. Portions © vossgraves, © Rukamori. See LICENSE.
