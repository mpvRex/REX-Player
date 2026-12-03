# Mini Player Playback: Next/Previous Stall in Background Mode

## Problem

While playback was owned by the background path (`PlayerActivity` kept alive but hidden,
`MediaPlaybackService` bound, mini player visible), tapping **Next** or **Previous** updated
the title and thumbnail but did not change the file being played. Playback continued on the
previous file, and pressing play resumed that same file. The headless path was unaffected.

The tap reached the playlist loader, which muted video and set the new title. mpv then
received no `loadfile` at all: no `MPV_EVENT_START_FILE`, no `MPV_EVENT_END_FILE`, no error.
The UI and the player core disagreed about which item was current.

Reproduce: play a video, press back so the mini player appears, tap Next.

## Cause

`MPVView.playFileWithOptions()` decides where the load is executed:

```kotlin
val loadNow = synchronized(pendingOptionedLoadLock) {
  if (holder.surface.isValid) {
    pendingOptionedLoad = null
    true
  } else {
    pendingOptionedLoad = pending   // parked until surfaceCreated()
    false
  }
}
```

A backgrounded `PlayerActivity` has no valid surface, so every mini-player skip was parked in
`pendingOptionedLoad`. That queue is only flushed from `MPVView.surfaceCreated()`, which does
not fire again until the player returns to the foreground. The request was therefore dropped
silently, and mpv kept playing the outgoing file.

## Solution

1. **Load immediately when there is no surface.** `playFileWithOptions()` takes a
   `deferWhenSurfaceMissing: Boolean = true` parameter. When `false`, the load runs regardless
   of `holder.surface.isValid`. mpv renders into its existing output; the new file plays, and
   only rendering waits until the surface returns. `loadMediaWithPlaybackState()` passes
   `deferWhenSurfaceMissing = !isInBackgroundPlayback`, so foreground loads keep the deferred
   first-frame behaviour that the cold-start path relies on.

2. **Restore the video track for background skips.**
   `restoreVideoTrackForForegroundLoad(allowInBackgroundPlayback: Boolean = false)` previously
   returned early in background playback. Background mode mutes video with `vid=no`, which
   also unloads the album-art video track of audio files; mpv treats a file with no selected
   track as unloadable and drops the `loadfile`. Both call sites (before the load and on
   `MPV_EVENT_FILE_LOADED`) now pass `isInBackgroundPlayback`, and the restore sets
   `vid=auto` rather than reusing the outgoing file's track index.

3. **Re-apply the background mute after the load.** `onFileLoaded` calls
   `disableVideoForBackground()` once the new file is loaded, so background playback remains
   audio-only while the load itself is no longer blocked.

Net effect: skipping in background mode loads the new file immediately and keeps playback
audio-only; foreground cold start keeps its deferred-until-surface load.

## Tests

The two decisions the fix depends on are extracted so they can be asserted without mpv:

- `OptionedLoadGate.shouldLoadImmediately(surfaceValid, deferWhenSurfaceMissing)` — used by
  `MPVView.playFileWithOptions()`.
- `PlayerBackgroundPlaybackController.shouldRestoreVideoForLoad(...)` and
  `shouldDeferLoadUntilSurface()` — used by `PlayerActivity` for the restore and the
  `deferWhenSurfaceMissing` argument.

Covered by `OptionedLoadGateTest` and `BackgroundPlaybackLoadPolicyTest`. Reverting either
decision to the pre-fix behaviour fails 4 of those tests, so a regression is caught without a
device:

```bash
./gradlew testDebugUnitTest --tests "*OptionedLoadGateTest*" \
  --tests "*BackgroundPlaybackLoadPolicyTest*"
```

