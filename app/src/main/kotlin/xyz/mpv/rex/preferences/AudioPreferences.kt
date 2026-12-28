package xyz.mpv.rex.preferences

import androidx.annotation.StringRes
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.getEnum
import xyz.mpv.rex.ui.player.managers.SkipSilenceConfig
import xyz.mpv.rex.ui.player.managers.SkipSilenceMode
import xyz.mpv.rex.ui.player.managers.SkipSilenceSource

class AudioPreferences(
  preferenceStore: PreferenceStore,
) {
  val preferredLanguages = preferenceStore.getString("audio_preferred_languages")
  val defaultAudioDelay = preferenceStore.getInt("audio_delay_default")
  val audioPitchCorrection = preferenceStore.getBoolean("audio_pitch_correction", true)
  val audioChannels = preferenceStore.getEnum("audio_channels", AudioChannels.AutoSafe)
  val volumeBoostCap = preferenceStore.getInt("audio_volume_boost_cap", 30)
  val automaticBackgroundPlayback = preferenceStore.getBoolean("automatic_background_playback", false)
  val volumeNormalization = preferenceStore.getBoolean("audio_volume_normalization", false)
  val skipSilenceMode = preferenceStore.getEnum("audio_skip_silence_mode", SkipSilenceMode.FAST_FORWARD)
  val skipSilenceSource = preferenceStore.getEnum("audio_skip_silence_source", SkipSilenceSource.AUDIO)
  val skipSilenceAlwaysOn = preferenceStore.getBoolean("audio_skip_silence_always_on", false)
  val skipSilenceSpeed = preferenceStore.getFloat("audio_skip_silence_speed", SkipSilenceConfig.DEFAULT_BOOST_SPEED)
  val skipSilenceThresholdDb = preferenceStore.getInt("audio_skip_silence_threshold_db", SkipSilenceConfig.DEFAULT_THRESHOLD_DB)
  val skipSilenceMinDurationMs = preferenceStore.getInt("audio_skip_silence_min_duration_ms", SkipSilenceConfig.DEFAULT_MIN_DURATION_MS)
  val skipSilenceTrimMinMs = preferenceStore.getInt("audio_skip_silence_trim_min_ms", SkipSilenceConfig.DEFAULT_TRIM_MIN_MS)
  val skipSilenceEdgeBufferMs = preferenceStore.getInt("audio_skip_silence_edge_buffer_ms", SkipSilenceConfig.DEFAULT_EDGE_BUFFER_MS)
  val skipSilenceIgnoreSdh = preferenceStore.getBoolean("audio_skip_silence_ignore_sdh", true)
  val pickerPath = preferenceStore.getString("audio_picker_path")
  val openPickerAtVideoLocation = preferenceStore.getBoolean("audio_open_at_video_location", true)
}

enum class AudioChannels(
  @StringRes val title: Int,
  val property: String,
  val value: String,
) {
  Auto(R.string.pref_audio_channels_auto, "audio-channels", "auto-safe"),
  AutoSafe(R.string.pref_audio_channels_auto_safe, "audio-channels", "auto"),
  Mono(R.string.pref_audio_channels_mono, "audio-channels", "mono"),
  Stereo(R.string.pref_audio_channels_stereo, "audio-channels", "stereo"),
  ReverseStereo(R.string.pref_audio_channels_stereo_reversed, "af", "pan=[stereo|c0=c1|c1=c0]"),
}
