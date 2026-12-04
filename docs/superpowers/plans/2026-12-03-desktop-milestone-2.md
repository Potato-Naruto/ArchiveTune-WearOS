# ArchiveTune Desktop — Milestone 2: Stream Resolution Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** A real YouTube track resolves to a playable audio URL on the JVM and plays through VLC, with the URL logged rather than mocked.

**Architecture:** `:desktop` gains a dependency on `:core`, which is already a `kotlin("jvm")` module and therefore physically cannot reference `android.*`. Resolution is composed from two things that already exist there: `YouTube.player(...)` returns a `PlayerResponse`, and `NewPipeUtils.getStreamUrl(...)` applies the n-param throttling transform and appends the GVS PO token. A desktop-local `StreamResolver` interface wraps that composition so `VlcPlayerControl` never learns where a URL comes from and the tiers stay swappable, as the spec requires.

**Measured before writing (2026-12-03, ledger `progress.md`):** anonymous JVM resolution is gated
until `YouTube.visitorData` is set. Once it is, the **visionOS** and **Android VR 1.65** clients
return formats with URLs for 6/6 tested videos. `WEB_REMIX`, `WEB`, `MWEB` and `MOBILE` need
BotGuard PO tokens, which on this fork are generated inside an Android WebView and are **not**
JVM-portable — they are excluded, not fallbacks. The resolver must therefore set visitor data
before its first request and must not hardcode `WEB_REMIX`.

**Tech Stack:** Kotlin 2.4.0, JDK 21, `:core` (InnerTube + NewPipeExtractor + ktor), vlcj 4.12.1, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-12-03-desktop-app-design.md`

## Global Constraints

- JDK 21; Gradle 9.6.1; Kotlin 2.4.0. Do not change any of these.
- `:desktop` is outside the Android flavour matrix and **must never depend on `:app`**. `:core` is a plain JVM module and is the correct shared layer.
- **`:core` is a git submodule (vossgraves/core). Do not modify it in this milestone.** Consume it. If a change is ever genuinely required, it must be committed and pushed inside the submodule first and then pinned by gitlink — never leave a dirty or unpushed pointer.
- `vlcj` stays pinned at 4.12.1; `vlcj-natives` is transitive at 4.12.0 and must not be declared.
- Keep the GPL header banner on every new `.kt` file.
- The UI is a pure function of state (`DesktopApp(state, durationMs, ...)`); `Main` owns polling. Do not move polling back into the composable.
- Network-dependent tests must **skip**, not fail, when `ARCHIVETUNE_NETWORK_TESTS` is not `1`. A missing network is an environment fact, not a regression.

## Review Focus

The spec says what the software must do; these are the inputs it does not mention that a real user will hit.

1. **A video with no audio-only format.** Some uploads expose only muxed `video/audio` formats. Expectation: resolve audio from a muxed format and play it; never "no suitable stream" when a playable format exists.
2. **An age-restricted, private, or region-blocked video.** Expectation: a sentence the user can act on that names the video and does not leak raw JSON or a signed URL.
3. **A URL that expires while queued.** Signed `googlevideo` URLs and PO tokens are time-limited. Expectation: an expired cached URL is re-resolved, not handed to the player to produce silence or a 403 mid-track.
4. **A live stream.** `contentLength` and `approxDurationMs` are absent and `streamingData` differs. Expectation: it resolves and the duration/seek path does not crash or show a nonsense position.
5. **Skip pressed while the previous track is still resolving.** Expectation: the newer request wins; the stale resolution must never start playing over it.

---

## File Structure

| File | Responsibility |
|---|---|
| `desktop/build.gradle.kts` | Add `:core`; nothing else changes |
| `desktop/.../stream/AudioFormatPicker.kt` | Pure: choose the best playable audio format from a list |
| `desktop/.../stream/StreamResolver.kt` | Interface + `ResolvedStream` + `StreamResolveException` (user-facing message) |
| `desktop/.../stream/InnerTubeStreamResolver.kt` | Composes `YouTube.player` + `NewPipeUtils.getStreamUrl`, with an expiry-aware cache |
| `desktop/.../stream/LatestRequest.kt` | Pure: generation guard that makes the newest request win |
| `desktop/.../player/VlcPlayerControl.kt` | Modify: resolve before playing; guard stale resolutions |
| `desktop/.../ui/DesktopApp.kt` | Modify: show a resolve error under the title |

`AudioFormatPicker`, `LatestRequest`, and the freshness predicate are pure and get the tests. The engine wiring is verified by gated integration tests against real VLC and a real video id.

---

### Task 1: `:desktop` consumes `:core`, and a real URL resolves on the JVM

This is a **measurement first** task, deliberately: the spec's top open risk is "desktop playback hits PO-token/throttling walls the phone avoids — milestone 2 measured early". If this task fails, the remaining tasks are wrong and must be re-planned before any of them are written.

**Files:**
- Modify: `desktop/build.gradle.kts`
- Create: `desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/stream/LiveResolutionTest.kt`

**Interfaces:**
- Consumes:
  - `moe.rukamori.archivetune.innertube.YouTube.player(videoId: String, playlistId: String? = null, client: YouTubeClient, signatureTimestamp: Int? = null, poToken: String? = null, setLogin: Boolean = true, authState: PlaybackAuthState = YouTube.currentPlaybackAuthState()): Result<PlayerResponse>`
  - `moe.rukamori.archivetune.innertube.pages.NewPipeUtils.getStreamUrl(format: PlayerResponse.StreamingData.Format, videoId: String, client: YouTubeClient? = null, authState: PlaybackAuthState = YouTube.currentPlaybackAuthState()): Result<String>`
  - `moe.rukamori.archivetune.innertube.models.YouTubeClient` — use `VISIONOS` (measured working); `ANDROID_VR_1_65_10` is the second choice
  - `YouTube.visitorData` (setter) and `YouTube.visitorData(): Result<String>` — required before the first player call
  - `PlayerResponse.streamingData?.adaptiveFormats: List<Format>`; `Format.mimeType: String`, `Format.bitrate: Int`, `Format.url: String?`
- Produces: proof that resolution works on a plain JVM. No production API.

- [x] **Step 1: Add the dependency**

In `desktop/build.gradle.kts`, alongside `implementation(project(":devicesync"))`:

```kotlin
implementation(project(":core"))
```

Run: `./gradlew :desktop:compileKotlin`
Expected: BUILD SUCCESSFUL. If `:core` fails to resolve on the JVM classpath, stop — that invalidates the architecture and the spec must be revisited.

- [x] **Step 2: Write the gated live-resolution test**

The test sets visitor data first — that is the measurement. Without it the bot check fires.

```kotlin
class LiveResolutionTest {
    @Test
    fun `a real video id resolves to a playable url`() = runBlocking {
        assumeTrue("set ARCHIVETUNE_NETWORK_TESTS=1 to run", networkTestsEnabled())
        val id = System.getenv("ARCHIVETUNE_TEST_VIDEO_ID") ?: "kJQP7kiw5Fk"

        // Required before any player call: a bare JVM request carries no visitor data and
        // YouTube answers "Sign in to confirm you're not a bot" for almost every video.
        YouTube.visitorData = YouTube.visitorData().getOrThrow()

        val response = YouTube.player(videoId = id, client = YouTubeClient.VISIONOS).getOrThrow()
        val formats = checkNotNull(response.streamingData?.adaptiveFormats) { "no formats at all" }
        val audioOnly = formats.filter { it.mimeType.startsWith("audio/") }
        println("frame=AUDIO_ONLY_COUNT count=${audioOnly.size}")
        println("frame=WITH_URL count=${formats.count { it.url != null }}")

        val format = audioOnly.maxByOrNull { it.bitrate } ?: error("no audio-only format")
        val url = NewPipeUtils.getStreamUrl(format, id, YouTubeClient.VISIONOS).getOrThrow()
        println("frame=RESOLVED itag=${format.itag} mime=${format.mimeType} url=${url.take(120)}")

        assertTrue("url must be https", url.startsWith("https://"))
    }
}

private fun networkTestsEnabled(): Boolean =
    System.getenv("ARCHIVETUNE_NETWORK_TESTS") == "1" ||
        System.getProperty("ARCHIVETUNE_NETWORK_TESTS") == "1"
```

- [x] **Step 3: Run it with the network enabled**

Run: `./gradlew :desktop:test --tests '*LiveResolutionTest' -DARCHIVETUNE_NETWORK_TESTS=1 --info`

Expected: PASS, and the log contains a `frame=RESOLVED` line showing `itag=`, `mime=audio/...`, and a `googlevideo` URL.

- [x] **Step 4: Record the measurement, and branch on it**

- **If it passes:** continue to Task 2. The architecture is confirmed.
- **If it fails with a 403 / `LOGIN_REQUIRED` / empty formats:** do **not** proceed. First re-run with `ARCHIVETUNE_TEST_VIDEO_ID` set to a second video, because a single id can be individually refused. If two unrelated ids both fail, capture the failure and stop to re-plan: the likely cause is a PO-token requirement, which needs its own plan (a quickjs-kt-jvm BotGuard port), not extra tiers in this one.

- [x] **Step 5: Commit**

```bash
git add desktop/build.gradle.kts desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/stream/LiveResolutionTest.kt
git commit -m "feat(desktop): consume :core and prove a real URL resolves on the JVM"
```

---

### Task 2: Choose the playable audio format

**Files:**
- Create: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/stream/AudioFormatPicker.kt`
- Test: `desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/stream/AudioFormatPickerTest.kt`

**Interfaces:**
- Consumes: `PlayerResponse.StreamingData.Format` from `:core`
- Produces: `internal fun pickAudioFormat(formats: List<PlayerResponse.StreamingData.Format>): PlayerResponse.StreamingData.Format?`

**Rules the function must satisfy**, each pinned by a test:

| Input | Expected |
|---|---|
| Audio-only and muxed formats mixed | an audio-only format wins |
| Only muxed `video/audio` formats (Review Focus 1) | a muxed format is returned, not null |
| Two audio-only formats, different bitrate | the higher bitrate wins |
| Empty list | null |
| Live stream: `contentLength` and `approxDurationMs` null (Review Focus 4) | a format is still returned |
| A format with `url == null` but `signatureCipher != null` | still selectable — the cipher is resolvable |
| A video-only format (`video/*`, no audio) | never returned |
| Every format has `url == null` and no cipher (measured: a PO-token-gated client) | null, so the resolver tries the next client |
| A dubbed track with a higher bitrate than the original | the original track wins (`isDefaultAudioTrack`) |

The last two rows were added after the Task 1 measurement: a token-gated client returns formats
with every url null, and choosing one turns "try the next client" into "Could not find format url".
Dubbing matters because a dub is often encoded better than the original, so bitrate alone plays the
same song in a different language.

- [x] **Step 1: Write the failing tests**

One test per row above, each naming the rule in its name, e.g.:

```kotlin
@Test
fun `a muxed-only video still yields a playable format`() {
    val muxed = format(itag = 18, mime = "video/mp4", bitrate = 96_000, url = "https://x")
    assertEquals(muxed, pickAudioFormat(listOf(muxed)))
}

@Test
fun `audio-only beats muxed even at lower bitrate`() {
    val muxed = format(itag = 18, mime = "video/mp4", bitrate = 128_000, url = "https://x")
    val audio = format(itag = 140, mime = "audio/mp4", bitrate = 128_000, url = "https://y")
    assertEquals(audio, pickAudioFormat(listOf(muxed, audio)))
}

@Test
fun `a video-only format is never chosen`() {
    val videoOnly = format(itag = 137, mime = "video/mp4", bitrate = 4_000_000, url = "https://z")
    assertNull(pickAudioFormat(listOf(videoOnly)))
}

@Test
fun `an empty list yields null`() {
    assertNull(pickAudioFormat(emptyList()))
}
```

Write a small `format(...)` helper in the test that fills the irrelevant fields with defaults.

- [x] **Step 2: Run them to verify they fail**

Run: `./gradlew :desktop:test --tests '*AudioFormatPickerTest'`
Expected: FAIL — `Unresolved reference 'pickAudioFormat'`.

- [x] **Step 3: Implement `pickAudioFormat`**

Rank by: audio-only before muxed; then higher `bitrate`; then higher `itag` for a deterministic tie-break. Treat a format as playable when `url != null || signatureCipher != null || cipher != null`, and as audio-bearing when `mimeType` starts with `audio/` or does not start with `video/`.

- [x] **Step 4: Run the tests to verify they pass**

Run: `./gradlew :desktop:test --tests '*AudioFormatPickerTest'`
Expected: PASS, 7 tests (one per rule).

- [x] **Step 5: Commit**

```bash
git add desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/stream/AudioFormatPicker.kt desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/stream/AudioFormatPickerTest.kt
git commit -m "feat(desktop): pick the best playable audio format, muxed included"
```

---

### Task 3: The resolver, and failures a user can act on

**Files:**
- Create: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/stream/StreamResolver.kt`
- Create: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/stream/InnerTubeStreamResolver.kt`
- Test: `desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/stream/InnerTubeStreamResolverTest.kt`

**Interfaces:**
- Produces:
  - `data class ResolvedStream(val url: String, val mimeType: String, val bitrate: Int, val expiresAtMs: Long?)`
  - `class StreamResolveException(message: String, cause: Throwable? = null) : Exception(message, cause)`
  - `fun interface StreamResolver { suspend fun resolve(videoId: String): ResolvedStream }`
  - `class InnerTubeStreamResolver(private val now: () -> Long = System::currentTimeMillis) : StreamResolver`
  - `internal fun isFresh(expiresAtMs: Long?, nowMs: Long, safetyMs: Long = 60_000L): Boolean`

**Note on the cache:** `InnerTubeStreamResolver` caches by video id. `expiresAtMs` is derived from `streamingData.expiresInSeconds`; when that is null (live streams), treat the entry as immediately stale so it is always re-resolved rather than guessed at.

- [x] **Step 1: Write the failing tests**

```kotlin
@Test
fun `an expired cached url is not considered fresh`() {
    val now = 1_000_000L
    assertFalse(isFresh(expiresAtMs = now + 30_000L, nowMs = now))   // inside the 60s safety margin
    assertTrue(isFresh(expiresAtMs = now + 600_000L, nowMs = now))
}

@Test
fun `a stream with no expiry is never fresh`() {
    // Live streams carry no expiresInSeconds; guessing a lifetime would serve a dead URL.
    assertFalse(isFresh(expiresAtMs = null, nowMs = 1_000_000L))
}

@Test
fun `a failing player response is reported in words a user can act on`() = runBlocking {
    val failure = runCatching { resolverWithFailingPlayer().resolve("abc123") }.exceptionOrNull()
    assertTrue(failure is StreamResolveException)
    val message = failure!!.message.orEmpty()
    assertTrue("must name the video", message.contains("abc123"))
    assertFalse("must not leak raw json", message.contains("{"))
    assertTrue("must suggest why", message.contains("private", ignoreCase = true) || message.contains("restricted", ignoreCase = true))
}
```

- [x] **Step 2: Run them to verify they fail**

Run: `./gradlew :desktop:test --tests '*InnerTubeStreamResolverTest'`
Expected: FAIL — unresolved references to `isFresh`, `StreamResolveException`, `InnerTubeStreamResolver`.

- [x] **Step 3: Implement the interface, the exception, `isFresh`, and `InnerTubeStreamResolver`**

`resolve` does, in this order:

1. **Ensure visitor data once per process** — if `YouTube.visitorData == null`, call
   `YouTube.visitorData()` and set it. Without this the bot check fires; it is the difference
   between the measured 12/12 success and near-total failure. Guard it with a `Mutex` so parallel
   resolutions do not fetch twice.
2. For each client in `DESKTOP_CLIENTS = listOf(VISIONOS, ANDROID_VR_1_65_10)`:
   `YouTube.player(videoId, client = client)` → `pickAudioFormat(streamingData.adaptiveFormats)` →
   `NewPipeUtils.getStreamUrl(format, videoId, client)`. Return the first `ResolvedStream` obtained.
3. Only if every client fails, throw `StreamResolveException` naming the video id and the likely
   reasons (private, age-restricted, region-blocked, or "this video needs a YouTube sign-in").

The per-client loop matters because the two clients expose different format sets (visionOS
returned 17–20, Android VR 19–24 on the same videos) and one can succeed where the other is
refused. Do **not** add `WEB_REMIX`, `WEB`, `MWEB` or `MOBILE` to that list: each requires a
BotGuard PO token that this build cannot mint, so they only add latency before the same failure.

Every failure path wraps in `StreamResolveException` with a message naming the video id. Never let
a `Result` stay unhandled and never interpolate the raw response.

- [x] **Step 4: Run the tests to verify they pass**

Run: `./gradlew :desktop:test --tests '*InnerTubeStreamResolverTest'`
Expected: PASS, 3 tests.

- [x] **Step 5: Commit**

```bash
git add desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/stream/StreamResolver.kt desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/stream/InnerTubeStreamResolver.kt desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/stream/InnerTubeStreamResolverTest.kt
git commit -m "feat(desktop): resolve video ids to stream urls with an expiry-aware cache"
```

---

### Task 4: Play the resolved URL, newest request wins

**Files:**
- Create: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/stream/LatestRequest.kt`
- Modify: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/player/VlcPlayerControl.kt`
- Modify: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/ui/DesktopApp.kt`
- Modify: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/Main.kt`
- Test: `desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/stream/LatestRequestTest.kt`
- Test: `desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/player/VlcPlayerControlTest.kt` (update constructor calls)

**Interfaces:**
- Consumes: `StreamResolver.resolve(videoId): ResolvedStream`, `ResolvedStream.url`
- Produces:
  - `internal class LatestRequest { fun begin(): Int; fun isCurrent(token: Int): Boolean }`
  - `class VlcPlayerControl(factory: MediaPlayerFactory, resolver: StreamResolver)` — the existing 8 methods keep their signatures; `durationMs()` unchanged
  - `VlcPlayerControl.lastResolveError: String?` — the most recent user-facing failure, cleared on the next successful resolve

**Why the guard exists:** `playQueue` and `skipNext` are synchronous but resolution is not. Pressing next while track A is still resolving would otherwise let A's URL arrive late and start playing over B (Review Focus 5).

- [x] **Step 1: Write the failing guard test**

```kotlin
@Test
fun `a newer request supersedes an older one`() {
    val latest = LatestRequest()
    val first = latest.begin()
    val second = latest.begin()
    assertFalse("the superseded request must not win", latest.isCurrent(first))
    assertTrue(latest.isCurrent(second))
}
```

- [x] **Step 2: Run it to verify it fails**

Run: `./gradlew :desktop:test --tests '*LatestRequestTest'`
Expected: FAIL — `Unresolved reference 'LatestRequest'`.

- [x] **Step 3: Implement `LatestRequest`**

Two methods over an `Int` counter. Not thread-safe by design if called only from the player's serial coroutine; if you call it from two threads, make it `AtomicInteger`.

- [x] **Step 4: Run it to verify it passes**

Run: `./gradlew :desktop:test --tests '*LatestRequestTest'`
Expected: PASS.

- [x] **Step 5: Make `VlcPlayerControl` resolve before playing**

Change the constructor to take a `StreamResolver`. In `playQueue` and both skip methods, take a token from `LatestRequest`, launch on the existing `scope`, call `resolver.resolve(track.id)`, and only if `isCurrent(token)` then `player.media().play(resolved.url)` and `applySeekWhenReady(positionMs)`. On failure, set `lastResolveError` and leave the queue index untouched so the UI still shows the track. Update the queue/index under the existing lock *before* resolving, so `currentState()` reports the requested track immediately.

- [x] **Step 6: Show the error in the UI**

Add `resolveError: String?` as a `DesktopApp` parameter and render it under the artist line in `onSurfaceVariant`, when non-null. Pass `control.lastResolveError` from `Main`.

- [x] **Step 7: Update the existing engine tests and run everything**

`VlcPlayerControlTest` constructs `VlcPlayerControl` via `openVlcPlayer()`. Give the test a resolver that returns the file's own path as the URL, so the existing local-file assertions keep their meaning.

Run: `./gradlew :desktop:test`
Expected: PASS. The 8 existing playback tests still pass; the suite grows by the guard test.

- [x] **Step 8: Commit**

```bash
git add desktop/src/main desktop/src/test
git commit -m "feat(desktop): resolve stream urls before playback, newest request wins"
```

---

### Task 5: Prove the whole chain end to end

**Files:**
- Create: `desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/stream/LivePlaybackTest.kt`

**Interfaces:**
- Consumes: `InnerTubeStreamResolver`, `VlcPlayerControl`, `openVlcPlayer`'s availability check
- Produces: no new API

- [x] **Step 1: Write the gated end-to-end test**

```kotlin
@Test
fun `a real youtube track resolves and actually plays`() {
    assumeTrue("set ARCHIVETUNE_NETWORK_TESTS=1", networkTestsEnabled())
    assumeTrue("VLC is not installed", vlcPresent())
    val id = System.getenv("ARCHIVETUNE_TEST_VIDEO_ID") ?: "dQw4w9WgXcQ"
    val control = openVlcPlayerWith(InnerTubeStreamResolver()).getOrThrow()

    control.playQueue(listOf(track(id)), index = 0, positionMs = 0L, title = null)
    assertTrue("never started playing", waitUntil(30_000) { control.currentState()?.playing == true })

    val first = control.currentState()!!.positionMs
    Thread.sleep(1_500)
    val second = control.currentState()!!.positionMs
    assertTrue("position did not advance: $first -> $second", second > first)
    control.close()
}
```

Resolution is slower than a local file, so the start timeout is 30 s rather than the 10 s the local-file tests use.

- [x] **Step 2: Run it with the network enabled**

Run: `$env:ARCHIVETUNE_NETWORK_TESTS = "1"; ./gradlew :desktop:test --tests '*LivePlaybackTest' --info`
Expected: PASS. Audio is produced by real VLC from a real `googlevideo` URL.

- [x] **Step 3: Run the whole suite without the network**

Run: `./gradlew :desktop:test`
Expected: PASS, with the network-gated tests reported as skipped and everything else green. This is the state CI and contributors see.

- [x] **Step 4: Commit**

```bash
git add desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/stream/LivePlaybackTest.kt
git commit -m "test(desktop): prove a real youtube track resolves and plays"
```

---

### Task 6: Document what changed

**Files:**
- Modify: `docs/desktop.md`

- [x] **Step 1: Update the doc**

- Move "Stream resolution" out of **What does not exist yet** and into **What works today**, naming the composition (`YouTube.player` + `NewPipeUtils.getStreamUrl`) and that `:core` is the shared layer.
- Add the two gated tests to **Verification status** with the command that runs them.
- Keep "Browsing UI" and "Devices-sync peer" in the not-yet table — neither is part of this milestone.
- Add one line to the constraints list: `:core` is a submodule, consumed but not modified.
- Note the resolution latency honestly: a track now takes a network round trip before audio starts, so the transport shows the requested track while `playing` is still false.

- [x] **Step 2: Commit**

```bash
git add docs/desktop.md
git commit -m "docs(desktop): stream resolution is implemented; browsing and sync are not"
```

---

## Self-Review

**Spec coverage:** Milestone 2 of the spec ("Stream resolution — YouTube audio resolves and plays on JVM", and its falsifiable check "a real track resolves and plays; logged URL, not a mocked one") is covered by Tasks 1–3 for resolution and Tasks 4–5 for playback. The spec's reuse-ledger entry for `:core` is what Task 1 makes literal. The spec's top risk — PO-token/throttling walls — is deliberately Task 1, before anything is built on top of it, and Task 1 has an explicit stop condition. Milestones 3–6 stay out of scope; the spec's own milestone table splits them.

**Step scan:** every step names a file or a command with an expected outcome. Task 2's format rules are a table rather than prose so each row is one test. Task 4 does not restate vlcj calls — the existing engine code already shows them, and the change is the ordering, which the guard test pins.

**Type consistency:** `ResolvedStream` is defined once in Task 3 and consumed by Task 4 and Task 5. `StreamResolver` is a `fun interface` so Task 4's test can pass a lambda. `pickAudioFormat` is named identically in Tasks 2 and 3. `LatestRequest.begin()/isCurrent()` match between Tasks 4's test and its step. `lastResolveError` is the exact name passed to `DesktopApp` in Step 6.

**Review Focus tests:** 1 → Task 2 `a muxed-only video still yields a playable format`. 2 → Task 3 `a failing player response is reported in words a user can act on`. 3 → Task 3 `an expired cached url is not considered fresh`. 4 → Task 2 live-stream row plus Task 3 `a stream with no expiry is never fresh`. 5 → Task 4 `a newer request supersedes an older one`.

**Proportion:** six tasks for one milestone because Task 1 is a measurement that can invalidate the other five, and Task 5 is a real play rather than a mocked one. The plan specifies rules and signatures, not bodies.
