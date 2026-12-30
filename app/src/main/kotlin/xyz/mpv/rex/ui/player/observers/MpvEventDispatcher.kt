package xyz.mpv.rex.ui.player.observers

import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVNode
import `is`.xyz.mpv.skipsilence.NativeSkipSilenceProperties
import xyz.mpv.rex.ui.player.managers.AudioFilterLabels

/**
 * Dispatches MPV property change callbacks and core player events
 * to their corresponding listeners and state handlers.
 */
class MpvEventDispatcher(
  private val listener: EventListener,
) {
  interface EventListener {
    fun onVideoDimensionChanged(property: String, value: Long)
    fun onVideoAspectChanged(aspect: Double)
    fun onSpeedChanged(speed: Double)
    fun onTimePosChanged(timePosSec: Double)
    fun onDurationChanged(durationSec: Double)
    fun onAudioDelayChanged(delaySec: Double)
    fun onSubtitleDelayChanged(delaySec: Double)
    fun onSubtitleSpeedChanged(speed: Double)
    fun onPauseStateChanged(isPaused: Boolean)
    fun onPausedForCacheChanged(isBuffering: Boolean)
    fun onSeekingChanged(isSeeking: Boolean)
    fun onEofReached(isEof: Boolean)
    fun onAudioTrackChanged(aid: String)
    fun onSubtitleTrackChanged(sid: String)
    fun onSubtitleTextChanged(text: String)
    fun onSubtitleVisibilityChanged(visible: Boolean)
    fun onTrackListChanged()
    fun onSkipSilenceLevelChanged(levelDb: String)
    fun onNativeSkipSilenceActiveChanged(active: Boolean) {}
    fun onNativeSkipSilenceSavedMsChanged(savedMs: Long) {}
    fun onLuaInvocation(property: String, value: String)
    fun onStartFile()
    fun onFileLoaded()
    fun onSeek()
    fun onPlaybackRestart()
  }

  fun dispatchProperty(property: String) {
    when (property) {
      "sid" -> listener.onSubtitleTrackChanged("no")
      "sub-text" -> listener.onSubtitleTextChanged("")
    }
  }

  fun dispatchProperty(property: String, value: Long) {
    when (property) {
      "video-params/w",
      "video-params/h" -> listener.onVideoDimensionChanged(property, value)
      "duration" -> listener.onDurationChanged(value.toDouble())
      NativeSkipSilenceProperties.SAVED_MS -> listener.onNativeSkipSilenceSavedMsChanged(value)
    }
  }

  fun dispatchProperty(property: String, value: Boolean) {
    when (property) {
      "pause" -> listener.onPauseStateChanged(value)
      "paused-for-cache" -> listener.onPausedForCacheChanged(value)
      "seeking" -> listener.onSeekingChanged(value)
      "eof-reached" -> listener.onEofReached(value)
      "sub-visibility" -> listener.onSubtitleVisibilityChanged(value)
      NativeSkipSilenceProperties.ACTIVE -> listener.onNativeSkipSilenceActiveChanged(value)
    }
  }

  fun dispatchProperty(property: String, value: String) {
    when {
      property == "aid" -> listener.onAudioTrackChanged(value)
      property == "sid" -> listener.onSubtitleTrackChanged(value)
      property == "sub-text" -> listener.onSubtitleTextChanged(value)
      property == AudioFilterLabels.SKIP_SILENCE_METADATA_PROPERTY ->
        listener.onSkipSilenceLevelChanged(value)
      property.substringBeforeLast("/") == "user-data/mpvex" ->
        listener.onLuaInvocation(property, value)
    }
  }

  fun dispatchProperty(property: String, value: Double) {
    when (property) {
      "video-params/aspect" -> listener.onVideoAspectChanged(value)
      "speed" -> listener.onSpeedChanged(value)
      "time-pos" -> listener.onTimePosChanged(value)
      "audio-delay" -> listener.onAudioDelayChanged(value)
      "sub-delay" -> listener.onSubtitleDelayChanged(value)
      "sub-speed" -> listener.onSubtitleSpeedChanged(value)
    }
  }

  @Suppress("UnusedParameter")
  fun dispatchProperty(property: String, value: MPVNode) {
    if (property == "track-list") {
      listener.onTrackListChanged()
    }
  }

  fun dispatchEvent(eventId: Int) {
    when (eventId) {
      MPVLib.MpvEvent.MPV_EVENT_START_FILE -> listener.onStartFile()
      MPVLib.MpvEvent.MPV_EVENT_FILE_LOADED -> listener.onFileLoaded()
      MPVLib.MpvEvent.MPV_EVENT_SEEK -> listener.onSeek()
      MPVLib.MpvEvent.MPV_EVENT_PLAYBACK_RESTART -> listener.onPlaybackRestart()
    }
  }

  companion object {
    private const val TAG = "MpvEventDispatcher"
  }
}
