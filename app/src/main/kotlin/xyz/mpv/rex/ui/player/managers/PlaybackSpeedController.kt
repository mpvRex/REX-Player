package xyz.mpv.rex.ui.player.managers

import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import xyz.mpv.rex.ui.player.MPVLifecycleLock
import kotlin.math.abs

/**
 * Pure priority arbitration for effective mpv playback speed:
 *   1. Active hold/dynamic-speed gesture (or locked gesture speed) always wins.
 *   2. Active Skip Silence boost raises speed to at least [silenceBoostSpeed],
 *      never slowing playback down when [baseSpeed] is already faster.
 *   3. Otherwise, the user's intended [baseSpeed] applies.
 */
fun resolveEffectiveSpeed(
  baseSpeed: Float,
  gestureOverrideSpeed: Float?,
  silenceBoostSpeed: Float?,
): Float = when {
  gestureOverrideSpeed != null -> gestureOverrideSpeed
  silenceBoostSpeed != null -> maxOf(baseSpeed, silenceBoostSpeed)
  else -> baseSpeed
}

/**
 * Activity-scoped single source of truth for playback speed arbitration.
 *
 * Separates the user's intended [baseSpeed] (persisted to DB and shown in speed UI / remaining time)
 * from temporary gesture overrides ([gestureOverrideSpeed]) and Skip Silence boosts
 * ([silenceBoostSpeed]), deduplicates native mpv writes, and filters asynchronous property-change
 * echoes so transient boosts never corrupt [baseSpeed].
 */
class PlaybackSpeedController(
  initialBaseSpeed: Float = DEFAULT_SPEED,
  private val canAccessMpv: () -> Boolean = {
    MPVLifecycleLock.isNativeInitialized && !MPVLifecycleLock.isTearingDown.value
  },
  private val setMpvSpeed: (Float) -> Unit = { speed ->
    MPVLib.setPropertyFloat("speed", speed)
  },
  private val writeSilenceBoostToMpv: Boolean = true,
  private val onGestureOverrideChanged: ((Boolean) -> Unit)? = null,
  private val onSpeedStateChanged: (
    (
      isSkippingSilence: Boolean,
      baseSpeed: Float,
      effectiveSpeed: Float,
      isGestureOverridden: Boolean,
    ) -> Unit
  )? = null,
) {
  private data class SpeedStateSnapshot(
    val isSkippingSilence: Boolean,
    val baseSpeed: Float,
    val effectiveSpeed: Float,
    val isGestureOverridden: Boolean,
  )

  private val lock = Any()

  private val sanitizedInitial = sanitizeSpeed(initialBaseSpeed)
  private val _baseSpeed = MutableStateFlow(sanitizedInitial)
  val baseSpeed: StateFlow<Float> = _baseSpeed.asStateFlow()

  private val _gestureOverrideSpeed = MutableStateFlow<Float?>(null)
  val gestureOverrideSpeed: StateFlow<Float?> = _gestureOverrideSpeed.asStateFlow()

  private val _isSpeedLocked = MutableStateFlow(false)
  val isSpeedLocked: StateFlow<Boolean> = _isSpeedLocked.asStateFlow()

  private val _userSpeed = MutableStateFlow(sanitizedInitial)
  val userSpeed: StateFlow<Float> = _userSpeed.asStateFlow()

  private val _silenceBoostSpeed = MutableStateFlow<Float?>(null)
  val silenceBoostSpeed: StateFlow<Float?> = _silenceBoostSpeed.asStateFlow()

  private val _isSkippingSilence = MutableStateFlow(false)
  val isSkippingSilence: StateFlow<Boolean> = _isSkippingSilence.asStateFlow()

  private val _effectiveSpeed = MutableStateFlow(sanitizedInitial)
  val effectiveSpeed: StateFlow<Float> = _effectiveSpeed.asStateFlow()

  private var lastAppliedSpeed: Float? = null
  private var lastEmittedSnapshot: SpeedStateSnapshot? = null
  private var lastNotifiedGestureOverridden: Boolean = false
  private val pendingEchoes = ArrayDeque<Float>()

  /**
   * Synchronizes initial controller state when attaching to a fresh or handed-off MPV session.
   * Does not write back to MPV since MPV already holds the session's initial speed.
   */
  fun syncSessionStart(currentMpvSpeed: Float?, defaultSpeed: Float) {
    val snapshot = synchronized(lock) {
      val resolved = sanitizeSpeed(currentMpvSpeed ?: defaultSpeed)
      pendingEchoes.clear()
      _gestureOverrideSpeed.value = null
      _isSpeedLocked.value = false
      _silenceBoostSpeed.value = null
      _baseSpeed.value = resolved
      _userSpeed.value = resolved
      _isSkippingSilence.value = false
      _effectiveSpeed.value = resolved
      lastAppliedSpeed = currentMpvSpeed?.let(::sanitizeSpeed) ?: resolved
      SpeedStateSnapshot(
        isSkippingSilence = false,
        baseSpeed = resolved,
        effectiveSpeed = resolved,
        isGestureOverridden = false,
      ).also { lastEmittedSnapshot = it }
    }
    emitSpeedState(snapshot)
  }

  /**
   * Updates the user's intended playback speed (from speed sheet, cycle button, DB restore, etc.).
   * Clears any locked gesture override so explicit user selections take effect immediately.
   */
  fun setBaseSpeed(speed: Float) {
    val snapshot = synchronized(lock) {
      _isSpeedLocked.value = false
      _gestureOverrideSpeed.value = null
      _baseSpeed.value = sanitizeSpeed(speed)
      recomputeAndApplyLocked()
    }
    snapshot?.let(::emitSpeedState)
  }

  /**
   * Resets user speed to 1.0x and clears any active gesture override or speed lock.
   */
  fun resetSpeed() {
    setBaseSpeed(DEFAULT_SPEED)
  }

  fun startGestureSpeed(speed: Float) {
    val snapshot = synchronized(lock) {
      _gestureOverrideSpeed.value = sanitizeSpeed(speed)
      recomputeAndApplyLocked()
    }
    snapshot?.let(::emitSpeedState)
  }

  fun updateGestureSpeed(speed: Float) {
    val snapshot = synchronized(lock) {
      _gestureOverrideSpeed.value = sanitizeSpeed(speed)
      recomputeAndApplyLocked()
    }
    snapshot?.let(::emitSpeedState)
  }

  fun setSpeedLocked(locked: Boolean) {
    synchronized(lock) {
      _isSpeedLocked.value = locked
      if (!locked && _gestureOverrideSpeed.value != null) {
        // Keep gestureOverrideSpeed while finger is still pressed; endGestureSpeed clears it.
      }
    }
  }

  fun endGestureSpeed() {
    val snapshot = synchronized(lock) {
      if (!_isSpeedLocked.value) {
        _gestureOverrideSpeed.value = null
        recomputeAndApplyLocked()
      } else {
        null
      }
    }
    snapshot?.let(::emitSpeedState)
  }

  fun unlockSpeed() {
    val snapshot = synchronized(lock) {
      _isSpeedLocked.value = false
      _gestureOverrideSpeed.value = null
      recomputeAndApplyLocked()
    }
    snapshot?.let(::emitSpeedState)
  }

  fun setSilenceBoostSpeed(speed: Float?) {
    val snapshot = synchronized(lock) {
      _silenceBoostSpeed.value = speed?.let(::sanitizeSpeed)
      recomputeAndApplyLocked()
    }
    snapshot?.let(::emitSpeedState)
  }

  /**
   * Handles an asynchronous `speed` property update emitted by mpv.
   * Ignores echoes of our own writes (including late echoes arriving after a silence boost ends),
   * and syncs genuine external changes (Lua scripts, hardware keyboard bindings) into [baseSpeed].
   */
  fun onMpvSpeedObserved(observedSpeed: Float) {
    val observed = sanitizeSpeed(observedSpeed)
    val snapshot = synchronized(lock) {
      // Match against pending writes (popping any coalesced earlier writes up to the match).
      val matchIndex = pendingEchoes.indexOfFirst { abs(it - observed) <= ECHO_EPSILON }
      if (matchIndex >= 0) {
        repeat(matchIndex + 1) { pendingEchoes.removeFirst() }
        return@synchronized null
      }

      // Ignore echoes matching our current applied effective speed.
      val currentApplied = lastAppliedSpeed
      if (currentApplied != null && abs(currentApplied - observed) <= ECHO_EPSILON) {
        return@synchronized null
      }

      // While a gesture override or silence boost is active, never let transient mpv events
      // overwrite the user's base speed.
      if (_gestureOverrideSpeed.value != null || _silenceBoostSpeed.value != null) {
        return@synchronized null
      }

      // Genuine external speed change (e.g. Lua script or hardware keyboard '[' / ']' / BS).
      pendingEchoes.clear()
      _baseSpeed.value = observed
      _userSpeed.value = observed
      _effectiveSpeed.value = observed
      _isSkippingSilence.value = false
      lastAppliedSpeed = observed
      recordSnapshotLocked(
        isSkippingSilence = false,
        baseSpeed = observed,
        effectiveSpeed = observed,
        isGestureOverridden = false,
      )
    }
    snapshot?.let(::emitSpeedState)
  }

  /**
   * Restores [baseSpeed] on MPV during teardown / handoff so a retained headless session
   * never inherits a temporary silence boost or gesture override.
   */
  fun restoreBaseSpeedForExit() {
    val snapshot = synchronized(lock) {
      _silenceBoostSpeed.value = null
      _gestureOverrideSpeed.value = null
      _isSpeedLocked.value = false
      recomputeAndApplyLocked()
    }
    snapshot?.let(::emitSpeedState)
  }

  private fun recomputeAndApplyLocked(): SpeedStateSnapshot? {
    val base = _baseSpeed.value
    val gesture = _gestureOverrideSpeed.value
    val boost = _silenceBoostSpeed.value
    val effective = resolveEffectiveSpeed(
      baseSpeed = base,
      gestureOverrideSpeed = gesture,
      silenceBoostSpeed = boost,
    )
    val isSkipping = gesture == null && boost != null && boost > base + SPEED_EPSILON

    _userSpeed.value = gesture ?: base
    _effectiveSpeed.value = effective
    _isSkippingSilence.value = isSkipping

    val snapshot = recordSnapshotLocked(
      isSkippingSilence = isSkipping,
      baseSpeed = base,
      effectiveSpeed = effective,
      isGestureOverridden = gesture != null,
    )

    if (!canAccessMpv()) return snapshot
    val mpvTargetSpeed = if (writeSilenceBoostToMpv) effective else (gesture ?: base)
    val previous = lastAppliedSpeed
    if (previous == null || abs(mpvTargetSpeed - previous) > SPEED_EPSILON) {
      lastAppliedSpeed = mpvTargetSpeed
      if (pendingEchoes.size >= MAX_PENDING_ECHOES) {
        pendingEchoes.removeFirst()
      }
      pendingEchoes.addLast(mpvTargetSpeed)
      runCatching { setMpvSpeed(mpvTargetSpeed) }
    }
    return snapshot
  }

  private fun recordSnapshotLocked(
    isSkippingSilence: Boolean,
    baseSpeed: Float,
    effectiveSpeed: Float,
    isGestureOverridden: Boolean,
  ): SpeedStateSnapshot? {
    val next = SpeedStateSnapshot(
      isSkippingSilence = isSkippingSilence,
      baseSpeed = baseSpeed,
      effectiveSpeed = effectiveSpeed,
      isGestureOverridden = isGestureOverridden,
    )
    if (next == lastEmittedSnapshot) return null
    lastEmittedSnapshot = next
    return next
  }

  private fun emitSpeedState(snapshot: SpeedStateSnapshot) {
    if (snapshot.isGestureOverridden != lastNotifiedGestureOverridden) {
      lastNotifiedGestureOverridden = snapshot.isGestureOverridden
      onGestureOverrideChanged?.invoke(snapshot.isGestureOverridden)
    }
    onSpeedStateChanged?.invoke(
      snapshot.isSkippingSilence,
      snapshot.baseSpeed,
      snapshot.effectiveSpeed,
      snapshot.isGestureOverridden,
    )
  }

  companion object {
    const val DEFAULT_SPEED = 1.0f
    private const val MIN_SPEED = 0.05f
    private const val MAX_SPEED = 10.0f
    private const val SPEED_EPSILON = 0.001f
    private const val ECHO_EPSILON = 0.005f
    private const val MAX_PENDING_ECHOES = 16

    fun sanitizeSpeed(speed: Float): Float {
      if (!speed.isFinite() || speed <= 0f) return DEFAULT_SPEED
      return speed.coerceIn(MIN_SPEED, MAX_SPEED)
    }
  }
}
