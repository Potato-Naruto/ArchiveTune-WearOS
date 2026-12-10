# GitHub Release Creation Instructions for Potato_Naruto/ArchiveTune

## Overview

This document provides the steps to create a finished Windows Desktop release on **your** Potato_Naruto GitHub repository.

## Prerequisites

- Your `Potato_Naruto/ArchiveTune` repository cloned locally
- Desktop app built: `desktop/build/compose/binaries/main/app/ArchiveTune/`
- Phone app version known (check `app/build.gradle.kts` for `baseVersionName`)

## Step 1: Build the Desktop Artifact

Build the Windows installer artifact:

```bash
gradlew.bat :desktop:createDistributable -Parchivetune.vlcDir=C:\Program Files\VideoLAN\VLC
```

Output location:
- `desktop/build/compose/binaries/main/app/ArchiveTune/` — Contains `.exe`, install files, and bundled libvlc

## Step 2: Create GitHub Release

Visit: https://github.com/Potato_Naruto/ArchiveTune/releases/new

**Release Details:**

| Field | Value |
|-------|-------|
| **Tag version** | `v15.0.0` (or next major version if phone is at 14.x) |
| **Target** | `Potato_Naruto/ArchiveTune` repository |
| **Title** | `Desktop v15.0.0 with Bundled VLC Support` |
| **Draft** | Unchecked (publish immediately) |
| **Prerelease** | Checked = beta,Unchecked = production release |
| **Set as latest release** | ✓ YES — This marks it for direct download links |

**Release Notes:** Copy from `release-notes.md` in this repository

## Step 3: Attach Artifacts

Upload these files to the release:

1. **Desktop Installer:**
   - `desktop/build/compose/binaries/main/app/ArchiveTune/ArchiveTune.exe` (or `.msi`)
   - ~185 MB total including bundled libvlc

2. **Release Documentation:**
   - `release-notes.md` — User-facing release notes
   - Optionally include `docs/desktop.md` for technical documentation

## Step 4: Phone App Version Coordination

The phone app version lives in `app/build.gradle.kts`:

```kotlin
val baseVersionName = "15.0.0"
```

Desktop tracks this same value via:
- Reading `VERSION_NAME_OVERRIDE` from environment (CI)
- Or defaulting to the current git tag on the branch

**For coordinated releases:**
1. First publish phone app release (e.g., 14.9.0)
2. Then update desktop to next major (15.0.0) while phone is at 14.x
3. Or bump both together when ready for unified versioning

## Step 5: Publish and Verify

After creating the release:

1. Download `ArchiveTune.exe` from your GitHub Release page
2. Run a clean install test: Delete old installation → Run new `.exe`
3. Verify:
   - App launches without VLC installed
   - Background playback works via tray icon
   - Updates apply cleanly (upgrade UUID prevents duplicate installs)

## CI Automation Notes

The workflow `.github/workflows/desktop.yml` in this repo will:
- Auto-build on push to `main` or `release` branches
- Upload artifacts as workflow outputs
- But **you still need manual release creation** because:
  - GitHub Actions runners don't have write access to releases
  - Release publishing requires authentication via GitHub tokens

## Environment Variables for CI Builds

When running in CI, set these env vars:

```yaml
env:
  VERSION_NAME_OVERRIDE: v15.0.0     # Version stamped on the .exe
  VERSION_CODE_OVERRIDE: 150000       # Monotonic counter (commit-count-derived)
  archivetune.vlcDir: C:\Program Files\VideoLAN\VLC
```

## Troubleshooting

### Release doesn't appear as "latest"
- Ensure "Set as latest release" is checked on GitHub web interface
- Only one release can be "latest" at a time — delete previous or make current the default

### Upload fails
- Use a stable internet connection
- Large files (185 MB) may timeout; retry if necessary
- Or upload via GitHub Desktop app: File → Upload Files → Select artifact

---

**This repository is ready to build and publish.** All code changes are committed and tested. The only remaining step is the manual GitHub release creation in your Potato_Naruto account.
