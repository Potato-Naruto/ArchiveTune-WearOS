# Desktop playlist detail and full-length queues Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Let desktop users open a YouTube Music playlist, see every song in it, and explicitly play or enqueue it, with queues that hold 2,000+ tracks.

**Architecture:** Core gains a strict, full-pagination variant of its existing playlist-completion helper. The desktop repository uses it; a new app-scoped `PlaylistDetailController` owns the detail view state; `DesktopApp` renders the detail inside the Library tab; `VlcPlayerControl` gains a local append operation that leaves the current track untouched.

**Tech Stack:** Kotlin/JVM 21, Compose Multiplatform 1.13.0 (Material 3), VLCJ, JUnit 4, kotlinx-coroutines-test.

**Spec:** `docs/superpowers/specs/2026-12-04-desktop-playlist-detail-queue-design.md`

## Global Constraints

- JDK 21 and the Gradle wrapper (`.\gradlew.bat`); do not change toolchain or Gradle versions.
- Do not modify `devicesync/.../session/PlayerControl.kt`, any wire model, `:app`, or any phone code. This feature is desktop-local.
- No queue cap and no `.take(...)` on playlist tracks. A 2,000-track playlist must arrive whole.
- Keep the GPL header banner on every new `.kt` file.
- Match surrounding style; there is no formatter task.
- Tests are JUnit 4. Controller tests follow `BrowseControllerTest`: `TestScope`, `UnconfinedTestDispatcher(testScheduler)`, and a per-test `CoroutineScope` that is cancelled in `finally`.
- `org.gradle.caching=true` is enabled: use `--no-build-cache` for the final verification run, and trust JUnit XML timestamps over a cached `UP-TO-DATE`.
- Commit after each task. Do not push or publish; the human decides when this leaves the machine.

## Review Focus

These are the failure modes most likely to bite a user, each pinned by a test in the task that owns the code:

1. A continuation request fails halfway through a playlist: the detail must show an error, never a short list that looks complete. (Task 1)
2. YouTube repeats or cycles a continuation token: the loader must terminate instead of hanging forever. (Task 1)
3. The user opens another playlist before the first finishes loading: the first answer must not overwrite the second. (Task 3)
4. **Add to queue** is pressed while a track is playing: the current track, its index, and playback must not be disturbed. (Task 4)
5. A playlist with 2,000+ tracks reaches the detail list and the queue tab without truncation or layout failure. (Tasks 2, 3, 5)

---

### Task 1: Strict full-playlist completion in core

**Files:**
- Modify: `core/src/main/kotlin/moe/rukamori/archivetune/innertube/utils/Utils.kt` (beside `completed()`)
- Modify: `core/build.gradle.kts` (test dependencies)
- Test: `core/src/test/kotlin/moe/rukamori/archivetune/innertube/utils/PlaylistCompletionTest.kt` (create; core has no test source set yet)

**Interfaces:**
- Consumes: `PlaylistPage`, `PlaylistContinuationPage`, `SongItem`, `PlaylistItem`, `Artist`; the existing internal `completePlaylistPage(page, fetchContinuationPage)`.
- Produces:
  - `suspend fun Result<PlaylistPage>.completedOrThrow(): Result<PlaylistPage>`
  - `internal suspend fun Result<PlaylistPage>.completedOrThrow(fetchContinuation: suspend (String, String?) -> PlaylistContinuationPage?): Result<PlaylistPage>`

- [ ] **Step 1: Write the failing tests**

Create `PlaylistCompletionTest.kt` with four tests. `pageFor` returns 100 songs per page; the first page holds songs 0-99 with continuation `c-1`; page `c-24` holds songs 2400-2499 and ends the feed.

```kotlin
class PlaylistCompletionTest {
    @Test
    fun `a 2500-song playlist is fetched to the end`() =
        runBlocking {
            val page =
                Result.success(page(songs = 0 until 100, continuation = "c-1"))
                    .completedOrThrow { continuation, _ -> pageFor(continuation) }
                    .getOrThrow()
            assertEquals(2_500, page.songs.size)
            assertNull(page.songsContinuation)
            assertNull(page.continuation)
        }

    @Test
    fun `a playlist with no continuation is not fetched again`() =
        runBlocking {
            var fetches = 0
            val page =
                Result.success(page(songs = 0 until 40, continuation = null))
                    .completedOrThrow { _, _ -> fetches++; null }
                    .getOrThrow()
            assertEquals(40, page.songs.size)
            assertEquals(0, fetches)
        }

    @Test
    fun `a failing continuation is a failure, not a short success`() =
        runBlocking {
            val result =
                Result.success(page(songs = 0 until 100, continuation = "c-1"))
                    .completedOrThrow { _, _ -> throw IllegalStateException("offline") }
            assertTrue(result.isFailure)
            assertEquals("offline", result.exceptionOrNull()?.message)
        }

    @Test
    fun `a repeated continuation token terminates`() =
        runBlocking {
            val page =
                Result.success(page(songs = 0 until 100, continuation = "same"))
                    .completedOrThrow { _, _ ->
                        PlaylistContinuationPage(
                            songs = (100 until 200).map(::song),
                            continuation = "same",
                        )
                    }.getOrThrow()
            assertEquals(200, page.songs.size)
        }

    private fun pageFor(continuation: String): PlaylistContinuationPage {
        val pageIndex = continuation.removePrefix("c-").toInt()
        val start = pageIndex * 100
        val end = if (pageIndex == 24) 2_500 else start + 100
        return PlaylistContinuationPage(
            songs = (start until end).map(::song),
            continuation = if (end >= 2_500) null else "c-${pageIndex + 1}",
        )
    }

    private fun page(songs: IntRange, continuation: String?) =
        PlaylistPage(
            playlist =
                PlaylistItem(
                    id = "playlist",
                    title = "Test playlist",
                    author = Artist(name = "Tester", id = null),
                    songCountText = "2,500 songs",
                    thumbnail = null,
                    playEndpoint = null,
                    shuffleEndpoint = null,
                    radioEndpoint = null,
                ),
            songs = songs.map(::song),
            songsContinuation = continuation,
            continuation = null,
        )

    private fun song(index: Int) =
        SongItem(
            id = "video-$index",
            title = "Song $index",
            artists = listOf(Artist(name = "Artist", id = null)),
            thumbnail = "https://example.invalid/$index.jpg",
            setVideoId = "set-$index",
        )
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat :core:test --tests "*PlaylistCompletionTest*" --console=plain`
Expected: compilation fails with `unresolved reference: completedOrThrow` (the function does not exist yet).

- [ ] **Step 3: Add the test dependency and implement `completedOrThrow`**

In `core/build.gradle.kts`, beside `testImplementation(libs.junit)`, add:

```kotlin
testImplementation(libs.coroutines.core)
```

In `Utils.kt`, below `Result<PlaylistPage>.completed()`, add:

```kotlin
/**
 * Like [completed], but a failed continuation fails the whole result instead of returning a short
 * playlist that looks complete. The desktop detail view uses this because a silently truncated
 * queue is worse than a retryable error.
 */
suspend fun Result<PlaylistPage>.completedOrThrow(): Result<PlaylistPage> =
    completedOrThrow { continuation, playlistId ->
        YouTube.playlistContinuation(continuation, playlistId).getOrThrow()
    }

internal suspend fun Result<PlaylistPage>.completedOrThrow(
    fetchContinuation: suspend (String, String?) -> PlaylistContinuationPage?,
): Result<PlaylistPage> =
    runCatching {
        val page = getOrThrow()
        completePlaylistPage(page) { continuation ->
            fetchContinuation(continuation, page.playlist.id)
        }
    }
```

`completePlaylistPage` already clears both continuations, de-duplicates entries, and stops on a repeated token, so it is reused unchanged.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat :core:test --tests "*PlaylistCompletionTest*" --console=plain`
Expected: `BUILD SUCCESSFUL`, 4 tests, 0 failures.

- [ ] **Step 5: Commit**

```bash
git add core/build.gradle.kts core/src/main/kotlin/moe/rukamori/archivetune/innertube/utils/Utils.kt core/src/test/kotlin/moe/rukamori/archivetune/innertube/utils/PlaylistCompletionTest.kt
git commit -m "feat(core): load every page of a playlist strictly"
```

---

### Task 2: Repository uses complete playlist loading

**Files:**
- Modify: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/account/LibraryRepository.kt`
- Test: `desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/account/LibraryRepositoryTest.kt` (create)

**Interfaces:**
- Consumes: `Result<PlaylistPage>.completedOrThrow()` from Task 1.
- Produces: `LibraryRepository(fetch, fetchSongs)` where `fetchSongs: suspend (String) -> Result<List<TrackRef>>`; `songs(playlistId: String): Result<List<TrackRef>>` keeps its signature.

- [ ] **Step 1: Write the failing tests**

```kotlin
class LibraryRepositoryTest {
    @Test
    fun `songs returns every track the loader produced`() =
        runBlocking {
            val tracks = (1..2_500).map(::track)
            val repository =
                LibraryRepository(
                    fetch = { Result.success(emptyList()) },
                    fetchSongs = { Result.success(tracks) },
                )
            val loaded = repository.songs("p1").getOrThrow()
            assertEquals(2_500, loaded.size)
            assertEquals("video-2500", loaded.last().id)
        }

    @Test
    fun `a failing loader is returned as a failure`() =
        runBlocking {
            val repository =
                LibraryRepository(
                    fetch = { Result.success(emptyList()) },
                    fetchSongs = { Result.failure(IllegalStateException("offline")) },
                )
            val result = repository.songs("p1")
            assertTrue(result.isFailure)
            assertEquals("offline", result.exceptionOrNull()?.message)
        }

    private fun track(index: Int) =
        TrackRef(
            id = "video-$index",
            title = "Song $index",
            artist = "Artist",
            durationMs = 180_000L,
        )
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat :desktop:test --tests "*LibraryRepositoryTest*" --no-build-cache --console=plain`
Expected: compilation fails because `LibraryRepository` has no `fetchSongs` parameter.

- [ ] **Step 3: Add the loader seam and use `completedOrThrow`**

Add `import moe.rukamori.archivetune.devicesync.wire.TrackRef` and `import moe.rukamori.archivetune.innertube.utils.completedOrThrow`. Change the constructor and `songs`:

```kotlin
class LibraryRepository(
    private val fetch: suspend () -> Result<List<PlaylistSummary>> = { fetchPlaylists() },
    private val fetchSongs: suspend (String) -> Result<List<TrackRef>> = { fetchPlaylistSongs(it) },
) {
    suspend fun songs(playlistId: String): Result<List<TrackRef>> =
        try {
            fetchSongs(playlistId)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (failure: Throwable) {
            Result.failure(failure)
        }
```

Add to the companion, replacing the body that called `YouTube.playlist(...).map { ... }`:

```kotlin
private suspend fun fetchPlaylistSongs(playlistId: String): Result<List<TrackRef>> {
    ensureVisitorDataOnce()
    return YouTube.playlist(playlistId).completedOrThrow().map { page ->
        page.songs.map { it.toTrackRef() }
    }
}
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat :desktop:test --tests "*LibraryRepositoryTest*" --no-build-cache --console=plain`
Expected: `BUILD SUCCESSFUL`, 2 tests, 0 failures.

- [ ] **Step 5: Commit**

```bash
git add desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/account/LibraryRepository.kt desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/account/LibraryRepositoryTest.kt
git commit -m "fix(desktop): load every page of a playlist"
```

---

### Task 3: Playlist detail controller

**Files:**
- Create: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/account/PlaylistDetailController.kt`
- Test: `desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/account/PlaylistDetailControllerTest.kt` (create)

**Interfaces:**
- Produces:
  - `data class PlaylistDetailState(val playlist: PlaylistSummary, val loading: Boolean = true, val tracks: List<TrackRef> = emptyList(), val error: String? = null)`
  - `class PlaylistDetailController(loadSongs: suspend (String) -> Result<List<TrackRef>>, scope: CoroutineScope)` with `var state: PlaylistDetailState?` (read-only), `fun open(playlist: PlaylistSummary)`, `fun retry()`, `fun close()`.

- [ ] **Step 1: Write the failing tests**

Use the `BrowseControllerTest` scope pattern. The fixture is `PlaylistSummary(id, title, author = null, thumbnail = null, songCountText = "2 songs")` and `track(index)` as in Task 2.

```kotlin
@Test
fun `opening a playlist publishes loading then all tracks`() =
    runTest {
        val gate = CompletableDeferred<Result<List<TrackRef>>>()
        withController(load = { gate.await() }) { controller ->
            controller.open(summary("p1"))
            assertTrue(controller.state!!.loading)
            assertEquals("p1", controller.state!!.playlist.id)
            runCurrent()

            gate.complete(Result.success((1..2_500).map(::track)))
            assertFalse(controller.state!!.loading)
            assertEquals(2_500, controller.state!!.tracks.size)
            assertNull(controller.state!!.error)
        }
    }

@Test
fun `a failure shows the message and stops loading`() =
    runTest {
        withController(load = { Result.failure(IllegalStateException("offline")) }) { controller ->
            controller.open(summary("p1"))
            runCurrent()
            assertFalse(controller.state!!.loading)
            assertEquals("offline", controller.state!!.error)
            assertTrue(controller.state!!.tracks.isEmpty())
        }
    }

@Test
fun `retry reloads the same playlist and recovers`() =
    runTest {
        var attempt = 0
        withController(
            load = {
                attempt++
                if (attempt == 1) {
                    Result.failure(IllegalStateException("offline"))
                } else {
                    Result.success(listOf(track(1)))
                }
            },
        ) { controller ->
            controller.open(summary("p1"))
            runCurrent()
            assertEquals("offline", controller.state!!.error)

            controller.retry()
            runCurrent()
            assertEquals("p1", controller.state!!.playlist.id)
            assertEquals(1, controller.state!!.tracks.size)
            assertNull(controller.state!!.error)
        }
    }

@Test
fun `an older load cannot overwrite a newer playlist`() =
    runTest {
        val gates = mutableListOf<CompletableDeferred<Result<List<TrackRef>>>>()
        withController(
            load = {
                gates += CompletableDeferred()
                gates.last().await()
            },
        ) { controller ->
            controller.open(summary("first"))
            runCurrent()
            controller.open(summary("second"))
            runCurrent()

            gates[1].complete(Result.success(listOf(track(2))))
            runCurrent()
            gates[0].complete(Result.success(listOf(track(1))))
            runCurrent()

            assertEquals("second", controller.state!!.playlist.id)
            assertEquals(listOf("video-2"), controller.state!!.tracks.map { it.id })
        }
    }

@Test
fun `closing clears the playlist and ignores a late answer`() =
    runTest {
        val gate = CompletableDeferred<Result<List<TrackRef>>>()
        withController(load = { gate.await() }) { controller ->
            controller.open(summary("p1"))
            runCurrent()
            controller.close()

            gate.complete(Result.success(listOf(track(1))))
            runCurrent()
            assertNull(controller.state)
        }
    }

private fun TestScope.withController(
    load: suspend (String) -> Result<List<TrackRef>>,
    block: (PlaylistDetailController) -> Unit,
) {
    val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
    try {
        block(PlaylistDetailController(load, scope))
    } finally {
        scope.cancel()
    }
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat :desktop:test --tests "*PlaylistDetailControllerTest*" --no-build-cache --console=plain`
Expected: compilation fails with `unresolved reference: PlaylistDetailController`.

- [ ] **Step 3: Implement the controller**

Create `PlaylistDetailController.kt` with the GPL banner. `open` cancels the previous job, publishes `PlaylistDetailState(playlist)` immediately, then launches:

```kotlin
fun open(playlist: PlaylistSummary) {
    inFlight?.cancel()
    state = PlaylistDetailState(playlist)
    inFlight = scope.launch {
        val result =
            try {
                loadSongs(playlist.id)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Throwable) {
                Result.failure(failure)
            }
        // A cancelled load must not write: the newer playlist owns the state.
        if (!isActive) return@launch
        result.fold(
            onSuccess = { tracks ->
                state = PlaylistDetailState(playlist, loading = false, tracks = tracks)
            },
            onFailure = { failure ->
                if (failure !is CancellationException) {
                    state =
                        PlaylistDetailState(
                            playlist = playlist,
                            loading = false,
                            error = failure.message ?: "Could not load this playlist.",
                        )
                }
            },
        )
    }
}

fun retry() {
    state?.let { open(it.playlist) }
}

fun close() {
    inFlight?.cancel()
    inFlight = null
    state = null
}
```

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat :desktop:test --tests "*PlaylistDetailControllerTest*" --no-build-cache --console=plain`
Expected: `BUILD SUCCESSFUL`, 5 tests, 0 failures.

- [ ] **Step 5: Commit**

```bash
git add desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/account/PlaylistDetailController.kt desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/account/PlaylistDetailControllerTest.kt
git commit -m "feat(desktop): add playlist detail state"
```

---

### Task 4: Append to the queue without interrupting playback

**Files:**
- Modify: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/player/VlcPlayerControl.kt` (below `playQueue`)
- Test: `desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/player/VlcPlayerControlTest.kt`

**Interfaces:**
- Produces: `fun appendToQueue(tracks: List<TrackRef>): Boolean` on `VlcPlayerControl`. Returns true when it started playback (the engine queue was empty). Not added to `PlayerControl`.

- [ ] **Step 1: Write the failing tests**

Add two tests to `VlcPlayerControlTest`, beside the existing skip tests:

```kotlin
@Test
fun `appending to a playing queue keeps the current track and extends the queue`() {
    val control = newControl()
    control.playQueue(listOf(track(wavs[0])), index = 0, positionMs = 0L, title = null)
    assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })
    val before = control.currentState()!!

    control.appendToQueue(listOf(track(wavs[1])))

    val after = control.currentState()!!
    assertEquals(2, after.queueLength)
    assertEquals(before.index, after.index)
    assertEquals(before.track!!.id, after.track!!.id)
    assertTrue("appending stopped playback", after.playing)
}

@Test
fun `appending to an idle engine starts the first appended track`() {
    val control = newControl()
    val started = control.appendToQueue(listOf(track(wavs[0])))

    assertTrue("an idle append must start playback", started)
    assertTrue("never started", waitUntil(10_000) { control.currentState()?.playing == true })
    assertEquals(1, control.currentState()!!.queueLength)
    assertEquals(wavs[0].absolutePath, control.currentState()!!.track!!.id)
}
```

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat :desktop:test --tests "*VlcPlayerControlTest*" --no-build-cache --console=plain`
Expected: compilation fails with `unresolved reference: appendToQueue`.

- [ ] **Step 3: Implement `appendToQueue`**

```kotlin
/**
 * Appends [tracks] without disturbing the current track, starting the first one when idle.
 * Returns true when it started playback, which tells the caller to replace its mirrored queue
 * rather than append to it.
 *
 * Deliberately not on [PlayerControl]: that interface is the remote-control contract, and a local
 * "add to queue" action has no business changing the wire protocol.
 */
fun appendToQueue(tracks: List<TrackRef>): Boolean {
    if (tracks.isEmpty()) return false
    val start =
        synchronized(lock) {
            if (queue.isEmpty()) {
                queue = tracks.toList()
                index = 0
                tracks.first()
            } else {
                queue = queue + tracks
                null
            }
        }
    if (start == null) return false
    startPlayback(start, positionMs = 0L)
    return true
}
```

Duplicates are intentional: adding the same playlist twice is a valid user action.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat :desktop:test --tests "*VlcPlayerControlTest*" --no-build-cache --console=plain`
Expected: `BUILD SUCCESSFUL`; the new tests pass on a machine with VLC, or are skipped (not failed) when VLC is absent.

- [ ] **Step 5: Commit**

```bash
git add desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/player/VlcPlayerControl.kt desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/player/VlcPlayerControlTest.kt
git commit -m "feat(desktop): append to the queue without interrupting playback"
```

---

### Task 5: Playlist detail view in the Library tab

> **Execution note (2026-12-04):** Task 5 cannot compile on its own: deleting `onPlayPlaylist` breaks
> `Main.kt` until Task 6's wiring lands. In execution, the `Main.kt` wiring was applied first and
> Tasks 5 and 6 were committed together as `d6a8fe5fb`, so every commit compiles. This note is the
> only deviation from the task order below.

**Files:**
- Modify: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/ui/DesktopApp.kt`
- Test: `desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/ui/DesktopAppRenderTest.kt`

**Interfaces:**
- Consumes: `PlaylistDetailState` from Task 3; `PlaylistSummary`, `TrackList`, `TrackArtwork`, `songCountLabel`.
- Produces: `DesktopApp` parameters, replacing `onPlayPlaylist`:
  - `playlistDetail: PlaylistDetailState? = null`
  - `onOpenPlaylist: (PlaylistSummary) -> Unit = {}`
  - `onClosePlaylist: () -> Unit = {}`
  - `onRetryPlaylist: () -> Unit = {}`
  - `onPlayAllPlaylist: (PlaylistDetailState) -> Unit = {}`
  - `onEnqueuePlaylist: (PlaylistDetailState) -> Unit = {}`
  - `onPlayPlaylistTrack: (Int) -> Unit = {}`

- [ ] **Step 1: Write the failing render tests**

Add to `DesktopAppRenderTest`:

```kotlin
@Test
fun `renders a playlist detail with many songs`() {
    val detail =
        PlaylistDetailState(
            playlist =
                PlaylistSummary(
                    id = "p1",
                    title = "A Very Long Playlist Title That Should Ellipsize",
                    author = "An Artist",
                    thumbnail = null,
                    songCountText = "2,500 songs",
                ),
            loading = false,
            tracks =
                (1..80).map {
                    TrackRef(
                        id = "video-$it",
                        title = "Playlist song number $it",
                        artist = "An artist with a name",
                        durationMs = 180_000L,
                    )
                },
        )
    val png = renderToFile(900, 600, playing = false, name = "playlist-detail", tab = DesktopTab.Library, playlistDetail = detail)
    assertTrue(png.length() > 2_000L)
}

@Test
fun `renders a two-thousand-track queue`() {
    val queue =
        (1..2_000).map {
            TrackRef(
                id = "video-$it",
                title = "Queued song number $it",
                artist = "An artist",
                durationMs = 180_000L,
            )
        }
    val png = renderToFile(900, 600, playing = true, name = "queue-2000", tab = DesktopTab.Queue, queue = queue)
    assertTrue(png.length() > 2_000L)
}
```

Add `playlistDetail: PlaylistDetailState? = null` to `renderToFile` and pass it to `DesktopApp`.

- [ ] **Step 2: Run the tests to verify they fail**

Run: `.\gradlew.bat :desktop:test --tests "*DesktopAppRenderTest*" --no-build-cache --console=plain`
Expected: compilation fails because `DesktopApp` has no `playlistDetail` parameter.

- [ ] **Step 3: Implement the detail view**

Imports to add: `PlaylistDetailState`, `FilledTonalButton`, `OutlinedButton`, `Icons.AutoMirrored.Rounded.ArrowBack`, `Icons.Rounded.ChevronRight`, `Icons.Rounded.PlaylistAdd`.

In the `DesktopApp` signature, delete `onPlayPlaylist` and add the parameters from the Interfaces block. At the Library branch:

```kotlin
LibraryContent(
    library = library,
    detail = playlistDetail,
    nowPlayingId = state?.track?.id,
    compactRows = compactRows,
    onOpenAccount = onOpenAccount,
    onRefresh = onRefreshLibrary,
    onOpenPlaylist = onOpenPlaylist,
    onClosePlaylist = onClosePlaylist,
    onRetryPlaylist = onRetryPlaylist,
    onPlayAllPlaylist = onPlayAllPlaylist,
    onEnqueuePlaylist = onEnqueuePlaylist,
    onPlayPlaylistTrack = onPlayPlaylistTrack,
)
```

`LibraryContent` gains those parameters. Add the detail as the **first** branch of its existing `when`:

```kotlin
detail != null ->
    PlaylistDetailContent(
        detail = detail,
        nowPlayingId = nowPlayingId,
        compactRows = compactRows,
        onBack = onClosePlaylist,
        onRetry = onRetryPlaylist,
        onPlayAll = onPlayAllPlaylist,
        onEnqueue = onEnqueuePlaylist,
        onPlayTrack = onPlayPlaylistTrack,
    )
```

Implement `PlaylistDetailContent` in the same file:

- Column filling the size.
- Top row: `IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to playlists") }` and a `Text("Playlist", style = MaterialTheme.typography.labelLarge)`.
- Header row, padding 24 dp: `TrackArtwork(url = detail.playlist.thumbnail, size = 112.dp)`, then a Column with the title (`headlineSmall`, two lines, ellipsis), `listOfNotNull(detail.playlist.author, detail.playlist.songCountText ?: detail.tracks.takeIf { it.isNotEmpty() }?.let { songCountLabel(it.size) }).joinToString(" · ")`, and a Row of:
  - `FilledTonalButton(onClick = { onPlayAll(detail) }, enabled = detail.tracks.isNotEmpty() && !detail.loading) { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Play all") }`
  - `OutlinedButton(onClick = { onEnqueue(detail) }, enabled = detail.tracks.isNotEmpty() && !detail.loading) { Icon(Icons.Rounded.PlaylistAdd, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add to queue") }`
- Body:
  - `detail.loading` → centered `CircularProgressIndicator`, "Loading playlist…", "Long playlists can take a moment while every song is fetched."
  - `detail.error != null` → centered message, the error, and `TextButton(onClick = onRetry) { Text("Try again") }`.
  - `detail.tracks.isEmpty()` → centered "This playlist has no playable songs."
  - otherwise → `TrackList(tracks = detail.tracks, onPlay = onPlayTrack, nowPlayingId = nowPlayingId, compact = compactRows, modifier = Modifier.weight(1f).fillMaxWidth())`.

Change `PlaylistRow` to take `onOpen` and call it; add a trailing `Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)`. In the playlist list, wire `onClick = { onOpenPlaylist(playlist) }`; nothing there calls play.

- [ ] **Step 4: Run the tests to verify they pass**

Run: `.\gradlew.bat :desktop:test --tests "*DesktopAppRenderTest*" --no-build-cache --console=plain`
Expected: `BUILD SUCCESSFUL`; every render test writes a PNG larger than 2,000 bytes.

- [ ] **Step 5: Commit**

```bash
git add desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/ui/DesktopApp.kt desktop/src/test/kotlin/moe/rukamori/archivetune/desktop/ui/DesktopAppRenderTest.kt
git commit -m "feat(desktop): add playlist detail view"
```

---

### Task 6: Wire the detail view into the application

**Files:**
- Modify: `desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/Main.kt`

**Interfaces:**
- Consumes: `PlaylistDetailController` (Task 3), `VlcPlayerControl.appendToQueue` (Task 4), the new `DesktopApp` parameters (Task 5).
- Produces: the running application path. No new public API.

- [ ] **Step 1: Create the controller and the enqueue lambda**

After the `libraryRepository` declaration:

```kotlin
val playlistDetail =
    remember {
        PlaylistDetailController(
            loadSongs = { playlistId -> libraryRepository.songs(playlistId) },
            scope = scope,
        )
    }
```

Below `playQueue`:

```kotlin
// "Add to queue" is local and non-interrupting: append in the engine, then mirror its queue.
// When nothing is playing the engine starts the first appended track, so the UI replaces its
// queue instead of appending to an empty one.
val enqueueTracks: (List<TrackRef>) -> Unit = { tracks ->
    val player = control
    if (player != null && tracks.isNotEmpty()) {
        val started = player.appendToQueue(tracks)
        queue.value = if (started) tracks else queue.value + tracks
    }
}
```

- [ ] **Step 2: Replace the playlist callback in the `DesktopApp` call**

Remove the existing `onPlayPlaylist = { playlist -> scope.launch { ... } }` block. Add:

```kotlin
playlistDetail = playlistDetail.state,
onOpenPlaylist = playlistDetail::open,
onClosePlaylist = playlistDetail::close,
onRetryPlaylist = playlistDetail::retry,
onPlayAllPlaylist = { detail -> playQueue(detail.tracks, 0) },
onEnqueuePlaylist = { detail -> enqueueTracks(detail.tracks) },
onPlayPlaylistTrack = { index ->
    playlistDetail.state?.let { detail -> playQueue(detail.tracks, index) }
},
```

Change `onOpenAccount` to close the detail first, so a stale account's playlist cannot reappear behind the sign-in pane:

```kotlin
onOpenAccount = {
    playlistDetail.close()
    showAccount.value = true
},
```

- [ ] **Step 3: Compile and run the desktop tests**

Run: `.\gradlew.bat :desktop:compileKotlin :desktop:test --no-build-cache --console=plain`
Expected: `BUILD SUCCESSFUL` with 0 failures.

- [ ] **Step 4: Commit**

```bash
git add desktop/src/main/kotlin/moe/rukamori/archivetune/desktop/Main.kt
git commit -m "feat(desktop): open playlists in the library instead of queueing them"
```

---

### Task 7: Record the design and plan

**Files:**
- Add: `docs/superpowers/specs/2026-12-04-desktop-playlist-detail-queue-design.md`
- Add: `docs/superpowers/plans/2026-12-04-desktop-playlist-detail-queue.md`

- [ ] **Step 1: Commit both documents**

```bash
git add docs/superpowers/specs/2026-12-04-desktop-playlist-detail-queue-design.md docs/superpowers/plans/2026-12-04-desktop-playlist-detail-queue.md
git commit -m "docs: add desktop playlist detail design and plan"
```

---

### Final verification

- [ ] **Run every affected JVM suite from a clean result set**

Run: `.\gradlew.bat :core:cleanTest :desktop:cleanTest :devicesync:cleanTest --console=plain`
Then: `.\gradlew.bat :core:test :desktop:test :devicesync:test --no-build-cache --console=plain`

Expected: `BUILD SUCCESSFUL`; 0 failures. Confirm the JUnit XML timestamps are current before reporting counts. On this machine VLC is installed, so the engine append tests run rather than skip.

- [ ] **Manual smoke (human, not the implementer)**

Launch `.\gradlew.bat :desktop:run`, sign in with the cookie, then: open a long playlist (confirm the count and list), press **Add to queue** while a track plays (confirm it keeps playing and the Queue tab grows), press **Play all** (confirm it replaces the queue), and click a song mid-list (confirm it starts there and the rest follows). Back returns to the playlist list without touching playback.
