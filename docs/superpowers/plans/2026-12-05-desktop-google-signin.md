# Desktop Google sign-in — implementation plan

Spec: `docs/superpowers/specs/2026-12-05-desktop-google-signin-design.md`

## Task 1 — Pure cookie/URL helpers (test-first)

Files: `desktop/src/main/kotlin/.../account/BrowserLogin.kt`, test `.../account/CookieHeaderTest.kt`, `.../account/LoginUrlTest.kt`

- `internal fun cookieHeaderFrom(cdpResponse: String): String?` parses a `Network.getCookies` reply
  (`result.cookies[].name/value`) into one `name=value; ...` header, last duplicate wins.
- `internal fun googleLoginUrl(continueUrl: String = "https://music.youtube.com"): String` returns
  the Google ServiceLogin URL with a URL-encoded `continue`.
- Tests: merge + `hasYouTubeLoginCookie` acceptance, duplicate override, rejection when only
  visitor cookies exist, malformed JSON → null, login URL round-trips to `music.youtube.com`.

## Task 2 — Browser discovery

File: `.../account/BrowserLocator.kt`, test `.../account/BrowserLocatorTest.kt`

- `internal class BrowserLocator(candidates: List<File>)` with `locate(): File?` = first existing.
- `windowsCandidates(env)` builds, per root (`ProgramFiles(x86)`, `ProgramFiles`, `LOCALAPPDATA`):
  `Microsoft/EdgeCore/<version>/msedge.exe` (version desc), `Microsoft/Edge/Application/msedge.exe`,
  then `Google/Chrome/Application/chrome.exe`.
- Tests: highest EdgeCore version first; missing files skipped.

## Task 3 — CDP session + capture loop

File: `.../account/BrowserLogin.kt`

- `class BrowserLogin internal constructor(locator, profileRoot, client)` + public `constructor()`.
- `capture(): Result` (`Success(cookie)` / `Failure(Reason)`; `Reason = NoBrowser|Closed|Timeout|NoCookie`):
  fresh `login-<uuid>` profile, launch browser with `--user-data-dir`, `--remote-debugging-port=0`,
  wait for `DevToolsActivePort` (20 s), find a page target via `/json/list`, poll
  `Network.getCookies` for the three YouTube origins (5 min), validate with
  `hasYouTubeLoginCookie`. `finally` closes the socket, kills the process tree, deletes the profile.
- `CdpSession` wraps the OkHttp WebSocket with id-correlated `CompletableDeferred` responses.
- Sweep stale `login-*` profiles older than a day before creating a new one.

## Task 4 — Controller wiring

File: `.../account/AccountController.kt`

- New `AccountState.AwaitingBrowser`.
- Split `signInWithCookie`'s body into `private suspend fun completeCookieSignIn(cookie)`.
- `startBrowserLogin()`: remembers the previous state, shows `AwaitingBrowser`, on success runs
  `completeCookieSignIn`, on failure restores the previous signed-in state (or signed-out) and
  reports `NoBrowser`/`Timeout`/`NoCookie` as errors.
- `cancelLogin()` restores the pre-browser state instead of always signing out.

## Task 5 — UI

File: `.../ui/AccountPane.kt`, copy in `.../ui/DesktopApp.kt`

- Signed-out: primary `Sign in with Google` → `startBrowserLogin()`.
- New `AwaitingBrowser` pane with spinner + Cancel.
- Manual cookie card becomes "Paste a cookie instead" (fallback), device-code card unchanged.
- OAuth-only signed-in pane also offers `Sign in with Google` as the library unlock.
- Library "needs cookie" copy points at the new action.

## Verification

`.\gradlew.bat :desktop:test` — unit tests only touch pure parsing/locating; the interactive Google
login is a manual check.
