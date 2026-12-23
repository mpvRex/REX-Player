package xyz.mpv.rex.ui.player.managers

import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

enum class SkipSilenceState {
  IDLE,
  LISTENING,
  PENDING_SILENCE,
  BOOSTING,
  SUSPENDED,
}

enum class SkipSilenceEngine {
  NONE,
  PRESCAN,
  LIVE_ASTATS,
  SUBTITLE_GAPS,
}

data class SkipSilenceConfig(
  val enabled: Boolean = false,
  val source: SkipSilenceSource = SkipSilenceSource.AUDIO,
  val mode: SkipSilenceMode = SkipSilenceMode.FAST_FORWARD,
  val boostSpeed: Float = DEFAULT_BOOST_SPEED,
  val thresholdDb: Int = DEFAULT_THRESHOLD_DB,
  val minDurationMs: Int = DEFAULT_MIN_DURATION_MS,
  val subGapDelayMs: Int = DEFAULT_SUB_GAP_DELAY_MS,
  val ignoreSdh: Boolean = true,
) {
  fun sanitized(): SkipSilenceConfig = copy(
    boostSpeed = boostSpeed.coerceIn(MIN_BOOST_SPEED, MAX_BOOST_SPEED),
    thresholdDb = thresholdDb.coerceIn(MIN_THRESHOLD_DB, MAX_THRESHOLD_DB),
    minDurationMs = minDurationMs.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS),
    subGapDelayMs = subGapDelayMs.coerceIn(MIN_SUB_GAP_DELAY_MS, MAX_SUB_GAP_DELAY_MS),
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

    const val DEFAULT_MIN_DURATION_MS = 1500
    const val MIN_DURATION_MS = 500
    const val MAX_DURATION_MS = 4000
    const val MIN_DURATION_STEP_MS = 100

    const val DEFAULT_SUB_GAP_DELAY_MS = 1000
    const val MIN_SUB_GAP_DELAY_MS = 300
    const val MAX_SUB_GAP_DELAY_MS = 3000
    const val SUB_GAP_DELAY_STEP_MS = 100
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
 * Dual-engine Skip Silence controller:
 *  - **Engine A (Pre-Scanned Lookahead):** On local / `content://` media, consumes a progressively
 *    scanned [AudioEnvelope] (50 ms bins) with 500 ms head & tail margins, supporting both
 *    **Fast forward** and hybrid **Trim** (exact seek on long pauses, automatic Fast Forward
 *    fallback on short video gaps) with zero runtime audio filter overhead.
 *  - **Engine B (Live Real-Time `astats`):** On network streams or if pre-scanning fails, falls
 *    back to `@mpvex_skipsilence` (`astats` Peak_level) in Fast forward mode, surviving
 *    `mpv-speed-sync`'s `mp_filter_reset` statelessly.
 */
class SkipSilenceManager(
  private val scope: CoroutineScope,
  private val audioFilterManager: AudioFilterManager,
  private val onSilenceBoostChanged: (Float?) -> Unit,
  private val onTrimSeekRequested: (Double) -> Unit = { targetSec ->
    runCatching {
      MPVLib.command("seek", String.format(Locale.US, "%.3f", targetSec), "absolute+exact")
    }
  },
  private val onPreScanRequested: (Boolean) -> Unit = {},
  private val readCurrentLevelDb: () -> String? = {
    runCatching {
      MPVLib.getPropertyString(AudioFilterLabels.SKIP_SILENCE_METADATA_PROPERTY)
    }.getOrNull()
  },
  private val readCurrentSubText: () -> String? = {
    runCatching {
      MPVLib.getPropertyString("sub-text")
    }.getOrNull()
  },
  private val postSeekSettleMs: Long = DEFAULT_POST_SEEK_SETTLE_MS,
  private val trimVideoMinSkipMs: Long = TRIM_VIDEO_MIN_SKIP_MS,
  private val trimAudioMinSkipMs: Long = TRIM_AUDIO_MIN_SKIP_MS,
  private val onTrimSeekConfirmed: (Long) -> Unit = {},
  private val onBoostSourceChanged: (SkipSilenceBoostSource) -> Unit = {},
  private val onFlushStats: () -> Unit = {},
) {
  private val lock = Any()

  private var config = SkipSilenceConfig()
  private val _state = MutableStateFlow(SkipSilenceState.IDLE)
  val state: StateFlow<SkipSilenceState> = _state.asStateFlow()

  private val _activeEngine = MutableStateFlow(SkipSilenceEngine.NONE)
  val activeEngine: StateFlow<SkipSilenceEngine> = _activeEngine.asStateFlow()

  private val _subtitleTrackStatus = MutableStateFlow(SubtitleTrackStatus.NO_TRACK)
  val subtitleTrackStatus: StateFlow<SubtitleTrackStatus> = _subtitleTrackStatus.asStateFlow()

  // Media context
  private var isNetworkStream = false
  private var hasVideoTrack = true
  private var preScanFailed = false
  private var currentAid: String? = null
  private var envelope: AudioEnvelope? = null
  private var cachedWindows: List<SkippableWindow> = emptyList()
  private var audioDelaySec: Double = 0.0
  private var lastTimePosSec: Double? = null
  private var lastTrimTargetSec: Double? = null
  private var pendingTrimTargetSec: Double? = null
  private var pendingTrimSkippedMs: Long? = null

  // Playback suspension guards
  private var isPaused = false
  private var isSeeking = false
  private var isBuffering = false
  private var isEof = false
  private var isLoadingFile = false
  private var hasActiveAudio = true
  private var isSettling = false

  // Active engine & filter coordination
  private var liveFilterAttached = false
  private var preScanRequested = false
  private var lastLevelDb: Double? = null
  private var lastRawSubText: String? = null
  private var hasSpokenSubtitleText = false
  private var lastEmittedBoostSource: SkipSilenceBoostSource? = null
  private var activeEmittedBoost: Float? = null

  // Timers
  private var pendingSilenceJob: Job? = null
  private var settleJob: Job? = null
  private var silenceTimerGeneration = 0L
  private var settleGeneration = 0L

  private data class EngineSideEffects(
    val liveFilterAction: Boolean? = null,
    val preScanActions: List<Boolean> = emptyList(),
    val boostSourceAction: SkipSilenceBoostSource? = null,
  )

  fun isLiveFilterNeeded(): Boolean = synchronized(lock) {
    config.enabled && _activeEngine.value == SkipSilenceEngine.LIVE_ASTATS
  }

  fun updateConfig(newConfig: SkipSilenceConfig) {
    val sanitized = newConfig.sanitized()
    var effects = EngineSideEffects()
    var boostToEmit: Float? = null
    var shouldEmitBoost = false
    var prescanEvalPos: Double? = null
    var shouldPollSubText = false
    var shouldPollLive = false

    synchronized(lock) {
      val previous = config
      val previousEngine = _activeEngine.value
      config = sanitized

      if (!sanitized.enabled) {
        cancelTimersLocked()
        isSettling = false
        lastLevelDb = null
        lastTrimTargetSec = null
        if (activeEmittedBoost != null) {
          activeEmittedBoost = null
          boostToEmit = null
          shouldEmitBoost = true
        }
        effects = syncEngineLocked()
        _state.value = SkipSilenceState.IDLE
      } else {
        effects = syncEngineLocked()
        val engineSwitched = previous.enabled && previousEngine != _activeEngine.value
        if (engineSwitched) {
          if (cancelBoostAndTimersLocked()) {
            boostToEmit = null
            shouldEmitBoost = true
          }
          isSettling = false
        }
        val freshActivation = !previous.enabled || engineSwitched

        when (_activeEngine.value) {
          SkipSilenceEngine.PRESCAN -> {
            val env = envelope
            if (env != null && (
                freshActivation ||
                sanitized.thresholdDb != previous.thresholdDb ||
                sanitized.minDurationMs != previous.minDurationMs
              )
            ) {
              cachedWindows = env.extractSkippableWindows(sanitized.thresholdDb, sanitized.minDurationMs)
            }
            if (freshActivation) {
              isSettling = false
              _state.value = if (isSuspendedLocked()) SkipSilenceState.SUSPENDED else SkipSilenceState.LISTENING
            }
            prescanEvalPos = lastTimePosSec
          }
          SkipSilenceEngine.LIVE_ASTATS -> {
            if (freshActivation) {
              isSettling = false
              _state.value = if (isSuspendedLocked()) SkipSilenceState.SUSPENDED else SkipSilenceState.LISTENING
              shouldPollLive = !isSuspendedLocked()
            } else {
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
          SkipSilenceEngine.SUBTITLE_GAPS -> {
            if (sanitized.ignoreSdh != previous.ignoreSdh) {
              hasSpokenSubtitleText = SubtitleGapFilter.hasSpokenSubtitleText(lastRawSubText, sanitized.ignoreSdh)
            }
            if (freshActivation) {
              isSettling = false
              if (isSuspendedLocked()) {
                _state.value = SkipSilenceState.SUSPENDED
              } else {
                _state.value = SkipSilenceState.LISTENING
                shouldPollSubText = true
              }
            } else if (isSuspendedLocked()) {
              if (cancelBoostAndTimersLocked()) {
                boostToEmit = null
                shouldEmitBoost = true
              }
              _state.value = SkipSilenceState.SUSPENDED
            } else {
              when (_state.value) {
                SkipSilenceState.BOOSTING -> {
                  if (hasSpokenSubtitleText) {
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
                  if (hasSpokenSubtitleText) {
                    cancelSilenceTimerLocked()
                    _state.value = SkipSilenceState.LISTENING
                  } else if (sanitized.subGapDelayMs != previous.subGapDelayMs) {
                    startSilenceTimerLocked()
                  }
                }
                SkipSilenceState.LISTENING -> {
                  if (!isSettling && !hasSpokenSubtitleText) {
                    startSilenceTimerLocked()
                  }
                }
                SkipSilenceState.IDLE,
                SkipSilenceState.SUSPENDED -> {
                  _state.value = SkipSilenceState.LISTENING
                  shouldPollSubText = !isSettling
                }
              }
            }
          }
          SkipSilenceEngine.NONE -> {
            _state.value = SkipSilenceState.IDLE
          }
        }
      }
    }

    applyEngineSideEffects(effects)
    if (shouldEmitBoost) {
      onSilenceBoostChanged(boostToEmit)
    }
    prescanEvalPos?.let { onTimePosChanged(it) }
    if (shouldPollLive) {
      readCurrentLevelDb()?.let { onLevelMetadataChanged(it) }
    }
    if (shouldPollSubText) {
      evaluatePolledSubtitleText()
    }
  }

  /**
   * Called once a new file's media metadata is ready (local vs network, video vs audio-only).
   */
  fun onMediaContextChanged(
    isNetwork: Boolean,
    hasVideoTrack: Boolean,
  ) {
    var shouldClearBoost = false
    var effects = EngineSideEffects()
    var ensureLiveFilter = false

    synchronized(lock) {
      this.isNetworkStream = isNetwork
      this.hasVideoTrack = hasVideoTrack
      this.isLoadingFile = false
      this.isEof = false
      this.isSeeking = false
      this.preScanFailed = false
      this.envelope = null
      this.cachedWindows = emptyList()
      this.lastTrimTargetSec = null
      this.pendingTrimTargetSec = null
      this.pendingTrimSkippedMs = null
      this.lastLevelDb = null
      this.lastRawSubText = null
      this.hasSpokenSubtitleText = false

      shouldClearBoost = cancelBoostAndTimersLocked()
      // Force fresh pre-scan signal for the newly loaded media if pre-scan was already active.
      val forceRestartPreScan = preScanRequested
      if (forceRestartPreScan) {
        preScanRequested = false
      }
      val synced = syncEngineLocked()
      effects = if (forceRestartPreScan) {
        synced.copy(preScanActions = listOf(false) + synced.preScanActions)
      } else {
        synced
      }
      resumeIfReadyLocked(withSettle = true)
      ensureLiveFilter = config.enabled && _activeEngine.value == SkipSilenceEngine.LIVE_ASTATS
    }

    if (shouldClearBoost) onSilenceBoostChanged(null)
    applyEngineSideEffects(effects)
    if (ensureLiveFilter && effects.liveFilterAction != true) {
      audioFilterManager.setSkipSilence(true)
    }
  }

  fun onEnvelopeUpdated(updatedEnvelope: AudioEnvelope) {
    val evalPos: Double? = synchronized(lock) {
      if (!config.enabled || _activeEngine.value != SkipSilenceEngine.PRESCAN) {
        return@synchronized null
      }
      envelope = updatedEnvelope
      cachedWindows = updatedEnvelope.extractSkippableWindows(config.thresholdDb, config.minDurationMs)
      lastTimePosSec
    }
    if (evalPos != null) {
      onTimePosChanged(evalPos)
    }
  }

  fun onPreScanFailed() {
    var shouldClearBoost = false
    var effects = EngineSideEffects()
    var shouldPollLive = false

    synchronized(lock) {
      if (preScanFailed) return
      preScanFailed = true
      envelope = null
      cachedWindows = emptyList()
      lastTrimTargetSec = null
      shouldClearBoost = cancelBoostAndTimersLocked()
      effects = syncEngineLocked()
      if (config.enabled) {
        if (isSuspendedLocked()) {
          _state.value = SkipSilenceState.SUSPENDED
        } else {
          _state.value = SkipSilenceState.LISTENING
          shouldPollLive = !isSettling
        }
      }
    }

    if (shouldClearBoost) onSilenceBoostChanged(null)
    applyEngineSideEffects(effects)
    if (shouldPollLive) {
      readCurrentLevelDb()?.let { onLevelMetadataChanged(it) }
    }
  }

  fun onAudioDelayChanged(delaySec: Double) {
    val evalPos: Double? = synchronized(lock) {
      audioDelaySec = delaySec
      if (config.enabled && _activeEngine.value == SkipSilenceEngine.PRESCAN) {
        lastTimePosSec
      } else {
        null
      }
    }
    if (evalPos != null) {
      onTimePosChanged(evalPos)
    }
  }

  /**
   * Drives Engine A (Pre-Scanned Lookahead) on every fractional `time-pos` update.
   */
  fun onTimePosChanged(timePosSec: Double) {
    var boostToEmit: Float? = null
    var shouldEmitBoost = false
    var trimSeekTarget: Double? = null
    var confirmedTrimSkippedMs: Long? = null

    synchronized(lock) {
      lastTimePosSec = timePosSec

      // Confirm or discard a pending Trim seek once mpv reports a post-seek playhead.
      val pTarget = pendingTrimTargetSec
      val pSkipped = pendingTrimSkippedMs
      if (pTarget != null && pSkipped != null && !isSeeking && !isLoadingFile) {
        pendingTrimTargetSec = null
        pendingTrimSkippedMs = null
        if (timePosSec >= pTarget - 1.0 && timePosSec <= pTarget + 2.0) {
          confirmedTrimSkippedMs = pSkipped
        }
      }

      // Clear anti-seek-loop guard only once the playhead moves outside [prevTarget - 1.0, prevTarget + 0.5].
      val prevTarget = lastTrimTargetSec
      if (prevTarget != null && (timePosSec < prevTarget - 1.0 || timePosSec > prevTarget + 0.5)) {
        lastTrimTargetSec = null
      }

      if (!config.enabled || _activeEngine.value != SkipSilenceEngine.PRESCAN) return@synchronized
      if (isSuspendedLocked() || isSettling) return@synchronized

      val audioTime = timePosSec - audioDelaySec
      val window = cachedWindows.findActiveWindow(audioTime, endToleranceSec = WINDOW_END_TOLERANCE_SEC)

      if (window == null) {
        if (_state.value == SkipSilenceState.BOOSTING || activeEmittedBoost != null) {
          _state.value = SkipSilenceState.LISTENING
          if (activeEmittedBoost != null) {
            activeEmittedBoost = null
            boostToEmit = null
            shouldEmitBoost = true
          }
        }
        return@synchronized
      }

      val windowTargetSec = window.skipEndSec + audioDelaySec
      val activeGuard = lastTrimTargetSec
      if (activeGuard != null && abs(windowTargetSec - activeGuard) < 0.5) {
        // Already trimmed out of this exact silence window — do not re-seek or spuriously boost.
        if (activeEmittedBoost != null) {
          activeEmittedBoost = null
          boostToEmit = null
          shouldEmitBoost = true
        }
        _state.value = SkipSilenceState.LISTENING
        return@synchronized
      }

      val effectiveMode = if (isNetworkStream) SkipSilenceMode.FAST_FORWARD else config.mode
      if (effectiveMode == SkipSilenceMode.TRIM) {
        val remainingMs = window.remainingSkippableMs(audioTime)
        val minTrimMs = if (hasVideoTrack) trimVideoMinSkipMs else trimAudioMinSkipMs
        if (remainingMs >= minTrimMs) {
          if (activeEmittedBoost != null) {
            activeEmittedBoost = null
            boostToEmit = null
            shouldEmitBoost = true
          }
          lastTrimTargetSec = windowTargetSec
          pendingTrimTargetSec = windowTargetSec
          pendingTrimSkippedMs = remainingMs
          lastTimePosSec = null
          isSeeking = true
          cancelTimersLocked()
          isSettling = false
          _state.value = SkipSilenceState.SUSPENDED
          trimSeekTarget = windowTargetSec
          return@synchronized
        }
      }

      // Fast forward (either selected directly, or hybrid fallback for short silence gaps in Trim mode).
      _state.value = SkipSilenceState.BOOSTING
      if (activeEmittedBoost == null || abs(activeEmittedBoost!! - config.boostSpeed) > 0.001f) {
        activeEmittedBoost = config.boostSpeed
        boostToEmit = config.boostSpeed
        shouldEmitBoost = true
      }
    }

    if (shouldEmitBoost) {
      onSilenceBoostChanged(boostToEmit)
    }
    confirmedTrimSkippedMs?.let { onTrimSeekConfirmed(it) }
    trimSeekTarget?.let { onTrimSeekRequested(it) }
  }

  /**
   * Drives Engine B (Live `astats` fallback) from
   * `af-metadata/mpvex_skipsilence/lavfi.astats.Overall.Peak_level`.
   */
  fun onLevelMetadataChanged(rawValue: String?) {
    val levelDb = parseAstatsDbLevel(rawValue) ?: return
    var shouldClearBoost = false

    synchronized(lock) {
      if (!config.enabled || _activeEngine.value != SkipSilenceEngine.LIVE_ASTATS) return
      if (isSuspendedLocked() || isSettling) return
      lastLevelDb = levelDb

      if (levelDb <= config.thresholdDb) {
        if (_state.value == SkipSilenceState.LISTENING) {
          startSilenceTimerLocked()
        }
      } else {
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

  fun onSubtitleTrackStatusChanged(status: SubtitleTrackStatus) {
    var shouldClearBoost = false
    var shouldPollSubText = false
    synchronized(lock) {
      val changed = _subtitleTrackStatus.value != status
      _subtitleTrackStatus.value = status
      if (!config.enabled || _activeEngine.value != SkipSilenceEngine.SUBTITLE_GAPS) {
        return@synchronized
      }
      if (status != SubtitleTrackStatus.USABLE) {
        if (changed) {
          lastRawSubText = null
          hasSpokenSubtitleText = false
        }
        shouldClearBoost = suspendLocked()
      } else if (changed || _state.value == SkipSilenceState.SUSPENDED || _state.value == SkipSilenceState.IDLE) {
        resumeIfReadyLocked(withSettle = true)
        shouldPollSubText = !isSettling && !isSuspendedLocked()
      }
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
    if (shouldPollSubText) evaluatePolledSubtitleText()
  }

  fun onSubtitleTextChanged(rawText: String?) {
    var shouldClearBoost = false
    synchronized(lock) {
      lastRawSubText = rawText
      val hasSpeech = SubtitleGapFilter.hasSpokenSubtitleText(rawText, config.ignoreSdh)
      hasSpokenSubtitleText = hasSpeech
      if (!config.enabled || _activeEngine.value != SkipSilenceEngine.SUBTITLE_GAPS) return@synchronized
      if (isSuspendedLocked() || isSettling) return@synchronized

      if (!hasSpeech) {
        if (_state.value == SkipSilenceState.LISTENING) {
          startSilenceTimerLocked()
        }
      } else {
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
    if (shouldClearBoost) onSilenceBoostChanged(null)
  }

  private fun evaluatePolledSubtitleText() {
    onSubtitleTextChanged(readCurrentSubText())
  }

  fun onPauseChanged(paused: Boolean) {
    var shouldPollSubText = false
    val shouldClearBoost = synchronized(lock) {
      isPaused = paused
      if (paused) {
        lastLevelDb = null
        suspendLocked()
      } else {
        resumeIfReadyLocked(withSettle = false)
        shouldPollSubText = shouldPollSubtitleAfterResumeLocked()
        false
      }
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
    if (shouldPollSubText) evaluatePolledSubtitleText()
    if (paused) onFlushStats()
  }

  fun onPausedForCacheChanged(buffering: Boolean) {
    var shouldPollSubText = false
    val shouldClearBoost = synchronized(lock) {
      isBuffering = buffering
      if (buffering) {
        lastLevelDb = null
        suspendLocked()
      } else {
        resumeIfReadyLocked(withSettle = false)
        shouldPollSubText = shouldPollSubtitleAfterResumeLocked()
        false
      }
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
    if (shouldPollSubText) evaluatePolledSubtitleText()
  }

  fun onEofChanged(eof: Boolean) {
    var shouldPollSubText = false
    val shouldClearBoost = synchronized(lock) {
      isEof = eof
      if (eof) {
        lastLevelDb = null
        suspendLocked()
      } else {
        resumeIfReadyLocked(withSettle = false)
        shouldPollSubText = shouldPollSubtitleAfterResumeLocked()
        false
      }
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
    if (shouldPollSubText) evaluatePolledSubtitleText()
    if (eof) onFlushStats()
  }

  private fun shouldPollSubtitleAfterResumeLocked(): Boolean =
    config.enabled &&
      _activeEngine.value == SkipSilenceEngine.SUBTITLE_GAPS &&
      !isSuspendedLocked() &&
      !isSettling &&
      _state.value == SkipSilenceState.LISTENING

  fun onSeekStarted() {
    // Note: Do NOT clear `lastTrimTargetSec` here because MPV_EVENT_SEEK fires for our own Trim seek!
    // Clear `lastTimePosSec` so post-seek settle never re-evaluates a stale pre-seek timestamp.
    val shouldClearBoost = synchronized(lock) {
      isSeeking = true
      lastLevelDb = null
      lastTimePosSec = null
      suspendLocked()
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
  }

  fun onSeekingChanged(seeking: Boolean) {
    val shouldClearBoost = synchronized(lock) {
      isSeeking = seeking
      if (seeking) {
        lastLevelDb = null
        lastTimePosSec = null
        suspendLocked()
      } else {
        resumeIfReadyLocked(withSettle = true)
        false
      }
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
  }

  fun onPlaybackRestart() {
    val evalPos: Double? = synchronized(lock) {
      isSeeking = false
      isEof = false
      resumeIfReadyLocked(withSettle = true)
      if (postSeekSettleMs <= 0L && config.enabled && _activeEngine.value == SkipSilenceEngine.PRESCAN) {
        lastTimePosSec
      } else {
        null
      }
    }
    if (evalPos != null) {
      onTimePosChanged(evalPos)
    }
  }

  fun onStartFile() {
    var shouldClearBoost = false
    var effects = EngineSideEffects()
    synchronized(lock) {
      isLoadingFile = true
      isEof = false
      isSeeking = false
      lastLevelDb = null
      lastRawSubText = null
      hasSpokenSubtitleText = false
      _subtitleTrackStatus.value = SubtitleTrackStatus.NO_TRACK
      lastTimePosSec = null
      lastTrimTargetSec = null
      pendingTrimTargetSec = null
      pendingTrimSkippedMs = null
      currentAid = null
      envelope = null
      cachedWindows = emptyList()
      preScanFailed = false
      shouldClearBoost = suspendLocked()
      effects = syncEngineLocked()
    }
    if (shouldClearBoost) onSilenceBoostChanged(null)
    applyEngineSideEffects(effects)
  }

  fun onFileLoaded() {
    var effects = EngineSideEffects()
    var ensureLiveFilter = false
    synchronized(lock) {
      isLoadingFile = false
      isEof = false
      effects = syncEngineLocked()
      resumeIfReadyLocked(withSettle = true)
      ensureLiveFilter = config.enabled && _activeEngine.value == SkipSilenceEngine.LIVE_ASTATS
    }
    applyEngineSideEffects(effects)
    if (ensureLiveFilter && effects.liveFilterAction != true) {
      audioFilterManager.setSkipSilence(true)
    }
  }

  fun onAudioTrackChanged(aid: String?) {
    val active = isAudioTrackActive(aid)
    val normalizedAid = aid?.trim()?.lowercase()
    var shouldClearBoost = false
    var effects = EngineSideEffects()

    synchronized(lock) {
      val switchedTrack = currentAid != null && normalizedAid != currentAid
      currentAid = normalizedAid
      hasActiveAudio = active
      lastLevelDb = null

      if (switchedTrack) {
        envelope = null
        cachedWindows = emptyList()
        preScanFailed = false
        lastTrimTargetSec = null
        pendingTrimTargetSec = null
        pendingTrimSkippedMs = null
      }

      shouldClearBoost = cancelBoostAndTimersLocked()
      val forceRestartPreScan = switchedTrack && preScanRequested
      if (forceRestartPreScan) {
        preScanRequested = false
      }
      val synced = syncEngineLocked()
      effects = if (forceRestartPreScan) {
        synced.copy(preScanActions = listOf(false) + synced.preScanActions)
      } else {
        synced
      }

      if (!config.enabled) {
        _state.value = SkipSilenceState.IDLE
      } else if (isSuspendedLocked()) {
        _state.value = SkipSilenceState.SUSPENDED
      } else {
        resumeIfReadyLocked(withSettle = true)
      }
    }

    if (shouldClearBoost) onSilenceBoostChanged(null)
    applyEngineSideEffects(effects)
  }

  /**
   * Cancels timers, stops pre-scanning, clears any active boost, and detaches `@mpvex_skipsilence`.
   * Must be called during teardown / before handing MPV back to HeadlessPlaybackController.
   */
  fun teardown() {
    var shouldClearBoost = false
    var effects = EngineSideEffects()
    synchronized(lock) {
      cancelTimersLocked()
      isSettling = false
      lastLevelDb = null
      lastRawSubText = null
      hasSpokenSubtitleText = false
      _subtitleTrackStatus.value = SubtitleTrackStatus.NO_TRACK
      lastEmittedBoostSource = null
      lastTimePosSec = null
      lastTrimTargetSec = null
      pendingTrimTargetSec = null
      pendingTrimSkippedMs = null
      envelope = null
      cachedWindows = emptyList()
      preScanFailed = false
      config = config.copy(enabled = false)
      effects = syncEngineLocked()
      _state.value = SkipSilenceState.IDLE
      shouldClearBoost = activeEmittedBoost != null
      activeEmittedBoost = null
    }
    if (shouldClearBoost) {
      onSilenceBoostChanged(null)
    }
    applyEngineSideEffects(effects)
    audioFilterManager.removeSkipSilence()
  }

  private fun syncEngineLocked(): EngineSideEffects {
    val desiredEngine = when {
      !config.enabled -> SkipSilenceEngine.NONE
      config.source == SkipSilenceSource.SUBTITLE_GAPS -> SkipSilenceEngine.SUBTITLE_GAPS
      !isNetworkStream && !preScanFailed -> SkipSilenceEngine.PRESCAN
      else -> SkipSilenceEngine.LIVE_ASTATS
    }
    _activeEngine.value = desiredEngine

    val desiredLiveFilter = desiredEngine == SkipSilenceEngine.LIVE_ASTATS
    val desiredPreScan = desiredEngine == SkipSilenceEngine.PRESCAN && !isLoadingFile && hasActiveAudio
    val desiredBoostSource = when (desiredEngine) {
      SkipSilenceEngine.SUBTITLE_GAPS -> SkipSilenceBoostSource.SUBTITLE_FF
      SkipSilenceEngine.PRESCAN,
      SkipSilenceEngine.LIVE_ASTATS -> SkipSilenceBoostSource.AUDIO_FF
      SkipSilenceEngine.NONE -> null
    }

    var liveFilterAction: Boolean? = null
    if (desiredLiveFilter != liveFilterAttached) {
      liveFilterAttached = desiredLiveFilter
      liveFilterAction = desiredLiveFilter
    }

    val preScanActions = mutableListOf<Boolean>()
    if (desiredPreScan != preScanRequested) {
      preScanRequested = desiredPreScan
      preScanActions.add(desiredPreScan)
    }

    var boostSourceAction: SkipSilenceBoostSource? = null
    if (desiredBoostSource != null && desiredBoostSource != lastEmittedBoostSource) {
      lastEmittedBoostSource = desiredBoostSource
      boostSourceAction = desiredBoostSource
    }

    if (desiredEngine != SkipSilenceEngine.LIVE_ASTATS && desiredEngine != SkipSilenceEngine.SUBTITLE_GAPS) {
      cancelSilenceTimerLocked()
    }
    if (desiredEngine != SkipSilenceEngine.LIVE_ASTATS) {
      lastLevelDb = null
    }

    return EngineSideEffects(
      liveFilterAction = liveFilterAction,
      preScanActions = preScanActions,
      boostSourceAction = boostSourceAction,
    )
  }

  private fun applyEngineSideEffects(effects: EngineSideEffects) {
    effects.boostSourceAction?.let(onBoostSourceChanged)
    effects.liveFilterAction?.let { audioFilterManager.setSkipSilence(it) }
    for (scanActive in effects.preScanActions) {
      onPreScanRequested(scanActive)
    }
  }

  private fun isSuspendedLocked(): Boolean {
    if (isPaused || isSeeking || isBuffering || isEof || isLoadingFile) return true
    return when (_activeEngine.value) {
      SkipSilenceEngine.SUBTITLE_GAPS -> _subtitleTrackStatus.value != SubtitleTrackStatus.USABLE
      else -> !hasActiveAudio
    }
  }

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
    var shouldPollLive = false
    var shouldPollSubText = false
    var prescanEvalPos: Double? = null

    synchronized(lock) {
      if (expectedGen != settleGeneration || !config.enabled || isSuspendedLocked()) {
        isSettling = false
        return@synchronized
      }
      isSettling = false
      if (_state.value == SkipSilenceState.SUSPENDED || _state.value == SkipSilenceState.IDLE) {
        _state.value = SkipSilenceState.LISTENING
      }
      when (_activeEngine.value) {
        SkipSilenceEngine.LIVE_ASTATS -> {
          shouldPollLive = _state.value == SkipSilenceState.LISTENING
        }
        SkipSilenceEngine.SUBTITLE_GAPS -> {
          shouldPollSubText = _state.value == SkipSilenceState.LISTENING
        }
        SkipSilenceEngine.PRESCAN -> {
          prescanEvalPos = lastTimePosSec
        }
        SkipSilenceEngine.NONE -> Unit
      }
    }

    if (shouldPollLive) {
      readCurrentLevelDb()?.let { onLevelMetadataChanged(it) }
    }
    if (shouldPollSubText) {
      evaluatePolledSubtitleText()
    }
    prescanEvalPos?.let { onTimePosChanged(it) }
  }

  private fun startSilenceTimerLocked() {
    cancelSilenceTimerLocked()
    _state.value = SkipSilenceState.PENDING_SILENCE
    val gen = ++silenceTimerGeneration
    val delayMs = if (_activeEngine.value == SkipSilenceEngine.SUBTITLE_GAPS) {
      config.subGapDelayMs.toLong()
    } else {
      config.minDurationMs.toLong()
    }
    pendingSilenceJob = scope.launch {
      delay(delayMs)
      onSilenceTimerElapsed(gen)
    }
  }

  private fun onSilenceTimerElapsed(expectedGen: Long) {
    val boostToEmit: Float? = synchronized(lock) {
      val engine = _activeEngine.value
      if (
        expectedGen != silenceTimerGeneration ||
        !config.enabled ||
        (engine != SkipSilenceEngine.LIVE_ASTATS && engine != SkipSilenceEngine.SUBTITLE_GAPS) ||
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
    const val TRIM_VIDEO_MIN_SKIP_MS = 1500L
    const val TRIM_AUDIO_MIN_SKIP_MS = 300L
    const val WINDOW_END_TOLERANCE_SEC = 0.05

    fun isAudioTrackActive(aid: String?): Boolean {
      val trimmed = aid?.trim()?.lowercase() ?: return false
      return trimmed.isNotEmpty() && trimmed != "no" && trimmed != "false" && trimmed != "0"
    }
  }
}
