package xyz.mpv.rex.ui.player.managers

import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

enum class SkipSilenceState {
  IDLE,
  LISTENING,
  PENDING_SILENCE,
  BOOSTING,
  SUSPENDED,
}

data class SkipSilenceConfig(
  val enabled: Boolean = false,
  val boostSpeed: Float = DEFAULT_BOOST_SPEED,
  val thresholdDb: Int = DEFAULT_THRESHOLD_DB,
  val minDurationMs: Int = DEFAULT_MIN_DURATION_MS,
) {
  fun sanitized(): SkipSilenceConfig = copy(
    boostSpeed = boostSpeed.coerceIn(MIN_BOOST_SPEED, MAX_BOOST_SPEED),
    thresholdDb = thresholdDb.coerceIn(MIN_THRESHOLD_DB, MAX_THRESHOLD_DB),
    minDurationMs = minDurationMs.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS),
  )

  companion object {
    const val DEFAULT_BOOST_SPEED = 2.5f
    const val MIN_BOOST_SPEED = 1.5f
    const val MAX_BOOST_SPEED = 5.0f
    const val BOOST_SPEED_STEP = 0.25f

    const val DEFAULT_THRESHOLD_DB = -30
    const val MIN_THRESHOLD_DB = -50
    const val MAX_THRESHOLD_DB = -15
    const val THRESHOLD_STEP_DB = 5

    const val DEFAULT_MIN_DURATION_MS = 500
    const val MIN_DURATION_MS = 200
    const val MAX_DURATION_MS = 2000
    const val MIN_DURATION_STEP_MS = 100
  }
}

/**
 * Parses an FFmpeg `astats` dB metadata string (e.g. `"-42.153821"`, `"-inf"`, `"0.000000"`)
 * into a [Double] dB value, returning `null` for blank or NaN/unparseable values.
 */
fun parseAstatsDbLevel(raw: String?): Double? {
  val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  val lower = trimmed.lowercase()
  return when {
    lower == "-inf" || lower == "-infinity" || lower == "-∞" -> Double.NEGATIVE_INFINITY
    lower == "inf" || lower == "+inf" || lower == "infinity" || lower == "+infinity" -> Double.POSITIVE_INFINITY
    lower.contains("nan") -> null
    else -> trimmed.toDoubleOrNull()?.takeUnless { it.isNaN() }
  }
}

/**
 * Pure, deterministic state machine for Skip Silence powered by FFmpeg's `astats` filter
 * (`af-metadata/mpvex_skipsilence/lavfi.astats.Overall.Peak_level`).
 *
 * Why `astats` + Kotlin timer instead of `silencedetect`:
 *  - `mpvRex-libmpv` v0.1.1's `mpv-speed-sync` calls `mp_filter_reset(ao_c->filter->f)` on speed
 *    changes to trim the software AO queue, which destroys stateful filters like `silencedetect`
 *    and causes `silence_end` to be lost on typical pauses.
 *  - `astats` with `reset=1` reports per-frame peak dB statelessly, so speech onset is detected
 *    immediately even after `mp_filter_reset`, and live threshold/duration changes require zero
 *    audio filter graph rebuilds.
 */
class SkipSilenceManager(
  private val scope: CoroutineScope,
  private val audioFilterManager: AudioFilterManager,
  private val onSilenceBoostChanged: (Float?) -> Unit,
  private val readCurrentLevelDb: () -> String? = {
    runCatching {
      MPVLib.getPropertyString(AudioFilterLabels.SKIP_SILENCE_METADATA_PROPERTY)
    }.getOrNull()
  },
  private val postSeekSettleMs: Long = DEFAULT_POST_SEEK_SETTLE_MS,
) {
  private val lock = Any()

  private var config = SkipSilenceConfig()
  private val _state = MutableStateFlow(SkipSilenceState.IDLE)
  val state: StateFlow<SkipSilenceState> = _state.asStateFlow()

  private var isPaused = false
  private var isSeeking = false
  private var isBuffering = false
  private var isEof = false
  private var isLoadingFile = false
  private var hasActiveAudio = true
  private var isSettling = false

  private var lastLevelDb: Double? = null
  private var activeEmittedBoost: Float? = null

  private var pendingSilenceJob: Job? = null
  private var settleJob: Job? = null
  private var silenceTimerGeneration = 0L
  private var settleGeneration = 0L

  fun updateConfig(newConfig: SkipSilenceConfig) {
    val sanitized = newConfig.sanitized()
    var filterAction: Boolean? = null
    var boostToEmit: Float? = null
    var shouldEmitBoost = false

    synchronized(lock) {
      val previous = config
      config = sanitized

      if (!sanitized.enabled) {
        cancelTimersLocked()
        isSettling = false
        lastLevelDb = null
        if (previous.enabled) {
          filterAction = false
        }
        if (activeEmittedBoost != null) {
          activeEmittedBoost = null
          boostToEmit = null
          shouldEmitBoost = true
        }
        _state.value = SkipSilenceState.IDLE
      } else {
        if (!previous.enabled) {
          filterAction = true
          isSettling = false
          _state.value = if (isSuspendedLocked()) SkipSilenceState.SUSPENDED else SkipSilenceState.LISTENING
        } else {
          // Already enabled: apply threshold / duration / boostSpeed changes live without filter rebuild.
          val level = lastLevelDb
          when (_state.value) {
            SkipSilenceState.BOOSTING -> {
              if (level != null && level > sanitized.thresholdDb) {
                cancelSilenceTimerLocked()
                _state.value = SkipSilenceState.LISTENING
                if (activeEmittedBoost != null) {
                  activeEmittedBoost = null
                  boostToEmit = null
                  shouldEmitBoost = true
                }
              } else if (abs(sanitized.boostSpeed - previous.boostSpeed) > 0.001f) {
                activeEmittedBoost = sanitized.boostSpeed
                boostToEmit = sanitized.boostSpeed
                shouldEmitBoost = true
              }
            }
            SkipSilenceState.PENDING_SILENCE -> {
              if (level != null && level > sanitized.thresholdDb) {
                cancelSilenceTimerLocked()
                _state.value = SkipSilenceState.LISTENING
              } else if (sanitized.minDurationMs != previous.minDurationMs) {
                startSilenceTimerLocked()
              }
            }
            SkipSilenceState.LISTENING -> {
              if (!isSettling && level != null && level <= sanitized.thresholdDb) {
                startSilenceTimerLocked()
              }
            }
            SkipSilenceState.IDLE -> {
              _state.value = if (isSuspendedLocked()) SkipSilenceState.SUSPENDED else SkipSilenceState.LISTENING
            }
            SkipSilenceState.SUSPENDED -> Unit
          }
        }
      }
    }

    filterAction?.let { audioFilterManager.setSkipSilence(it) }
    if (shouldEmitBoost) {
      onSilenceBoostChanged(boostToEmit)
    }
  }

  /**
   * Handles updates from `af-metadata/mpvex_skipsilence/lavfi.astats.Overall.Peak_level`.
   */
  fun onLevelMetadataChanged(rawValue: String?) {
    val levelDb = parseAstatsDbLevel(rawValue) ?: return
    var shouldClearBoost = false

    synchronized(lock) {
      if (!config.enabled || isSuspendedLocked() || isSettling) return
      lastLevelDb = levelDb

      if (levelDb <= config.thresholdDb) {
        if (_state.value == SkipSilenceState.LISTENING) {
          startSilenceTimerLocked()
        }
      } else {
        // Sound resumed — exit silence immediately so the first syllable is never clipped.
        cancelSilenceTimerLocked()
        if (_state.value == SkipSilenceState.BOOSTING || _state.value == SkipSilenceState.PENDING_SILENCE) {
          _state.value = SkipSilenceState.LISTENING
          if (activeEmittedBoost != null) {
            activeEmittedBoost = null
            shouldClearBoost = true
          }
        }
      }
    }

    if (shouldClearBoost) {
      onSilenceBoostChanged(null)
    }
  }

  fun onPauseChanged(paused: Boolean) {
    val shouldClearBoost = synchronized(lock) {
      isPaused = paused
      if (paused) {
        lastLevelDb = null
        suspendLocked()
      } else {
        resumeIfReadyLocked(withSettle = false)
        false
      }
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
  }

  fun onPausedForCacheChanged(buffering: Boolean) {
    val shouldClearBoost = synchronized(lock) {
      isBuffering = buffering
      if (buffering) {
        lastLevelDb = null
        suspendLocked()
      } else {
        resumeIfReadyLocked(withSettle = false)
        false
      }
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
  }

  fun onEofChanged(eof: Boolean) {
    val shouldClearBoost = synchronized(lock) {
      isEof = eof
      if (eof) {
        lastLevelDb = null
        suspendLocked()
      } else {
        resumeIfReadyLocked(withSettle = false)
        false
      }
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
  }

  fun onSeekStarted() {
    val shouldClearBoost = synchronized(lock) {
      isSeeking = true
      lastLevelDb = null
      suspendLocked()
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
  }

  fun onSeekingChanged(seeking: Boolean) {
    val shouldClearBoost = synchronized(lock) {
      isSeeking = seeking
      if (seeking) {
        lastLevelDb = null
        suspendLocked()
      } else {
        resumeIfReadyLocked(withSettle = true)
        false
      }
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
  }

  fun onPlaybackRestart() {
    synchronized(lock) {
      isSeeking = false
      isEof = false
      resumeIfReadyLocked(withSettle = true)
    }
  }

  fun onStartFile() {
    val shouldClearBoost = synchronized(lock) {
      isLoadingFile = true
      isEof = false
      isSeeking = false
      lastLevelDb = null
      suspendLocked()
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
  }

  fun onFileLoaded() {
    val shouldEnsureFilter = synchronized(lock) {
      isLoadingFile = false
      isEof = false
      resumeIfReadyLocked(withSettle = true)
      config.enabled
    }
    if (shouldEnsureFilter) {
      audioFilterManager.setSkipSilence(true)
    }
  }

  fun onAudioTrackChanged(aid: String?) {
    val active = isAudioTrackActive(aid)
    val shouldClearBoost = synchronized(lock) {
      hasActiveAudio = active
      lastLevelDb = null
      val cleared = cancelBoostAndTimersLocked()
      if (!config.enabled) {
        _state.value = SkipSilenceState.IDLE
      } else if (isSuspendedLocked()) {
        _state.value = SkipSilenceState.SUSPENDED
      } else {
        startSettleLocked()
      }
      cleared
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
  }

  /**
   * Cancels timers, clears any active boost, and detaches `@mpvex_skipsilence`.
   * Must be called during teardown / before handing MPV back to HeadlessPlaybackController.
   */
  fun teardown() {
    val shouldClearBoost = synchronized(lock) {
      cancelTimersLocked()
      isSettling = false
      lastLevelDb = null
      config = config.copy(enabled = false)
      _state.value = SkipSilenceState.IDLE
      val hadBoost = activeEmittedBoost != null
      activeEmittedBoost = null
      hadBoost
    }
    if (shouldClearBoost) {
      onSilenceBoostChanged(null)
    }
    audioFilterManager.removeSkipSilence()
  }

  private fun isSuspendedLocked(): Boolean =
    isPaused || isSeeking || isBuffering || isEof || isLoadingFile || !hasActiveAudio

  private fun suspendLocked(): Boolean {
    val cleared = cancelBoostAndTimersLocked()
    isSettling = false
    if (config.enabled) {
      _state.value = SkipSilenceState.SUSPENDED
    }
    return cleared
  }

  private fun resumeIfReadyLocked(withSettle: Boolean) {
    if (!config.enabled) {
      _state.value = SkipSilenceState.IDLE
      return
    }
    if (isSuspendedLocked()) {
      _state.value = SkipSilenceState.SUSPENDED
      return
    }
    if (withSettle && postSeekSettleMs > 0L) {
      startSettleLocked()
    } else {
      cancelSettleTimerLocked()
      isSettling = false
      if (_state.value == SkipSilenceState.SUSPENDED || _state.value == SkipSilenceState.IDLE) {
        _state.value = SkipSilenceState.LISTENING
      }
    }
  }

  private fun startSettleLocked() {
    cancelSettleTimerLocked()
    isSettling = true
    _state.value = SkipSilenceState.LISTENING
    val gen = ++settleGeneration
    settleJob = scope.launch {
      delay(postSeekSettleMs)
      onSettleComplete(gen)
    }
  }

  private fun onSettleComplete(expectedGen: Long) {
    val shouldPoll = synchronized(lock) {
      if (expectedGen != settleGeneration || !config.enabled || isSuspendedLocked()) {
        isSettling = false
        false
      } else {
        isSettling = false
        if (_state.value == SkipSilenceState.SUSPENDED || _state.value == SkipSilenceState.IDLE) {
          _state.value = SkipSilenceState.LISTENING
        }
        _state.value == SkipSilenceState.LISTENING
      }
    }
    // If playback landed inside pure digital silence (`-inf`), mpv deduplication may not re-emit
    // the unchanged metadata string — poll once after settling so silence is still detected.
    if (shouldPoll) {
      val polled = readCurrentLevelDb()
      if (polled != null) {
        onLevelMetadataChanged(polled)
      }
    }
  }

  private fun startSilenceTimerLocked() {
    cancelSilenceTimerLocked()
    _state.value = SkipSilenceState.PENDING_SILENCE
    val gen = ++silenceTimerGeneration
    val delayMs = config.minDurationMs.toLong()
    pendingSilenceJob = scope.launch {
      delay(delayMs)
      onSilenceTimerElapsed(gen)
    }
  }

  private fun onSilenceTimerElapsed(expectedGen: Long) {
    val boostToEmit: Float? = synchronized(lock) {
      if (
        expectedGen != silenceTimerGeneration ||
        !config.enabled ||
        isSuspendedLocked() ||
        isSettling ||
        _state.value != SkipSilenceState.PENDING_SILENCE
      ) {
        return@synchronized null
      }
      _state.value = SkipSilenceState.BOOSTING
      activeEmittedBoost = config.boostSpeed
      config.boostSpeed
    }
    if (boostToEmit != null) {
      onSilenceBoostChanged(boostToEmit)
    }
  }

  private fun cancelBoostAndTimersLocked(): Boolean {
    cancelTimersLocked()
    val hadBoost = activeEmittedBoost != null
    activeEmittedBoost = null
    return hadBoost
  }

  private fun cancelTimersLocked() {
    cancelSilenceTimerLocked()
    cancelSettleTimerLocked()
  }

  private fun cancelSilenceTimerLocked() {
    silenceTimerGeneration++
    pendingSilenceJob?.cancel()
    pendingSilenceJob = null
  }

  private fun cancelSettleTimerLocked() {
    settleGeneration++
    settleJob?.cancel()
    settleJob = null
  }

  companion object {
    const val DEFAULT_POST_SEEK_SETTLE_MS = 150L

    fun isAudioTrackActive(aid: String?): Boolean {
      val trimmed = aid?.trim()?.lowercase() ?: return false
      return trimmed.isNotEmpty() && trimmed != "no" && trimmed != "false" && trimmed != "0"
    }
  }
}
