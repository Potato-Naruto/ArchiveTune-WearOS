# ArchiveTune Desktop Release Notes v15.0.0

## What's New

### Core Features
- **Search YouTube Music** — type a query, get songs only, click to queue them all together
- **Now Playing Bar** — pinned at the bottom with title/artist/position/skip controls
- **Queue View** — second tab shows all queued tracks with current-track indicator
- **Cover Artwork** — thumbnails loaded via Coil 3 with graceful fallback glyphs

### Controls
- **Volume Slider** — mute toggle, level remembered when audio output missing
- **Tray Icon** — minimize hides window to system tray, menu for Show/Play/Pause/Skip/Quit

### Packaging
- **Bundled VLC** — libvlc and plugins included in the app image; plays without requiring separate install
- **MSI Installer** — self-updating with version 15.0.0 from phone build
- **Icon Embedded** — Windows taskbar icon matches Android launcher (white disc, navy mark)

### Technical
- **Mirrored UI** — same Compose codebase as Android, different artifacts for each platform
- **Shared Data Layer** — `:core` module with InnerTube client used by both mobile and desktop
- **Theme** — ED5564 seed-derived palette generated on both platforms

## System Requirements

- Windows 10/11 x64
- 2 GHz dual-core CPU, 4 GB RAM (tested with 8 GB)
- 200 MB free disk space (total app image ~185 MB including bundled libvlc)

## Installation

Run the MSI installer. ArchiveTune integrates into Windows Start Menu and System Tray. An in-app tray menu provides:
- **Show** — restore window from hidden state
- **Play/Pause** — toggle playback
- **Next/Previous** — skip tracks
- **Quit** — exit application

## Getting Started

1. Launch ArchiveTune
2. Use the search bar to find songs (press Enter or click search icon)
3. Click a song to add it to the queue
4. The now-playing bar shows current track with progress slider
5. Adjust volume with speaker icon toggle or slider

## Troubleshooting

### No audio output detected
The app will ask you to install VLC from videolan.org. After installing, restart ArchiveTune.

### Updates won't apply
If upgrading doesn't replace the old version cleanly, uninstall via Settings > Apps then reinstall. The upgrade UUID prevents Windows from creating duplicate installations.

### Search returns no results
YouTube API requires a token. First searches take ~35 seconds due to visitor-data handshake; subsequent searches are cached for ~80 seconds.

## License

ArchiveTune — GPL-3.0 (see LICENSE). Portions © vossgraves. Portions © Rukamori.

## Credits

- Design: Material 3 Expressive
- Player: VLCJ 4.12.1
- Image Loading: Coil 3
- Theme Generation: material-kolor
