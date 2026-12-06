package xyz.mpv.rex.preferences

import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.getEnum
import xyz.mpv.rex.ui.player.Debanding

class DecoderPreferences(
  preferenceStore: PreferenceStore,
) {
  val profile = preferenceStore.getString("mpv_profile", "fast")
  val tryHWDecoding = preferenceStore.getBoolean("try_hw_dec", true)
  val gpuNext = preferenceStore.getBoolean("gpu_next")
  val useVulkan = preferenceStore.getBoolean("use_vulkan", false)
  val useYUV420P = preferenceStore.getBoolean("use_yuv420p", false)

  val debanding = preferenceStore.getEnum("debanding", Debanding.None)
  val debandIterations = preferenceStore.getInt("deband_iterations", 1)
  val debandThreshold = preferenceStore.getInt("deband_threshold", 48)
  val debandRange = preferenceStore.getInt("deband_range", 16)
  val debandGrain = preferenceStore.getInt("deband_grain", 32)

  val brightnessFilter = preferenceStore.getInt("filter_brightness")
  val saturationFilter = preferenceStore.getInt("filter_saturation")
  val gammaFilter = preferenceStore.getInt("filter_gamma")
  val contrastFilter = preferenceStore.getInt("filter_contrast")
  val hueFilter = preferenceStore.getInt("filter_hue")
  val sharpnessFilter = preferenceStore.getInt("filter_sharpness")

  // Anime4K Preferences
  val enableAnime4K = preferenceStore.getBoolean("enable_anime4k", false)
  val anime4kMode = preferenceStore.getString("anime4k_mode", "OFF")
  val anime4kQuality = preferenceStore.getString("anime4k_quality", "FAST")

  // HdrToys Preferences
  val enableHdrToys = preferenceStore.getBoolean("enable_hdrtoys", false)
  val hdrToysToneMapping = preferenceStore.getString("hdrtoys_tone_mapping", "ASTRA")
  val hdrToysGamutMapping = preferenceStore.getString("hdrtoys_gamut_mapping", "BOTTOSSON")

  /**
   * Puts every setting on the advanced rendering screen back to its default.
   *
   * Kept next to the preferences it covers so the two cannot drift: adding a preference to that
   * screen means adding its default here, in one function, and the reset button picks it up.
   * None of these take effect until the next file is opened, which matches every other renderer
   * setting in the app.
   */
  fun resetAdvanced() {
    gpuNext.delete()
    useVulkan.delete()
    useYUV420P.delete()
    debanding.delete()
    enableAnime4K.delete()
    anime4kMode.delete()
    anime4kQuality.delete()
    enableHdrToys.delete()
    hdrToysToneMapping.delete()
    hdrToysGamutMapping.delete()
  }
}

