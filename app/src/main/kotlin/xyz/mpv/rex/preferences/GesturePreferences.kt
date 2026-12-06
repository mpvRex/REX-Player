package xyz.mpv.rex.preferences

import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.getEnum
import xyz.mpv.rex.ui.player.SingleActionGesture

class GesturePreferences(
  preferenceStore: PreferenceStore,
) {
  val doubleTapToSeekDuration = preferenceStore.getInt("double_tap_to_seek_duration", 10)
  val doubleTapSeekAreaWidth = preferenceStore.getInt("double_tap_seek_area_width", 35)
  val leftSingleActionGesture = preferenceStore.getEnum("left_double_tap_gesture", SingleActionGesture.Seek)
  val centerSingleActionGesture = preferenceStore.getEnum("center_drag_gesture", SingleActionGesture.PlayPause)
  val rightSingleActionGesture = preferenceStore.getEnum("right_drag_gesture", SingleActionGesture.Seek)
  val useSingleTapForCenter = preferenceStore.getBoolean("use_single_tap_for_center", false)
  val preventSeekbarTap = preferenceStore.getBoolean("prevent_seekbar_tap", false)
  val useRelativeSeeking = preferenceStore.getBoolean("use_relative_seeking", true)
  val enableReleaseToCancel = preferenceStore.getBoolean("enable_release_to_cancel", true)
  val useSingleTapForLeftRight = preferenceStore.getBoolean("use_single_tap_for_left_right", false)
  val reverseDoubleTap = preferenceStore.getBoolean("reverse_double_tap", false)
  /**
   * On by default: controls show the moment the tap lifts instead of waiting out the double-tap
   * window, so seeking still works but a single tap feels immediate. Turning it off defers the
   * controls until the double-tap window closes, at the cost of a laggy tap.
   */
  val instantControlsToggle = preferenceStore.getBoolean("instant_controls_toggle", true)
  val doubleTapChapterToSkip = preferenceStore.getBoolean("double_tap_chapter_to_skip", false)
  /**
   * Four-finger tap opens the More sheet. On by default because it is the way back into the sheet
   * menu after removing the three-dot button from the player layout, and it has to be reachable
   * from a settings screen since the in-player one would be gone.
   */
  val fourFingerTapOpensMoreSheet = preferenceStore.getBoolean("four_finger_tap_opens_more_sheet", true)
  val mediaPreviousGesture = preferenceStore.getEnum("media_previous_gesture", SingleActionGesture.PlaylistPrev)
  val mediaPlayGesture = preferenceStore.getEnum("media_play_gesture", SingleActionGesture.PlayPause)
  val mediaNextGesture = preferenceStore.getEnum("media_next_gesture", SingleActionGesture.PlaylistNext)
  val tapThumbnailToSelect = preferenceStore.getBoolean("tap_thumbnail_to_select", false)
  val speedLockHintShownCount = preferenceStore.getInt("speed_lock_hint_shown_count", 0)
  val hasLockedSpeedBefore = preferenceStore.getBoolean("has_locked_speed_before", false)
  val subtitlePosHintShownCount = preferenceStore.getInt("subtitle_pos_hint_shown_count", 0)
  val hasDraggedSubtitleBefore = preferenceStore.getBoolean("has_dragged_subtitle_before", false)
}
