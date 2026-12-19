package xyz.mpv.rex.ui.player.managers

import `is`.xyz.mpv.MPVLib
import xyz.mpv.rex.preferences.AudioChannels
import xyz.mpv.rex.ui.player.MPVLifecycleLock

/**
 * Canonical mpv labeled audio filter identifiers and specs.
 *
 * All app-managed audio filters MUST use labeled `af pre` / `af add` / `af remove` commands
 * instead of overwriting the global `af` property directly, so Volume Normalization,
 * Reverse Stereo, Skip Silence, and any user `mpv.conf` filters coexist cleanly.
 */
object AudioFilterLabels {
  const val SKIP_SILENCE = "@mpvex_skipsilence"
  const val SKIP_SILENCE_NAME = "mpvex_skipsilence"
  const val DYNAUDNORM = "@mpvex_dynaudnorm"
  const val REVERSE_STEREO = "@mpvex_reverse_stereo"

  /**
   * FFmpeg `astats` configured for peak-level-only overall measurement (`update_minmax` fast path).
   * Unlike `silencedetect`, `astats` emits per-frame dB statelessly and survives `mp_filter_reset`
   * triggered by libmpv speed-sync's software AO queue trim on speed transitions.
   */
  const val SKIP_SILENCE_FILTER_SPEC =
    "$SKIP_SILENCE:lavfi=[astats=metadata=1:reset=1:measure_perchannel=none:measure_overall=Peak_level]"

  const val SKIP_SILENCE_METADATA_PROPERTY =
    "af-metadata/$SKIP_SILENCE_NAME/lavfi.astats.Overall.Peak_level"

  const val DYNAUDNORM_FILTER_SPEC = "$DYNAUDNORM:dynaudnorm"
  const val REVERSE_STEREO_FILTER_SPEC = "$REVERSE_STEREO:pan=[stereo|c0=c1|c1=c0]"
}

/**
 * Manages labeled mpv audio filters without clobbering sibling or user-configured filters.
 *
 * Canonical ordering:
 *   1. `@mpvex_skipsilence` (prepended via `af pre` so loudness is measured BEFORE normalization)
 *   2. `@mpvex_dynaudnorm` (appended via `af add`)
 *   3. `@mpvex_reverse_stereo` (appended via `af add`)
 */
class AudioFilterManager(
  private val canAccessMpv: () -> Boolean = {
    MPVLifecycleLock.isNativeInitialized && !MPVLifecycleLock.isTearingDown.value
  },
  private val getPropertyString: (String) -> String? = { MPVLib.getPropertyString(it) },
  private val setPropertyString: (String, String) -> Unit = { prop, value ->
    MPVLib.setPropertyString(prop, value)
  },
  private val executeCommand: (Array<out String>) -> Unit = { cmd ->
    MPVLib.command(*cmd)
  },
) {
  private fun hasFilter(label: String): Boolean {
    val currentAf = runCatching { getPropertyString("af") }.getOrNull() ?: return false
    return currentAf.contains(label)
  }

  /**
   * Prepends or removes the Skip Silence analysis filter.
   * Always uses `af pre` so loudness is measured upstream of `dynaudnorm`.
   */
  fun setSkipSilence(enabled: Boolean) {
    if (!canAccessMpv()) return
    runCatching {
      if (enabled) {
        if (!hasFilter(AudioFilterLabels.SKIP_SILENCE)) {
          executeCommand(arrayOf("af", "pre", AudioFilterLabels.SKIP_SILENCE_FILTER_SPEC))
        }
      } else {
        executeCommand(arrayOf("af", "remove", AudioFilterLabels.SKIP_SILENCE))
      }
    }
  }

  fun removeSkipSilence() {
    setSkipSilence(false)
  }

  fun setVolumeNormalization(enabled: Boolean) {
    if (!canAccessMpv()) return
    runCatching {
      if (enabled) {
        if (!hasFilter(AudioFilterLabels.DYNAUDNORM)) {
          executeCommand(arrayOf("af", "add", AudioFilterLabels.DYNAUDNORM_FILTER_SPEC))
        }
      } else {
        executeCommand(arrayOf("af", "remove", AudioFilterLabels.DYNAUDNORM))
      }
    }
  }

  fun setReverseStereo(enabled: Boolean) {
    if (!canAccessMpv()) return
    runCatching {
      if (enabled) {
        if (!hasFilter(AudioFilterLabels.REVERSE_STEREO)) {
          executeCommand(arrayOf("af", "add", AudioFilterLabels.REVERSE_STEREO_FILTER_SPEC))
        }
      } else {
        executeCommand(arrayOf("af", "remove", AudioFilterLabels.REVERSE_STEREO))
      }
    }
  }

  /**
   * Applies an [AudioChannels] mode without overwriting the global `af` property.
   */
  fun setAudioChannels(channels: AudioChannels) {
    if (!canAccessMpv()) return
    runCatching {
      if (channels == AudioChannels.ReverseStereo) {
        setPropertyString(AudioChannels.AutoSafe.property, AudioChannels.AutoSafe.value)
        setReverseStereo(true)
      } else {
        setReverseStereo(false)
        setPropertyString(channels.property, channels.value)
      }
    }
  }

  /**
   * Synchronizes all managed audio filters from current preferences in canonical order.
   * Safe to call on both fresh MPV init and handoff from [xyz.mpv.rex.ui.player.HeadlessPlaybackController].
   */
  fun syncFromPreferences(
    volumeNormalization: Boolean,
    audioChannels: AudioChannels,
    skipSilenceEnabled: Boolean,
  ) {
    if (!canAccessMpv()) return
    setVolumeNormalization(volumeNormalization)
    setAudioChannels(audioChannels)
    // Prepend last (via `af pre`) so `@mpvex_skipsilence` is guaranteed to sit ahead of `dynaudnorm`.
    setSkipSilence(skipSilenceEnabled)
  }

  fun clearManagedFilters() {
    if (!canAccessMpv()) return
    removeSkipSilence()
    setVolumeNormalization(false)
    setReverseStereo(false)
  }
}
