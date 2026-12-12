# ArchiveTune v16.3.2

Lyrics on the desktop now behave like the phone's, and uninstalling the Windows app actually
removes it. Those are the two things this build fixes; the phone gets the same lyric coverage
plus a playback and casting stability pass.

## Lyrics

- **Every provider, in the phone's order** — the desktop lyrics lookup now walks the same provider
  list the phone uses, including the word-synced renderer, and stops at the first one that has the
  song. Before, a song whose chosen provider had nothing showed "No lyrics" even when another
  source had them.
- **BetterLyrics Portato joins the word-sync sweep** — on both the phone and the desktop, so
  karaoke-style line and word timing is available from one more source.
- **Search lyrics by song or artist** — a search box in the desktop Lyrics tab queries the
  providers with free text. Useful when the player's title does not match the catalogue's, for
  example a track whose title ends in "(Remix)" while the lyrics file does not.
- **Romanize non-Latin lyrics (optional)** — Settings → Lyrics AI turns on a romanization pass that
  sends the lyric lines to an OpenAI-compatible endpoint you configure (endpoint, model and API
  key) and shows the reading under each line. Off by default; nothing is sent anywhere unless you
  enable it and fill in an endpoint.

## Windows installer

- **Uninstalling now removes the app, even while it is running.** The MSI had no close-application
  action, so uninstalling with the player open deleted nothing and still reported success. The
  installer now asks the running app to exit before it starts removing files, and the app honours
  that request and shuts down cleanly. Upgrades get the same treatment.
- This is the 16.3.2 MSI (`ArchiveTune-16.3.2.msi`), installed over 16.3.1 in place; the upgrade
  UUID is unchanged, so the Uninstall list keeps one entry at the new version.

## Phone

- **Background casting stays connected** — the phone keeps answering device-sync requests while the
  app is backgrounded, so the desktop remote does not lose it.
- **Playback stalls** — the per-open lossless resolve and the Tidal segment stalls are gone; tracks
  start without the extra stop.
- **Lyrics wording** — BetterLyrics Portato is named in the word-sync description, so the setting
  says which source it is turning on.

## Known limitations

- **YouLyPlus on the desktop** is still unusable: every mirror it publishes answered with an
  upstream error at the time of this release. Provider fallback and the new search cover for it,
  and it comes back on its own when the mirrors do.
- **Romanization quality is the model's**, not ours. Any OpenAI-compatible endpoint works; a small
  model is enough for romanization but will mistransliterate names.

## Installing

| Platform | File |
|---|---|
| Phone | `ArchiveTune-phone-gms-universal-release.apk` (also `foss` in the workspace build) |
| Android TV | `app-gms-tv-universal-release.apk` |
| Windows | `ArchiveTune-16.3.2.msi` — built from this tag, attached separately |

The phone updater takes `ArchiveTune-phone-gms-universal-release.apk` for this release. The APKs
are signed with the rotating release key, so they install over 16.3.1 without uninstalling.

## Technical

- Desktop lyrics live behind `DesktopLyrics` / `DesktopLyricsAi`; the LrcLib free-text search is
  called from the desktop module (`LrcLibSearch`) because the `lyrics` submodule cannot be pushed
  from this fork.
- The installer close action is a post-package MSI patch (`desktop/installer/patch-msi.ps1`), a
  deferred custom action that runs only when a previous version is installed.
- Desktop test suite and `:app` fork-contract tests pass on this commit.

---

<details>
<summary>Full changelog (commit subjects)</summary>

## Features

- feat(lyrics): include BetterLyrics Portato in the word-sync priority sweep
- feat(desktop): offer the phone's word-synced lyrics providers
- feat(desktop): quit for the installer, and fall back, search and romanize lyrics

## Fixes

- fix(devicesync): keep the phone answering while the app is backgrounded
- fix(playback): stop the per-open lossless resolve and Tidal segment stalls
- fix(lyrics): name BetterLyrics Portato in the word-sync description

## Other changes

- chore(gitignore): ignore Google OAuth client secret downloads
- chore(release): 16.3.2

</details>
