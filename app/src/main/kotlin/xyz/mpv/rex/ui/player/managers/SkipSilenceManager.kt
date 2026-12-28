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
  SUBTITLE_PRESCAN,
}

enum class SkipSilenceFallbackReason {
  NONE,
  NO_TRACK,
  BITMAP_TRACK,
  FORCED_TRACK,
  LIKELY_FORCED,
  UNSUPPORTED_TRACK,
  NO_SPOKEN_CUES,
  SCAN_UNAVAILABLE,
}

data class SkipSilenceConfig(
  val enabled: Boolean = false,
  val source: SkipSilenceSource = SkipSilenceSource.AUDIO,
  val mode: SkipSilenceMode = SkipSilenceMode.FAST_FORWARD,
  val boostSpeed: Float = DEFAULT_BOOST_SPEED,
  val thresholdDb: Int = DEFAULT_THRESHOLD_DB,
  val minDurationMs: Int = DEFAULT_MIN_DURATION_MS,
  val trimMinMs: Int = DEFAULT_TRIM_MIN_MS,
  val edgeBufferMs: Int = DEFAULT_EDGE_BUFFER_MS,
  val ignoreSdh: Boolean = true,
) {
  fun sanitized(): SkipSilenceConfig = copy(
    boostSpeed = boostSpeed.coerceIn(MIN_BOOST_SPEED, MAX_BOOST_SPEED),
    thresholdDb = thresholdDb.coerceIn(MIN_THRESHOLD_DB, MAX_THRESHOLD_DB),
    minDurationMs = minDurationMs.coerceIn(MIN_DURATION_MS, MAX_DURATION_MS),
    trimMinMs = trimMinMs.coerceIn(MIN_TRIM_MS, MAX_TRIM_MS),
    edgeBufferMs = edgeBufferMs.coerceIn(MIN_EDGE_BUFFER_MS, MAX_EDGE_BUFFER_MS),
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

    const val DEFAULT_TRIM_MIN_MS = 5000
    const val MIN_TRIM_MS = 3000
    const val MAX_TRIM_MS = 10000
    const val TRIM_MIN_STEP_MS = 1000

    const val DEFAULT_EDGE_BUFFER_MS = 300
    const val MIN_EDGE_BUFFER_MS = 0
    const val MAX_EDGE_BUFFER_MS = 1500
    const val EDGE_BUFFER_STEP_MS = 100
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
 * Unified lookahead + fallback Skip Silence controller:
 *  - **Subtitle Pre-Scan (`SUBTITLE_PRESCAN`):** When subtitle detection is chosen and a usable
 *    non-forced text subtitle track can be scanned (embedded local track or local external file,
 *    including hidden tracks), builds merged gap windows directly in video playback time
 *    (respecting `sub-delay`, `sub-speed`, SDH filtering, and ignoring ASS/SSA hard-override
 *    typesetting). Supports both **Fast forward** and hybrid **Trim**.
 *  - **Audio Pre-Scan (`PRESCAN`):** On local / `content://` media (or as automatic fallback from
 *    Subtitle mode when no usable subtitle track/cues exist), consumes a progressively scanned
 *    [AudioEnvelope] (50 ms bins) supporting both **Fast forward** and hybrid **Trim**.
 *  - **Live Real-Time `astats` (`LIVE_ASTATS`):** On network streams without lookahead or if
 *    pre-scanning fails, falls back to `@mpvex_skipsilence` (`astats` Peak_level) in Fast forward
 *    mode. Audio fallbacks from Subtitle mode are always credited to Audio statistics.
 *
 * Across all lookahead engines, `edgeBufferMs` pads both start and end equally, `minDurationMs`
 * measures the skippable middle between the two edge buffers, and `trimMinMs` (video only;
 * audio-only stays at [TRIM_AUDIO_MIN_SKIP_MS]) measures the remaining jump length.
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
  private val onSubtitlePreScanRequested: (Boolean) -> Unit = {},
  private val readCurrentLevelDb: () -> String? = {
    runCatching {
      MPVLib.getPropertyString(AudioFilterLabels.SKIP_SILENCE_METADATA_PROPERTY)
    }.getOrNull()
  },
  private val postSeekSettleMs: Long = DEFAULT_POST_SEEK_SETTLE_MS,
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

  private val _subtitleFallbackReason = MutableStateFlow(SkipSilenceFallbackReason.NONE)
  val subtitleFallbackReason: StateFlow<SkipSilenceFallbackReason> = _subtitleFallbackReason.asStateFlow()

  private val _isTrimAvailable = MutableStateFlow(true)
  val isTrimAvailable: StateFlow<Boolean> = _isTrimAvailable.asStateFlow()

  // Media context
  private var isNetworkStream = false
  private var hasVideoTrack = true
  private var mediaDurationSec: Double? = null
  private var currentAid: String? = null
  private var currentSid: String? = null

  // Audio pre-scan state
  private var preScanFailed = false
  private var envelope: AudioEnvelope? = null
  private var cachedAudioWindows: List<SkippableWindow> = emptyList()
  private var audioDelaySec: Double = 0.0

  // Subtitle pre-scan state
  private var subtitlePreScanFailed = false
  private var subtitleCueData: SubtitleCueData? = null
  private var cachedSubtitleWindows: List<SkippableWindow> = emptyList()
  private var lastSubtitleHasAnySpoken = false
  private var lastSubtitleIsLikelyForced = false
  private var subDelaySec: Double = 0.0
  private var subSpeed: Double = 1.0

  // Shared playhead & trim guard state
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
  private var subtitlePreScanRequested = false
  private var lastLevelDb: Double? = null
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
    val subtitlePreScanActions: List<Boolean> = emptyList(),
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
    var shouldPollLive = false

    synchronized(lock) {
      val previous = config
      val previousEngine = _activeEngine.value
      config = sanitized

      if (!sanitized.enabled) {
        if (sanitized.ignoreSdh != previous.ignoreSdh ||
          sanitized.minDurationMs != previous.minDurationMs ||
          sanitized.edgeBufferMs != previous.edgeBufferMs
        ) {
          rebuildSubtitleWindowsLocked()
        }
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
        // Refresh cached windows before syncEngineLocked when subtitle SDH filtering changes so
        // toggling ignoreSdh off can immediately recover from NO_SPOKEN_CUES fallback.
        if (sanitized.ignoreSdh != previous.ignoreSdh ||
          sanitized.minDurationMs != previous.minDurationMs ||
          sanitized.edgeBufferMs != previous.edgeBufferMs
        ) {
          rebuildSubtitleWindowsLocked()
        }
        if (sanitized.thresholdDb != previous.thresholdDb ||
          sanitized.minDurationMs != previous.minDurationMs ||
          sanitized.edgeBufferMs != previous.edgeBufferMs
        ) {
          rebuildAudioWindowsLocked()
        }

        effects = syncEngineLocked()
        val engineSwitched = previous.enabled && previousEngine != _activeEngine.value
        if (engineSwitched) {
          if (cancelBoostAndTimersLocked()) {
            boostToEmit = null
            shouldEmitBoost = true
          }
          isSettling = false
          lastTrimTargetSec = null
        }
        val freshActivation = !previous.enabled || engineSwitched

        when (_activeEngine.value) {
          SkipSilenceEngine.PRESCAN -> {
            if (freshActivation) {
              rebuildAudioWindowsLocked()
              isSettling = false
              _state.value = if (isSuspendedLocked()) SkipSilenceState.SUSPENDED else SkipSilenceState.LISTENING
            }
            prescanEvalPos = lastTimePosSec
          }
          SkipSilenceEngine.SUBTITLE_PRESCAN -> {
            if (freshActivation) {
              rebuildSubtitleWindowsLocked()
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
                  } else if (sanitized.minDurationMs != previous.minDurationMs ||
                    sanitized.edgeBufferMs != previous.edgeBufferMs
                  ) {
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
      this.cachedAudioWindows = emptyList()
      this.subtitlePreScanFailed = false
      this.subtitleCueData = null
      this.cachedSubtitleWindows = emptyList()
      this.lastTrimTargetSec = null
      this.pendingTrimTargetSec = null
      this.pendingTrimSkippedMs = null
      this.lastLevelDb = null

      shouldClearBoost = cancelBoostAndTimersLocked()
      // Force fresh pre-scan signal for the newly loaded media if either scanner was active.
      val forceRestartAudio = preScanRequested
      val forceRestartSubtitle = subtitlePreScanRequested
      if (forceRestartAudio) preScanRequested = false
      if (forceRestartSubtitle) subtitlePreScanRequested = false
      val synced = syncEngineLocked()
      effects = synced.copy(
        preScanActions = if (forceRestartAudio) listOf(false) + synced.preScanActions else synced.preScanActions,
        subtitlePreScanActions = if (forceRestartSubtitle) listOf(false) + synced.subtitlePreScanActions else synced.subtitlePreScanActions,
      )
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
      rebuildAudioWindowsLocked()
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
      cachedAudioWindows = emptyList()
      lastTrimTargetSec = null
      val wasAudioPrescan = _activeEngine.value == SkipSilenceEngine.PRESCAN
      if (wasAudioPrescan) {
        shouldClearBoost = cancelBoostAndTimersLocked()
      }
      effects = syncEngineLocked()
      if (config.enabled && _activeEngine.value == SkipSilenceEngine.LIVE_ASTATS) {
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

  fun onSubtitleCueDataReady(data: SubtitleCueData) {
    var shouldClearBoost = false
    var effects = EngineSideEffects()
    var evalPos: Double? = null
    var shouldPollLive = false

    synchronized(lock) {
      subtitleCueData = data
      subtitlePreScanFailed = false
      rebuildSubtitleWindowsLocked()
      val previousEngine = _activeEngine.value
      effects = syncEngineLocked()
      val engineSwitched = previousEngine != _activeEngine.value
      if (engineSwitched) {
        shouldClearBoost = cancelBoostAndTimersLocked()
        isSettling = false
        lastTrimTargetSec = null
      }
      when (_activeEngine.value) {
        SkipSilenceEngine.SUBTITLE_PRESCAN,
        SkipSilenceEngine.PRESCAN -> {
          if (config.enabled) {
            _state.value = if (isSuspendedLocked()) SkipSilenceState.SUSPENDED else SkipSilenceState.LISTENING
            evalPos = lastTimePosSec
          }
        }
        SkipSilenceEngine.LIVE_ASTATS -> {
          if (config.enabled) {
            if (isSuspendedLocked()) {
              _state.value = SkipSilenceState.SUSPENDED
            } else {
              _state.value = SkipSilenceState.LISTENING
              shouldPollLive = !isSettling
            }
          }
        }
        SkipSilenceEngine.NONE -> Unit
      }
    }

    if (shouldClearBoost) onSilenceBoostChanged(null)
    applyEngineSideEffects(effects)
    evalPos?.let { onTimePosChanged(it) }
    if (shouldPollLive) {
      readCurrentLevelDb()?.let { onLevelMetadataChanged(it) }
    }
  }

  fun onSubtitlePreScanFailed() {
    var shouldClearBoost = false
    var effects = EngineSideEffects()
    var evalPos: Double? = null
    var shouldPollLive = false

    synchronized(lock) {
      if (subtitlePreScanFailed) return
      subtitlePreScanFailed = true
      subtitleCueData = null
      cachedSubtitleWindows = emptyList()
      val wasSubtitleEngine = _activeEngine.value == SkipSilenceEngine.SUBTITLE_PRESCAN
      if (wasSubtitleEngine) {
        lastTrimTargetSec = null
        shouldClearBoost = cancelBoostAndTimersLocked()
      }
      effects = syncEngineLocked()
      if (config.enabled) {
        when (_activeEngine.value) {
          SkipSilenceEngine.PRESCAN -> {
            _state.value = if (isSuspendedLocked()) SkipSilenceState.SUSPENDED else SkipSilenceState.LISTENING
            evalPos = lastTimePosSec
          }
          SkipSilenceEngine.LIVE_ASTATS -> {
            if (isSuspendedLocked()) {
              _state.value = SkipSilenceState.SUSPENDED
            } else {
              _state.value = SkipSilenceState.LISTENING
              shouldPollLive = !isSettling
            }
          }
          SkipSilenceEngine.SUBTITLE_PRESCAN,
          SkipSilenceEngine.NONE -> Unit
        }
      }
    }

    if (shouldClearBoost) onSilenceBoostChanged(null)
    applyEngineSideEffects(effects)
    evalPos?.let { onTimePosChanged(it) }
    if (shouldPollLive) {
      readCurrentLevelDb()?.let { onLevelMetadataChanged(it) }
    }
  }

  fun onAudioDelayChanged(delaySec: Double) {
    val evalPos: Double? = synchronized(lock) {
      audioDelaySec = if (delaySec.isFinite()) delaySec else 0.0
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

  fun onSubtitleDelayChanged(delaySec: Double) {
    val evalPos: Double? = synchronized(lock) {
      subDelaySec = if (delaySec.isFinite()) delaySec else 0.0
      if (subtitleCueData != null) {
        rebuildSubtitleWindowsLocked()
      }
      if (config.enabled && _activeEngine.value == SkipSilenceEngine.SUBTITLE_PRESCAN) {
        lastTimePosSec
      } else {
        null
      }
    }
    if (evalPos != null) {
      onTimePosChanged(evalPos)
    }
  }

  fun onSubtitleSpeedChanged(speed: Double) {
    val evalPos: Double? = synchronized(lock) {
      subSpeed = if (speed.isFinite() && speed > 0.0) speed else 1.0
      if (subtitleCueData != null) {
        rebuildSubtitleWindowsLocked()
      }
      if (config.enabled && _activeEngine.value == SkipSilenceEngine.SUBTITLE_PRESCAN) {
        lastTimePosSec
      } else {
        null
      }
    }
    if (evalPos != null) {
      onTimePosChanged(evalPos)
    }
  }

  fun onDurationChanged(durationSec: Double) {
    var shouldClearBoost = false
    var effects = EngineSideEffects()
    var evalPos: Double? = null
    var shouldPollLive = false

    synchronized(lock) {
      mediaDurationSec = durationSec.takeIf { it.isFinite() && it > 0.0 }
      if (subtitleCueData != null) {
        rebuildSubtitleWindowsLocked()
      }
      val previousEngine = _activeEngine.value
      effects = syncEngineLocked()
      val engineSwitched = previousEngine != _activeEngine.value
      if (engineSwitched) {
        shouldClearBoost = cancelBoostAndTimersLocked()
        isSettling = false
        lastTrimTargetSec = null
      }
      if (config.enabled) {
        when (_activeEngine.value) {
          SkipSilenceEngine.SUBTITLE_PRESCAN,
          SkipSilenceEngine.PRESCAN -> evalPos = if (!isSettling) lastTimePosSec else null
          SkipSilenceEngine.LIVE_ASTATS -> shouldPollLive = !isSettling
          SkipSilenceEngine.NONE -> Unit
        }
      }
    }

    if (shouldClearBoost) onSilenceBoostChanged(null)
    applyEngineSideEffects(effects)
    evalPos?.let { onTimePosChanged(it) }
    if (shouldPollLive) {
      readCurrentLevelDb()?.let { onLevelMetadataChanged(it) }
    }
  }

  /**
   * Drives both lookahead engines (`PRESCAN` and `SUBTITLE_PRESCAN`) on every fractional `time-pos` update.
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

      val engine = _activeEngine.value
      if (!config.enabled || (engine != SkipSilenceEngine.PRESCAN && engine != SkipSilenceEngine.SUBTITLE_PRESCAN)) {
        return@synchronized
      }
      if (isSuspendedLocked() || isSettling) return@synchronized

      val windows: List<SkippableWindow>
      val matchTime: Double
      val targetOffset: Double
      if (engine == SkipSilenceEngine.SUBTITLE_PRESCAN) {
        windows = cachedSubtitleWindows
        matchTime = timePosSec // Subtitle windows are already expressed in video playback time.
        targetOffset = 0.0
      } else {
        windows = cachedAudioWindows
        matchTime = timePosSec - audioDelaySec
        targetOffset = audioDelaySec
      }

      val window = windows.findActiveWindow(matchTime, endToleranceSec = WINDOW_END_TOLERANCE_SEC)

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

      val windowTargetSec = window.skipEndSec + targetOffset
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

      if (config.mode == SkipSilenceMode.TRIM) {
        val remainingMs = window.remainingSkippableMs(matchTime)
        val minTrimMs = if (hasVideoTrack) config.trimMinMs.toLong() else trimAudioMinSkipMs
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
   * Drives `LIVE_ASTATS` fallback from `af-metadata/mpvex_skipsilence/lavfi.astats.Overall.Peak_level`.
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

  /**
   * Updates the selected primary subtitle track ID and eligibility status.
   * Switching between two usable tracks restarts subtitle pre-scanning; becoming unusable
   * seamlessly falls back to audio detection.
   */
  fun onSubtitleTrackStatusChanged(
    status: SubtitleTrackStatus,
    sid: String? = currentSid,
  ) {
    val normalizedSid = sid?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    var shouldClearBoost = false
    var effects = EngineSideEffects()
    var evalPos: Double? = null
    var shouldPollLive = false

    synchronized(lock) {
      val switchedTrack = currentSid != normalizedSid
      val statusChanged = _subtitleTrackStatus.value != status
      currentSid = normalizedSid
      _subtitleTrackStatus.value = status

      if (switchedTrack) {
        subtitleCueData = null
        cachedSubtitleWindows = emptyList()
        subtitlePreScanFailed = false
        lastTrimTargetSec = null
        pendingTrimTargetSec = null
        pendingTrimSkippedMs = null
      } else if (statusChanged && status != SubtitleTrackStatus.USABLE) {
        subtitleCueData = null
        cachedSubtitleWindows = emptyList()
        subtitlePreScanFailed = false
      }

      val previousEngine = _activeEngine.value
      val forceRestartSubtitle = (switchedTrack || (statusChanged && status == SubtitleTrackStatus.USABLE)) &&
        subtitlePreScanRequested
      if (forceRestartSubtitle) {
        subtitlePreScanRequested = false
      }
      val synced = syncEngineLocked()
      effects = if (forceRestartSubtitle) {
        synced.copy(subtitlePreScanActions = listOf(false) + synced.subtitlePreScanActions)
      } else {
        synced
      }

      val engineSwitched = previousEngine != _activeEngine.value
      if (engineSwitched || switchedTrack) {
        shouldClearBoost = cancelBoostAndTimersLocked()
        isSettling = false
      }

      if (!config.enabled) {
        _state.value = SkipSilenceState.IDLE
      } else if (isSuspendedLocked()) {
        _state.value = SkipSilenceState.SUSPENDED
      } else {
        if (engineSwitched || switchedTrack || _state.value == SkipSilenceState.SUSPENDED || _state.value == SkipSilenceState.IDLE) {
          resumeIfReadyLocked(withSettle = true)
        }
        when (_activeEngine.value) {
          SkipSilenceEngine.SUBTITLE_PRESCAN,
          SkipSilenceEngine.PRESCAN -> evalPos = if (!isSettling) lastTimePosSec else null
          SkipSilenceEngine.LIVE_ASTATS -> shouldPollLive = !isSettling
          SkipSilenceEngine.NONE -> Unit
        }
      }
    }

    if (shouldClearBoost) onSilenceBoostChanged(null)
    applyEngineSideEffects(effects)
    evalPos?.let { onTimePosChanged(it) }
    if (shouldPollLive) {
      readCurrentLevelDb()?.let { onLevelMetadataChanged(it) }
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
    if (paused) onFlushStats()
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
    if (eof) onFlushStats()
  }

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
      val engine = _activeEngine.value
      if (postSeekSettleMs <= 0L && config.enabled &&
        (engine == SkipSilenceEngine.PRESCAN || engine == SkipSilenceEngine.SUBTITLE_PRESCAN)
      ) {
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
      mediaDurationSec = null
      lastLevelDb = null
      currentAid = null
      currentSid = null
      _subtitleTrackStatus.value = SubtitleTrackStatus.NO_TRACK
      lastTimePosSec = null
      lastTrimTargetSec = null
      pendingTrimTargetSec = null
      pendingTrimSkippedMs = null
      envelope = null
      cachedAudioWindows = emptyList()
      preScanFailed = false
      subtitleCueData = null
      cachedSubtitleWindows = emptyList()
      subtitlePreScanFailed = false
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
        cachedAudioWindows = emptyList()
        preScanFailed = false
        if (_activeEngine.value == SkipSilenceEngine.PRESCAN) {
          lastTrimTargetSec = null
          pendingTrimTargetSec = null
          pendingTrimSkippedMs = null
        }
      }

      if (_activeEngine.value != SkipSilenceEngine.SUBTITLE_PRESCAN) {
        shouldClearBoost = cancelBoostAndTimersLocked()
      }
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
   * Cancels timers, stops pre-scanners, clears any active boost, and detaches `@mpvex_skipsilence`.
   * Must be called during teardown / before handing MPV back to HeadlessPlaybackController.
   */
  fun teardown() {
    var shouldClearBoost = false
    var effects = EngineSideEffects()
    synchronized(lock) {
      cancelTimersLocked()
      isSettling = false
      lastLevelDb = null
      currentSid = null
      _subtitleTrackStatus.value = SubtitleTrackStatus.NO_TRACK
      lastEmittedBoostSource = null
      lastTimePosSec = null
      lastTrimTargetSec = null
      pendingTrimTargetSec = null
      pendingTrimSkippedMs = null
      envelope = null
      cachedAudioWindows = emptyList()
      preScanFailed = false
      subtitleCueData = null
      cachedSubtitleWindows = emptyList()
      subtitlePreScanFailed = false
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

  private fun rebuildAudioWindowsLocked() {
    val env = envelope
    cachedAudioWindows = env?.extractSkippableWindows(
      thresholdDb = config.thresholdDb,
      minDurationMs = config.minDurationMs,
      edgeBufferMs = config.edgeBufferMs,
    ) ?: emptyList()
  }

  private fun rebuildSubtitleWindowsLocked() {
    val data = subtitleCueData
    if (data == null) {
      cachedSubtitleWindows = emptyList()
      lastSubtitleHasAnySpoken = false
      lastSubtitleIsLikelyForced = false
      return
    }
    val analysis = data.analyze(
      minDurationMs = config.minDurationMs,
      edgeBufferMs = config.edgeBufferMs,
      ignoreSdh = config.ignoreSdh,
      subDelaySec = subDelaySec,
      subSpeed = subSpeed,
      totalDurationSec = mediaDurationSec,
    )
    cachedSubtitleWindows = analysis.windows
    lastSubtitleHasAnySpoken = analysis.hasAnySpoken
    lastSubtitleIsLikelyForced = analysis.isLikelyForced
  }

  private fun resolveFallbackReasonLocked(): SkipSilenceFallbackReason {
    if (config.source != SkipSilenceSource.SUBTITLE_GAPS) return SkipSilenceFallbackReason.NONE
    return when (_subtitleTrackStatus.value) {
      SubtitleTrackStatus.NO_TRACK -> SkipSilenceFallbackReason.NO_TRACK
      SubtitleTrackStatus.BITMAP_TRACK -> SkipSilenceFallbackReason.BITMAP_TRACK
      SubtitleTrackStatus.FORCED_TRACK -> SkipSilenceFallbackReason.FORCED_TRACK
      SubtitleTrackStatus.UNSUPPORTED_TRACK -> SkipSilenceFallbackReason.UNSUPPORTED_TRACK
      SubtitleTrackStatus.USABLE -> {
        val data = subtitleCueData
        when {
          subtitlePreScanFailed -> SkipSilenceFallbackReason.SCAN_UNAVAILABLE
          data != null && !lastSubtitleHasAnySpoken -> SkipSilenceFallbackReason.NO_SPOKEN_CUES
          data != null && lastSubtitleIsLikelyForced -> SkipSilenceFallbackReason.LIKELY_FORCED
          else -> SkipSilenceFallbackReason.NONE
        }
      }
    }
  }

  private fun syncEngineLocked(): EngineSideEffects {
    val fallbackReason = resolveFallbackReasonLocked()
    _subtitleFallbackReason.value = fallbackReason

    val canUseSubtitlePreScan = config.source == SkipSilenceSource.SUBTITLE_GAPS &&
      fallbackReason == SkipSilenceFallbackReason.NONE

    val desiredEngine = when {
      !config.enabled -> SkipSilenceEngine.NONE
      canUseSubtitlePreScan -> SkipSilenceEngine.SUBTITLE_PRESCAN
      !isNetworkStream && !preScanFailed -> SkipSilenceEngine.PRESCAN
      else -> SkipSilenceEngine.LIVE_ASTATS
    }
    _activeEngine.value = desiredEngine

    _isTrimAvailable.value = if (config.enabled) {
      desiredEngine == SkipSilenceEngine.PRESCAN || desiredEngine == SkipSilenceEngine.SUBTITLE_PRESCAN
    } else {
      (!isNetworkStream && !preScanFailed) || canUseSubtitlePreScan
    }

    val desiredLiveFilter = desiredEngine == SkipSilenceEngine.LIVE_ASTATS
    val desiredAudioPreScan = desiredEngine == SkipSilenceEngine.PRESCAN && !isLoadingFile && hasActiveAudio
    // Keep subtitlePreScanRequested true when holding cached cues with NO_SPOKEN_CUES so toggling
    // ignoreSdh off can recover immediately without losing or restarting the scan unnecessarily.
    val desiredSubtitlePreScan = config.enabled &&
      config.source == SkipSilenceSource.SUBTITLE_GAPS &&
      !isLoadingFile &&
      _subtitleTrackStatus.value == SubtitleTrackStatus.USABLE &&
      !subtitlePreScanFailed

    val desiredBoostSource = when (desiredEngine) {
      SkipSilenceEngine.SUBTITLE_PRESCAN -> SkipSilenceBoostSource.SUBTITLE_FF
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
    if (desiredAudioPreScan != preScanRequested) {
      preScanRequested = desiredAudioPreScan
      preScanActions.add(desiredAudioPreScan)
    }

    val subtitlePreScanActions = mutableListOf<Boolean>()
    if (desiredSubtitlePreScan != subtitlePreScanRequested) {
      subtitlePreScanRequested = desiredSubtitlePreScan
      subtitlePreScanActions.add(desiredSubtitlePreScan)
    }

    var boostSourceAction: SkipSilenceBoostSource? = null
    if (desiredBoostSource != null && desiredBoostSource != lastEmittedBoostSource) {
      lastEmittedBoostSource = desiredBoostSource
      boostSourceAction = desiredBoostSource
    }

    if (desiredEngine != SkipSilenceEngine.LIVE_ASTATS) {
      cancelSilenceTimerLocked()
      lastLevelDb = null
    }

    return EngineSideEffects(
      liveFilterAction = liveFilterAction,
      preScanActions = preScanActions,
      subtitlePreScanActions = subtitlePreScanActions,
      boostSourceAction = boostSourceAction,
    )
  }

  private fun applyEngineSideEffects(effects: EngineSideEffects) {
    effects.boostSourceAction?.let(onBoostSourceChanged)
    effects.liveFilterAction?.let { audioFilterManager.setSkipSilence(it) }
    for (scanActive in effects.preScanActions) {
      onPreScanRequested(scanActive)
    }
    for (subScanActive in effects.subtitlePreScanActions) {
      onSubtitlePreScanRequested(subScanActive)
    }
  }

  private fun isSuspendedLocked(): Boolean {
    if (isPaused || isSeeking || isBuffering || isEof || isLoadingFile) return true
    return when (_activeEngine.value) {
      SkipSilenceEngine.SUBTITLE_PRESCAN -> false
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
        SkipSilenceEngine.PRESCAN,
        SkipSilenceEngine.SUBTITLE_PRESCAN -> {
          prescanEvalPos = lastTimePosSec
        }
        SkipSilenceEngine.NONE -> Unit
      }
    }

    if (shouldPollLive) {
      readCurrentLevelDb()?.let { onLevelMetadataChanged(it) }
    }
    prescanEvalPos?.let { onTimePosChanged(it) }
  }

  private fun startSilenceTimerLocked() {
    cancelSilenceTimerLocked()
    _state.value = SkipSilenceState.PENDING_SILENCE
    val gen = ++silenceTimerGeneration
    val delayMs = config.edgeBufferMs.toLong() + config.minDurationMs.toLong()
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
        _activeEngine.value != SkipSilenceEngine.LIVE_ASTATS ||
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
    const val TRIM_AUDIO_MIN_SKIP_MS = 300L
    const val WINDOW_END_TOLERANCE_SEC = 0.05

    fun isAudioTrackActive(aid: String?): Boolean {
      val trimmed = aid?.trim()?.lowercase() ?: return false
      return trimmed.isNotEmpty() && trimmed != "no" && trimmed != "false" && trimmed != "0"
    }
  }
}
