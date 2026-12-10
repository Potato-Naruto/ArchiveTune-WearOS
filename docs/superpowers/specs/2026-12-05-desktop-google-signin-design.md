# Desktop Google sign-in — design

Status: proposed. Scope: the desktop `:desktop` app only. Sorting and the desktop device
peer are separate designs.

## Intent

Make the desktop app sign in to the same YouTube Music account as the phone with one normal
Google login, remember it across restarts, and unlock the Library tab (playlists) without asking
the user to copy a cookie out of browser developer tools.

## Why this shape

The desktop app already has two sign-in paths:

- **Cookie** (`AccountController.signInWithCookie`) — the only credential `WEB_REMIX` accepts.
  It unlocks the account's playlists and is what the phone's WebView login produces.
- **OAuth device code** (`YtmDeviceOAuth`) — a real Google login with a permanent refresh token,
  but it only authenticates playback. YouTube Music serves library/playlist browse only to the
  web session, so this path cannot show playlists.

A truly cookie-free login therefore cannot meet the Library requirement. The user chose the
pragmatic path: a normal Google login, captured automatically, persisted permanently. Internally
the captured credential is still the web session cookie, because that is the only credential the
library endpoint accepts.

## Goals

- One primary action: **Sign in with Google**.
- No manual developer-tools/cookie copying in the normal path.
- The session survives app restarts and is restored before the Library tab is shown.
- Playlists load after sign-in exactly as they do for the phone.
- Keep the manual cookie paste as a fallback when browser automation is unavailable.
- Keep the device-code option available and clearly labelled "playback only".

## Non-goals

- A cookie-free library. Not possible with the current InnerTube clients.
- Reading the user's existing browser profile or cookies. The login uses a fresh, disposable
  browser profile so it cannot disturb the user's normal browsing or read unrelated sessions.
- Bundling a browser engine. The app uses an installed Edge/Chrome.
- Refresh-token-style permanent credentials for the cookie. Web sessions are what YouTube
  issues; when the server expires one, the user signs in again.

## Approaches considered

1. **Embedded JavaFX WebView.** No extra browser install, but JavaFX does not expose HttpOnly
   cookies, and the auth cookies that matter (`SID`, `HSID`, `SSID`, `APISID`, `SAPISID`) are
   HttpOnly. Rejected: it cannot read the credential it exists to capture.
2. **Embedded JCEF (Chromium).** Exposes a cookie manager and would work, but adds a large native
   browser payload to the installer and its own packaging/runtime story. Rejected as
   disproportionate for one login screen.
3. **OAuth device code only.** Already implemented; no library. Rejected because it does not meet
   the requirement.
4. **System Chromium browser driven over the DevTools Protocol (chosen).** Launch an installed
   Edge/Chrome with a disposable profile and a localhost-only debugging port, let the user log in
   normally, then read the applicable cookies over CDP. No new runtime dependency; the user gets a
   real Google login page; the captured cookie flows through the existing validated cookie path.

## Design

### Browser discovery

`DefaultBrowser` reads the `https` URL association (`UserChoice\ProgId` → `HKCR\<ProgId>\shell\open\command`)
so the window opens in the browser the user actually browses with. If that executable is
Chromium-based it is first in the list; Firefox cannot be driven over CDP and is ignored.

`BrowserLocator` then probes, in order:

- the default browser above, when Chromium-based,
- `%ProgramFiles(x86)%\Microsoft\EdgeCore\<highest numeric version>\msedge.exe`
  (current Edge layout on this machine),
- `%ProgramFiles%\Microsoft\EdgeCore\<highest numeric version>\msedge.exe`,
- `%ProgramFiles(x86)%\Microsoft\Edge\Application\msedge.exe`,
- `%ProgramFiles%\Microsoft\Edge\Application\msedge.exe`,
- `%LOCALAPPDATA%\Microsoft\Edge\Application\msedge.exe`,
- Chrome equivalents under `%ProgramFiles%`, `%ProgramFiles(x86)%`, `%LOCALAPPDATA%`.

The first existing executable wins. No browser means the manual cookie fallback is shown.

### Login capture

`BrowserLogin` (new, `desktop/account/`) runs on `Dispatchers.IO`:

1. Create a fresh profile directory under `%LOCALAPPDATA%\ArchiveTune\login-<uuid>`.
2. Launch the browser with:
   `--user-data-dir=<profile> --remote-debugging-port=0 --no-first-run
   --no-default-browser-check --disable-blink-features=AutomationControlled <loginUrl>`
   where `loginUrl` is the Google account chooser with
   `continue=https://music.youtube.com/`.

   `--disable-blink-features=AutomationControlled` is not optional. A Chromium browser started with
   a DevTools endpoint reports `navigator.webdriver = true` to every page, and Google's sign-in
   detects exactly that and shows "This browser or app may not be secure" instead of the login
   form. Verified on this machine: `true` without the flag, `false` with it.
3. Wait for `<profile>\DevToolsActivePort` (bounded, ~20 s).
4. Poll `http://127.0.0.1:<port>/json/list` for a `page` target whose URL is on
   `music.youtube.com` (or `www.youtube.com` after the redirect). Timeout ~5 minutes so the user
   can complete 2FA.
5. Connect to that target's `webSocketDebuggerUrl` with OkHttp and send
   `Network.getCookies` for the same origins the phone merges: `https://music.youtube.com`,
   `https://www.youtube.com`, `https://youtube.com`.
6. Merge the responses into a `name=value; ...` header keyed by cookie name (the phone does the
   same in `mergeYouTubeCookies`). Validate it with the existing `hasYouTubeLoginCookie`; a header
   without `SAPISID`/`__Secure-3PAPISID` is a failure.
7. Close the browser (`destroy`, then `destroyForcibly` after a grace period) and delete the
   disposable profile best-effort.
8. Return the header, or a typed failure (`no-browser`, `timeout`, `closed`, `no-cookie`).

The cookie is never logged. The disposable profile is separate from the user's normal browser
profile, so this cannot read the user's other sessions or change their browser settings.

### Applying the session

The capture result goes through the existing `AccountController.signInWithCookie` validation:
`YouTube.accountInfo()` checks the credential, `YouTube.accountDataSyncId()` obtains the channel
session id, and `DesktopAccountStore` persists cookie + visitorData + dataSyncId + display fields.
`restore()` already applies a stored cookie at startup and loads playlists, so persistence needs
no new storage format.

Refactor the body of `signInWithCookie` into a private `suspend fun completeCookieSignIn(cookie)`
so both the manual and browser paths share the validation, account-switch, and storage logic.

### UI

- Signed-out `AccountPane`: primary `Sign in with Google` starts the browser flow.
- New `AccountState.AwaitingBrowser`: explains that a browser window opened and finishes by
  itself; `Cancel` destroys the browser process and clears the state.
- The manual `CookieCard` remains under a secondary "Paste a cookie instead" action, and the
  device-code card remains under "Playback only". The library-unlock card stays for OAuth-only
  sessions.
- On `no-browser`, the pane says so and opens the manual card.

### Cancellation

`AccountController.cancelLogin()` cancels the coroutine and calls `BrowserLogin.cancel()`, which
destroys the process and stops polling. Closing the browser window is detected as `closed` and
returns the pane to signed-out rather than spinning forever.

## Testing

- `CookieHeaderTest`: parse a sample `Network.getCookies` response and assert the header,
  deduplication, and `hasYouTubeLoginCookie` acceptance/rejection.
- `BrowserLocatorTest`: temp files standing in for the candidate paths; assert the highest
  version wins and missing candidates are skipped.
- `LoginUrlTest`: assert the `continue` parameter is URL-encoded and points at
  `music.youtube.com`.
- Manual check (verifier): run the app, click Sign in with Google, complete a real login, confirm
  the Library tab lists playlists after restart. Automated CI cannot perform the interactive
  Google login; the CDP JSON handling and path logic are the unit-tested halves.

## Risks and fallbacks

- Google or an enterprise policy may refuse a remote-debugging browser. Fall back to the manual
  cookie card with a clear message; the capture path never leaves the account half-signed-in.
- Edge's install layout changes (as it already has). The locator probes several layouts and can
  be extended without touching the capture logic.
- The profile directory can remain locked briefly after the browser exits. Deletion is best-effort
  and a stale directory is inert; startup can sweep old `login-*` directories.
- The web session expires server-side eventually. Nothing in `restore()` re-validates a stored
  cookie, and a failing `playlists()` only sets a library error, so an expired session currently
  looks like "playlists did not load". Recovery is the new action itself: the account screen offers
  **Sign in with Google** whenever the library is unavailable, and completing it replaces the stored
  cookie. Automatic detection of a specifically-expired session is out of scope — `:core` has no
  auth-aware error classification to distinguish it from a network failure.
- Storage posture is unchanged from before this change: the session lives in plaintext in
  `%APPDATA%\ArchiveTune\session.json`, a roaming-profile location. This flow makes that file more
  valuable than it was, so hardening it (DPAPI/ACL, or moving it to `%LOCALAPPDATA%`) is a recorded
  follow-up rather than part of this design.

## Left to the builder

- Exact polling intervals and timeouts inside the stated bounds.
- Whether to prefer Edge or Chrome when both exist (Edge first on Windows).
- Wording and layout of the waiting state.
- Best-effort cleanup policy for old profile directories.
