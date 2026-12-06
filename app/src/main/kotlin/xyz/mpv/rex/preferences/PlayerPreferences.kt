
package xyz.mpv.rex.preferences

import xyz.mpv.rex.preferences.preference.Preference
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.getEnum
import xyz.mpv.rex.ui.player.BackgroundPlaybackMode
import xyz.mpv.rex.ui.player.LongPressSpeedMemoryMode
import java.security.MessageDigest
import xyz.mpv.rex.ui.player.PlaybackControlsPosition
import xyz.mpv.rex.ui.player.PlayerOrientation
import xyz.mpv.rex.ui.player.RepeatMode
import xyz.mpv.rex.ui.player.ResumePlaybackMode
import xyz.mpv.rex.ui.player.VideoAspect

class PlayerPreferences(
  private val preferenceStore: PreferenceStore,
) {
  val orientation = preferenceStore.getEnum("player_orientation", PlayerOrientation.Video)
  val backgroundPlayback = preferenceStore.getEnum("background_playback_mode", BackgroundPlaybackMode.AudioOnly)
  val invertDuration = preferenceStore.getBoolean("invert_duration")
  /**
   * When enabled, the "remaining" seekbar clock is divided by the current playback speed, so a
   * 2-minute clip watched at 2x reads "01:00 remaining" (real time left for the viewer).
   */
  val speedAdjustedRemainingTime = preferenceStore.getBoolean("speed_adjusted_remaining_time")
  val holdForMultipleSpeed = preferenceStore.getFloat("hold_for_multiple_speed", 2f)
  private val legacyRememberLongPressSpeed = preferenceStore.getBoolean("remember_long_press_speed", true)
  val longPressSpeedMemoryMode =
    preferenceStore.getEnum("long_press_speed_memory_mode", LongPressSpeedMemoryMode.Reset)
  private val longPressSpeedModeMigrated = preferenceStore.getBoolean("long_press_speed_mode_migrated", false)

  init {
    if (!longPressSpeedModeMigrated.get()) {
      if (!longPressSpeedMemoryMode.isSet()) {
        val migratedMode = when {
          legacyRememberLongPressSpeed.isSet() && legacyRememberLongPressSpeed.get() -> LongPressSpeedMemoryMode.Global
          legacyRememberLongPressSpeed.isSet() -> LongPressSpeedMemoryMode.Reset
          holdForMultipleSpeed.isSet() -> LongPressSpeedMemoryMode.Global
          else -> LongPressSpeedMemoryMode.Reset
        }
        longPressSpeedMemoryMode.set(migratedMode)
      }
      longPressSpeedModeMigrated.set(true)
    }
  }

  fun longPressSpeedForVideo(
    mediaIdentifier: String,
    defaultSpeed: Float = holdForMultipleSpeed.get(),
  ): Preference<Float> {
    val identifierHash =
      MessageDigest.getInstance("SHA-256")
        .digest(mediaIdentifier.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    return preferenceStore.getFloat("long_press_speed_video_$identifierHash", defaultSpeed)
  }
  val showDynamicSpeedOverlay = preferenceStore.getBoolean("show_dynamic_speed_overlay", true)
  val showSpeedIndicatorOverlay = preferenceStore.getBoolean("show_speed_indicator_overlay", true)
  val showDoubleTapOvals = preferenceStore.getBoolean("show_double_tap_ovals", true)
  val showCircularDoubleTapSeek = preferenceStore.getBoolean("show_circular_double_tap_seek", true)
  val showSeekTimeWhileSeeking = preferenceStore.getBoolean("show_seek_time_while_seeking", true)
  val usePreciseSeeking = preferenceStore.getBoolean("use_precise_seeking", false)

  val brightnessGesture = preferenceStore.getBoolean("gestures_brightness", true)
  val volumeGesture = preferenceStore.getBoolean("volume_brightness", true)
  val pinchToZoomGesture = preferenceStore.getBoolean("pinch_to_zoom_gesture", true)
  val horizontalSwipeToSeek = preferenceStore.getBoolean("horizontal_swipe_to_seek", true)
  val swipeToSubtitleSeek = preferenceStore.getBoolean("swipe_to_subtitle_seek", true)
  val moveSubtitleByDragging = preferenceStore.getBoolean("move_subtitle_by_dragging", true)
  val pinchToResizeSubtitle = preferenceStore.getBoolean("pinch_to_resize_subtitle", true)
  val horizontalSwipeSensitivity = preferenceStore.getFloat("horizontal_swipe_sensitivity", 0.05f)

  val customAspectRatios = preferenceStore.getStringSet("custom_aspect_ratios", emptySet())

  val defaultSpeed = preferenceStore.getFloat("default_speed", 1f)
  val speedPresets =
    preferenceStore.getStringSet(
      "default_speed_presets",
      setOf("0.25", "0.5", "0.75", "1.0", "1.25", "1.5", "1.75", "2.0", "2.5", "3.0", "3.5", "4.0"),
    )
  val speedCyclePresets =
    preferenceStore.getStringSet(
      "speed_cycle_presets",
      setOf("1.0", "1.25", "1.5", "1.75", "2.0"),
    )
  val displayVolumeAsPercentage = preferenceStore.getBoolean("display_volume_as_percentage", true)
  val swapVolumeAndBrightness = preferenceStore.getBoolean("display_volume_on_right")
  val showLoadingCircle = preferenceStore.getBoolean("show_loading_circle", true)
  val savePositionOnQuit = preferenceStore.getBoolean("save_position", true)
  val resumePlaybackMode = preferenceStore.getEnum("resume_playback_mode", ResumePlaybackMode.Always)
  val autoResumeOnAsk = preferenceStore.getBoolean("auto_resume_on_ask", true)

  val closeAfterReachingEndOfVideo = preferenceStore.getBoolean("close_after_eof", true)

  val rememberBrightness = preferenceStore.getBoolean("remember_brightness")
  val defaultBrightness = preferenceStore.getFloat("default_brightness", -1f)

  val allowGesturesInPanels = preferenceStore.getBoolean("allow_gestures_in_panels")
  val showSystemStatusBar = preferenceStore.getBoolean("show_system_status_bar")
  val showSystemNavigationBar = preferenceStore.getBoolean("show_system_navigation_bar")
  val reduceMotion = preferenceStore.getBoolean("reduce_motion", true)
  val playerGradientOpacity = preferenceStore.getFloat("player_gradient_opacity", 1.0f)
  val playerTimeToDisappear = preferenceStore.getInt("player_time_to_disappear", 4000)

  val defaultVideoZoom = preferenceStore.getFloat("default_video_zoom", 0f)
  val defaultVideoPanX = preferenceStore.getFloat("default_video_pan_x", 0f)
  val defaultVideoPanY = preferenceStore.getFloat("default_video_pan_y", 0f)
  val panAndZoomEnabled = preferenceStore.getBoolean("pan_and_zoom_enabled", false)

  val advancedZoomEnabled = preferenceStore.getBoolean("advanced_zoom_enabled", false)
  val defaultVideoScaleX = preferenceStore.getFloat("default_video_scale_x", 1f)
  val defaultVideoScaleY = preferenceStore.getFloat("default_video_scale_y", 1f)

  val includeSubtitlesInSnapshot = preferenceStore.getBoolean("include_subtitles_in_snapshot", false)

  // Remembered player panel sizes, as a fraction of the screen. 0 means "not set yet", so the
  // sheet falls back to its built-in default. Landscape and portrait are independent.
  val playerSheetWidthFraction = preferenceStore.getFloat("player_sheet_width_fraction", 0f)
  val playerSheetHeightFraction = preferenceStore.getFloat("player_sheet_height_fraction", 0f)

  val playlistMode = preferenceStore.getBoolean("playlist_mode", true)
  val playlistViewMode = preferenceStore.getBoolean("playlist_view_mode_list", true) // true = list, false = grid

  // When enabled, tapping a media item starts playback directly in the bottom mini player bar
  // (headless, no full-screen player) instead of opening PlayerActivity.
  val playInMiniPlayerDirectly = preferenceStore.getBoolean("play_in_mini_player_directly", false)

  val useWavySeekbar = preferenceStore.getBoolean("use_wavy_seekbar", true)
  val bottomControlsBelowSeekbar = preferenceStore.getBoolean("bottom_controls_below_seekbar", false)
  val playbackControlsPosition = preferenceStore.getEnum("playback_controls_position", PlaybackControlsPosition.Center)
  val showSeekBarWhenSeeking = preferenceStore.getBoolean("show_seekbar_when_seeking", false)
  val whiteSeekBar = preferenceStore.getBoolean("white_seekbar", true)
  val showSeekbarChapters = preferenceStore.getBoolean("show_seekbar_chapters", true)
  val showSeekbarReadAhead = preferenceStore.getBoolean("show_seekbar_read_ahead", true)
  val hideOsdText = preferenceStore.getBoolean("hide_osd_text_v2", false)

  val customSkipDuration = preferenceStore.getInt("custom_skip_duration", 90)

  val repeatMode = preferenceStore.getEnum("repeat_mode", RepeatMode.OFF)
  val shuffleEnabled = preferenceStore.getBoolean("shuffle_enabled", false)

  // New: autoplay next video when current file ends
  val autoplayNextVideo = preferenceStore.getBoolean("autoplay_next_video", true)
  val autoplayOnOpen = preferenceStore.getBoolean("autoplay_on_open", true)
  val showControlsOnPlay = preferenceStore.getBoolean("show_controls_on_play", false)

  val autoPiPOnNavigation = preferenceStore.getBoolean("auto_pip_on_navigation", false)
  val pipOnHome = preferenceStore.getBoolean("pip_on_home", false)

  val keepScreenOnWhenPaused = preferenceStore.getBoolean("keep_screen_on_when_paused", false)

  /**
   * Baseline default aspect ratio used when opening videos (Fit, Crop, Stretch).
   */
  val defaultVideoAspect = preferenceStore.getEnum("default_video_aspect", VideoAspect.Fit)
  val defaultCustomAspectRatio = preferenceStore.getObject(
    key = "default_custom_aspect_ratio",
    defaultValue = -1.0,
    serializer = { it.toString() },
    deserializer = { it.toDoubleOrNull() ?: -1.0 }
  )

  /**
   * Whether aspect ratio adjustments made during video playback should persist across videos
   * or remain session-only.
   */
  val rememberVideoAspect = preferenceStore.getBoolean("remember_video_aspect", false)

  // Custom Buttons - JSON List
  val customButtons = preferenceStore.getString("custom_buttons_json", "[]")

  // Ambience Mode
  val isAmbientEnabled = preferenceStore.getBoolean("ambient_enabled", false)

  // External media controls
  val disableMediaButtons = preferenceStore.getBoolean("disable_media_buttons", false)

  // More sheet last opened tab
  val lastMoreSheetTab = preferenceStore.getInt("last_more_sheet_tab", 0)

  // The More sheet tab order changed when Stats moved to the end, so a stored index now points at a
  // different tab. Drop it once instead of opening returning users on the wrong page. Runs after
  // lastMoreSheetTab exists, which is why it is not in the init block above.
  private val moreSheetTabOrderMigrated = preferenceStore.getBoolean("more_sheet_tab_order_migrated", false)

  init {
    if (!moreSheetTabOrderMigrated.get()) {
      lastMoreSheetTab.delete()
      moreSheetTabOrderMigrated.set(true)
    }
  }
}
