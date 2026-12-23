package xyz.mpv.rex.ui.player.managers

import android.os.SystemClock

/**
 * Accumulates wall-clock time saved by Skip Silence across Trim seeks, audio Fast-Forward
 * boosts, and subtitle-gap Fast-Forward boosts, and flushes deltas to persistent storage in batches.
 *
 * All calculations are relative to the user's intended [baseSpeed]:
 *  - Trim seek: `skippedMediaMs / baseSpeed`
 *  - Fast-Forward boost: `elapsedWallMs * (effectiveSpeed / baseSpeed - 1.0)`
 */
class SkipSilenceTimeTracker(
  private val onPersist: (
    trimSavedMs: Long,
    trimSkipCount: Long,
    fastForwardSavedMs: Long,
    fastForwardSkipCount: Long,
    subtitleFfSavedMs: Long,
    subtitleFfSkipCount: Long,
  ) -> Unit,
  private val elapsedRealtimeMs: () -> Long = { SystemClock.elapsedRealtime() },
  private val flushThresholdMs: Long = DEFAULT_FLUSH_THRESHOLD_MS,
) {
  private data class PendingBatch(
    val trimSavedMs: Long,
    val trimSkipCount: Long,
    val fastForwardSavedMs: Long,
    val fastForwardSkipCount: Long,
    val subtitleFfSavedMs: Long,
    val subtitleFfSkipCount: Long,
  )

  private val lock = Any()

  private var isBoosting = false
  private var isSuspended = false
  private var isGestureOverridden = false
  private var activeBoostSource = SkipSilenceBoostSource.AUDIO_FF
  private var baseSpeed = PlaybackSpeedController.DEFAULT_SPEED
  private var effectiveSpeed = PlaybackSpeedController.DEFAULT_SPEED
  private var boostStartElapsedMs: Long? = null

  private var pendingTrimSavedMs = 0L
  private var pendingTrimSkipCount = 0L
  private var pendingFastForwardSavedMs = 0L
  private var pendingFastForwardSkipCount = 0L
  private var pendingSubtitleFfSavedMs = 0L
  private var pendingSubtitleFfSkipCount = 0L

  fun onBoostSourceChanged(source: SkipSilenceBoostSource) {
    val batch = synchronized(lock) {
      if (activeBoostSource == source) return
      val now = elapsedRealtimeMs()
      settleActiveBoostLocked(now)
      activeBoostSource = source
      boostStartElapsedMs = if (canAccrueBoostLocked()) now else null
      drainIfNeededLocked(force = false)
    }
    batch?.let(::emitBatch)
  }

  fun onTrimSeek(skippedMediaMs: Long, currentBaseSpeed: Float) {
    if (skippedMediaMs <= 0L || currentBaseSpeed <= 0f) return
    val savedMs = (skippedMediaMs / currentBaseSpeed.toDouble()).toLong()
    if (savedMs <= 0L) return

    val batch = synchronized(lock) {
      pendingTrimSavedMs += savedMs
      pendingTrimSkipCount += 1L
      drainIfNeededLocked(force = false)
    }
    batch?.let(::emitBatch)
  }

  fun onPlaybackSpeedStateChanged(
    isSkippingSilence: Boolean,
    baseSpeed: Float,
    effectiveSpeed: Float,
    isGestureOverridden: Boolean,
  ) {
    val batch = synchronized(lock) {
      val now = elapsedRealtimeMs()
      settleActiveBoostLocked(now)

      val wasBoosting = this.isBoosting
      this.isBoosting = isSkippingSilence
      this.baseSpeed = baseSpeed
      this.effectiveSpeed = effectiveSpeed
      this.isGestureOverridden = isGestureOverridden

      if (!wasBoosting && isSkippingSilence && !isGestureOverridden && effectiveSpeed > baseSpeed) {
        when (activeBoostSource) {
          SkipSilenceBoostSource.AUDIO_FF -> pendingFastForwardSkipCount += 1L
          SkipSilenceBoostSource.SUBTITLE_FF -> pendingSubtitleFfSkipCount += 1L
        }
      }

      boostStartElapsedMs = if (canAccrueBoostLocked()) now else null
      drainIfNeededLocked(force = false)
    }
    batch?.let(::emitBatch)
  }

  fun onSuspendedChanged(suspended: Boolean) {
    val batch = synchronized(lock) {
      if (this.isSuspended == suspended) return
      val now = elapsedRealtimeMs()
      settleActiveBoostLocked(now)
      this.isSuspended = suspended
      boostStartElapsedMs = if (canAccrueBoostLocked()) now else null
      drainIfNeededLocked(force = suspended)
    }
    batch?.let(::emitBatch)
  }

  fun flush(force: Boolean = true) {
    val batch = synchronized(lock) {
      val now = elapsedRealtimeMs()
      settleActiveBoostLocked(now)
      boostStartElapsedMs = if (canAccrueBoostLocked()) now else null
      drainIfNeededLocked(force = force)
    }
    batch?.let(::emitBatch)
  }

  private fun emitBatch(batch: PendingBatch) {
    onPersist(
      batch.trimSavedMs,
      batch.trimSkipCount,
      batch.fastForwardSavedMs,
      batch.fastForwardSkipCount,
      batch.subtitleFfSavedMs,
      batch.subtitleFfSkipCount,
    )
  }

  private fun canAccrueBoostLocked(): Boolean =
    !isSuspended && isBoosting && !isGestureOverridden && baseSpeed > 0f && effectiveSpeed > baseSpeed

  private fun settleActiveBoostLocked(now: Long) {
    val start = boostStartElapsedMs ?: return
    boostStartElapsedMs = null
    val elapsedWallMs = (now - start).coerceAtLeast(0L)
    if (elapsedWallMs <= 0L || baseSpeed <= 0f || effectiveSpeed <= baseSpeed) return
    val ratio = (effectiveSpeed.toDouble() / baseSpeed.toDouble()) - 1.0
    if (ratio <= 0.0) return
    val savedMs = (elapsedWallMs * ratio).toLong()
    if (savedMs > 0L) {
      when (activeBoostSource) {
        SkipSilenceBoostSource.AUDIO_FF -> pendingFastForwardSavedMs += savedMs
        SkipSilenceBoostSource.SUBTITLE_FF -> pendingSubtitleFfSavedMs += savedMs
      }
    }
  }

  private fun drainIfNeededLocked(force: Boolean): PendingBatch? {
    val totalSaved = pendingTrimSavedMs + pendingFastForwardSavedMs + pendingSubtitleFfSavedMs
    val totalCount = pendingTrimSkipCount + pendingFastForwardSkipCount + pendingSubtitleFfSkipCount
    if (totalSaved <= 0L && totalCount <= 0L) return null
    if (!force && totalSaved < flushThresholdMs) return null
    val batch = PendingBatch(
      trimSavedMs = pendingTrimSavedMs,
      trimSkipCount = pendingTrimSkipCount,
      fastForwardSavedMs = pendingFastForwardSavedMs,
      fastForwardSkipCount = pendingFastForwardSkipCount,
      subtitleFfSavedMs = pendingSubtitleFfSavedMs,
      subtitleFfSkipCount = pendingSubtitleFfSkipCount,
    )
    pendingTrimSavedMs = 0L
    pendingTrimSkipCount = 0L
    pendingFastForwardSavedMs = 0L
    pendingFastForwardSkipCount = 0L
    pendingSubtitleFfSavedMs = 0L
    pendingSubtitleFfSkipCount = 0L
    return batch
  }

  companion object {
    const val DEFAULT_FLUSH_THRESHOLD_MS = 10_000L
  }
}
