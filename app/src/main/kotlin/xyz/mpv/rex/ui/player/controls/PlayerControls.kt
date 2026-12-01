package xyz.mpv.rex.ui.player.controls

import xyz.mpv.rex.utils.storage.FileTypeUtils
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.graphics.ExperimentalAnimationGraphicsApi
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import android.content.res.Configuration.ORIENTATION_PORTRAIT
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.FastRewind
import xyz.mpv.rex.ui.player.controls.components.ControlsGroup
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface as M3Surface
import xyz.mpv.rex.ui.player.controls.components.glassSurface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.constraintlayout.compose.ConstraintLayout
import androidx.constraintlayout.compose.Dimension
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.AppearancePreferences
import xyz.mpv.rex.preferences.AudioPreferences
import xyz.mpv.rex.preferences.GesturePreferences
import xyz.mpv.rex.preferences.LayoutNode
import xyz.mpv.rex.preferences.LayoutRegion
import xyz.mpv.rex.preferences.LocalControlStyle
import xyz.mpv.rex.preferences.PlayerPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.preferences.preference.deleteAndGet
import xyz.mpv.rex.preferences.preference.plusAssign
import xyz.mpv.rex.preferences.preference.minusAssign
import xyz.mpv.rex.ui.player.Decoder.Companion.getDecoderFromValue
import xyz.mpv.rex.ui.player.Panels
import xyz.mpv.rex.ui.player.PlaybackControlsPosition
import xyz.mpv.rex.ui.player.PlayerActivity
import xyz.mpv.rex.ui.player.PlayerUpdates
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.player.PlayerTutorialManager
import xyz.mpv.rex.ui.player.Sheets
import xyz.mpv.rex.ui.player.TrackSelector
import xyz.mpv.rex.ui.player.VideoAspect
import xyz.mpv.rex.ui.player.controls.components.BrightnessSlider
import xyz.mpv.rex.ui.player.controls.components.CompactSpeedIndicator
import xyz.mpv.rex.ui.player.controls.components.ControlsButton
import xyz.mpv.rex.ui.player.controls.components.LockHint
import xyz.mpv.rex.ui.player.controls.components.MultipleSpeedPlayerUpdate
import xyz.mpv.rex.ui.player.controls.components.PromptResumePlayerUpdate
import xyz.mpv.rex.ui.player.controls.components.ResumePlaybackPromptDialog
import xyz.mpv.rex.ui.player.controls.components.ResumedFromPlayerUpdate
import xyz.mpv.rex.ui.player.controls.components.SeekPlayerUpdate
import xyz.mpv.rex.ui.player.controls.components.PlayerLoadingIndicator
import xyz.mpv.rex.ui.player.controls.components.rememberPlayerLoadingState
import xyz.mpv.rex.ui.player.controls.components.SeekbarWithTimers
import xyz.mpv.rex.ui.player.controls.components.SlideToUnlock
import xyz.mpv.rex.ui.player.controls.components.SpeedControlSlider
import xyz.mpv.rex.ui.player.controls.components.TextPlayerUpdate
import xyz.mpv.rex.ui.player.controls.components.VolumeSlider
import xyz.mpv.rex.ui.player.controls.components.sheets.toFixed
import xyz.mpv.rex.ui.player.controls.components.sheets.toSegment
import xyz.mpv.rex.ui.theme.controlColor
import xyz.mpv.rex.ui.theme.playerRippleConfiguration
import xyz.mpv.rex.ui.theme.spacing
import xyz.mpv.rex.ui.utils.LocalBackStack
import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.Utils
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import org.koin.compose.koinInject
import kotlin.math.abs

@Suppress("CompositionLocalAllowlist")
val LocalPlayerButtonsClickEvent = staticCompositionLocalOf { {} }

/**
 * Whether [button] can render in the portrait bottom row: some buttons are meaningless there or are
 * always reachable through the More sheet.
 */
fun isPortraitButtonVisible(
  button: xyz.mpv.rex.preferences.PlayerButton,
  viewModel: PlayerViewModel,
): Boolean =
  when (button) {
    xyz.mpv.rex.preferences.PlayerButton.BOOKMARKS_CHAPTERS -> true
    xyz.mpv.rex.preferences.PlayerButton.SHUFFLE -> viewModel.hasPlaylistSupport()
    xyz.mpv.rex.preferences.PlayerButton.CURRENT_CHAPTER -> false
    xyz.mpv.rex.preferences.PlayerButton.MORE_OPTIONS -> false
    xyz.mpv.rex.preferences.PlayerButton.NONE -> false
    else -> true
  }

fun <T> playerControlsExitAnimationSpec(): FiniteAnimationSpec<T> =
  tween(
    durationMillis = 300,
    easing = FastOutSlowInEasing,
  )

fun <T> playerControlsEnterAnimationSpec(): FiniteAnimationSpec<T> =
  tween(
    durationMillis = 100,
    easing = LinearOutSlowInEasing,
  )

@OptIn(
  ExperimentalAnimationGraphicsApi::class,
  ExperimentalMaterial3Api::class,
  ExperimentalMaterial3ExpressiveApi::class,
  ExperimentalFoundationApi::class,
)
@Composable
@Suppress("CyclomaticComplexMethod", "ViewModelForwarding")
fun PlayerControls(
  viewModel: PlayerViewModel,
  onBackPress: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val spacing = MaterialTheme.spacing
  val appearancePreferences = koinInject<AppearancePreferences>()
  val hideBackground by appearancePreferences.hidePlayerButtonsBackground.collectAsState()
  val controlStyle = rememberControlStyle(appearancePreferences)
  val showNextPreviousButtons by appearancePreferences.showNextPreviousButtons.collectAsState()
  val playerPreferences = koinInject<PlayerPreferences>()
  val audioPreferences = koinInject<AudioPreferences>()
  val gesturePreferences = koinInject<GesturePreferences>()
  val playerTutorialManager = koinInject<PlayerTutorialManager>()
  val enableReleaseToCancel by gesturePreferences.enableReleaseToCancel.collectAsState()
  val showSystemStatusBar by playerPreferences.showSystemStatusBar.collectAsState()
  val showSystemNavigationBar by playerPreferences.showSystemNavigationBar.collectAsState()
  val playerGradientOpacity by playerPreferences.playerGradientOpacity.collectAsState()
  val interactionSource = remember { MutableInteractionSource() }
  val controlsShown by viewModel.controlsShown.collectAsState()
  val areControlsLocked by viewModel.areControlsLocked.collectAsState()
  val isEditingLayout by viewModel.isEditingLayout.collectAsState()
  val seekBarShown by viewModel.seekBarShown.collectAsState()
  val pausedForCache by MPVLib.propBoolean["paused-for-cache"].collectAsState()
  val seeking by MPVLib.propBoolean["seeking"].collectAsState()
  val paused by MPVLib.propBoolean["pause"].collectAsState()
  val duration by MPVLib.propInt["duration"].collectAsState()
  val position by MPVLib.propInt["time-pos"].collectAsState()
  val demuxerCacheDuration by MPVLib.propFloat["demuxer-cache-duration"].collectAsState()
  val cacheBufferingState by MPVLib.propInt["cache-buffering-state"].collectAsState()
  val precisePosition by viewModel.precisePosition.collectAsState()
  val preciseDuration by viewModel.preciseDuration.collectAsState()
  val playbackSpeed by MPVLib.propFloat["speed"].collectAsState()

  val doubleTapSeekAmount by viewModel.doubleTapSeekAmount.collectAsState()
  val doubleTapSeekBasePos by viewModel.doubleTapSeekBasePos.collectAsState()
  val showDoubleTapOvals by playerPreferences.showDoubleTapOvals.collectAsState()
  val showCircularDoubleTapSeek by playerPreferences.showCircularDoubleTapSeek.collectAsState()
  val showSeekTime by playerPreferences.showSeekTimeWhileSeeking.collectAsState()
  val showSpeedIndicatorOverlay by playerPreferences.showSpeedIndicatorOverlay.collectAsState()
  val hideOsdText by playerPreferences.hideOsdText.collectAsState()
  val isLoadingFile by viewModel.isLoadingFile.collectAsState()
  val isLoadingUrl by viewModel.isLoadingUrl.collectAsState()
  val isNetworkStream by viewModel.isNetworkStream.collectAsState()
  val showLoadingCircle by playerPreferences.showLoadingCircle.collectAsState()
  val loadingState = rememberPlayerLoadingState(
    isNetworkStream = isNetworkStream,
    isLoadingUrl = isLoadingUrl,
    enabled = showLoadingCircle,
  )
  val mediaTitle by viewModel.mediaTitle.collectAsState()
  val mediaIdentifier by viewModel.mediaIdentifier.collectAsState()
  val playlistItems by viewModel.playlistManager.playlist.collectAsState()
  val playlistIndex by viewModel.playlistManager.currentIndex.collectAsState()
  var isSeeking by remember { mutableStateOf(false) }
  // Fixed zone (seconds) at the very start of the file (00:00:00) where release-to-cancel
  // is suppressed so seeking to the beginning always starts playback from the start.
  val EDGE_EPSILON_SECONDS = 2f
  var dragStartValue by remember { mutableStateOf(-1f) }
  var isCloseToStart by remember { mutableStateOf(false) }
  var changeCount by remember { mutableStateOf(0) }
  var resetControlsTimestamp by remember { mutableStateOf(0L) }
  var wasPlayingBeforeSeek by remember { mutableStateOf(false) }
  val isPlaybackPaused = if (isSeeking && wasPlayingBeforeSeek) false else (paused ?: false)

  LaunchedEffect(playlistIndex, mediaIdentifier.ifBlank { mediaTitle }) {
    if (wasPlayingBeforeSeek) {
      runCatching { MPVLib.setPropertyBoolean("pause", false) }
    }
    isSeeking = false
    dragStartValue = -1f
    isCloseToStart = false
    changeCount = 0
    wasPlayingBeforeSeek = false
  }
  val seekText by viewModel.seekText.collectAsState()
  val currentChapter by MPVLib.propInt["chapter"].collectAsState()
  val mpvDecoder by MPVLib.propString["hwdec-current"].collectAsState()
  val decoder by remember { derivedStateOf { getDecoderFromValue(mpvDecoder ?: "auto") } }
  val isSpeedNonOne by remember(playbackSpeed) {
    derivedStateOf { abs((playbackSpeed ?: 1f) - 1f) > 0.001f }
  }
  val playerTimeToDisappear by playerPreferences.playerTimeToDisappear.collectAsState()
  val chapters by viewModel.chapters.collectAsState(persistentListOf())
  val bookmarks by viewModel.bookmarks.collectAsState(persistentListOf())
  val playlist by viewModel.playlistManager.playlist.collectAsState()
  val playlistMode by playerPreferences.playlistMode.collectAsState()
  val haptic = LocalHapticFeedback.current

  val customButtons by viewModel.customButtons.collectAsState()
    
  val abLoopA by viewModel.abLoopA.collectAsState()
  val abLoopB by viewModel.abLoopB.collectAsState()
  val isABLoopExpanded by viewModel.isABLoopExpanded.collectAsState()
  val isFrameNavigationExpanded by viewModel.isFrameNavigationExpanded.collectAsState()
  val isSnapshotLoading by viewModel.isSnapshotLoading.collectAsState()

  val isGestureSeeking by viewModel.isGestureSeeking.collectAsState()
  val isVerticalGestureActive by viewModel.isVerticalGestureActive.collectAsState()

  LaunchedEffect(controlsShown) {
    if (controlsShown) {
      val hasActiveSubtitle = (MPVLib.getPropertyInt("sid") ?: 0) != 0
      if (hasActiveSubtitle && playerTutorialManager.shouldShowSubtitleDragHint()) {
        viewModel.playerUpdate.value = PlayerUpdates.ShowText("Swipe vertically at bottom to adjust subtitle position")
        playerTutorialManager.incrementSubtitleDragHintCount()
        delay(3000L)
        if (viewModel.playerUpdate.value is PlayerUpdates.ShowText) {
          val currentText = (viewModel.playerUpdate.value as PlayerUpdates.ShowText).value
          if (currentText == "Swipe vertically at bottom to adjust subtitle position") {
            viewModel.playerUpdate.value = PlayerUpdates.None
          }
        }
      }
    }
  }
 
  var hideControlsAfterSheetDismiss by remember { mutableStateOf(false) }
  
  val onOpenSheet: (Sheets) -> Unit = {
    viewModel.sheetShown.update { _ -> it }
    if (it == Sheets.None) {
     if (hideControlsAfterSheetDismiss) {
            hideControlsAfterSheetDismiss = false
        } else {
            viewModel.showControls()
        }
    } else {
        viewModel.hideControls()
        viewModel.panelShown.update { Panels.None }
    }
  }

  val onOpenPanel: (Panels) -> Unit = {
    viewModel.panelShown.update { _ -> it }
    if (it == Panels.None) {
      viewModel.showControls()
    } else {
      viewModel.hideControls()
      viewModel.sheetShown.update { Sheets.None }
    }
  }

  // Layout tree (groups + bare buttons). `null` until the user edits the layout, in which case we fall
  // back to the one-time CSV migration so existing users see no change.
  val playerLayoutJsonState by appearancePreferences.playerLayoutJson.collectAsState()
  val topLeftControlsPref by appearancePreferences.topLeftControls.collectAsState()
  val topRightControlsPref by appearancePreferences.topRightControls.collectAsState()
  val bottomRightControlsPref by appearancePreferences.bottomRightControls.collectAsState()
  val bottomLeftControlsPref by appearancePreferences.bottomLeftControls.collectAsState()
  val portraitBottomControlsPref by appearancePreferences.portraitBottomControls.collectAsState()

  val playerLayout =
    remember(
      playerLayoutJsonState,
      topLeftControlsPref,
      topRightControlsPref,
      bottomRightControlsPref,
      bottomLeftControlsPref,
      portraitBottomControlsPref,
    ) {
      appearancePreferences.playerLayout()
    }

  val portraitNodes = remember(playerLayout, chapters, playlist, viewModel) {
    val visible = playerLayout[LayoutRegion.PORTRAIT_BOTTOM]
    val filtered =
      visible.nodes
        .map { node ->
          when (node) {
            is LayoutNode.Group -> node.copy(buttons = node.buttons.filter { isPortraitButtonVisible(it, viewModel) })
            is LayoutNode.Button -> node
          }
        }
        .filter { node -> node !is LayoutNode.Group || node.buttons.isNotEmpty() }
    filtered
  }

  var isUnlockSliderDragging by remember { mutableStateOf(false) }

  LaunchedEffect(
    controlsShown,
    paused,
    isSeeking,
    resetControlsTimestamp,
    areControlsLocked,
    isUnlockSliderDragging,
    playerTimeToDisappear,
    isEditingLayout,
  ) {
    if (controlsShown && paused == false && !isSeeking && !isUnlockSliderDragging && !isEditingLayout) {
      if (areControlsLocked) {
        // Use 2 second delay when controls are locked
        delay(2000L)
        viewModel.hideControls()
      } else if (playerTimeToDisappear > 0) {
        delay(playerTimeToDisappear.toLong())
        viewModel.hideControls()
      }
    }
  }

  val transparentOverlay by animateFloatAsState(
    if (controlsShown && !areControlsLocked) .8f else 0f,
    animationSpec = playerControlsExitAnimationSpec(),
    label = "controls_transparent_overlay",
  )

  GestureHandler(
    viewModel = viewModel,
    interactionSource = interactionSource,
  )

  DoubleTapToSeekOvals(doubleTapSeekAmount, seekText, showDoubleTapOvals, showSeekTime, showSeekTime, interactionSource)

  CompositionLocalProvider(
    LocalRippleConfiguration provides playerRippleConfiguration,
    LocalPlayerButtonsClickEvent provides { resetControlsTimestamp = System.currentTimeMillis() },
    LocalControlStyle provides controlStyle,
  ) {
    CompositionLocalProvider(
      LocalContentColor provides Color.White,
    ) {
      CompositionLocalProvider(
        LocalLayoutDirection provides LayoutDirection.Ltr,
      ) {
      if (!isEditingLayout) {
      val configuration = LocalConfiguration.current
      val isPortrait by remember(configuration) {
        derivedStateOf { configuration.orientation == ORIENTATION_PORTRAIT }
      }

      ConstraintLayout(
        modifier =
          modifier
            .fillMaxSize()
            .background(
              Brush.verticalGradient(
                Pair(0f, Color.Black),
                Pair(.2f, Color.Transparent),
                Pair(.7f, Color.Transparent),
                Pair(1f, Color.Black),
              ),
              alpha = transparentOverlay * playerGradientOpacity,
            ),
      ) {
        val (topLeftControls, topRightControls) = createRefs()
        val (volumeSlider, brightnessSlider) = createRefs()
        // Declared before the first region below so every region composable can share it.
        val unlockControlsButton = createRef()
        val (bottomRightControls, bottomLeftControls) = createRefs()
        val playerPauseButton = createRef()
        val playerLoadingRef = createRef()
        val seekbar = createRef()
        val (playerUpdates, playerLockHint) = createRefs()
        val (customLeftButtonsRef, customRightButtonsRef) = createRefs()
        val customButtonsPortraitRef = createRef()
        val floatingABLoop = createRef()
        val floatingFrameNav = createRef()

        val bottomControlsBelowSeekbar by playerPreferences.bottomControlsBelowSeekbar.collectAsState()
        val playbackControlsPosition by playerPreferences.playbackControlsPosition.collectAsState()
        val isPlaybackControlsAtBottom = playbackControlsPosition == PlaybackControlsPosition.Bottom

        val isBrightnessSliderShown by viewModel.isBrightnessSliderShown.collectAsState()
        val isVolumeSliderShown by viewModel.isVolumeSliderShown.collectAsState()
        val brightness by viewModel.currentBrightness.collectAsState()
        val volume by viewModel.currentVolume.collectAsState()
        val mpvVolume by MPVLib.propInt["volume"].collectAsState()
        val swapVolumeAndBrightness by playerPreferences.swapVolumeAndBrightness.collectAsState()
        val reduceMotion by playerPreferences.reduceMotion.collectAsState()

        val activity = LocalActivity.current as PlayerActivity
        val aspect by viewModel.videoAspect.collectAsState()
        val currentZoom by viewModel.videoZoom.collectAsState()

        val rawMediaTitle by MPVLib.propString["media-title"].collectAsState()
        val mediaTitle by remember(rawMediaTitle, activity) {
          derivedStateOf {
            val title = activity.getTitleForControls()
            val resolvedTitle =
              if (title.startsWith("http://") || title.startsWith("https://") ||
                  title.contains(".m3u8") || title.contains(".m3u")) {
                val raw = rawMediaTitle
                if (raw != null && raw.isNotBlank() &&
                    !raw.startsWith("http://") && !raw.startsWith("https://") &&
                    !raw.contains(".m3u8") && !raw.contains(".m3u")) {
                  raw
                } else {
                  title
                }
              } else {
                title
              }

            val extension = resolvedTitle.substringAfterLast('.', "").lowercase()
            if (extension in FileTypeUtils.VIDEO_EXTENSIONS ||
                extension in FileTypeUtils.AUDIO_EXTENSIONS) {
              resolvedTitle.substringBeforeLast('.')
            } else {
              resolvedTitle
            }
          }
        }

        // Slider display duration: 1000ms shown + 300ms exit animation = 1300ms total
        val sliderDisplayDuration = 1000L

        val volumeSliderTimestamp by viewModel.volumeSliderTimestamp.collectAsState()
        val brightnessSliderTimestamp by viewModel.brightnessSliderTimestamp.collectAsState()

        // Track timestamp to restart timer on every gesture event
        LaunchedEffect(volumeSliderTimestamp) {
          if (isVolumeSliderShown && volumeSliderTimestamp > 0) {
            delay(sliderDisplayDuration)
            viewModel.isVolumeSliderShown.update { false }
          }
        }

        LaunchedEffect(brightnessSliderTimestamp) {
          if (isBrightnessSliderShown && brightnessSliderTimestamp > 0) {
            delay(sliderDisplayDuration)
            viewModel.isBrightnessSliderShown.update { false }
          }
        }

        val areSlidersShown = isBrightnessSliderShown || isVolumeSliderShown
        val areButtonsVisible = controlsShown && !areControlsLocked && !areSlidersShown

        val abLoopVerticalBias by animateFloatAsState(
          targetValue = if (areButtonsVisible) {
            if (isPortrait) 0.80f else 0.65f
          } else {
            if (isPortrait) 0.86f else 0.78f
          },
          label = "abLoopVerticalBias"
        )

        val abLoopActive = isABLoopExpanded
        val frameNavActive = isFrameNavigationExpanded

        val frameNavYOffset by animateDpAsState(
          targetValue = if (abLoopActive && frameNavActive) -48.dp else 0.dp,
          label = "frameNavYOffset"
        )

        val currentPlayerUpdate by viewModel.playerUpdate.collectAsState()
        val isSpeedLocked by viewModel.isSpeedLocked.collectAsState()
        val osdTopMargin by animateDpAsState(
          targetValue = if (
            areButtonsVisible ||
              (controlsShown && !areControlsLocked &&
                doubleTapSeekAmount == 0 &&
                (currentPlayerUpdate !is PlayerUpdates.None ||
                  (isSpeedLocked && abs((playbackSpeed ?: 1f) - 1f) > 0.01f)))
          ) {
            if (isPortrait) 104.dp else 68.dp
          } else {
            if (isPortrait) 64.dp else 32.dp
          },
          animationSpec = if (
            doubleTapSeekAmount == 0 ||
              currentPlayerUpdate is PlayerUpdates.ResumedFrom ||
              currentPlayerUpdate is PlayerUpdates.PromptResume
          ) {
            tween(durationMillis = 300, easing = androidx.compose.animation.core.EaseInOut)
          } else {
            androidx.compose.animation.core.spring()
          },
          label = "osdTopMargin"
        )

        AnimatedVisibility(
          isBrightnessSliderShown,
          enter =
            if (!reduceMotion) {
              slideInHorizontally(playerControlsEnterAnimationSpec()) {
                if (swapVolumeAndBrightness) -it else it
              } + fadeIn(playerControlsEnterAnimationSpec())
            } else {
              fadeIn(playerControlsEnterAnimationSpec())
            },
          exit =
            if (!reduceMotion) {
              slideOutHorizontally(playerControlsExitAnimationSpec()) {
                if (swapVolumeAndBrightness) -it else it
              } + fadeOut(playerControlsExitAnimationSpec())
            } else {
              fadeOut(playerControlsExitAnimationSpec())
            },
          modifier =
            Modifier.constrainAs(brightnessSlider) {
              if (swapVolumeAndBrightness) {
                start.linkTo(parent.start, spacing.extraLarge)
              } else {
                end.linkTo(parent.end, spacing.extraLarge)
              }
              top.linkTo(parent.top, spacing.larger)
              bottom.linkTo(parent.bottom, spacing.extraLarge)
            },
        ) { BrightnessSlider(brightness, 0f..1f, isActive = isVerticalGestureActive) }

        AnimatedVisibility(
          isVolumeSliderShown,
          enter =
            if (!reduceMotion) {
              slideInHorizontally(playerControlsEnterAnimationSpec()) { if (swapVolumeAndBrightness) it else -it } + fadeIn(playerControlsEnterAnimationSpec())
            } else {
              fadeIn(playerControlsEnterAnimationSpec())
            },
          exit =
            if (!reduceMotion) {
              slideOutHorizontally(playerControlsExitAnimationSpec()) { if (swapVolumeAndBrightness) it else -it } + fadeOut(playerControlsExitAnimationSpec())
            } else {
              fadeOut(playerControlsExitAnimationSpec())
            },
          modifier =
            Modifier.constrainAs(volumeSlider) {
              if (swapVolumeAndBrightness) {
                end.linkTo(parent.end, spacing.extraLarge)
              } else {
                start.linkTo(parent.start, spacing.extraLarge)
              }
              top.linkTo(parent.top, spacing.larger)
              bottom.linkTo(parent.bottom, spacing.extraLarge)
            },
        ) {
          val boostCap by audioPreferences.volumeBoostCap.collectAsState()
          val displayVolumeAsPercentage by playerPreferences.displayVolumeAsPercentage.collectAsState()
          
          // Show if boost is allowed (boostCap > 0) OR if we are currently boosted (> 100)
          val currentBoost = (mpvVolume ?: 100) - 100
          val showBoost = boostCap > 0 || currentBoost > 0
          val effBoostCap = maxOf(boostCap, currentBoost)
          
          VolumeSlider(
            volume,
            mpvVolume = mpvVolume ?: 100,
            range = 0..viewModel.maxVolume,
            boostRange = if (showBoost) 0..effBoostCap else null,
            displayAsPercentage = displayVolumeAsPercentage,
            isActive = isVerticalGestureActive
          )
        }

        val holdForMultipleSpeed by playerPreferences.holdForMultipleSpeed.collectAsState()
        val aspectRatio by viewModel.videoAspect.collectAsState()
        val currentAspectRatio by viewModel.currentAspectRatio.collectAsState()
        val videoZoom by viewModel.videoZoom.collectAsState()

        LaunchedEffect(currentPlayerUpdate, aspectRatio, videoZoom) {
          if (currentPlayerUpdate is PlayerUpdates.MultipleSpeed ||
            currentPlayerUpdate is PlayerUpdates.DynamicSpeedControl ||
            currentPlayerUpdate is PlayerUpdates.None
          ) {
            return@LaunchedEffect
          }
          val dismissDelay = if (currentPlayerUpdate is PlayerUpdates.ResumedFrom || currentPlayerUpdate is PlayerUpdates.PromptResume) 4000L else 2000L
          delay(dismissDelay)
          viewModel.playerUpdate.update { PlayerUpdates.None }
        }

        val isSpeedUpdate = currentPlayerUpdate is PlayerUpdates.MultipleSpeed ||
          currentPlayerUpdate is PlayerUpdates.DynamicSpeedControl ||
          (currentPlayerUpdate is PlayerUpdates.SpeedLockHint && !(currentPlayerUpdate as PlayerUpdates.SpeedLockHint).isLocked)
        val shouldShowSpeedUpdate = if (isSpeedUpdate) showSpeedIndicatorOverlay else true

        AnimatedVisibility(
          shouldShowSpeedUpdate && (currentPlayerUpdate !is PlayerUpdates.None || isSpeedLocked || (doubleTapSeekAmount != 0 && !hideOsdText)),
          enter = fadeIn(playerControlsEnterAnimationSpec()),
          exit = fadeOut(playerControlsExitAnimationSpec()),
          modifier =
            Modifier
              .then(
                if (showSystemStatusBar) {
                  Modifier.windowInsetsPadding(WindowInsets.statusBars)
                } else {
                  Modifier
                }
              )
              .constrainAs(playerUpdates) {
                linkTo(parent.start, parent.end)
                top.linkTo(parent.top, margin = osdTopMargin)
              },
        ) {
          val currentPlaybackSpeed = playbackSpeed ?: 1f
          if (doubleTapSeekAmount != 0 && !hideOsdText && !showDoubleTapOvals && !showCircularDoubleTapSeek) {
            val seekAmount = doubleTapSeekAmount
            // Use the position captured before the first seek so the displayed
            // target time stays correct even after MPV's time-pos updates.
            val basePos = doubleTapSeekBasePos ?: (position ?: 0)
            val targetTime = Utils.prettyTime(basePos + seekAmount)
            val deltaSign = if (seekAmount >= 0) "+" else "-"
            val deltaValue = Utils.prettyTime(abs(seekAmount))
            val seekDelta = "[$deltaSign$deltaValue]"
            SeekPlayerUpdate(
              currentTime = targetTime,
              seekDelta = seekDelta,
              modifier = Modifier,
            )
          } else if (isSpeedLocked && currentPlayerUpdate is PlayerUpdates.None && abs(currentPlaybackSpeed - 1f) > 0.01f) {
            CompactSpeedIndicator(
              currentSpeed = currentPlaybackSpeed,
              onReset = {
                viewModel.isSpeedLocked.value = false
                viewModel.resetPlaybackSpeed()
              }
            )
          } else {
            when (currentPlayerUpdate) {
              is PlayerUpdates.MultipleSpeed -> {
                if (showSpeedIndicatorOverlay) {
                  MultipleSpeedPlayerUpdate(currentSpeed = holdForMultipleSpeed)
                }
              }
              is PlayerUpdates.DynamicSpeedControl -> {
                if (showSpeedIndicatorOverlay) {
                  val speedUpdate = currentPlayerUpdate as PlayerUpdates.DynamicSpeedControl
                  val currentSpeed = speedUpdate.speed
                  CompactSpeedIndicator(currentSpeed = currentSpeed)
                }
              }

              is PlayerUpdates.SpeedLockHint -> {
                val hintUpdate = currentPlayerUpdate as PlayerUpdates.SpeedLockHint
                val currentSpeed = hintUpdate.speed
                val isLocked = hintUpdate.isLocked
                
                if (isLocked || showSpeedIndicatorOverlay) {
                  CompactSpeedIndicator(
                    currentSpeed = currentSpeed,
                    onReset = if (isLocked) {
                        {
                            viewModel.isSpeedLocked.value = false
                            viewModel.resetPlaybackSpeed()
                        }
                    } else null
                  )
                }
              }

            is PlayerUpdates.AspectRatio -> {
              val customRatiosSet by playerPreferences.customAspectRatios.collectAsState()
              val displayText = if (currentAspectRatio > 0) {
                // Custom aspect ratio - try to find its label first
                val customLabel = customRatiosSet.firstNotNullOfOrNull { str ->
                  val parts = str.split("|")
                  if (parts.size == 2) {
                    val savedRatio = parts[1].toDoubleOrNull()
                    if (savedRatio != null && kotlin.math.abs(savedRatio - currentAspectRatio) < 0.01) {
                      parts[0] // Return the label
                    } else null
                  } else null
                }
                
                customLabel ?: run {
                  // No custom label found, use preset names or format as ratio
                  val ratio = currentAspectRatio
                  when {
                    kotlin.math.abs(ratio - 16.0/9.0) < 0.01 -> "16:9"
                    kotlin.math.abs(ratio - 4.0/3.0) < 0.01 -> "4:3"
                    kotlin.math.abs(ratio - 16.0/10.0) < 0.01 -> "16:10"
                    kotlin.math.abs(ratio - 21.0/9.0) < 0.01 -> "21:9"
                    kotlin.math.abs(ratio - 32.0/9.0) < 0.01 -> "32:9"
                    kotlin.math.abs(ratio - 1.0) < 0.01 -> "1:1"
                    kotlin.math.abs(ratio - 2.35) < 0.01 -> "2.35:1"
                    kotlin.math.abs(ratio - 2.39) < 0.01 -> "2.39:1"
                    else -> String.format("%.2f:1", ratio)
                  }
                }
              } else {
                // Standard mode (Fit/Crop/Stretch)
                stringResource(aspectRatio.titleRes)
              }
              TextPlayerUpdate(displayText)
            }
            is PlayerUpdates.ShowText ->
              TextPlayerUpdate(
                (currentPlayerUpdate as PlayerUpdates.ShowText).value,
                modifier = Modifier.widthIn(min = 120.dp),
              )

            is PlayerUpdates.VideoZoom -> {
              val zoomPercentage = (videoZoom * 100).toInt()
              TextPlayerUpdate(
                text = String.format("Zoom:%3d%%", zoomPercentage), 
                modifier = Modifier, // Let content size determine width
              )
            }

            is PlayerUpdates.HorizontalSeek -> {
              if (!hideOsdText) {
                val seekUpdate = currentPlayerUpdate as PlayerUpdates.HorizontalSeek
                SeekPlayerUpdate(
                  currentTime = seekUpdate.currentTime,
                  seekDelta = "[${seekUpdate.seekDelta}]",
                  modifier = Modifier, // Let content size determine width
                )
              }
            }
            is PlayerUpdates.RepeatMode -> {
              val mode = (currentPlayerUpdate as PlayerUpdates.RepeatMode).mode
              val text = when (mode) {
                xyz.mpv.rex.ui.player.RepeatMode.OFF -> "Repeat: Off"
                xyz.mpv.rex.ui.player.RepeatMode.ONE -> "Repeat: Current file"
                xyz.mpv.rex.ui.player.RepeatMode.ALL -> {
                  if (viewModel.hasPlaylistSupport()) {
                    "Repeat: All playlist"
                  } else {
                    "Repeat: Current file"
                  }
                }
              }
              TextPlayerUpdate(text)
            }

            is PlayerUpdates.Shuffle -> {
              val enabled = (currentPlayerUpdate as PlayerUpdates.Shuffle).enabled
              val text = if (enabled) {
                if (viewModel.hasPlaylistSupport()) {
                  "Shuffle: On"
                } else {
                  "Shuffle: Not available"
                }
              } else {
                "Shuffle: Off"
              }
              TextPlayerUpdate(text)
            }

            is PlayerUpdates.FrameInfo -> {
              val frameInfo = (currentPlayerUpdate as PlayerUpdates.FrameInfo)
              val text = if (frameInfo.totalFrames > 0) {
                "Frame: ${frameInfo.currentFrame}/${frameInfo.totalFrames}"
              } else {
                "Frame: ${frameInfo.currentFrame}"
              }
              TextPlayerUpdate(text)
            }

            is PlayerUpdates.ResumedFrom -> {
              val resumedUpdate = currentPlayerUpdate as PlayerUpdates.ResumedFrom
              ResumedFromPlayerUpdate(
                position = resumedUpdate.position,
                onRestart = {
                  viewModel.playerUpdate.value = PlayerUpdates.None
                  viewModel.restartFromBeginning()
                },
                modifier = Modifier,
              )
            }

            is PlayerUpdates.PromptResume -> {
              val promptUpdate = currentPlayerUpdate as PlayerUpdates.PromptResume
              PromptResumePlayerUpdate(
                position = promptUpdate.position,
                onResume = {
                  viewModel.playerUpdate.value = PlayerUpdates.None
                  viewModel.seekTo(promptUpdate.position)
                },
                modifier = Modifier,
              )
            }

            else -> {}
          }
        }
      }

        AnimatedVisibility(
            visible = areButtonsVisible && !isPortrait,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.constrainAs(customLeftButtonsRef) {
                start.linkTo(parent.start, spacing.large)
                top.linkTo(parent.top)
                bottom.linkTo(parent.bottom)
                verticalBias = 0.65f
                width = Dimension.preferredWrapContent
                height = Dimension.wrapContent
            }
        ) {
            val leftScrollState = rememberScrollState()
            LaunchedEffect(leftScrollState.isScrollInProgress) {
                if (leftScrollState.isScrollInProgress) {
                    while (leftScrollState.isScrollInProgress) {
                        resetControlsTimestamp = System.currentTimeMillis()
                        delay(1000)
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(vertical = 6.dp)
                    .horizontalScroll(leftScrollState)
            ) {
                customButtons.filter { it.isLeft }.forEach { button ->
                    val buttonInteractionSource = remember { MutableInteractionSource() }
                    val customButtonShape = RoundedCornerShape(14.dp)
                    Surface(
                        shape = customButtonShape,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f)),
                        modifier = Modifier
                            .clip(customButtonShape)
                            .combinedClickable(
                                interactionSource = buttonInteractionSource,
                                indication = ripple(),
                                onClick = {
                                    resetControlsTimestamp = System.currentTimeMillis()
                                    viewModel.callCustomButton(button.id)
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    resetControlsTimestamp = System.currentTimeMillis()
                                    viewModel.callCustomButtonLongPress(button.id)
                                }
                            )
                    ) {
                        Text(
                            text = button.label,
                            modifier = Modifier
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .basicMarquee(),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = areButtonsVisible && !isPortrait,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.constrainAs(customRightButtonsRef) {
                end.linkTo(parent.end, spacing.large)
                top.linkTo(parent.top)
                bottom.linkTo(parent.bottom)
                verticalBias = 0.65f
                width = Dimension.preferredWrapContent
                height = Dimension.wrapContent
            }
        ) {
            val rightScrollState = rememberScrollState()
            LaunchedEffect(rightScrollState.isScrollInProgress) {
                if (rightScrollState.isScrollInProgress) {
                    while (rightScrollState.isScrollInProgress) {
                        resetControlsTimestamp = System.currentTimeMillis()
                        delay(1000)
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(vertical = 6.dp)
                    .horizontalScroll(rightScrollState, reverseScrolling = true)
            ) {
                customButtons.filter { !it.isLeft }.forEach { button ->
                    val buttonInteractionSource = remember { MutableInteractionSource() }
                    val customButtonShape = RoundedCornerShape(14.dp)
                    Surface(
                        shape = customButtonShape,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f)),
                        modifier = Modifier
                            .clip(customButtonShape)
                            .combinedClickable(
                                interactionSource = buttonInteractionSource,
                                indication = ripple(),
                                onClick = {
                                    resetControlsTimestamp = System.currentTimeMillis()
                                    viewModel.callCustomButton(button.id)
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    resetControlsTimestamp = System.currentTimeMillis()
                                    viewModel.callCustomButtonLongPress(button.id)
                                }
                            )
                    ) {
                        Text(
                            text = button.label,
                            modifier = Modifier
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .basicMarquee(),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
        
        AnimatedVisibility(
            visible = areButtonsVisible && isPortrait,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.constrainAs(customButtonsPortraitRef) {
                start.linkTo(parent.start, spacing.large)
                end.linkTo(parent.end, spacing.large)
                bottom.linkTo(seekbar.top, spacing.medium)
                width = Dimension.fillToConstraints
                height = Dimension.wrapContent
            }
        ) {
            val portraitScrollState = rememberScrollState()
            LaunchedEffect(portraitScrollState.isScrollInProgress) {
                if (portraitScrollState.isScrollInProgress) {
                    while (portraitScrollState.isScrollInProgress) {
                        resetControlsTimestamp = System.currentTimeMillis()
                        delay(1000)
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(vertical = 6.dp)
                    .horizontalScroll(portraitScrollState)
            ) {
                customButtons.forEach { button ->
                    val buttonInteractionSource = remember { MutableInteractionSource() }
                    val customButtonShape = RoundedCornerShape(14.dp)
                    Surface(
                        shape = customButtonShape,
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.1f)),
                        modifier = Modifier
                            .clip(customButtonShape)
                            .combinedClickable(
                                interactionSource = buttonInteractionSource,
                                indication = ripple(),
                                onClick = {
                                    resetControlsTimestamp = System.currentTimeMillis()
                                    viewModel.callCustomButton(button.id)
                                },
                                onLongClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    resetControlsTimestamp = System.currentTimeMillis()
                                    viewModel.callCustomButtonLongPress(button.id)
                                }
                            )
                    ) {
                        Text(
                            text = button.label,
                            modifier = Modifier
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .basicMarquee(),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
          visible = controlsShown && areControlsLocked,
          enter = fadeIn(),
          exit = fadeOut(),
          modifier =
            Modifier
              .constrainAs(unlockControlsButton) {
                bottom.linkTo(parent.bottom, spacing.extraLarge)
                start.linkTo(parent.start)
                end.linkTo(parent.end)
              },
        ) {
          SlideToUnlock(
            onUnlock = { viewModel.unlockControls() },
            onDraggingChanged = { isDragging -> isUnlockSliderDragging = isDragging },
          )
        }

        PlayerLoadingIndicator(
          loadingState = loadingState,
          modifier =
            Modifier.constrainAs(playerLoadingRef) {
              end.linkTo(parent.absoluteRight)
              start.linkTo(parent.absoluteLeft)
              if (isPortrait) {
                top.linkTo(parent.top)
                bottom.linkTo(parent.bottom)
                verticalBias = 0.5f
              } else {
                top.linkTo(parent.top)
                bottom.linkTo(parent.bottom)
              }
            },
        )

        AnimatedVisibility(
          visible =
            ((controlsShown && !areSlidersShown) && !areControlsLocked) && !loadingState.visible && playbackControlsPosition != PlaybackControlsPosition.Hide,
          enter = fadeIn(playerControlsEnterAnimationSpec()),
          exit = fadeOut(playerControlsExitAnimationSpec()),
          modifier =
            Modifier
              .then(
                if (isPlaybackControlsAtBottom && showSystemNavigationBar && bottomControlsBelowSeekbar) {
                  val navBarPadding = WindowInsets.navigationBars.asPaddingValues()
                  Modifier.padding(
                    bottom = navBarPadding.calculateBottomPadding()
                  )
                } else {
                  Modifier
                }
              )
              .constrainAs(playerPauseButton) {
                if (isPlaybackControlsAtBottom) {
                  start.linkTo(parent.start)
                  end.linkTo(parent.end)
                  if (isPortrait) {
                    if (bottomControlsBelowSeekbar) {
                      bottom.linkTo(parent.bottom, spacing.large)
                    } else {
                      bottom.linkTo(seekbar.top, spacing.smaller)
                    }
                  } else {
                    if (bottomControlsBelowSeekbar) {
                      bottom.linkTo(parent.bottom, spacing.medium)
                    } else {
                      bottom.linkTo(seekbar.top, spacing.small)
                    }
                  }
                } else {
                  end.linkTo(parent.absoluteRight)
                  start.linkTo(parent.absoluteLeft)
                  if (isPortrait) {
                    top.linkTo(parent.top)
                    bottom.linkTo(parent.bottom)
                    verticalBias = 0.5f
                  } else {
                    top.linkTo(parent.top)
                    bottom.linkTo(parent.bottom)
                  }
                }
              },
        ) {
          val icon = AnimatedImageVector.animatedVectorResource(R.drawable.anim_play_to_pause)
          val interaction = remember { MutableInteractionSource() }

          val buttonShadow =
                Brush.radialGradient(
                  0.0f to Color.Black.copy(alpha = 0.3f),
                  0.7f to Color.Transparent,
                  1.0f to Color.Transparent,
                )

              val enableGlass by appearancePreferences.enableGlassPlayerControls.collectAsState()
              val matchTheme by appearancePreferences.matchPlayerControlsToTheme.collectAsState()
              val surfaceColor = when {
                hideBackground -> Color.Transparent
                enableGlass -> Color.Transparent
                matchTheme -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                else -> MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f)
              }
              val contentColor = when {
                matchTheme -> {
                    if (hideBackground) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onPrimaryContainer
                }
                else -> if (hideBackground) controlColor else MaterialTheme.colorScheme.onSurface
              }
              val borderColor = if (hideBackground || enableGlass) null else BorderStroke(
                1.dp,
                if (matchTheme) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
              )

              val hasPlaylist = playlistItems.isNotEmpty() && playlistIndex >= 0 && viewModel.hasPlaylistSupport()
              val showPrevNext = showNextPreviousButtons && (hasPlaylist || isPlaybackControlsAtBottom)

              if (showPrevNext) {
                val canGoPrevious = if (hasPlaylist) viewModel.hasPrevious() else false
                val canGoNext = if (hasPlaylist) viewModel.hasNext() else false
                if (!hideBackground) {
                  val centerDockShape = if (isPlaybackControlsAtBottom) RoundedCornerShape(16.dp) else RoundedCornerShape(22.dp)
                  val centerGlassModifier = if (enableGlass) {
                    Modifier.glassSurface(
                      shape = centerDockShape,
                      backgroundColor = Color.White.copy(alpha = 0.05f),
                      borderColor = Color.White.copy(alpha = 0.15f),
                      borderWidth = 1.dp,
                      outerShadowColor = Color.Black.copy(alpha = 0.00f),
                      outerShadowBlur = 0.dp,
                      outerShadowOffsetX = 0.dp,
                      outerShadowOffsetY = 0.dp,
                      innerHighlightColor = Color.White.copy(alpha = 0.35f),
                      innerHighlightBlur = 5.dp,
                      innerHighlightOffsetX = (-2).dp,
                      innerHighlightOffsetY = (-2).dp,
                      innerShadowColor = Color.Black.copy(alpha = 0.35f),
                      innerShadowBlur = 5.dp,
                      innerShadowOffsetX = 2.dp,
                      innerShadowOffsetY = 2.dp
                    )
                  } else {
                    Modifier
                  }
                  Surface(
                    modifier = Modifier.height(if (isPlaybackControlsAtBottom) 42.dp else 60.dp).then(centerGlassModifier),
                    shape = centerDockShape,
                    color = surfaceColor,
                    contentColor = contentColor,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = borderColor,
                  ) {
                    Row(
                      modifier = Modifier.padding(
                        horizontal = if (isPlaybackControlsAtBottom) 4.dp else 6.dp,
                        vertical = if (isPlaybackControlsAtBottom) 2.dp else 4.dp
                      ),
                      horizontalArrangement = Arrangement.spacedBy(if (isPlaybackControlsAtBottom) 4.dp else 8.dp),
                      verticalAlignment = Alignment.CenterVertically,
                    ) {
                      Box(
                        modifier = Modifier
                          .size(if (isPlaybackControlsAtBottom) 36.dp else 44.dp)
                          .clip(RoundedCornerShape(if (isPlaybackControlsAtBottom) 12.dp else 14.dp))
                          .clickable(
                            enabled = canGoPrevious,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(bounded = true),
                            onClick = {
                              resetControlsTimestamp = System.currentTimeMillis()
                              viewModel.handleMediaPrevious()
                            },
                          ),
                        contentAlignment = Alignment.Center,
                      ) {
                        Icon(
                          imageVector = Icons.Default.SkipPrevious,
                          contentDescription = "Previous",
                          tint = if (canGoPrevious) contentColor.copy(alpha = 0.85f) else contentColor.copy(alpha = 0.35f),
                          modifier = Modifier.size(if (isPlaybackControlsAtBottom) 22.dp else 28.dp),
                        )
                      }

                      Box(
                        modifier = Modifier
                          .size(if (isPlaybackControlsAtBottom) 38.dp else 52.dp)
                          .clip(RoundedCornerShape(if (isPlaybackControlsAtBottom) 12.dp else 16.dp))
                          .background(
                            if (matchTheme) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                            else if (enableGlass) Color.White.copy(alpha = 0.12f)
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                          )
                          .clickable(
                            interactionSource = interaction,
                            indication = ripple(bounded = true),
                            onClick = {
                              resetControlsTimestamp = System.currentTimeMillis()
                              viewModel.handleMediaPlayPause()
                            },
                          ),
                        contentAlignment = Alignment.Center,
                      ) {
                        Image(
                          painter = rememberAnimatedVectorPainter(icon, !isPlaybackPaused),
                          modifier = Modifier
                            .fillMaxSize()
                            .padding(if (isPlaybackControlsAtBottom) 6.dp else MaterialTheme.spacing.small),
                          contentDescription = null,
                          colorFilter = ColorFilter.tint(contentColor),
                        )
                      }

                      Box(
                        modifier = Modifier
                          .size(if (isPlaybackControlsAtBottom) 36.dp else 44.dp)
                          .clip(RoundedCornerShape(if (isPlaybackControlsAtBottom) 12.dp else 14.dp))
                          .clickable(
                            enabled = canGoNext,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(bounded = true),
                            onClick = {
                              resetControlsTimestamp = System.currentTimeMillis()
                              viewModel.handleMediaNext()
                            },
                          ),
                        contentAlignment = Alignment.Center,
                      ) {
                        Icon(
                          imageVector = Icons.Default.SkipNext,
                          contentDescription = "Next",
                          tint = if (canGoNext) contentColor.copy(alpha = 0.85f) else contentColor.copy(alpha = 0.35f),
                          modifier = Modifier.size(if (isPlaybackControlsAtBottom) 22.dp else 28.dp),
                        )
                      }
                    }
                  }
                } else {
                  Row(
                    horizontalArrangement = Arrangement.spacedBy(if (isPlaybackControlsAtBottom) 16.dp else 28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                  ) {
                    Box(
                      modifier = Modifier
                        .size(if (isPlaybackControlsAtBottom) 36.dp else 44.dp)
                        .clip(CircleShape)
                        .clickable(
                          enabled = canGoPrevious,
                          interactionSource = remember { MutableInteractionSource() },
                          indication = ripple(bounded = false),
                          onClick = {
                            resetControlsTimestamp = System.currentTimeMillis()
                            viewModel.handleMediaPrevious()
                          },
                        ),
                      contentAlignment = Alignment.Center,
                    ) {
                      Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "Previous",
                        tint = if (canGoPrevious) contentColor.copy(alpha = 0.85f) else contentColor.copy(alpha = 0.35f),
                        modifier = Modifier.size(if (isPlaybackControlsAtBottom) 24.dp else 32.dp),
                      )
                    }

                    Box(
                      modifier = Modifier
                        .size(if (isPlaybackControlsAtBottom) 42.dp else 60.dp)
                        .clip(CircleShape)
                        .background(brush = buttonShadow, shape = CircleShape)
                        .clickable(
                          interactionSource = interaction,
                          indication = ripple(bounded = true),
                          onClick = {
                            resetControlsTimestamp = System.currentTimeMillis()
                            viewModel.handleMediaPlayPause()
                          },
                        ),
                      contentAlignment = Alignment.Center,
                    ) {
                      Image(
                        painter = rememberAnimatedVectorPainter(icon, !isPlaybackPaused),
                        modifier = Modifier
                          .fillMaxSize()
                          .padding(if (isPlaybackControlsAtBottom) 6.dp else MaterialTheme.spacing.small),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(contentColor),
                      )
                    }

                    Box(
                      modifier = Modifier
                        .size(if (isPlaybackControlsAtBottom) 36.dp else 44.dp)
                        .clip(CircleShape)
                        .clickable(
                          enabled = canGoNext,
                          interactionSource = remember { MutableInteractionSource() },
                          indication = ripple(bounded = false),
                          onClick = {
                            resetControlsTimestamp = System.currentTimeMillis()
                            viewModel.handleMediaNext()
                          },
                        ),
                      contentAlignment = Alignment.Center,
                    ) {
                      Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "Next",
                        tint = if (canGoNext) contentColor.copy(alpha = 0.85f) else contentColor.copy(alpha = 0.35f),
                        modifier = Modifier.size(if (isPlaybackControlsAtBottom) 24.dp else 32.dp),
                      )
                    }
                  }
                }
              } else {
                val heroShape = if (hideBackground) CircleShape else RoundedCornerShape(if (isPlaybackControlsAtBottom) 14.dp else 18.dp)
                val heroGlassModifier = if (enableGlass && !hideBackground) {
                  Modifier.glassSurface(
                    shape = heroShape,
                    backgroundColor = Color.White.copy(alpha = 0.08f),
                    borderColor = Color.White.copy(alpha = 0.18f),
                    borderWidth = 1.dp,
                    outerShadowColor = Color.Black.copy(alpha = 0.00f),
                    outerShadowBlur = 0.dp,
                    outerShadowOffsetX = 0.dp,
                    outerShadowOffsetY = 0.dp,
                    innerHighlightColor = Color.White.copy(alpha = 0.35f),
                    innerHighlightBlur = 5.dp,
                    innerHighlightOffsetX = (-2).dp,
                    innerHighlightOffsetY = (-2).dp,
                    innerShadowColor = Color.Black.copy(alpha = 0.35f),
                    innerShadowBlur = 5.dp,
                    innerShadowOffsetX = 2.dp,
                    innerShadowOffsetY = 2.dp
                  )
                } else {
                  Modifier
                }
                Surface(
                  modifier =
                    Modifier
                      .size(if (isPlaybackControlsAtBottom) 42.dp else 58.dp)
                      .then(heroGlassModifier)
                      .clip(heroShape)
                      .clickable(interaction, ripple(), onClick = {
                        resetControlsTimestamp = System.currentTimeMillis()
                        viewModel.pauseUnpause()
                      })
                      .then(
                        if (hideBackground) {
                          Modifier.background(brush = buttonShadow, shape = CircleShape)
                        } else {
                          Modifier
                        },
                      ),
                  shape = heroShape,
                  color = surfaceColor,
                  contentColor = contentColor,
                  tonalElevation = 0.dp,
                  shadowElevation = 0.dp,
                  border = borderColor,
                ) {
                  Image(
                    painter = rememberAnimatedVectorPainter(icon, !isPlaybackPaused),
                    modifier = Modifier
                      .fillMaxSize()
                      .padding(if (isPlaybackControlsAtBottom) 6.dp else MaterialTheme.spacing.small),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(contentColor),
                  )
                }
              }
        }

        AnimatedVisibility(
          visible = (controlsShown || seekBarShown) && !areControlsLocked,
          enter =
            if (!reduceMotion) {
              slideInVertically(playerControlsEnterAnimationSpec()) { it } +
                fadeIn(playerControlsEnterAnimationSpec())
            } else {
              fadeIn(playerControlsEnterAnimationSpec())
            },
          exit =
            if (!reduceMotion) {
              slideOutVertically(playerControlsExitAnimationSpec()) { it } +
                fadeOut(playerControlsExitAnimationSpec())
            } else {
              fadeOut(playerControlsExitAnimationSpec())
            },
          modifier =
            Modifier
              .then(
                if (showSystemNavigationBar) {
                  val navBarPadding = WindowInsets.navigationBars.asPaddingValues()
                  Modifier.padding(
                    start = navBarPadding.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                    end = navBarPadding.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                    bottom = if (!bottomControlsBelowSeekbar) navBarPadding.calculateBottomPadding() else 0.dp
                  )
                } else {
                  Modifier
                }
              )
              .constrainAs(seekbar) {
                if (isPortrait) {
                  if (bottomControlsBelowSeekbar) {
                    bottom.linkTo(bottomRightControls.top, spacing.smaller) // Tight gap to grid below
                  } else {
                    bottom.linkTo(parent.bottom, spacing.large) // Space from screen bottom
                  }
                } else {
                  if (bottomControlsBelowSeekbar) {
                    val bottomMargin = 45.dp + spacing.medium + spacing.small
                    bottom.linkTo(parent.bottom, bottomMargin)
                  } else {
                    bottom.linkTo(parent.bottom, spacing.medium)
                  }
                }
                start.linkTo(parent.start, spacing.large)
                end.linkTo(parent.end, spacing.large)
              },
        ) {
          val invertDuration by playerPreferences.invertDuration.collectAsState()
          val speedAdjustedRemaining by playerPreferences.speedAdjustedRemainingTime.collectAsState()
          val playbackSpeed by MPVLib.propFloat["speed"].collectAsState()
          val seekbarStyle by appearancePreferences.seekbarStyle.collectAsState()
          val effectiveDuration = if (preciseDuration > 0f) preciseDuration else if (isLoadingFile) 0f else duration?.toFloat() ?: 0f

          // Calculate read-ahead position (current position + buffered cache time)
          // No keys for remember, derivedStateOf reactively tracks read dependencies
          val readAheadPosition by remember {
            derivedStateOf {
              val currentPos = position?.toFloat() ?: 0f
              val cacheDuration = demuxerCacheDuration ?: 0f
              val totalDuration = effectiveDuration
              val isBuffering = cacheBufferingState ?: 0

              // While seeking or file loading, reset read-ahead to current position to avoid showing stale buffer
              if (seeking == true || isLoadingFile || isSeeking) {
                currentPos
              } else if (cacheDuration > 0.1f) {
                (currentPos + cacheDuration).coerceAtMost(totalDuration)
              } else if (isBuffering in 1..99) {
                val estimatedBuffer = (isBuffering / 100f) * 60f
                (currentPos + estimatedBuffer).coerceAtMost(totalDuration)
              } else {
                currentPos
              }
            }
          }

          key(playlistIndex, mediaIdentifier.ifBlank { mediaTitle }) {
            SeekbarWithTimers(
              position = { precisePosition },
              duration = effectiveDuration,
              onValueChange = { newValue ->
                if (dragStartValue == -1f) {
                  dragStartValue = precisePosition
                  changeCount = 0
                  wasPlayingBeforeSeek = (paused == false)
                  if (wasPlayingBeforeSeek) {
                    runCatching { MPVLib.setPropertyBoolean("pause", true) }
                  }
                }
                changeCount++
                isSeeking = true
                resetControlsTimestamp = System.currentTimeMillis()

                val durationFloat = effectiveDuration
                val threshold = (durationFloat * 0.08f).coerceIn(15f, 400f)
                // Suppress release-to-cancel when the seek TARGET is the very start of the file
                // (00:00:00). Small fixed zone, NOT the duration-scaled threshold, so it never
                // blocks cancel mid-file on long videos.
                val seekingToStart = newValue <= EDGE_EPSILON_SECONDS
                val close = enableReleaseToCancel && changeCount > 1 && !seekingToStart && abs(newValue - dragStartValue) < threshold

                if (close) {
                  isCloseToStart = true
                  viewModel.playerUpdate.value = PlayerUpdates.ShowText("Release to cancel")
                } else {
                  if (isCloseToStart) {
                    isCloseToStart = false
                    viewModel.playerUpdate.value = PlayerUpdates.None
                  }
                }
                viewModel.seekTo(newValue.toInt())
                viewModel.autoHideControls()
              },
              onValueChangeFinished = {
                if (isCloseToStart) {
                  viewModel.seekTo(dragStartValue.toInt())
                  viewModel.playerUpdate.value = PlayerUpdates.None
                }
                if (wasPlayingBeforeSeek) {
                  runCatching { MPVLib.setPropertyBoolean("pause", false) }
                }
                isSeeking = false
                dragStartValue = -1f
                isCloseToStart = false
                changeCount = 0
                wasPlayingBeforeSeek = false
                resetControlsTimestamp = System.currentTimeMillis()
                viewModel.showControls()
              },
              timersInverted = Pair(false, invertDuration),
              speed = { MPVLib.getPropertyFloat("speed") ?: playbackSpeed ?: 1f },
              speedAdjustedRemaining = speedAdjustedRemaining,
              durationTimerOnCLick = {
                resetControlsTimestamp = System.currentTimeMillis()
                playerPreferences.invertDuration.set(!invertDuration)
              },
              positionTimerOnClick = {},
              chapters = chapters.toImmutableList(),
              bookmarks = bookmarks.map { it.toSegment() }.toImmutableList(),
              paused = isPlaybackPaused,
              readAheadValue = { readAheadPosition },
              seekbarStyle = seekbarStyle,
              loopStart = abLoopA?.toFloat(),
              loopEnd = abLoopB?.toFloat(),
              isGestureSeeking = isGestureSeeking,
              isCancelActive = isCloseToStart
            )
          }
        }

        AnimatedVisibility(
          visible = controlsShown && !areControlsLocked,
          enter =
            if (!reduceMotion) {
              slideInHorizontally(playerControlsEnterAnimationSpec()) { -it } +
                fadeIn(playerControlsEnterAnimationSpec())
            } else {
              fadeIn(playerControlsEnterAnimationSpec())
            },
          exit =
            if (!reduceMotion) {
              slideOutHorizontally(playerControlsExitAnimationSpec()) { -it } +
                fadeOut(playerControlsExitAnimationSpec())
            } else {
              fadeOut(playerControlsExitAnimationSpec())
            },
          modifier =
            Modifier
              .then(
                if (showSystemStatusBar) {
                  Modifier.windowInsetsPadding(WindowInsets.statusBars)
                } else {
                  Modifier
                }
              )
              .then(
                if (showSystemNavigationBar) {
                  val navBarPadding = WindowInsets.navigationBars.asPaddingValues()
                  Modifier.padding(
                    start = navBarPadding.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                    end = navBarPadding.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                    bottom = 0.dp
                  )
                } else {
                  Modifier
                }
              )
              .constrainAs(topLeftControls) {
                top.linkTo(parent.top, if (isPortrait) spacing.extraLarge else spacing.small)
                start.linkTo(parent.start, spacing.large)
                width = Dimension.preferredWrapContent
                end.linkTo(topRightControls.start, spacing.extraSmall)
                horizontalBias = 0f
              },
        ) {
          if (isPortrait) {
            TopPlayerControlsPortrait(
              mediaTitle = mediaTitle,
              hideBackground = hideBackground,
              onBackPress = onBackPress,
              onOpenSheet = onOpenSheet,
              viewModel = viewModel,
            )
          } else {
            TopLeftPlayerControlsLandscape(
              mediaTitle = mediaTitle,
              hideBackground = hideBackground,
              onBackPress = onBackPress,
              onOpenSheet = onOpenSheet,
              viewModel = viewModel,
            )
          }
        }

        // Shared render context for every layout-tree region (landscape top-right / bottom-right /
        // bottom-left and the portrait bottom row).
        val regionContext =
          PlayerButtonContext(
            chapters = chapters,
            currentChapter = currentChapter,
            isSpeedNonOne = isSpeedNonOne,
            currentZoom = videoZoom,
            aspect = aspect,
            mediaTitle = mediaTitle,
            hideBackground = hideBackground,
            decoder = decoder,
            playbackSpeed = playbackSpeed ?: 1f,
            onBackPress = onBackPress,
            onOpenSheet = onOpenSheet,
            onOpenPanel = onOpenPanel,
            viewModel = viewModel,
            activity = activity,
          )

        AnimatedVisibility(
          visible = controlsShown && !areControlsLocked,
          enter =
          if (!reduceMotion) {
            slideInHorizontally(playerControlsEnterAnimationSpec()) { it } +
                fadeIn(playerControlsEnterAnimationSpec())
          } else {
              fadeIn(playerControlsEnterAnimationSpec())
          },
          exit =
            if (!reduceMotion) {
              slideOutHorizontally(playerControlsExitAnimationSpec()) { it } +
                fadeOut(playerControlsExitAnimationSpec())
            } else {
              fadeOut(playerControlsExitAnimationSpec())
            },
          modifier =
            Modifier
              .then(
                if (showSystemStatusBar) {
                  Modifier.windowInsetsPadding(WindowInsets.statusBars)
                } else {
                  Modifier
                }
              )
              .then(
                if (showSystemNavigationBar) {
                  val navBarPadding = WindowInsets.navigationBars.asPaddingValues()
                  Modifier.padding(
                    start = navBarPadding.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                    end = navBarPadding.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                    bottom = 0.dp
                  )
                } else {
                  Modifier
                }
              )
              .constrainAs(topRightControls) {
                top.linkTo(parent.top, if (isPortrait) spacing.extraLarge else spacing.small)
                end.linkTo(parent.end, spacing.large)
              },
        ) {
          if (isPortrait) {
            TopRightPlayerControlsPortrait(
              onOpenSheet = onOpenSheet,
              onOpenPanel = onOpenPanel,
            )
          } else {
            LandscapeControlsRegion(
              region = LayoutRegion.TOP_RIGHT,
              nodes = playerLayout[LayoutRegion.TOP_RIGHT].nodes,
              context = regionContext,
            )
          }
        }

        AnimatedVisibility(
          visible = controlsShown && !areControlsLocked && !areSlidersShown,
          enter =
            if (!reduceMotion) {
              slideInHorizontally(playerControlsEnterAnimationSpec()) { it } +
                fadeIn(playerControlsEnterAnimationSpec())
            } else {
              fadeIn(playerControlsEnterAnimationSpec())
            },
          exit =
            if (!reduceMotion) {
              slideOutHorizontally(playerControlsExitAnimationSpec()) { it } +
                fadeOut(playerControlsExitAnimationSpec())
            } else {
              fadeOut(playerControlsExitAnimationSpec())
            },
          modifier =
            Modifier
              .then(
                if (showSystemNavigationBar) {
                  val navBarPadding = WindowInsets.navigationBars.asPaddingValues()
                  Modifier.padding(
                    start = navBarPadding.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                    end = navBarPadding.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                    bottom = if (bottomControlsBelowSeekbar) navBarPadding.calculateBottomPadding() else 0.dp
                  )
                } else {
                  Modifier
                }
              )
              .constrainAs(bottomRightControls) {
                if (isPortrait) {
                  if (bottomControlsBelowSeekbar) {
                    if (isPlaybackControlsAtBottom) {
                      bottom.linkTo(playerPauseButton.top, spacing.smaller)
                    } else {
                      bottom.linkTo(parent.bottom, spacing.large) // Space from screen bottom
                    }
                  } else {
                    if (isPlaybackControlsAtBottom) {
                      bottom.linkTo(playerPauseButton.top, spacing.smaller)
                    } else {
                      bottom.linkTo(seekbar.top, spacing.smaller) // Tight gap to seekbar
                    }
                  }
                  start.linkTo(parent.start, spacing.medium)
                  end.linkTo(parent.end, spacing.medium)
                  width = Dimension.fillToConstraints
                } else {
                  if (bottomControlsBelowSeekbar) {
                    bottom.linkTo(parent.bottom, spacing.medium)
                  } else {
                    bottom.linkTo(seekbar.top, spacing.small)
                  }
                  if (isPlaybackControlsAtBottom) {
                    start.linkTo(playerPauseButton.end, spacing.small)
                    horizontalBias = 1f
                  }
                  end.linkTo(parent.end, spacing.medium)
                }
              },
        ) {
          if (isPortrait) {
            BottomPlayerControlsPortrait(
              nodes = portraitNodes,
              context = regionContext,
              bottomPadding = if (bottomControlsBelowSeekbar && !isPlaybackControlsAtBottom) spacing.medium else 0.dp,
            )
          } else {
            LandscapeControlsRegion(
              region = LayoutRegion.BOTTOM_RIGHT,
              nodes = playerLayout[LayoutRegion.BOTTOM_RIGHT].nodes,
              context = regionContext,
            )
          }
        }

        AnimatedVisibility(
          visible = controlsShown && !areControlsLocked && !isPortrait && !areSlidersShown,
          enter =
            if (!reduceMotion) {
              slideInHorizontally(playerControlsEnterAnimationSpec()) { -it } +
                fadeIn(playerControlsEnterAnimationSpec())
            } else {
              fadeIn(playerControlsEnterAnimationSpec())
            },
          exit =
            if (!reduceMotion) {
              slideOutHorizontally(playerControlsExitAnimationSpec()) { -it } +
                fadeOut(playerControlsExitAnimationSpec())
            } else {
              fadeOut(playerControlsExitAnimationSpec())
            },
          modifier =
            Modifier
              .then(
                if (showSystemNavigationBar) {
                  val navBarPadding = WindowInsets.navigationBars.asPaddingValues()
                  Modifier.padding(
                    start = navBarPadding.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                    end = navBarPadding.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
                    bottom = if (bottomControlsBelowSeekbar) navBarPadding.calculateBottomPadding() else 0.dp
                  )
                } else {
                  Modifier
                }
              )
              .constrainAs(bottomLeftControls) {
                if (bottomControlsBelowSeekbar) {
                  // Bottom controls at very bottom - more margin for navigation bar
                  bottom.linkTo(parent.bottom, spacing.medium)
                } else {
                  // Bottom controls above seekbar
                  bottom.linkTo(seekbar.top, spacing.small)
                }
                start.linkTo(parent.start, spacing.medium)
                width = Dimension.fillToConstraints
                if (isPlaybackControlsAtBottom) {
                  end.linkTo(playerPauseButton.start, spacing.small)
                } else {
                  end.linkTo(bottomRightControls.start, spacing.small)
                }
              },
        ) {
          LandscapeControlsRegion(
            region = LayoutRegion.BOTTOM_LEFT,
            nodes = playerLayout[LayoutRegion.BOTTOM_LEFT].nodes,
            context = regionContext,
          )
        }

        AnimatedVisibility(
          visible = currentPlayerUpdate is PlayerUpdates.SpeedLockHint,
          enter = fadeIn(playerControlsEnterAnimationSpec()),
          exit = fadeOut(playerControlsExitAnimationSpec()),
          modifier = Modifier.constrainAs(playerLockHint) {
            bottom.linkTo(parent.bottom, if (isPortrait) 64.dp else 32.dp)
            linkTo(parent.start, parent.end)
          }
        ) {
          if (currentPlayerUpdate is PlayerUpdates.SpeedLockHint) {
            val update = currentPlayerUpdate as PlayerUpdates.SpeedLockHint
            LockHint(text = if (update.isLocked) "Speed Locked" else "Swipe up to lock")
          }
        }

        AnimatedVisibility(
          visible = isABLoopExpanded,
          enter = fadeIn(tween(200)) + slideInHorizontally(initialOffsetX = { it }),
          exit = fadeOut(tween(200)) + slideOutHorizontally(targetOffsetX = { it }),
          modifier = Modifier.constrainAs(floatingABLoop) {
            end.linkTo(parent.end, spacing.extraLarge)
            top.linkTo(parent.top)
            bottom.linkTo(parent.bottom)
            verticalBias = abLoopVerticalBias
          }
            .offset(y = (-16).dp)
        ) {
          val itemShape = RoundedCornerShape(14.dp)
          val buttonSize = 38.dp
          ControlsGroup(
            shape = RoundedCornerShape(16.dp),
          ) {
            Surface(
              shape = itemShape,
              color = if (abLoopA != null) MaterialTheme.colorScheme.tertiaryContainer else Color.Transparent,
              modifier = Modifier
                .height(buttonSize)
                .widthIn(min = buttonSize)
                .clip(itemShape)
                .clickable(onClick = { viewModel.setLoopA() }),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Text(
                  text = if (abLoopA != null) viewModel.formatTimestamp(abLoopA!!) else "A",
                  style = MaterialTheme.typography.labelLarge,
                  color = if (abLoopA != null) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface,
                  modifier = Modifier.padding(horizontal = if (abLoopA != null) 8.dp else 0.dp),
                )
              }
            }

            Surface(
              shape = itemShape,
              color = Color.Transparent,
              modifier = Modifier
                .size(buttonSize)
                .clip(itemShape)
                .clickable(onClick = {
                  viewModel.clearABLoop()
                  viewModel.toggleABLoopExpanded()
                }),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = Icons.Default.Close,
                  contentDescription = "Clear Loop",
                  tint = MaterialTheme.colorScheme.onSurface,
                  modifier = Modifier.size(16.dp),
                )
              }
            }

            Surface(
              shape = itemShape,
              color = if (abLoopB != null) MaterialTheme.colorScheme.tertiaryContainer else Color.Transparent,
              modifier = Modifier
                .height(buttonSize)
                .widthIn(min = buttonSize)
                .clip(itemShape)
                .clickable(onClick = { viewModel.setLoopB() }),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Text(
                  text = if (abLoopB != null) viewModel.formatTimestamp(abLoopB!!) else "B",
                  style = MaterialTheme.typography.labelLarge,
                  color = if (abLoopB != null) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface,
                  modifier = Modifier.padding(horizontal = if (abLoopB != null) 8.dp else 0.dp),
                )
              }
            }

            val context = LocalContext.current
            val canCut = abLoopA != null && abLoopB != null
            Surface(
              shape = itemShape,
              color = if (canCut) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
              modifier = Modifier
                .size(buttonSize)
                .clip(itemShape)
                .clickable(onClick = {
                  if (canCut) {
                    onOpenSheet(Sheets.ClipExport)
                  } else {
                    android.widget.Toast.makeText(context, context.getString(R.string.ab_loop_set_both_points), android.widget.Toast.LENGTH_SHORT).show()
                  }
                }),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = Icons.Default.ContentCut,
                  contentDescription = stringResource(R.string.ab_loop_cut_clip),
                  tint = if (canCut) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                  modifier = Modifier.size(16.dp),
                )
              }
            }
          }
        }

        AnimatedVisibility(
          visible = isFrameNavigationExpanded,
          enter = fadeIn(tween(200)) + slideInHorizontally(initialOffsetX = { it }),
          exit = fadeOut(tween(200)) + slideOutHorizontally(targetOffsetX = { it }),
          modifier = Modifier
            .constrainAs(floatingFrameNav) {
              end.linkTo(parent.end, spacing.extraLarge)
              top.linkTo(parent.top)
              bottom.linkTo(parent.bottom)
              verticalBias = abLoopVerticalBias
            }
            .offset(y = frameNavYOffset)
        ) {
          val itemShape = RoundedCornerShape(14.dp)
          val buttonSize = 38.dp
          val context = LocalContext.current
          ControlsGroup(
            shape = RoundedCornerShape(16.dp),
          ) {
            // Previous frame button
            Surface(
              shape = itemShape,
              color = Color.Transparent,
              modifier = Modifier
                .size(buttonSize)
                .clip(itemShape)
                .clickable(onClick = {
                  viewModel.frameStepBackward()
                }),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = Icons.Default.FastRewind,
                  contentDescription = "Previous Frame",
                  tint = MaterialTheme.colorScheme.onSurface,
                  modifier = Modifier.size(24.dp),
                )
              }
            }

            // Camera / Loading button
            if (isSnapshotLoading) {
              Surface(
                shape = itemShape,
                color = Color.Transparent,
                modifier = Modifier.size(buttonSize),
              ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                  CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSurface,
                  )
                }
              }
            } else {
              @OptIn(ExperimentalFoundationApi::class)
              Surface(
                shape = itemShape,
                color = Color.Transparent,
                modifier = Modifier
                  .size(buttonSize)
                  .clip(itemShape)
                  .combinedClickable(
                    onClick = {
                      viewModel.takeSnapshot(context)
                    },
                    onLongClick = { onOpenSheet(Sheets.FrameNavigation) },
                  ),
              ) {
                Box(contentAlignment = Alignment.Center) {
                  Icon(
                    imageVector = Icons.Default.CameraAlt,
                    contentDescription = "Take Screenshot",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(24.dp),
                  )
                }
              }
            }

            // Next frame button
            Surface(
              shape = itemShape,
              color = Color.Transparent,
              modifier = Modifier
                .size(buttonSize)
                .clip(itemShape)
                .clickable(onClick = {
                  viewModel.frameStepForward()
                }),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = Icons.Default.FastForward,
                  contentDescription = "Next Frame",
                  tint = MaterialTheme.colorScheme.onSurface,
                  modifier = Modifier.size(24.dp),
                )
              }
            }

            // Close button
            Surface(
              shape = itemShape,
              color = Color.Transparent,
              modifier = Modifier
                .size(buttonSize)
                .clip(itemShape)
                .clickable(onClick = {
                  viewModel.toggleFrameNavigationExpanded()
                }),
            ) {
              Box(contentAlignment = Alignment.Center) {
                Icon(
                  imageVector = Icons.Default.Close,
                  contentDescription = "Close Frame Nav",
                  tint = MaterialTheme.colorScheme.onSurface,
                  modifier = Modifier.size(16.dp),
                )
              }
            }
          }
        }
      }
      }
     }
    }

    val sheetShown by viewModel.sheetShown.collectAsState()
    val currentStopLineup by viewModel.currentStopLineup.collectAsState()
    val subtitles by viewModel.subtitleTracks.collectAsState(persistentListOf())
    val audioTracks by viewModel.audioTracks.collectAsState(persistentListOf())
    val alternateAudio by viewModel.availableAlternateAudio.collectAsState(persistentListOf())
    val sleepTimerTimeRemaining by viewModel.remainingTime.collectAsState()
    val speedPresets by playerPreferences.speedPresets.collectAsState()
    val speedCyclePresets by playerPreferences.speedCyclePresets.collectAsState()

    PlayerSheets(
      viewModel = viewModel,
      sheetShown = sheetShown,
      subtitles = subtitles.toImmutableList(),
      onAddSubtitle = viewModel::addSubtitle,
      onToggleSubtitle = viewModel::toggleSubtitle,
      isSubtitleSelected = viewModel::isSubtitleSelected,
      onRemoveSubtitle = viewModel::removeSubtitle,
      audioTracks = audioTracks.toImmutableList(),
      onAddAudio = viewModel::addAudio,
      onSelectAudio = {
        viewModel.selectAudioTrack(it.id, it.title, it.lang)
      },
      alternateAudio = alternateAudio.toImmutableList(),
      onSelectAlternateAudio = viewModel::selectAlternateAudio,
      chapter = chapters.getOrNull(currentChapter ?: 0),
      chapters = chapters.toImmutableList(),
      currentChapterIndex = currentChapter ?: 0,
      onSeekToChapter = { chapterIndex ->
        hideControlsAfterSheetDismiss = true
        viewModel.seekToChapter(chapterIndex)
      },
      activeStop = currentStopLineup.active,
      onAddBookmarkHere = { viewModel.addBookmark() },
      onSeekToBookmark = viewModel::seekToBookmark,
      onRenameBookmark = viewModel::renameBookmark,
      onDeleteBookmark = viewModel::deleteBookmark,
      decoder = decoder,
      onUpdateDecoder = { MPVLib.setPropertyString("hwdec", it.value) },
      speed = playbackSpeed ?: playerPreferences.defaultSpeed.get(),
      onSpeedChange = { MPVLib.setPropertyFloat("speed", it.toFixed(2)) },
      onMakeDefaultSpeed = { playerPreferences.defaultSpeed.set(it.toFixed(2)) },
      onAddSpeedPreset = { targetSpeed ->
        val formatted = targetSpeed.toFixed(2).toString()
        val current = playerPreferences.speedPresets.get()
        if (current.none { (it.toFloatOrNull() ?: -1f).let { f -> kotlin.math.abs(f - targetSpeed) < 0.01f } }) {
          playerPreferences.speedPresets.set(current + formatted)
        }
        val currentCycle = playerPreferences.speedCyclePresets.get()
        if (currentCycle.none { (it.toFloatOrNull() ?: -1f).let { f -> kotlin.math.abs(f - targetSpeed) < 0.01f } }) {
          playerPreferences.speedCyclePresets.set(currentCycle + formatted)
        }
      },
      onRemoveSpeedPreset = { targetSpeed ->
        val current = playerPreferences.speedPresets.get()
        playerPreferences.speedPresets.set(
          current.filterNot {
            val f = it.toFloatOrNull() ?: return@filterNot false
            kotlin.math.abs(f - targetSpeed) < 0.01f
          }.toSet()
        )
        val currentCycle = playerPreferences.speedCyclePresets.get()
        playerPreferences.speedCyclePresets.set(
          currentCycle.filterNot {
            val f = it.toFloatOrNull() ?: return@filterNot false
            kotlin.math.abs(f - targetSpeed) < 0.01f
          }.toSet()
        )
      },
      onToggleSpeedCyclePreset = { targetSpeed ->
        val currentCycle = playerPreferences.speedCyclePresets.get()
        val isAlreadyInCycle = currentCycle.any {
          val f = it.toFloatOrNull() ?: return@any false
          kotlin.math.abs(f - targetSpeed) < 0.01f
        }
        if (isAlreadyInCycle) {
          if (currentCycle.size > 1) {
            playerPreferences.speedCyclePresets.set(
              currentCycle.filterNot {
                val f = it.toFloatOrNull() ?: return@filterNot false
                kotlin.math.abs(f - targetSpeed) < 0.01f
              }.toSet()
            )
          }
        } else {
          val formatted = targetSpeed.toFixed(2).toString()
          playerPreferences.speedCyclePresets.set(currentCycle + formatted)
        }
      },
      onResetSpeedPresets = {
        playerPreferences.speedPresets.delete()
        playerPreferences.speedCyclePresets.delete()
      },
      speedPresets = speedPresets.mapNotNull { it.toFloatOrNull() }.sorted(),
      speedCyclePresets = speedCyclePresets.mapNotNull { it.toFloatOrNull() }.sorted(),
      onResetDefaultSpeed = {
        MPVLib.setPropertyFloat("speed", playerPreferences.defaultSpeed.deleteAndGet().toFixed(2))
      },
      sleepTimerTimeRemaining = sleepTimerTimeRemaining,
      onStartSleepTimer = viewModel::startTimer,
      onOpenPanel = onOpenPanel,
      onShowSheet = onOpenSheet,
      onDismissRequest = { onOpenSheet(Sheets.None) },
    )

    val panel by viewModel.panelShown.collectAsState()
    PlayerPanels(
      panelShown = panel,
      onDismissRequest = { onOpenPanel(Panels.None) },
    )

    if (isEditingLayout) {
      val configurationForEditor = LocalConfiguration.current
      val editorIsPortrait =
        configurationForEditor.orientation == ORIENTATION_PORTRAIT
      val editorAspect by viewModel.videoAspect.collectAsState()
      val editorZoom by viewModel.videoZoom.collectAsState()
      val editorActivity = LocalActivity.current as PlayerActivity
      LayoutEditorHost(
        viewModel = viewModel,
        appearancePreferences = appearancePreferences,
        gradientOpacity = playerGradientOpacity,
        snapshot =
          LayoutEditorSnapshot(
            layout = playerLayout,
            isPortrait = editorIsPortrait,
            viewModel = viewModel,
            mediaTitle = mediaTitle,
            buttonContext =
              PlayerButtonContext(
                chapters = chapters,
                currentChapter = currentChapter,
                isSpeedNonOne = isSpeedNonOne,
                currentZoom = editorZoom,
                aspect = editorAspect,
                mediaTitle = mediaTitle,
                hideBackground = hideBackground,
                decoder = decoder,
                playbackSpeed = playbackSpeed ?: 1f,
                onBackPress = onBackPress,
                onOpenSheet = onOpenSheet,
                onOpenPanel = onOpenPanel,
                viewModel = viewModel,
                activity = editorActivity,
              ),
          ),
      )
    }

    val resumePrompt by viewModel.resumePrompt.collectAsState()
    resumePrompt?.let { promptData ->
      ResumePlaybackPromptDialog(
        promptData = promptData,
        onConfirmResume = { pos -> viewModel.confirmResume(pos) },
        onRestart = { viewModel.restartFromBeginning() },
        onDismiss = { viewModel.dismissResumePrompt() },
      )
    }
  }
}

