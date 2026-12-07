package xyz.mpv.rex.preferences

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MultiChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.preference.Preference
import xyz.mpv.rex.preferences.preference.PreferenceStore
import xyz.mpv.rex.preferences.preference.getEnum
import xyz.mpv.rex.presentation.MotionStyle
import xyz.mpv.rex.ui.theme.AppTheme
import xyz.mpv.rex.ui.theme.DarkMode
import xyz.mpv.rex.ui.theme.spacing
import kotlinx.collections.immutable.ImmutableList

class AppearancePreferences(
  preferenceStore: PreferenceStore,
) {

  val darkMode = preferenceStore.getEnum("dark_mode", DarkMode.System)
  val appTheme = preferenceStore.getEnum("app_theme", AppTheme.Default)
  val navigationMotionStyle = preferenceStore.getEnum("navigation_motion_style", MotionStyle.ExpressiveParallax)
  val themePreset = preferenceStore.getString("theme_preset", "Default")
  val settingsBadgeShape = preferenceStore.getString("settings_badge_shape", "SQUIRCLE")
  val appLanguage = preferenceStore.getString("app_language", "")
  val onboardingCompleted = preferenceStore.getBoolean("onboarding_completed", false)
  val materialYou = preferenceStore.getBoolean("material_you", true)
  val amoledMode = preferenceStore.getBoolean("amoled_mode", false)
  val matchPlayerControlsToTheme = preferenceStore.getBoolean("match_player_controls_to_theme", false)
  val useSystemFont = preferenceStore.getBoolean("use_system_font", false)
  val unlimitedNameLines = preferenceStore.getBoolean("unlimited_name_lines", false)
  /**
   * Legacy "hide control backgrounds" flag. It stays the canonical boolean so the More sheet and the
   * Settings switch keep working unchanged; [controlStyle] mirrors it as `showBackground = !value`.
   */
  val hidePlayerButtonsBackground = preferenceStore.getBoolean("hide_player_buttons_background", false)

  /** Shape/opacity/border style applied to every player control surface. */
  val controlStyle: Preference<ControlStyle> =
    preferenceStore.getObject(
      key = "control_style",
      defaultValue = ControlStyle.Default,
      serializer = ControlStyleJson::encode,
      deserializer = ControlStyleJson::decode,
    )

  /**
   * Editable layout tree (groups + standalone buttons per region). `null` until [playerLayout] is asked
   * for the first time or the user edits it, so the legacy CSV defaults still apply for fresh installs.
   */
  val playerLayoutJson: Preference<PlayerLayout?> =
    preferenceStore.getObject(
      key = "player_layout",
      defaultValue = null,
      serializer = { if (it == null) "" else PlayerLayoutJson.encode(it) },
      deserializer = { raw -> if (raw.isBlank()) null else PlayerLayoutJson.decode(raw) },
    )

  /**
   * Returns the live layout: the persisted tree if the user has ever edited it, otherwise a one-time
   * migration from the legacy CSV prefs (each non-empty region becomes a single group).
   */
  fun playerLayout(): PlayerLayout {
    playerLayoutJson.get()?.let { return it }
    return PlayerLayoutOps.migrateFromCsv(      topLeft = topLeftControls.get(),
      topRight = topRightControls.get(),
      bottomLeft = bottomLeftControls.get(),
      bottomRight = bottomRightControls.get(),
      portraitBottom = portraitBottomControls.get(),
    )
  }

  /**
   * Persists [layout] and mirrors every region back into the legacy CSV prefs so the Settings screen
   * and More sheet (which still read CSV) stay correct until Phase 5 migrates them.
   */
  /**
   * Persists [layout] with the stricter [PlayerLayoutOps.normalize] (empty groups dropped, global
   * dedupe). The editor uses [setPlayerLayoutSettled] instead so a new empty capsule survives.
   */
  fun setPlayerLayout(layout: PlayerLayout) {
    persistLayout(PlayerLayoutOps.normalize(layout))
  }

  /**
   * Persists [layout] keeping empty groups, deduping only within [edited]'s orientation. Used by the
   * full-screen editor, which creates a capsule and fills it afterwards.
   */
  fun setPlayerLayoutSettled(layout: PlayerLayout, edited: LayoutRegion) {
    persistLayout(PlayerLayoutOps.settle(layout, edited))
  }

  /**
   * Writes a fully edited layout: both orientations settled, empty groups kept so a capsule the user
   * just created still exists when the editor reopens.
   */
  fun setPlayerLayoutFromEditor(layout: PlayerLayout) {
    persistLayout(PlayerLayoutOps.settleAll(layout))
  }

  /** Writes the tree and mirrors every region back into the legacy CSV prefs other screens still read. */
  private fun persistLayout(normalized: PlayerLayout) {
    playerLayoutJson.set(normalized)
    // The legacy top-left CSV is the landscape row only; portrait owns PORTRAIT_TOP_LEFT, which is
    // folded into the same CSV (the row is shared chrome) after the landscape value. Only the chrome
    // buttons portrait shares with landscape are merged: other buttons the user placed in the portrait
    // row must not leak into landscape, and a deleted chrome button must not come back by being
    // re-added to PORTRAIT_TOP_LEFT from the landscape CSV on the next migration.
    val landscapeTopLeft = PlayerLayoutOps.parseCsv(PlayerLayoutOps.regionCsv(normalized, LayoutRegion.TOP_LEFT))
    val portraitChrome = PlayerLayoutOps.chromeButtons(normalized, LayoutRegion.PORTRAIT_TOP_LEFT)
    topLeftControls.set(
      (landscapeTopLeft + portraitChrome.filter { it in landscapeTopLeft }).distinct().joinToString(",") { it.name },
    )
    topRightControls.set(PlayerLayoutOps.regionCsv(normalized, LayoutRegion.TOP_RIGHT))
    bottomLeftControls.set(PlayerLayoutOps.regionCsv(normalized, LayoutRegion.BOTTOM_LEFT))
    bottomRightControls.set(PlayerLayoutOps.regionCsv(normalized, LayoutRegion.BOTTOM_RIGHT))
    portraitBottomControls.set(PlayerLayoutOps.regionCsv(normalized, LayoutRegion.PORTRAIT_BOTTOM))
  }

  /**
   * Encodes the current player UI for sharing: the layout plus its style.
   *
   * The style is always included because deciding whether it applies is the *paste* side's call, next
   * to the orientation choice. Asking the person copying made a one-tap action into a dialog.
   *
   * [playerLayout] (not [playerLayoutJson]) is used on purpose so a fresh install that has never
   * opened the editor exports the effective layout rather than an empty tree.
   */
  fun exportPlayerLayoutShare(): String =
    PlayerLayoutShareJson.encode(
      PlayerLayoutShare(
        layout = PlayerLayoutOps.settleAll(playerLayout()),
        style = currentControlStyle(),
      ),
    )

  /**
   * Applies a shared layout, replacing the current one. Returns the decoded share so the caller can
   * say what was applied, or a failure to report. Nothing is written on failure.
   *
   * The layout goes through the same settle/normalise path as the editor, and the style (when the
   * share carries one) through [setControlStyle], so the legacy CSV mirrors and the background flag
   * stay consistent with the rest of the app.
   */
  fun importPlayerLayoutShare(raw: String): Result<PlayerLayoutShare> =
    PlayerLayoutShareJson.decode(raw).map { share ->
      persistLayout(PlayerLayoutOps.settleAll(share.layout))
      share.style?.let { setControlStyle(it) }
      share
    }

  /**
   * Persists [style] and keeps the legacy [hidePlayerButtonsBackground] flag in sync, so screens that
   * still write only the flag (More sheet, Settings) keep matching. The flag is only written when it
   * actually changes to avoid redundant preference notifications.
   */
  fun setControlStyle(style: ControlStyle) {
    val coerced =
      style.copy(
        cornerRadiusDp = ControlStyle.coerceRadius(style.cornerRadiusDp),
        backgroundOpacity = ControlStyle.coerceOpacity(style.backgroundOpacity),
        borderOpacity = ControlStyle.coerceOpacity(style.borderOpacity),
      )
    controlStyle.set(coerced)
    if (hidePlayerButtonsBackground.get() != !coerced.showBackground) {
      hidePlayerButtonsBackground.set(!coerced.showBackground)
    }
  }

  /**
   * The single source of truth for the live style. Combines the persisted [controlStyle] with the
   * legacy flag: when the flag was flipped directly (not through [setControlStyle]) it overrides
   * `showBackground`.
   */
  fun currentControlStyle(): ControlStyle {
    val stored = controlStyle.get()
    val legacyShowBackground = !hidePlayerButtonsBackground.get()
    return if (stored.showBackground != legacyShowBackground) {
      stored.copy(showBackground = legacyShowBackground)
    } else {
      stored
    }
  }
  val showNextPreviousButtons = preferenceStore.getBoolean("show_next_previous_buttons", true)
  val enableGlassPlayerControls = preferenceStore.getBoolean("enable_glass_player_controls", false)
  val enableGlassSeekbarBackground = preferenceStore.getBoolean("enable_glass_seekbar_background", false)
  val enableBounceAnimation = preferenceStore.getBoolean("enable_bounce_animation", false)
  val showCommunityIcon = preferenceStore.getBoolean("show_community_icon", true)
  val communityPromptDismissedPermanently = preferenceStore.getBoolean("community_prompt_dismissed_permanently", false)
  val communityFirstAppOpenTimestamp = preferenceStore.getLong("community_first_app_open_timestamp", 0L)
  val communityAlreadyJoinedTimestamp = preferenceStore.getLong("community_already_joined_timestamp", 0L)

  val showHiddenFiles = preferenceStore.getBoolean("show_hidden_files", false)
  val customProfileName = preferenceStore.getString("custom_profile_name", "")
  val customProfileImagePath = preferenceStore.getString("custom_profile_image_path", "")
  val showUnplayedOldVideoLabel = preferenceStore.getBoolean("show_unplayed_old_video_label", true)
  val unplayedOldVideoDays = preferenceStore.getInt("unplayed_old_video_days", 7)

  val showNetworkThumbnails = preferenceStore.getBoolean("show_network_thumbnails", false)
  val seekbarStyle = preferenceStore.getEnum("seekbar_style", SeekbarStyle.Standard)
  val playerAlwaysDarkMode = preferenceStore.getBoolean("player_always_dark_mode", true)
  val hidePlayFabShowInHeader = preferenceStore.getBoolean("hide_play_fab_show_in_header", false)

  /**
   * Shows the plain compact top bar on list screens instead of the large title that grows and shrinks
   * with scrolling. Off means the large expanding title, which is the original behaviour.
   */
  val compactListHeaders = preferenceStore.getBoolean("compact_list_headers", false)

  val thumbnailStrategy = preferenceStore.getEnum("thumbnail_strategy", ThumbnailStrategy.FirstFrame)
  val thumbnailPositionPercent = preferenceStore.getInt("thumbnail_position_percent", THUMBNAIL_POSITION_DEFAULT)

  companion object {
      const val THUMBNAIL_POSITION_DEFAULT = 30
  }

  val topLeftControls =
    preferenceStore.getString(
      "top_left_controls",
      "BACK_ARROW,VIDEO_TITLE",
    )

  val topRightControls =
    preferenceStore.getString(
      "top_right_controls",
      "VIDEO_QUALITY,CURRENT_CHAPTER,DECODER,AUDIO_TRACK,SUBTITLES,MORE_OPTIONS",
    )

  val bottomRightControls =
    preferenceStore.getString(
      "bottom_right_controls",
      "PICTURE_IN_PICTURE,ASPECT_RATIO",
    )

  val bottomLeftControls =
    preferenceStore.getString(
      "bottom_left_controls",
      "LOCK_CONTROLS,BACKGROUND_PLAYBACK,SCREEN_ROTATION,PLAYBACK_SPEED,REPEAT_MODE,SHUFFLE,AB_LOOP",
    )

  val portraitBottomControls =
    preferenceStore.getString(
      "portrait_bottom_controls",
      "VIDEO_QUALITY,DECODER,AUDIO_TRACK,SUBTITLES,PLAYBACK_SPEED,REPEAT_MODE,SHUFFLE,SCREEN_ROTATION,LOCK_CONTROLS,BACKGROUND_PLAYBACK,PICTURE_IN_PICTURE,ASPECT_RATIO",
    )

  val moreSheetControls =
    preferenceStore.getString(
      "more_sheet_controls",
      "VIDEO_QUALITY,SCREEN_ROTATION,DECODER,AUDIO_TRACK,SUBTITLES,PLAYBACK_SPEED,REPEAT_MODE,SHUFFLE,VIDEO_ZOOM,FRAME_NAVIGATION,ASPECT_RATIO,PICTURE_IN_PICTURE,LOCK_CONTROLS,SLEEP_TIMER",
    )

  fun parseButtons(
    csv: String,
    usedButtons: MutableSet<PlayerButton>,
  ): List<PlayerButton> =
    csv
      .splitToSequence(',')
      .map { it.trim().uppercase() }
      .mapNotNull { name ->
        try {
          PlayerButton.valueOf(name)
        } catch (_: IllegalArgumentException) {
          null
        }
      }.filter { it != PlayerButton.NONE }
      .filter { usedButtons.add(it) }
      .toList()
}

enum class ThumbnailStrategy {
  FirstFrame,
  Position
}

@Composable
fun MultiChoiceSegmentedButton(
  choices: ImmutableList<String>,
  selectedIndices: ImmutableList<Int>,
  onClick: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  MultiChoiceSegmentedButtonRow(
    modifier =
      modifier
        .fillMaxWidth()
        .padding(MaterialTheme.spacing.medium),
  ) {
    choices.forEachIndexed { index, choice ->
      SegmentedButton(
        checked = selectedIndices.contains(index),
        onCheckedChange = { onClick(index) },
        shape = SegmentedButtonDefaults.itemShape(index = index, count = choices.size),
      ) {
        Text(text = choice)
      }
    }
  }
}
