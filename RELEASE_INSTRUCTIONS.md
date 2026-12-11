# Release instructions

Two products share one version number: the phone APK (`:app`) and the Windows
desktop build (`:desktop`). This file covers how each is produced and what is
still manual.

## The version number

`app/build.gradle.kts` holds the only literal:

```kotlin
val baseVersionName = "16.3.1"
val baseVersionCode = 1500
```

- `release.yml` reads `baseVersionName`, refuses to run when tag `v<version>`
  already exists, tags `v<version>`, and stamps the APKs with
  `VERSION_CODE_OVERRIDE` = the commit count, so the updater's comparison stays
  strictly increasing with no commit-back loop.
- `desktop/build.gradle.kts` reads the same field out of `app/build.gradle.kts`
  and trims it to `major.minor.patch` for jpackage, which accepts no suffix.
  `VERSION_NAME_OVERRIDE` wins when set.
- `wear/build.gradle.kts` reads the same field too, so the watch reports the
  version of the phone it is paired with.

Bump `baseVersionName` by hand before shipping a stable release. The pre-release
channels override it: Canary (`canary.yml`) stamps `C<yyyyMMddHHmm>`, Nightly
(`nightly.yml`) stamps `N<yyyyMMddHHmm>`.

## Phone: stable release

1. Bump `baseVersionName`, commit to `main`.
2. Actions -> **Bump to new version** -> *Run workflow*. It is manual on
   purpose; merging to `main` does not release.
3. The workflow builds the APK matrix, signs it, generates the changelog from
   commit subjects (Features / Fixes / Performance) and publishes the release
   with the APKs attached. If the notes need a human touch, edit the release
   afterwards.
4. Pre-release channels run on their own: a push to `canary` publishes the
   `C...` prerelease, a push to `dev` the `N...` release.

## Desktop: Windows installer

Prerequisites: JDK 21, WiX Toolset 3.14 on the machine, and VLC available for
bundling (`-Parchivetune.vlcDir=...` when it is not in the default location).

```bash
./gradlew :desktop:packageMsi        # writes the MSI
./gradlew :desktop:verifyMsiInstall  # proves the MSI carries this build
```

- Output: `desktop/build/compose/binaries/main/msi/ArchiveTune-<version>.msi`,
  about 189 MB, per-user install — no administrator prompt.
- The version is `baseVersionName` (16.3.1 at this writing) unless
  `VERSION_NAME_OVERRIDE` is set; a release tag `v16.3.1` gives MSI version
  `16.3.1`.
- `verifyMsiInstall` performs an administrative install into `%TEMP%` and fails
  when the packaged jar is not the build just compiled. It picks the newest
  `.msi` in that directory, so a stale installer left behind cannot be checked
  by mistake.
- `.github/workflows/desktop.yml` builds only `:desktop:createDistributable`
  (the app image) and uploads it as a workflow artifact. Its publish job is
  gated on a `release` event the workflow never subscribes to, so **the MSI is
  attached to a release by hand**.
- `upgradeUuid` (`09a0912b-02f1-433f-87f0-0c781a87628b`) keys upgrades. A newer
  version replaces the installed product in place; keep the value unchanged or
  Windows will treat the next release as a second product.

## Installing a build locally

```
msiexec /i ArchiveTune-<version>.msi /qn /norestart
```

Two failure modes are worth recognising:

- **1638, "Another version of this product is already installed."** The MSI has
  the same version as the installed one. Either bump `baseVersionName` or
  uninstall first. Uninstalling by MSI file path fails the same way; use the
  product code from the Uninstall registry key:

  ```
  msiexec /x {product-code} /qn /norestart
  ```

- **Bash mangles the switches.** Git Bash rewrites `/x` and `/qn` into Windows
  paths, so `msiexec` receives `X:/` and `C:/Program Files/Git/qn` and sits idle
  loading nothing. Run it with `MSYS2_ARG_CONV_EXCL='*'`. Exit codes above 255
  are also truncated in bash, so MSI 1638 shows up as 102.

## After a release

1. Clean install: remove `%LOCALAPPDATA%\ArchiveTune` first, then run the
   installer, so first-run behaviour is what a new user gets.
2. Confirm the app launches without VLC installed, the tray icon appears and
   playback continues with the window hidden.
3. Upgrade test: install the previous version, then the new MSI over it. The
   Uninstall list must keep exactly one ArchiveTune entry, at the new version.
