package xyz.mpv.rex.ui.player

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.mpv.rex.ui.player.managers.SkipSilenceBoostSource
import xyz.mpv.rex.ui.player.managers.SkipSilenceTimeTracker

class SkipSilenceTimeTrackerTest {

  private data class PersistedBatch(
    val trimSavedMs: Long,
    val trimSkipCount: Long,
    val fastForwardSavedMs: Long,
    val fastForwardSkipCount: Long,
    val subtitleFfSavedMs: Long,
    val subtitleFfSkipCount: Long,
  )

  @Test
  fun `attributes audio FF and subtitle FF separately and settles on source switch`() {
    var now = 0L
    val batches = mutableListOf<PersistedBatch>()
    val tracker = SkipSilenceTimeTracker(
      onPersist = { tMs, tCnt, aMs, aCnt, sMs, sCnt ->
        batches.add(PersistedBatch(tMs, tCnt, aMs, aCnt, sMs, sCnt))
      },
      elapsedRealtimeMs = { now },
      flushThresholdMs = 10_000L,
    )

    // Audio boost at 2.0x over 1.0x base for 2s => 2000ms saved, 1 skip
    tracker.onPlaybackSpeedStateChanged(
      isSkippingSilence = true,
      baseSpeed = 1.0f,
      effectiveSpeed = 2.0f,
      isGestureOverridden = false,
    )
    now = 2_000L

    // Switching boost source mid-boost settles accrued audio savings first
    tracker.onBoostSourceChanged(SkipSilenceBoostSource.SUBTITLE_FF)
    now = 5_000L

    // End boost (3s accrued under SUBTITLE_FF at 2.0x/1.0x => 3000ms saved)
    tracker.onPlaybackSpeedStateChanged(
      isSkippingSilence = false,
      baseSpeed = 1.0f,
      effectiveSpeed = 1.0f,
      isGestureOverridden = false,
    )

    // Start a fresh subtitle boost (2s at 3.0x/1.5x => 2000ms saved, 1 subtitle skip)
    now = 6_000L
    tracker.onPlaybackSpeedStateChanged(
      isSkippingSilence = true,
      baseSpeed = 1.5f,
      effectiveSpeed = 3.0f,
      isGestureOverridden = false,
    )
    now = 8_000L
    tracker.flush(force = true)

    assertEquals(1, batches.size)
    assertEquals(
      PersistedBatch(
        trimSavedMs = 0L,
        trimSkipCount = 0L,
        fastForwardSavedMs = 2_000L,
        fastForwardSkipCount = 1L,
        subtitleFfSavedMs = 5_000L,
        subtitleFfSkipCount = 1L,
      ),
      batches.single(),
    )
  }

  @Test
  fun `gesture override excludes savings and trim seeks compute relative to baseSpeed`() {
    var now = 0L
    val batches = mutableListOf<PersistedBatch>()
    val tracker = SkipSilenceTimeTracker(
      onPersist = { tMs, tCnt, aMs, aCnt, sMs, sCnt ->
        batches.add(PersistedBatch(tMs, tCnt, aMs, aCnt, sMs, sCnt))
      },
      elapsedRealtimeMs = { now },
      flushThresholdMs = 10_000L,
    )

    tracker.onBoostSourceChanged(SkipSilenceBoostSource.SUBTITLE_FF)
    tracker.onPlaybackSpeedStateChanged(
      isSkippingSilence = true,
      baseSpeed = 1.0f,
      effectiveSpeed = 3.0f,
      isGestureOverridden = true,
    )
    now = 5_000L
    tracker.onTrimSeek(skippedMediaMs = 4_000L, currentBaseSpeed = 2.0f)
    tracker.flush(force = true)

    assertEquals(
      listOf(
        PersistedBatch(
          trimSavedMs = 2_000L,
          trimSkipCount = 1L,
          fastForwardSavedMs = 0L,
          fastForwardSkipCount = 0L,
          subtitleFfSavedMs = 0L,
          subtitleFfSkipCount = 0L,
        ),
      ),
      batches,
    )
  }
}
