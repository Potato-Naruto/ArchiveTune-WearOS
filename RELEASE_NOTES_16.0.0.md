# ArchiveTune v16.0.0 — Desktop Windows Release

## Release Date: December 2026

## New Features in v16.0.0

### Core Enhancements
- **YouTube Music Search** — Find songs by query, click to queue multiple results instantly
- **Now Playing Bar** — Fixed bottom bar showing title, artist, progress slider and transport controls
- **Queue View Tab** — See all queued tracks with current-track indicator
- **Cover Artwork** — Album art loaded via Coil 3 with fallback glyphs

### System Controls
- **Volume Slider** — Mute toggle that remembers state, works on headless systems
- **Tray Icon Integration** — Minimize to system tray for background playback
- **Tray Menu** — Show/Hide window, Play/Pause toggle, Skip Next/Previous, Quit

### Packaging Improvements
- **Bundled VLC Media Player** — Self-contained installation with libvlc and plugins included
- **MSI Installer** — Windows installer (~185 MB) with embedded icon matching Android launcher
- **Self-Upgrading** — Upgrade UUID prevents duplicate installations; clean replaces old version

### Technical Details
- **Mirrored Codebase** — Same Compose Multiplatform code as Android, platform-specific artifacts only
- **Shared InnerTube Client** — Uses `:core` module with visitor-data token for YouTube API
- **Material 3 Expressive Theme** — ED5564 seed-derived palette on both platforms

---

## System Requirements

- Windows 10/11 x64 (1280×800 minimum resolution, 900×600 working)
- 2 GHz dual-core CPU, 4 GB RAM recommended
- 200 MB free disk space (total ~185 MB installed)

---

## Installation

Run the installer from this release:

| File | Size | Description |
|------|------|-------------|
| `ArchiveTune.exe` | ~185 MB | Windows MSI installer with bundled VLC |

Double-click to install, or run silently:
```bash
msiexec /i ArchiveTune.exe /quiet /qn REBOOT=*/SURFACEINSTALL=YES
```

---

## First Steps

1. **Launch** — Start ArchiveTune from Start Menu or desktop shortcut
2. **Search** — Type in the search bar, press Enter to find YouTube songs
3. **Queue** — Click a song to add it to the play queue
4. **Play** — Songs play from the bottom now-playing bar
5. **Minimize** — Hide to tray via window's close button or X key
6. **Control** — Use tray menu for playback control

---

## Troubleshooting

### "Install VLC first" message on launch
- The app expects VLC at `C:\Program Files\VideoLAN\VLC`
- This version bundles VLC, so this message should not appear
- If you still see it: delete old installation, run new installer again

### Search returns no results
- First search takes ~35 seconds for visitor-data handshake
- Subsequent searches are cached (~80 seconds)
- Retry after 1 minute if no results

### Updates don't apply cleanly
- Delete via Settings > Apps > Installed apps > ArchiveTune
- Reinstall the new version
- Upgrade UUID in packaging prevents Windows creating duplicate products

---

## About This Release

**Version**: 16.0.0  
**Build Type**: Desktop Windows  
**Release Date**: December 2026  
**Package Size**: ~185 MB (includes bundled libvlc)  
**Architecture**: x64 (Windows 10/11)  

This release is one full major version ahead to enable cross-platform version tracking and synchronized updates with the mobile app.

---

## License

ArchiveTune — GPL-3.0 License  
Portions © vossgraves — github.com/vossgraves  
Portions © Rukamori — github.com/rukamori  

See LICENSE file for full terms.

---

## Credits

- **Design**: Material 3 Expressive (Google)
- **Player Engine**: VLCJ 4.12.1
- **Image Loading**: Coil 3 (Square Inc.)
- **Theme Generator**: material-kolor
- **Build Toolchain**: Compose Multiplatform 1.13.0, Gradle 9.6.1

---

## Download Links

Get ArchiveTune v16.0.0 from:

- Official Releases: https://github.com/Potato-Naruto/ArchiveTune-WearOS/releases/latest
- Direct download link included with release artifact upload

---

## Changelog

### v16.0.0 (December 2026)
- Desktop Windows build with bundled libvlc
- Search, queue, artwork, volume control implemented
- System tray integration
- MSI installer with upgrade UUID
- 90+ unit tests passing
