# Desktop playlist detail and full-length queues

Date: 2026-12-04
Status: proposed
Scope: `:core`, `:desktop`

## Intent

Clicking a playlist in the desktop Library currently fetches only the first page of songs and
immediately replaces the queue. Two things are wrong with that:

- A playlist longer than one page is silently cut off, so the queue never holds more than a few
  hundred tracks and the user cannot reach the rest. The requirement is a queue that handles at
  least 2,000 tracks.
- Clicking a playlist is a navigation action, but it behaves like "play this now". The user asked
  for a way to look inside a playlist first, and for queueing to be explicit.

The desktop should let the user open a playlist, see its songs, and then decide whether to play it
or add it to the queue.

## Goals

- Clicking a playlist row opens a playlist detail view and does not touch playback or the queue.
- The detail view lists every song in the playlist, following continuations until the playlist
  ends. Loading 2,000+ tracks must work.
- **Play all** replaces the queue and starts at the first song.
- **Add to queue** appends the playlist to the current queue without interrupting the current
  track. If nothing is playing, it starts the first appended song.
- Clicking a song inside the detail view plays the playlist from that song (replace queue, start at
  that index), matching how search results and the queue already behave.
- Playlist detail has loading, error + retry, and empty states.

## Non-goals

- Shuffle.
- Reordering, removing single items, or clearing the queue.
- Playlist editing, creation, or deletion.
- Offline caching of playlist contents.
- Lazy/incremental page loading in the UI.
- Any change to the phone↔desktop protocol or the shared `PlayerControl` contract.

## Anti-goals

- Clicking a playlist must never mutate the queue.
- A continuation failure must not silently produce a truncated playlist that looks complete.
- Adding to the queue must not restart, re-resolve, or gap the currently playing track.

## Constraints

- `PlayerControl` in `:devicesync` is the remote-control contract implemented by both apps.
  Queue append is a local desktop UI action, so it does not belong on that interface.
- `VlcPlayerControl` owns the engine queue; the UI keeps a mirrored list because `DeviceState`
  carries only the length and index.
- Core already has `completePlaylistPage` (internal) and `Result<PlaylistPage>.completed()`. The
  existing helper swallows continuation failures (`getOrNull()`), which is the silent-truncation
  behaviour this feature must avoid.
- The queue and search lists render through `LazyColumn`, so rendering thousands of rows is
  already viable.
- `:core` is a JVM module with JUnit available but no test source set yet; one can be added.

## Approaches considered

1. **In-place detail inside the Library tab, strict core pagination, desktop-only append
   (chosen).** Reuses the existing tab, the existing track list, and the existing continuation
   loop. Smallest surface, no protocol change.
2. **A new navigation destination for the detail.** The detail is only reachable from Library;
   adding a fourth route and cross-tab state buys nothing.
3. **Pagination implemented in `LibraryRepository`.** Duplicates core's cycle detection and
   de-duplication and would drift from the phone's playlist behaviour.
4. **Append via `playQueue(old + new, currentIndex, positionNow)`.** Replaces the engine queue and
   restarts the current stream; "Add to queue" would audibly interrupt playback.
5. **Add `enqueue` to the shared `PlayerControl`.** Forces the phone and the wire contract to grow
   for a purely local action.

## Design

### Full playlist loading

Add `Result<PlaylistPage>.completedOrThrow()` to core's `Utils.kt`. It delegates to the existing
`completePlaylistPage`, passing a continuation fetch that calls `getOrThrow()` instead of
`getOrNull()`. This keeps the existing cycle guard, 500-request safety cap, and
`distinctByPlaylistEntry` de-duplication, while making a failed page fail the whole load instead of
returning a short list.

`LibraryRepository.songs()` calls `YouTube.playlist(id).completedOrThrow()` before mapping songs
to `TrackRef`. No queue-side limit is added or needed.

### Playlist detail state

New `PlaylistDetailController` in `desktop/account`, constructed with a `suspend (String) ->
Result<List<TrackRef>>` loader (defaulted to the repository) and the app scope:

```kotlin
data class PlaylistDetailState(
    val playlist: PlaylistSummary,
    val loading: Boolean = true,
    val tracks: List<TrackRef> = emptyList(),
    val error: String? = null,
)
```

`open(playlist)` cancels any in-flight load, publishes a loading state immediately, then loads.
`retry()` re-runs the current playlist. `close()` cancels and clears. Cancellation is rethrown, and
a cancelled load never overwrites a newer state.

### Queue append

`VlcPlayerControl.appendToQueue(tracks): Boolean` appends under the existing lock. When the engine
queue is non-empty the current track and index are untouched and playback continues; when the
queue is empty it becomes the queue's first track and playback starts. The return value says
whether playback started, so `Main` can mirror the engine queue exactly: replace the UI list on
the idle path, append to it otherwise.

Duplicates are allowed (no de-duplication), matching how a user expects to add a playlist twice.

### UI

`DesktopApp` gains a nullable `playlistDetail` plus callbacks for open, close, play-all, enqueue,
and play-track. Library renders the detail when non-null, otherwise the existing playlist list.

Detail layout:

- Top row: back arrow ("Back to playlists") and a "Playlist" label.
- Header: 120 dp artwork, title, author and the account's song-count text, plus **Play all**
  (filled tonal) and **Add to queue** (outlined). Both are disabled while loading or when the
  playlist is empty.
- Loading: progress indicator, "Loading playlist…", and a note that long playlists take a moment.
- Error: message plus **Try again**.
- Empty: "This playlist has no playable songs."
- Loaded: the shared `TrackList`, with the now-playing marker.

Playlist rows gain a trailing chevron and call open instead of play. The detail stays open when
switching tabs; Back returns to the playlist list.

## Test plan

- Core: `completePlaylistPage` with a fake continuation feed returns 2,500 unique songs across 25
  pages and clears both continuations; a throwing feed propagates instead of truncating.
- Desktop: `PlaylistDetailController` transitions loading → loaded, exposes all 2,500 tracks from
  a fake loader, surfaces a failure, recovers on retry, and a cancelled load cannot overwrite a
  newer playlist.
- Desktop: `VlcPlayerControl.appendToQueue` keeps the current track/index and extends the queue
  while playing; on an empty engine it starts the first appended track. (Skipped when VLC is
  absent, like the existing engine tests.)
- Desktop render: playlist detail with many rows, and a 2,000-track queue, render at the minimum
  window size without throwing.

## Builder calls

- A continuation failure fails the whole detail load with Retry rather than showing a partial but
  playable list. This is deliberate: a short list that looks complete is the bug being fixed.
- Loading progress is indeterminate; `completedOrThrow` reports only the final page.
- Clicking a song in the detail replaces the queue with the playlist and starts at that index,
  consistent with `TrackList` elsewhere.
- The detail is app-scoped and survives tab switches; only Back clears it.
