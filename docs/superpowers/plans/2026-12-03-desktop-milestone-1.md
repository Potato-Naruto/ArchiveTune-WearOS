# ArchiveTune Desktop — Milestone 1 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Stand up a `:desktop` JVM module that opens a Compose Desktop window, plays audio through VLCJ, and lives in the system tray.

**Architecture:** A new `:desktop` module (`kotlin("jvm")` + `org.jetbrains.compose`) depends on `:devicesync` for the player contract. The `PlaybackSink`/`PlayerControl` seam currently split across `:app` is lifted into `:devicesync` first, so the desktop reuses the exact class and tests the phone already ships instead of growing a divergent twin. VLCJ implements `PlayerControl`; `ControlPlaybackSink` — moved, not rewritten — maps remote commands onto it.

**Tech Stack:** Kotlin 2.4.0, Gradle 9.6.1, JDK 21, Compose Multiplatform 1.13.0, VLCJ 4.12.1, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-12-03-desktop-app-design.md`

## Global Constraints

- `jvmToolchain(21)` on `:desktop`; the build already runs JDK 21.0.7.
- Compose Multiplatform `1.13.0`; the compose compiler plugin stays `version.ref = "kotlin"` (2.4.0).
- `:desktop` must **not** be added to the Android flavor matrix, and must not depend on `:app`.
- `:desktop` may not declare its own repositories — `settings.gradle.kts` sets `RepositoriesMode.FAIL_ON_PROJECT_REPOS`.
- Every new `.kt` file carries the GPL header banner used by every other file in the tree.
- `applicationId` (`moe.rukamori.archivetune`) is untouched; no Android source changes beyond the seam lift in Task 2.
- Target is Windows 10/11 x86-64 only. Do not add Linux/macOS packaging paths.
- Never claim a manual verification step passed without having run it. Steps marked **MANUAL** require a human at the machine.

## Review Focus

1. **VLC is not installed.** `NativeDiscovery.discover()` returns false and `MediaPlayerFactory` throws. The user must get a readable message naming VLC, not a stack trace and not a dead transport bar.
2. **Unsupported or corrupt file.** Playback must fail visibly; the UI must not sit on "playing" in silence.
3. **Window at minimum size or an extreme aspect ratio.** The transport bar must stay usable with no clipping and no crash.
4. **Closing the window while a track plays.** Audio must keep playing and the app must stay reachable from the tray — never an orphaned process making noise with no way to stop it.
5. **Seek on a track of unknown duration.** Must be a no-op, not an exception.

---

### Task 1: `:desktop` module opens a Compose window

This is the toolchain spike. If CMP 1.13.0 cannot coexist with Kotlin 2.4.0 / Gradle 9.6.1 / AGP 9.2.1 in this build, it fails here, in one file, before any real code exists.

**Files:**
- Modify: `settings.gradle.kts` (add `include(":desktop")` after `include(":devicesync")`)
- Modify: `gradle/libs.versions.toml` (add `composeMultiplatform` version + plugin alias)
- Create: `desktop/build.gradle.kts`
- Create: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/Main.kt`

**Interfaces:**
- Consumes: nothing.
- Produces: the `:desktop` Gradle module and `moe.rukamori.archivetune.desktop.MainKt` as its entry point.

- [ ] **Step 1: Add the version and plugin alias**

In `gradle/libs.versions.toml`, under `[versions]`:

```toml
composeMultiplatform = "1.13.0"
```

Under `[plugins]`, beside `compose-compiler`:

```toml
compose-multiplatform = { id = "org.jetbrains.compose", version.ref = "composeMultiplatform" }
```

Do not change the existing `compose = "1.12.0-beta02"` entry — that is AndroidX Compose, a different artifact set.

- [ ] **Step 2: Register the module**

In `settings.gradle.kts`, after `include(":devicesync")`:

```kotlin
include(":desktop")
```

- [ ] **Step 3: Create `desktop/build.gradle.kts`**

```kotlin
/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 * Portions © vossgraves — github.com/vossgraves
 */

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.coroutines.core)
    testImplementation(libs.junit)
}

compose.desktop {
    application {
        mainClass = "moe.rukamori.archivetune.desktop.MainKt"
    }
}
```

- [ ] **Step 4: Create the minimal window**

`desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/Main.kt`:

```kotlin
package moe.rukamori.archivetune.desktop

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "ArchiveTune",
        state = rememberWindowState(size = DpSize(1280.dp, 800.dp)),
    ) {
        MaterialTheme {
            Surface {
                Text("ArchiveTune Desktop")
            }
        }
    }
}
```

- [ ] **Step 5: Verify the spike**

Run: `./gradlew :desktop:run`

Expected: a 1280×800 window titled "ArchiveTune" showing "ArchiveTune Desktop". Gradle does not exit until the window is closed.

If the compose compiler plugin rejects Kotlin 2.4.0, or the `org.jetbrains.compose` plugin fails to resolve, **stop and report** — every later task depends on this succeeding. Do not work around it by downgrading Kotlin: that would change the Android app's compiler.

- [ ] **Step 6: Commit**

```bash
git add settings.gradle.kts gradle/libs.versions.toml desktop/build.gradle.kts \
  desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/Main.kt
git commit -m "build(desktop): add Compose Desktop module and minimal window"
```

---

### Task 2: Lift the player seam into `:devicesync`

`PlayerControl` and `AndroidPlaybackSink` are already pure JVM — no Media3 types, no `android.*` imports — but they live in `:app`, which `:desktop` cannot depend on. Moving them gives both platforms one contract and one set of tests instead of two that drift.

**Files:**
- Create: `devicesync/src/main/kotlin/moe/rukamori/archivetune/devicesync/session/PlayerControl.kt`
- Create: `devicesync/src/main/kotlin/moe/rukamori/archivetune/devicesync/session/ControlPlaybackSink.kt`
- Create: `devicesync/src/test/kotlin/moe/rukamori/archivetune/devicesync/session/ControlPlaybackSinkTest.kt`
- Delete: `app/src/main/kotlin/moe/rukamori/archivetune/devicesync/PlayerControl.kt`
- Delete: `app/src/main/kotlin/moe/rukamori/archivetune/devicesync/AndroidPlaybackSink.kt`
- Delete: `app/src/test/kotlin/moe/rukamori/archivetune/devicesync/AndroidPlaybackSinkTest.kt`
- Modify: `app/src/main/kotlin/moe/rukamori/archivetune/devicesync/DeviceSyncManager.kt:90` and its imports
- Modify: `app/src/main/kotlin/moe/rukamori/archivetune/devicesync/PlayerConnectionControl.kt` imports

**Interfaces:**
- Consumes: `PlaybackSink`, `DeviceState`, `QueueSnapshot`, `TrackRef` (all already in `:devicesync`).
- Produces: `moe.rukamori.archivetune.devicesync.session.PlayerControl` with methods `pause()`, `resume()`, `skipNext()`, `skipPrevious()`, `seekTo(positionMs: Long)`, `playQueue(tracks: List<TrackRef>, index: Int, positionMs: Long, title: String?)`, `currentState(): DeviceState?`, `currentQueue(): QueueSnapshot?`; and `ControlPlaybackSink(control: PlayerControl) : PlaybackSink`.

- [ ] **Step 1: Move `PlayerControl` unchanged except its package**

Copy `app/.../devicesync/PlayerControl.kt` to `devicesync/.../devicesync/session/PlayerControl.kt`, change `package moe.rukamori.archivetune.devicesync` to `package moe.rukamori.archivetune.devicesync.session`, and drop the now-redundant `import moe.rukamori.archivetune.devicesync.session.DeviceState` / `QueueSnapshot` lines. Keep the KDoc, but change the sentence naming `AndroidPlaybackSink` to name `ControlPlaybackSink`.

- [ ] **Step 2: Move the sink, renamed**

Create `devicesync/.../devicesync/session/ControlPlaybackSink.kt` as the body of the old `AndroidPlaybackSink`, with:

```kotlin
class ControlPlaybackSink(
    private val control: PlayerControl,
) : PlaybackSink {
```

Package `moe.rukamori.archivetune.devicesync.session`. Update the KDoc: it is no longer "for the phone", it is the shared sink that maps a `PlaybackSink` onto any platform's `PlayerControl`. Keep `state()` returning `emptyFlow()` and keep its explanation, generalised: the host pushes state from `PlayerControl.currentState` on its own heartbeat on both platforms.

- [ ] **Step 3: Move the test, renamed**

Copy `app/src/test/kotlin/.../devicesync/AndroidPlaybackSinkTest.kt` to `devicesync/src/test/kotlin/.../devicesync/session/ControlPlaybackSinkTest.kt`. Rename the class to `ControlPlaybackSinkTest` and every `AndroidPlaybackSink(records)` to `ControlPlaybackSink(records)`. Change the package to `moe.rukamori.archivetune.devicesync.session` and drop the now-same-package `DeviceState`/`QueueSnapshot` imports. Keep all 8 assertions exactly as they are — this move must not change a single expected value.

- [ ] **Step 4: Update the three `:app` call sites**

- `DeviceSyncManager.kt`: `AndroidPlaybackSink(control)` → `ControlPlaybackSink(control)`, plus `import moe.rukamori.archivetune.devicesync.session.ControlPlaybackSink`.
- `PlayerConnectionControl.kt`: add `import moe.rukamori.archivetune.devicesync.session.PlayerControl` and remove any import of the old package-local `PlayerControl`.
- Remove the now-unused `PlayerControl` import wherever the compiler reports it.

- [ ] **Step 5: Delete the three moved files from `:app`**

```bash
git rm app/src/main/kotlin/moe/rukamori/archivetune/devicesync/PlayerControl.kt \
       app/src/main/kotlin/moe/rukamori/archivetune/devicesync/AndroidPlaybackSink.kt \
       app/src/test/kotlin/moe/rukamori/archivetune/devicesync/AndroidPlaybackSinkTest.kt
```

- [ ] **Step 6: Verify `:devicesync` still passes all its tests**

Run: `./gradlew :devicesync:test`

Expected: `BUILD SUCCESSFUL`, and the count rises from 56 to 64 (the 8 moved tests now live here).

- [ ] **Step 7: Verify `:app` still compiles against the moved types**

Run: `./gradlew :app:compileGmsMobileUniversalDebugKotlin`

Expected: `BUILD SUCCESSFUL`. This is the step that catches a missed import; it takes several minutes.

- [ ] **Step 8: Commit**

```bash
git add -A devicesync app/src/main/kotlin/moe/rukamori/archivetune/devicesync \
  app/src/test/kotlin/moe/rukamori/archivetune/devicesync
git commit -m "refactor(devicesync): lift PlayerControl and the playback sink into :devicesync"
```

---

### Task 3: VLC availability and error surfacing

The unit-testable half of VLCJ is the part that decides whether VLC is usable and what to say when it is not. The engine itself is verified by hand in Task 4.

**Files:**
- Create: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/player/VlcAvailability.kt`
- Create: `desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/player/VlcAvailabilityTest.kt`

**Interfaces:**
- Produces: `sealed interface VlcAvailability` with `object Ready : VlcAvailability` and `data class Missing(val message: String) : VlcAvailability`; `fun checkVlc(discover: () -> Boolean, vlcHome: String?): VlcAvailability`.

- [ ] **Step 1: Write the failing test**

`VlcAvailabilityTest.kt`:

```kotlin
@Test
fun `ready when discovery finds a vlc installation`() {
    val result = checkVlc(discover = { true }, vlcHome = null)
    assertEquals(VlcAvailability.Ready, result)
}

@Test
fun `missing names vlc and the app when discovery fails`() {
    val result = checkVlc(discover = { false }, vlcHome = null)
    assertTrue(result is VlcAvailability.Missing)
    val message = (result as VlcAvailability.Missing).message
    assertTrue(message.contains("VLC"))
    assertTrue(message.contains("ArchiveTune"))
}

@Test
fun `missing mentions the override when a vlc home is set but unusable`() {
    val result = checkVlc(discover = { false }, vlcHome = "C:\\nope")
    assertTrue((result as VlcAvailability.Missing).message.contains("C:\\nope"))
}

@Test
fun `a throwing discovery is reported, not propagated`() {
    val result = checkVlc(discover = { throw RuntimeException("boom") }, vlcHome = null)
    assertTrue(result is VlcAvailability.Missing)
}
```

- [ ] **Step 2: Run it and watch it fail**

Run: `./gradlew :desktop:test --tests '*VlcAvailabilityTest'`

Expected: FAIL — `checkVlc` and `VlcAvailability` are unresolved.

- [ ] **Step 3: Implement `VlcAvailability.kt`**

```kotlin
sealed interface VlcAvailability {
    data object Ready : VlcAvailability
    data class Missing(val message: String) : VlcAvailability
}

fun checkVlc(discover: () -> Boolean, vlcHome: String?): VlcAvailability
```

`checkVlc` calls `discover()` inside a `runCatching`; a throw is treated as "not found", never propagated. On failure it returns `Missing` with a message that names VLC, names ArchiveTune, and — when `vlcHome` is non-null — includes that path and says it did not work. It must not include a stack trace.

- [ ] **Step 4: Run the test to green**

Run: `./gradlew :desktop:test --tests '*VlcAvailabilityTest'`

Expected: PASS, 4 tests.

- [ ] **Step 5: Commit**

```bash
git add desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/player/VlcAvailability.kt \
  desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/player/VlcAvailabilityTest.kt
git commit -m "feat(desktop): detect a usable VLC install and explain its absence"
```

---

### Task 4: `VlcPlayerControl` plays audio

**Files:**
- Modify: `desktop/build.gradle.kts` (add VLCJ dependencies)
- Create: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/player/VlcPlayerControl.kt`

**Interfaces:**
- Consumes: `PlayerControl` from Task 2; `checkVlc` from Task 3.
- Produces: `class VlcPlayerControl(factory: MediaPlayerFactory) : PlayerControl, AutoCloseable`.

- [ ] **Step 1: Add the dependencies**

In `desktop/build.gradle.kts`:

```kotlin
implementation(libs.vlcj)
implementation(libs.vlcj.natives)
```

In `gradle/libs.versions.toml`, under `[versions]`: `vlcj = "4.12.1"`. Under `[libraries]`:

```toml
vlcj = { module = "uk.co.caprica:vlcj", version.ref = "vlcj" }
vlcj-natives = { module = "uk.co.caprica:vlcj-natives", version.ref = "vlcj" }
```

- [ ] **Step 2: Implement `VlcPlayerControl`**

Back it with a `MediaListPlayer` so the queue maps to `playQueue` directly:

- `playQueue(tracks, index, positionMs, title)` — clear the media list, add one `factory.media().newMedia(track.id)` per track, `controls().play(index)`, then `setTime(positionMs)`.
- `pause()` / `resume()` — `mediaPlayer().controls().setPause(true/false)`.
- `skipNext()` / `skipPrevious()` — `controls().playNext()` / `playPrevious()`.
- `seekTo(positionMs)` — guard on `status().length() <= 0` and return without seeking; this is Review Focus 5.
- `currentState()` — build `DeviceState` from `status().isPlaying`, `status().time()`, the list index and the list size; return null when the list is empty.
- `currentQueue()` — return null; the desktop does not hand off a queue it cannot resolve to playable URLs in this milestone.
- `close()` — `release()` the list player and the media player.

Take `title` and ignore it: `TrackRef.title` is already on the wire and the media list is built from `track.id`.

- [ ] **Step 3: Wire the factory with the availability check**

At startup: `checkVlc(NativeDiscovery()::discover, System.getenv("VLC_HOME"))`. On `Missing`, show the message in the window body and do not construct a factory — constructing it is what throws.

- [ ] **Step 4: MANUAL verification**

Run `./gradlew :desktop:run`, then use the window's transport to play a local `.mp3` and a local `.flac`. Expected: audio is audible, pause/resume/next/previous/seek all take effect, and the progress position advances. Then uninstall or rename VLC (or set `VLC_HOME` to a bad path) and relaunch: expected is the `Missing` message, not a crash.

Do not mark this step done on the strength of a compile.

- [ ] **Step 5: Commit**

```bash
git add gradle/libs.versions.toml desktop/build.gradle.kts \
  desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/player/VlcPlayerControl.kt
git commit -m "feat(desktop): play audio through VLCJ behind the shared PlayerControl seam"
```

---

### Task 5: Minimal player surface

**Files:**
- Create: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/ui/DesktopApp.kt`
- Modify: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/Main.kt`

**Interfaces:**
- Consumes: `VlcPlayerControl`, `VlcAvailability`.
- Produces: `@Composable fun DesktopApp(control: PlayerControl, availability: VlcAvailability)`.

- [ ] **Step 1: Build the surface**

A `Scaffold`-free `Column` filling the window: a title row, a body that is either the availability message or the now-playing title, and a transport row pinned to the bottom with previous / play-pause / next and a seek slider. An "Open files…" button opens an AWT `FileChooser` filtered to `mp3`, `flac`, `m4a`, `opus`, `ogg`, `wav`, and calls `control.playQueue` with the chosen files. Minimum window size 900×600 via `rememberWindowState` plus `Window`'s `resizable = true`.

Play/pause must read from `control.currentState()` so the button reflects reality rather than a local boolean that can drift from the engine.

- [ ] **Step 2: MANUAL verification, including Review Focus 3**

Run `./gradlew :desktop:run`. Open several files at once, play, and confirm the transport row stays usable when the window is dragged down to its minimum and stretched to a very wide, short shape. Resize while a track plays: audio must not stop or stutter.

- [ ] **Step 3: Commit**

```bash
git add desktop/src/main/kotlin/moe/rukamori/archivetune/desktop
git commit -m "feat(desktop): minimal player surface with transport and file open"
```

---

### Task 6: Tray and close-to-tray lifecycle

**Files:**
- Create: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/TrayController.kt`
- Modify: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/Main.kt`

**Interfaces:**
- Consumes: `PlayerControl`.
- Produces: `class TrayController(control: PlayerControl, onShow: () -> Unit, onQuit: () -> Unit)` with `fun install(): Boolean` and `fun dispose()`.

- [ ] **Step 1: Implement the tray**

`SystemTray.isSupported()` is checked first; when false, `install()` returns false and the window keeps a normal close button that exits — the app must remain usable without a tray. When true, install an `AWT` tray icon whose popup has Show, Play/Pause, Next, Previous, and Quit.

- [ ] **Step 2: Route window close to the tray**

`Window(onCloseRequest = ...)` hides the window instead of exiting **only when the tray installed successfully and playback is active or paused mid-track**. Quit from the tray is the only path that calls `exitApplication` and `control.close()`. This is Review Focus 4: never leave audio playing with no visible way to stop it — if the tray failed to install, closing must stop playback and exit.

- [ ] **Step 3: MANUAL verification, including Review Focus 4**

Run `./gradlew :desktop:run`, start a track, click the window's close button. Expected: the window disappears from the taskbar, audio continues, the tray icon remains, and Quit stops playback and ends the process. Confirm in Task Manager that no `java` process survives after Quit.

- [ ] **Step 4: Commit**

```bash
git add desktop/src/main/kotlin/moe/rukamori/archivetune/desktop
git commit -m "feat(desktop): tray icon and close-to-tray playback lifecycle"
```

---

### Task 7: Document how to run it

**Files:**
- Create: `docs/desktop.md`

- [ ] **Step 1: Write the doc**

Cover: prerequisites (JDK 21, VLC 3.x installed or `VLC_HOME` set), `./gradlew :desktop:run`, what is implemented so far, what is not (browsing UI, stream resolution, sync peer, packaging), and the manual checks from Tasks 4–6 stated as **unverified until run**.

- [ ] **Step 2: Commit**

```bash
git add docs/desktop.md
git commit -m "docs: how to run the desktop app"
```

---

## Self-Review

**Spec coverage:** Milestones 0 and 1 of `docs/superpowers/specs/2026-12-03-desktop-app-design.md` are covered by Tasks 1–6. Milestones 2–6 (stream resolution, sync peer, browsing UI, player surface, packaging) are deliberately out of this plan and will each get their own — the spec's own milestone table splits them, and each produces working software alone. The design doc's "reuse ledger" entry for `:devicesync` is what Task 2 makes literal.

**Step scan:** every step names a file, a signature, or a command with an expected result. The VLCJ adapter's step names the mapping per method rather than transcribing vlcj calls, because the vlcj 4 API names are discoverable from the dependency and the mapping is the decision.

**Type consistency:** `PlayerControl` methods are used identically in Tasks 2 and 4. `ControlPlaybackSink` is the name in both Task 2 and the `:app` call-site update. `VlcAvailability.Missing.message` is the property asserted in Task 3 and displayed in Task 4. `DesktopApp(control, availability)` matches what Task 4's wiring produces.

**Review Focus tests:** #1 is Task 3's `missing names vlc` test plus Task 4's manual check. #2 is Task 4's manual check. #3 and #4 are Task 5 and Task 6 manual checks — neither is unit-testable without a display. #5 is the `status().length() <= 0` guard in Task 4.

**Proportion:** the plan is longer than the milestone it covers because four of the seven tasks end in manual verification, and a manual step has to say exactly what to look for or it is not a check.
