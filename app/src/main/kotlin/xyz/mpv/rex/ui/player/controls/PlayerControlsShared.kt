package xyz.mpv.rex.ui.player.controls

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Camera
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOn
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.ShuffleOn
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.filled.HeadsetOff
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.outlined.BlurOn
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.ui.draw.rotate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface as M3Surface
import xyz.mpv.rex.ui.player.controls.components.glassSurface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.preferences.surfaceColors
import xyz.mpv.rex.preferences.preference.collectAsState
import `is`.xyz.mpv.MPVLib
import xyz.mpv.rex.ui.player.Panels
import xyz.mpv.rex.ui.player.PlayerActivity
import xyz.mpv.rex.ui.player.PlayerViewModel
import xyz.mpv.rex.ui.player.Sheets
import xyz.mpv.rex.ui.player.VideoAspect
import xyz.mpv.rex.ui.player.controls.components.sheets.toFixed
import xyz.mpv.rex.ui.player.controls.components.sheets.ChapterSheetItem
import xyz.mpv.rex.ui.player.controls.components.ControlsButton
import xyz.mpv.rex.ui.player.controls.components.CurrentChapter
import xyz.mpv.rex.ui.theme.controlColor
import xyz.mpv.rex.ui.theme.spacing
import dev.vivvvek.seeker.Segment

@Composable
fun RenderPlayerButton(
  button: PlayerButton,
  chapters: List<Segment>,
  currentChapter: Int?,
  isPortrait: Boolean,
  isSpeedNonOne: Boolean,
  currentZoom: Float,
  aspect: VideoAspect,
  mediaTitle: String?,
  hideBackground: Boolean,
  decoder: xyz.mpv.rex.ui.player.Decoder,
  playbackSpeed: Float,
  onBackPress: () -> Unit,
  onOpenSheet: (Sheets) -> Unit,
  onOpenPanel: (Panels) -> Unit,
  viewModel: PlayerViewModel,
  activity: PlayerActivity,
  buttonSize: Dp = 40.dp,
  isMoreSheet: Boolean = false,
  interactive: Boolean = true,
  isPlaybackControlsAtBottom: Boolean = false,
  isSkippingSilence: Boolean = false,
) {
  val appearancePreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.AppearancePreferences>()
  val gesturePreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.GesturePreferences>()
  val doubleTapChapterToSkip by gesturePreferences.doubleTapChapterToSkip.collectAsState()
  val matchTheme by appearancePreferences.matchPlayerControlsToTheme.collectAsState()
  val enableGlass by appearancePreferences.enableGlassPlayerControls.collectAsState()
  val style = xyz.mpv.rex.preferences.LocalControlStyle.current
  val inDock = xyz.mpv.rex.ui.player.controls.components.LocalInControlsDock.current
  // Same radius as capsules so a standalone button is as round as a grouped one (see ControlsButton).
  val itemShape = style.shape

  // More-sheet chips sit on an opaque sheet, so they keep a background unless the user hid it.
  val resolved = style.surfaceColors(inDock = inDock, useGlass = enableGlass, matchTheme = matchTheme)
  val surfaceColor = resolved.surface
  val contentColor = resolved.content
  val borderColor = resolved.border
  val hideBackground = !style.showBackground

  val activeBorderAlpha = if (style.showBorder) style.borderOpacity else 0f
  val activeSurfaceColor = when {
    !style.showBackground -> Color.Transparent
    enableGlass -> Color.White.copy(alpha = 0.20f * style.backgroundOpacity)
    matchTheme -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f * style.backgroundOpacity)
    else -> MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.90f * style.backgroundOpacity)
  }

  val activeContentColor = when {
    enableGlass -> Color.White
    matchTheme -> {
      if (!style.showBackground) MaterialTheme.colorScheme.secondary
      else MaterialTheme.colorScheme.onSecondaryContainer
    }
    else -> MaterialTheme.colorScheme.primary
  }

  val activeBorderColor = when {
    !style.showBackground || activeBorderAlpha <= 0f -> null
    enableGlass -> BorderStroke(1.dp, Color.White.copy(alpha = 0.35f * activeBorderAlpha))
    matchTheme -> BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f * activeBorderAlpha))
    else -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f * activeBorderAlpha))
  }

  val clickEvent = LocalPlayerButtonsClickEvent.current
  when (button) {
    PlayerButton.BACK_ARROW -> {
      ControlsButton(
        icon = Icons.AutoMirrored.Default.ArrowBack,
        onClick = onBackPress,
        enabled = interactive,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.VIDEO_TITLE -> {
      val playlistModeEnabled = viewModel.hasPlaylistSupport()

      // Long-press on the title opens that file's own info. It is the one thing you cannot reach
      // from the playlist sheet, which is why it lives on the title rather than another button.
      val openMediaInfo: (() -> Unit)? =
        if (interactive) {
          {
            clickEvent()
            onOpenSheet(Sheets.MediaInfo)
          }
        } else {
          null
        }

      val titleInteractionSource = remember { MutableInteractionSource() }

      if (inDock) {
        Box(
          modifier =
            Modifier
              .height(buttonSize)
              .clip(itemShape)
              .then(
                if (interactive) {
                  Modifier.combinedClickable(
                    interactionSource = titleInteractionSource,
                    indication = ripple(
                      bounded = true,
                    ),
                    enabled = playlistModeEnabled,
                    onClick = {
                      clickEvent()
                      onOpenSheet(Sheets.Playlist)
                    },
                    onLongClick = openMediaInfo,
                  )
                } else {
                  Modifier
                }
              )
              .padding(horizontal = 8.dp),
          contentAlignment = Alignment.CenterStart,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              mediaTitle ?: "",
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.weight(1f, fill = false),
            )
            viewModel.getPlaylistInfo()?.let { playlistInfo ->
              Text(
                stringResource(R.string.playlist_separator, playlistInfo),
                maxLines = 1,
                overflow = TextOverflow.Visible,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor.copy(alpha = 0.75f),
              )
            }
          }
        }
      } else {
        Surface(
          shape = itemShape,
          color = surfaceColor,
          contentColor = contentColor,
          tonalElevation = 0.dp,
          shadowElevation = 0.dp,
          border = borderColor,
          modifier =
            Modifier
              .height(buttonSize)
              .clip(itemShape)
              .then(
                if (interactive) {
                  Modifier.combinedClickable(
                    interactionSource = titleInteractionSource,
                    indication = ripple(
                      bounded = true,
                    ),
                    enabled = playlistModeEnabled,
                    onClick = {
                      clickEvent()
                      onOpenSheet(Sheets.Playlist)
                    },
                    onLongClick = openMediaInfo,
                  )
                } else {
                  Modifier
                }
              ),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
              Modifier
                .padding(
                  horizontal = MaterialTheme.spacing.smaller,
                  vertical = MaterialTheme.spacing.smaller,
                ),
          ) {
            Text(
              mediaTitle ?: "",
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.weight(1f, fill = false),
            )
            viewModel.getPlaylistInfo()?.let { playlistInfo ->
              Text(
                stringResource(R.string.playlist_separator, playlistInfo),
                maxLines = 1,
                overflow = TextOverflow.Visible,
                style = MaterialTheme.typography.bodySmall,
              )
            }
          }
        }
      }
    }

    PlayerButton.BOOKMARKS_CHAPTERS -> {
      // Always available: bookmarks can be created even when the file has no embedded chapters,
      // so this is the entry point that makes "Add bookmark here" reachable.
      // Double-tap skips to the next stop, whether that is a chapter or a manual bookmark.
      val onNextChapter: (() -> Unit)? =
        if (doubleTapChapterToSkip) {
          {
            clickEvent()
            viewModel.seekToNextStop()
          }
        } else null
      // Long-press adds a bookmark at the current position (same affordance as a pin button).
      val onAddBookmarkHere: (() -> Unit) = {
        clickEvent()
        viewModel.addBookmark()
      }
      // Title follows the same merged timeline as the sheet, so a bookmark in range wins
      // over the chapter that merely contains it. Comes from the view model so a jump shows its
      // target immediately, before mpv re-publishes chapter/time-pos.
      val currentStopTitle = viewModel.currentStopLineup.collectAsState().value.active?.let { item ->
        when (item) {
          is ChapterSheetItem.BookmarkItem -> item.bookmark.title
          is ChapterSheetItem.ChapterItem -> item.chapter.name
        }
      }
      if (isMoreSheet) {
        Surface(
          shape = itemShape,
          color = surfaceColor,
          contentColor = contentColor,
          border = borderColor,
          modifier = Modifier
            .height(buttonSize)
            .clip(itemShape)
            .combinedClickable(
              onClick = {
                clickEvent()
                onOpenSheet(Sheets.Chapters)
              },
              onDoubleClick = onNextChapter,
              onLongClick = onAddBookmarkHere,
            )
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
            modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
          ) {
            Icon(
              imageVector = Icons.Default.Bookmarks,
              contentDescription = null,
              modifier = Modifier.size(24.dp)
            )
            Text(
              text = currentStopTitle ?: stringResource(R.string.bookmarks),
              style = MaterialTheme.typography.bodyMedium,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.widthIn(max = 200.dp)
            )
          }
        }
      } else {
        ControlsButton(
          Icons.Default.Bookmarks,
          onClick = { onOpenSheet(Sheets.Chapters) },
          onDoubleClick = onNextChapter,
          onLongClick = onAddBookmarkHere,
          enabled = interactive,
          modifier = Modifier.size(buttonSize),
        )
      }
    }

    PlayerButton.PLAYBACK_SPEED -> {
      val playerPreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.PlayerPreferences>()
      val speedCyclePresetsSet by playerPreferences.speedCyclePresets.collectAsState()
      val sortedCyclePresets = remember(speedCyclePresetsSet) {
        speedCyclePresetsSet.mapNotNull { it.toFloatOrNull() }.sorted().ifEmpty { listOf(1.0f) }
      }

      val cycleSpeed = {
        val currentIndex = sortedCyclePresets.indexOfFirst { kotlin.math.abs(it - playbackSpeed) < 0.01f }
        val nextSpeed = if (currentIndex != -1) {
          sortedCyclePresets[(currentIndex + 1) % sortedCyclePresets.size]
        } else {
          sortedCyclePresets.firstOrNull { it > playbackSpeed + 0.01f } ?: sortedCyclePresets.first()
        }
        viewModel.setBaseSpeed(nextSpeed.toFixed(2))
      }

      val isHighlighted = isSpeedNonOne || isSkippingSilence
      val showText = isSpeedNonOne || isMoreSheet

      @OptIn(ExperimentalFoundationApi::class)
      Surface(
        shape = itemShape,
        color = if (isHighlighted) activeSurfaceColor else surfaceColor,
        contentColor = if (isHighlighted && !hideBackground) activeContentColor else contentColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = if (isHighlighted) activeBorderColor else borderColor,
        modifier = Modifier
          .height(buttonSize)
          .animateContentSize()
          .clip(itemShape)
          .then(
            if (interactive) {
              Modifier.combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true),
                onClick = {
                  clickEvent()
                  cycleSpeed()
                },
                onLongClick = {
                  clickEvent()
                  onOpenSheet(Sheets.PlaybackSpeed)
                },
              )
            } else {
              Modifier
            }
          ),
      ) {
        Box(contentAlignment = Alignment.Center) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
          modifier = Modifier.padding(
            horizontal = MaterialTheme.spacing.smaller,
            vertical = MaterialTheme.spacing.smaller,
          ),
        ) {
          Icon(
            imageVector = Icons.Default.Speed,
            contentDescription = stringResource(R.string.playback_speed),
            tint = if (isHighlighted && !hideBackground) activeContentColor else contentColor,
            modifier = Modifier.size(24.dp),
          )
          AnimatedVisibility(
            visible = showText,
            enter = fadeIn() + expandHorizontally(),
            exit = fadeOut() + shrinkHorizontally()
          ) {
            Text(
              text = String.format("%.2fx", playbackSpeed),
              maxLines = 1,
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.padding(start = 4.dp),
            )
          }
          AnimatedVisibility(
            visible = isSkippingSilence,
            enter = fadeIn() + expandHorizontally(),
            exit = fadeOut() + shrinkHorizontally(),
          ) {
            Box(
              modifier = Modifier
                .padding(start = 5.dp)
                .size(6.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            )
          }
        }
        if (hideBackground && isHighlighted) {
          Box(
            modifier = Modifier
              .align(Alignment.BottomCenter)
              .padding(bottom = 3.dp)
              .size(width = 12.dp, height = 2.dp)
              .clip(androidx.compose.foundation.shape.CircleShape)
              .background(if (isSkippingSilence) MaterialTheme.colorScheme.primary else contentColor),
          )
        }
        }
      }
    }

    PlayerButton.DECODER -> {
      Surface(
        shape = itemShape,
        color = surfaceColor,
        contentColor = contentColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = borderColor,
        modifier = Modifier
          .height(buttonSize)
          .clip(itemShape)
          .then(
            if (interactive) {
              Modifier.clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true),
                onClick = {
                  clickEvent()
                  onOpenSheet(Sheets.Decoders)
                },
              )
            } else {
              Modifier
            }
          ),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier =
            Modifier
              .padding(
                horizontal = MaterialTheme.spacing.small,
                vertical = MaterialTheme.spacing.smaller,
              ),
        ) {
          if (isMoreSheet) {
            Icon(
              imageVector = Icons.Outlined.Memory,
              contentDescription = null,
              modifier = Modifier.size(24.dp).padding(end = 6.dp)
            )
          }
          Text(
            text = decoder.title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }
    }

    PlayerButton.SCREEN_ROTATION -> {
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable { viewModel.cycleScreenRotations() }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Default.ScreenRotation,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = stringResource(R.string.screen_rotation),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            icon = Icons.Default.ScreenRotation,
            onClick = viewModel::cycleScreenRotations,
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.FRAME_NAVIGATION -> {
      val isExpanded by viewModel.isFrameNavigationExpanded.collectAsState()
      val isActive = isExpanded

      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = if (isActive) activeSurfaceColor else surfaceColor,
            contentColor = if (isActive) activeContentColor else contentColor,
            border = if (isActive) activeBorderColor else borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable {
                viewModel.toggleFrameNavigationExpanded()
                onOpenSheet(Sheets.None)
              }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Default.Camera,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = stringResource(R.string.frame_nav),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
        ControlsButton(
          icon = Icons.Default.Camera,
          onClick = viewModel::toggleFrameNavigationExpanded,
          isActive = isActive,
          enabled = interactive,
          modifier = Modifier.size(buttonSize),
        )
      }
    }

    PlayerButton.PICTURE_IN_PICTURE -> {
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable { activity.enterPipModeHidingOverlay() }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Default.PictureInPictureAlt,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = stringResource(R.string.pip),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            Icons.Default.PictureInPictureAlt,
            onClick = { activity.enterPipModeHidingOverlay() },
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.ASPECT_RATIO -> {
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable {
                  when (aspect) {
                    VideoAspect.Fit -> viewModel.changeVideoAspect(VideoAspect.Stretch)
                    VideoAspect.Stretch -> viewModel.changeVideoAspect(VideoAspect.Crop)
                    VideoAspect.Crop -> viewModel.changeVideoAspect(VideoAspect.Fit)
                  }
              }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = when (aspect) {
                    VideoAspect.Fit -> Icons.Default.AspectRatio
                    VideoAspect.Stretch -> Icons.Default.ZoomOutMap
                    VideoAspect.Crop -> Icons.Default.FitScreen
                },
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = aspect.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            icon =
              when (aspect) {
                VideoAspect.Fit -> Icons.Default.AspectRatio
                VideoAspect.Stretch -> Icons.Default.ZoomOutMap
                VideoAspect.Crop -> Icons.Default.FitScreen
              },
            onClick = {
              when (aspect) {
                VideoAspect.Fit -> viewModel.changeVideoAspect(VideoAspect.Stretch)
                VideoAspect.Stretch -> viewModel.changeVideoAspect(VideoAspect.Crop)
                VideoAspect.Crop -> viewModel.changeVideoAspect(VideoAspect.Fit)
              }
            },
            onLongClick = { onOpenSheet(Sheets.AspectRatios) },
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.VIDEO_ZOOM -> {
      val isZoomed = kotlin.math.abs(currentZoom) >= 0.005f
      if (isZoomed || isMoreSheet) {
        @OptIn(ExperimentalFoundationApi::class)
        Surface(
          shape = itemShape,
          color = if (isZoomed) activeSurfaceColor else surfaceColor,
          contentColor = if (isZoomed && !hideBackground) activeContentColor else contentColor,
          tonalElevation = 0.dp,
          shadowElevation = 0.dp,
          border = if (isZoomed) activeBorderColor else borderColor,
          modifier = Modifier
            .height(buttonSize)
            .animateContentSize()
            .clip(itemShape)
            .then(
              if (interactive) {
                Modifier.combinedClickable(
                  interactionSource = remember { MutableInteractionSource() },
                  indication = ripple(bounded = true),
                  onClick = {
                    clickEvent()
                    onOpenSheet(Sheets.VideoZoom)
                  },
                  onLongClick = {
                    clickEvent()
                    viewModel.setVideoZoom(0f)
                  },
                )
              } else {
                Modifier
              }
            ),
        ) {
         Box(contentAlignment = Alignment.Center) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(
              horizontal = MaterialTheme.spacing.smaller,
              vertical = MaterialTheme.spacing.smaller,
            ),
          ) {
            Icon(
              imageVector = Icons.Default.ZoomIn,
              contentDescription = stringResource(R.string.video_zoom),
              tint = if (isZoomed && !hideBackground) activeContentColor else contentColor,
              modifier = Modifier.size(24.dp),
            )
            Text(
              text = String.format("%.0f%%", currentZoom * 100),
              maxLines = 1,
              style = MaterialTheme.typography.bodyMedium,
              modifier = Modifier.padding(start = 4.dp),
            )
          }
          if (hideBackground && isZoomed) {
            Box(
              modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 3.dp)
                .size(width = 12.dp, height = 2.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(contentColor),
            )
          }
         }
        }
      } else {
        ControlsButton(
          Icons.Default.ZoomIn,
          onClick = {
            clickEvent()
            onOpenSheet(Sheets.VideoZoom)
          },
          onLongClick = { viewModel.setVideoZoom(0f) },
          enabled = interactive,
          modifier = Modifier.size(buttonSize),
        )
      }
    }

    PlayerButton.LOCK_CONTROLS -> {
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable { viewModel.lockControls() }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Default.LockOpen,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = stringResource(R.string.lock),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            Icons.Default.LockOpen,
            onClick = viewModel::lockControls,
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.AUDIO_TRACK -> {
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable { onOpenSheet(Sheets.AudioTracks) }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Default.Audiotrack,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = stringResource(R.string.audio),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            Icons.Default.Audiotrack,
            onClick = { onOpenSheet(Sheets.AudioTracks) },
            onLongClick = { onOpenPanel(Panels.AudioDelay) },
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.SUBTITLES -> {
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable { onOpenSheet(Sheets.SubtitleTracks) }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Default.Subtitles,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = stringResource(R.string.subtitles),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            Icons.Default.Subtitles,
            onClick = { onOpenSheet(Sheets.SubtitleTracks) },
            onLongClick = { onOpenPanel(Panels.SubtitleDelay) },
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.MORE_OPTIONS -> {
      if (isMoreSheet) {
          // Hide more options inside more options sheet
      } else {
          ControlsButton(
            Icons.Default.MoreVert,
            onClick = { onOpenSheet(Sheets.More) },
            onLongClick = { onOpenPanel(Panels.VideoFilters) },
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.CURRENT_CHAPTER -> {
      if (isPortrait || isMoreSheet) {
      } else {
        val currentStop = viewModel.currentStopLineup.collectAsState().value.active
        // Only rendered once there is a real stop to report. On a file with neither chapters nor
        // bookmarks a "00:00" pill would be invented chrome; the Chapters/Bookmarks button is
        // always available, so making the first bookmark never depends on this pill.
        currentStop?.let { stop ->
          CurrentChapter(
            chapter = dev.vivvvek.seeker.Segment(
              name = when (stop) {
                is ChapterSheetItem.BookmarkItem -> stop.bookmark.title
                is ChapterSheetItem.ChapterItem -> stop.chapter.name
              },
              start = stop.startSeconds,
            ),
            onClick = {
              clickEvent()
              onOpenSheet(Sheets.Chapters)
            },
            onDoubleClick = if (doubleTapChapterToSkip) {
              {
                clickEvent()
                viewModel.seekToNextStop()
              }
            } else null,
            enabled = interactive,
          )
        }
      }
    }

    PlayerButton.REPEAT_MODE -> {
      val repeatMode by viewModel.repeatMode.collectAsState()
      val icon = when (repeatMode) {
        xyz.mpv.rex.ui.player.RepeatMode.OFF -> Icons.Default.Repeat
        xyz.mpv.rex.ui.player.RepeatMode.ONE -> Icons.Default.RepeatOne
        xyz.mpv.rex.ui.player.RepeatMode.ALL -> Icons.Default.RepeatOn
      }
      val isActive = repeatMode != xyz.mpv.rex.ui.player.RepeatMode.OFF
      
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = if (isActive) activeSurfaceColor else surfaceColor,
            contentColor = if (isActive) activeContentColor else contentColor,
            border = if (isActive) activeBorderColor else borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable { viewModel.cycleRepeatMode() }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = when (repeatMode) {
                    xyz.mpv.rex.ui.player.RepeatMode.OFF -> stringResource(R.string.repeat_off)
                    xyz.mpv.rex.ui.player.RepeatMode.ONE -> stringResource(R.string.repeat_one)
                    xyz.mpv.rex.ui.player.RepeatMode.ALL -> stringResource(R.string.repeat_all)
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            icon = icon,
            onClick = viewModel::cycleRepeatMode,
            isActive = isActive,
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.CUSTOM_SKIP -> {
      val playerPreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.PlayerPreferences>()
      val customSkipDuration by playerPreferences.customSkipDuration.collectAsState()
      if (isMoreSheet) {
          @OptIn(ExperimentalFoundationApi::class)
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .combinedClickable(
                onClick = {
                  clickEvent()
                  viewModel.seekBy(customSkipDuration)
                },
                onLongClick = {
                  clickEvent()
                  onOpenSheet(Sheets.CustomSkipDuration)
                }
              )
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Default.FastForward,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = stringResource(R.string.skip_seconds, customSkipDuration),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            icon = Icons.Default.FastForward,
            onClick = { viewModel.seekBy(customSkipDuration) },
            onLongClick = {
              clickEvent()
              onOpenSheet(Sheets.CustomSkipDuration)
            },
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.SHUFFLE -> {
      // Only show shuffle button if there's a playlist (more than one video), or always in editor replica
      if (viewModel.hasPlaylistSupport() || interactive.not()) {
        val shuffleEnabled by viewModel.shuffleEnabled.collectAsState()
        
        if (isMoreSheet) {
            Surface(
              shape = itemShape,
              color = if (shuffleEnabled) activeSurfaceColor else surfaceColor,
              contentColor = if (shuffleEnabled) activeContentColor else contentColor,
              border = if (shuffleEnabled) activeBorderColor else borderColor,
              modifier = Modifier
                .height(buttonSize)
                .clip(itemShape)
                .clickable { viewModel.toggleShuffle() }
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
                modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
              ) {
                Icon(
                  imageVector = if (shuffleEnabled) Icons.Default.ShuffleOn else Icons.Default.Shuffle,
                  contentDescription = null,
                  modifier = Modifier.size(24.dp)
                )
                Text(
                  text = if (shuffleEnabled) stringResource(R.string.shuffle_on) else stringResource(R.string.shuffle_off),
                  style = MaterialTheme.typography.bodyMedium,
                  maxLines = 1,
                )
              }
            }
        } else {
            ControlsButton(
              icon = if (shuffleEnabled) Icons.Default.ShuffleOn else Icons.Default.Shuffle,
              onClick = viewModel::toggleShuffle,
              isActive = shuffleEnabled,
              enabled = interactive,
              modifier = Modifier.size(buttonSize),
            )
        }
      }
    }

    PlayerButton.MIRROR -> {
      val isMirrored by viewModel.isMirrored.collectAsState()
      
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = if (isMirrored) activeSurfaceColor else surfaceColor,
            contentColor = if (isMirrored) activeContentColor else contentColor,
            border = if (isMirrored) activeBorderColor else borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable { viewModel.toggleMirroring() }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Default.Flip,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = if (isMirrored) stringResource(R.string.mirrored) else stringResource(R.string.mirror),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            icon = Icons.Default.Flip,
            onClick = viewModel::toggleMirroring,
            isActive = isMirrored,
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.VERTICAL_FLIP -> {
      val isVerticalFlipped by viewModel.isVerticalFlipped.collectAsState()
      
      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = if (isVerticalFlipped) activeSurfaceColor else surfaceColor,
            contentColor = if (isVerticalFlipped) activeContentColor else contentColor,
            border = if (isVerticalFlipped) activeBorderColor else borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable { viewModel.toggleVerticalFlip() }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Default.Flip,
                contentDescription = null,
                modifier = Modifier.size(24.dp).rotate(90f)
              )
              Text(
                text = if (isVerticalFlipped) stringResource(R.string.flipped) else stringResource(R.string.flip_vertical),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          Surface(
            shape = itemShape,
            color = if (isVerticalFlipped) activeSurfaceColor else surfaceColor,
            contentColor = if (isVerticalFlipped && !hideBackground) activeContentColor else contentColor,
            border = if (isVerticalFlipped) activeBorderColor else borderColor,
            modifier = Modifier
              .size(buttonSize)
              .clip(itemShape)
              .then(if (interactive) Modifier.clickable(onClick = viewModel::toggleVerticalFlip) else Modifier),
          ) {
            Box(contentAlignment = Alignment.Center) {
              Icon(
                imageVector = Icons.Default.Flip,
                contentDescription = stringResource(R.string.flip_vertical_desc),
                tint = if (isVerticalFlipped && !hideBackground) activeContentColor else contentColor,
                modifier = Modifier
                  .padding(MaterialTheme.spacing.smaller)
                  .size(24.dp)
                  .rotate(90f),
              )
              if (hideBackground && isVerticalFlipped) {
                Box(
                  modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 3.dp)
                    .size(width = 12.dp, height = 2.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(contentColor),
                )
              }
            }
          }
      }
    }

    PlayerButton.AB_LOOP -> {
      val isExpanded by viewModel.isABLoopExpanded.collectAsState()
      val loopA by viewModel.abLoopA.collectAsState()
      val loopB by viewModel.abLoopB.collectAsState()
      val isActive = loopA != null || loopB != null || isExpanded

      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = if (isActive) activeSurfaceColor else surfaceColor,
            contentColor = if (isActive) activeContentColor else contentColor,
            border = if (isActive) activeBorderColor else borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable {
                viewModel.toggleABLoopExpanded()
                onOpenSheet(Sheets.None)
              }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Text(
                text = stringResource(R.string.ab_loop_short),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
              )
              Text(
                text = stringResource(R.string.loop),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
        Surface(
          shape = itemShape,
          color = if (isActive) activeSurfaceColor else surfaceColor,
          border = if (isActive) activeBorderColor else borderColor,
          modifier = Modifier
            .size(buttonSize)
            .clip(itemShape)
            .then(if (interactive) Modifier.clickable(onClick = viewModel::toggleABLoopExpanded) else Modifier),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Text(
              text = stringResource(R.string.ab_loop_short),
              style = MaterialTheme.typography.labelLarge,
              fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
              color = if (isActive && !hideBackground) activeContentColor else contentColor,
            )
            if (hideBackground && isActive) {
              Box(
                modifier = Modifier
                  .align(Alignment.BottomCenter)
                  .padding(bottom = 3.dp)
                  .size(width = 12.dp, height = 2.dp)
                  .clip(androidx.compose.foundation.shape.CircleShape)
                  .background(contentColor),
              )
            }
          }
        }
      }
    }

    PlayerButton.BACKGROUND_PLAYBACK -> {
      val audioPreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.AudioPreferences>()
      val automaticBackgroundPlayback by audioPreferences.automaticBackgroundPlayback.collectAsState()
      val icon = if (automaticBackgroundPlayback) Icons.Default.Headset else Icons.Default.HeadsetOff

      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .combinedClickable(
                onClick = { audioPreferences.automaticBackgroundPlayback.set(!automaticBackgroundPlayback) },
                onLongClick = { activity.triggerBackgroundPlayback() },
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple()
              )
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = stringResource(R.string.background_playback),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
          ControlsButton(
            icon = icon,
            onClick = { audioPreferences.automaticBackgroundPlayback.set(!automaticBackgroundPlayback) },
            onLongClick = { activity.triggerBackgroundPlayback() },
            isActive = automaticBackgroundPlayback,
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
      }
    }

    PlayerButton.AMBIENT_MODE -> {
        val isAmbientEnabled by viewModel.isAmbientEnabled.collectAsState()
        
        if (isMoreSheet) {
            Surface(
              shape = itemShape,
              color = if (isAmbientEnabled) activeSurfaceColor else surfaceColor,
              contentColor = if (isAmbientEnabled) activeContentColor else contentColor,
              border = if (isAmbientEnabled) activeBorderColor else borderColor,
              modifier = Modifier
                .height(buttonSize)
                .clip(itemShape)
                .clickable { viewModel.toggleAmbientMode() }
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
                modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
              ) {
                Icon(
                  imageVector = if (isAmbientEnabled) Icons.Filled.BlurOn else Icons.Outlined.BlurOn,
                  contentDescription = null,
                  modifier = Modifier.size(24.dp)
                )
                Text(
                  text = stringResource(R.string.ambient),
                  style = MaterialTheme.typography.bodyMedium,
                  maxLines = 1,
                )
              }
            }
        } else {
            ControlsButton(
              icon = if (isAmbientEnabled) Icons.Filled.BlurOn else Icons.Outlined.BlurOn,
              title = stringResource(R.string.ambience_mode),
              onClick = {
                clickEvent()
                viewModel.toggleAmbientMode()
              },
              isActive = isAmbientEnabled,
              enabled = interactive,
              modifier = Modifier.size(buttonSize),
            )
        }
    }

    PlayerButton.SLEEP_TIMER -> {
      val remainingTime by viewModel.remainingTime.collectAsState()
      val isActive = remainingTime > 0

      if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = if (isActive) activeSurfaceColor else surfaceColor,
            contentColor = if (isActive) activeContentColor else contentColor,
            border = if (isActive) activeBorderColor else borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable {
                onOpenSheet(Sheets.SleepTimer)
              }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = Icons.Outlined.Timer,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = if (isActive) {
                  android.text.format.DateUtils.formatElapsedTime(remainingTime.toLong())
                } else {
                  stringResource(R.string.sleep_timer)
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
      } else {
        ControlsButton(
          icon = Icons.Outlined.Timer,
          title = stringResource(R.string.sleep_timer),
          onClick = { onOpenSheet(Sheets.SleepTimer) },
          isActive = isActive,
          enabled = interactive,
          modifier = Modifier.size(buttonSize),
        )
      }
    }

    PlayerButton.VIDEO_FILTERS -> {
      if (isMoreSheet) {
        // Same chip as the rest of the More sheet; there is no live filter state to report,
        // so the chip stays inactive.
        Surface(
          shape = itemShape,
          color = surfaceColor,
          contentColor = contentColor,
          border = borderColor,
          modifier = Modifier
            .height(buttonSize)
            .clip(itemShape)
            .clickable {
              clickEvent()
              onOpenPanel(Panels.VideoFilters)
            }
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
            modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
          ) {
            Icon(
              imageVector = Icons.Outlined.Tune,
              contentDescription = null,
              modifier = Modifier.size(24.dp)
            )
            Text(
              text = stringResource(R.string.btn_label_filters),
              style = MaterialTheme.typography.bodyMedium,
              maxLines = 1,
            )
          }
        }
      } else {
        ControlsButton(
          icon = Icons.Outlined.Tune,
          title = stringResource(R.string.btn_label_filters),
          onClick = {
            clickEvent()
            onOpenPanel(Panels.VideoFilters)
          },
          isActive = false,
          enabled = interactive,
          modifier = Modifier.size(buttonSize),
        )
      }
    }

    PlayerButton.VIDEO_QUALITY -> {
      val availableQualities by viewModel.availableVideoQualities.collectAsState()
      val currentQuality by viewModel.currentVideoQuality.collectAsState()

      if (availableQualities.size > 1 || interactive.not()) {
        val label = currentQuality?.shortLabel ?: stringResource(R.string.video_quality_auto)
        Surface(
          shape = itemShape,
          color = surfaceColor,
          contentColor = contentColor,
          tonalElevation = 0.dp,
          shadowElevation = 0.dp,
          border = borderColor,
          modifier = Modifier
            .height(buttonSize)
            .clip(itemShape)
            .then(
              if (interactive) {
                Modifier.clickable(
                  interactionSource = remember { MutableInteractionSource() },
                  indication = ripple(bounded = true),
                  onClick = {
                    clickEvent()
                    onOpenSheet(Sheets.VideoQuality)
                  },
                )
              } else {
                Modifier
              }
            ),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
            modifier = Modifier.padding(
              horizontal = MaterialTheme.spacing.small,
              vertical = MaterialTheme.spacing.smaller,
            ),
          ) {
            Icon(
              imageVector = Icons.Outlined.HighQuality,
              contentDescription = stringResource(R.string.video_quality),
              modifier = Modifier.size(20.dp),
            )
            Text(
              text = label,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              style = MaterialTheme.typography.bodyMedium,
            )
          }
        }
      }
    }

    PlayerButton.MEDIA_PREVIOUS -> {
      val hasPlaylist = viewModel.hasPlaylistSupport()
      val enabled = if (hasPlaylist) viewModel.hasPrevious() else true
      ControlsButton(
        icon = Icons.Default.SkipPrevious,
        onClick = { viewModel.handleMediaPrevious() },
        enabled = interactive && enabled,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.MEDIA_PLAY_PAUSE -> {
      val pausedState by MPVLib.propBoolean["pause"].collectAsState()
      val isPaused = if (interactive) (pausedState ?: false) else true
      ControlsButton(
        icon = if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
        onClick = { viewModel.handleMediaPlayPause() },
        enabled = interactive,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.MEDIA_NEXT -> {
      val hasPlaylist = viewModel.hasPlaylistSupport()
      val enabled = if (hasPlaylist) viewModel.hasNext() else true
      ControlsButton(
        icon = Icons.Default.SkipNext,
        onClick = { viewModel.handleMediaNext() },
        enabled = interactive && enabled,
        modifier = Modifier.size(buttonSize),
      )
    }

    PlayerButton.PLAYLIST -> {
      // Same action as tapping the title. Hidden without a playlist, always shown in the editor replica.
      if (viewModel.hasPlaylistSupport() || interactive.not()) {
        if (isMoreSheet) {
          Surface(
            shape = itemShape,
            color = surfaceColor,
            contentColor = contentColor,
            border = borderColor,
            modifier = Modifier
              .height(buttonSize)
              .clip(itemShape)
              .clickable {
                clickEvent()
                onOpenSheet(Sheets.Playlist)
              }
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
              modifier = Modifier.padding(horizontal = MaterialTheme.spacing.smaller)
            ) {
              Icon(
                imageVector = PlayerButton.PLAYLIST.icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp)
              )
              Text(
                text = stringResource(R.string.playlist_title),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
              )
            }
          }
        } else {
          ControlsButton(
            icon = PlayerButton.PLAYLIST.icon,
            onClick = {
              clickEvent()
              onOpenSheet(Sheets.Playlist)
            },
            enabled = interactive,
            modifier = Modifier.size(buttonSize),
          )
        }
      }
    }

    PlayerButton.NONE -> { /* Do nothing */
    }
  }
}

@Composable
fun Surface(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(12.dp),
    color: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    contentColor: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified,
    tonalElevation: androidx.compose.ui.unit.Dp = 0.dp,
    shadowElevation: androidx.compose.ui.unit.Dp = 0.dp,
    border: androidx.compose.foundation.BorderStroke? = null,
    content: @Composable () -> Unit
) {
    val inDock = xyz.mpv.rex.ui.player.controls.components.LocalInControlsDock.current
    val appearancePreferences = org.koin.compose.koinInject<xyz.mpv.rex.preferences.AppearancePreferences>()
    val enableGlass by appearancePreferences.enableGlassPlayerControls.collectAsState()
    val style = xyz.mpv.rex.preferences.LocalControlStyle.current

    // Material `Surface` only honours `clip` when the colour is translucent, otherwise it leaves
    // `shape` unclipped. Keep the caller's shape but insets handle the "standalone" look.
    val effectiveShape = shape

    // A transparent colour means the caller wants no fill (e.g. an inactive chip inside a capsule).
    val wantsFill = color != androidx.compose.ui.graphics.Color.Transparent

    val glassModifier = if (enableGlass && style.showBackground && !inDock && wantsFill) {
        Modifier.glassSurface(
            shape = effectiveShape as? RoundedCornerShape ?: RoundedCornerShape(12.dp),
            backgroundColor = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.05f * style.backgroundOpacity),
            borderColor = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.15f * (if (style.showBorder) style.borderOpacity else 0f)),
            borderWidth = 1.dp,
            outerShadowColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.00f),
            outerShadowBlur = 0.dp,
            outerShadowOffsetX = 0.dp,
            outerShadowOffsetY = 0.dp,
            innerHighlightColor = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.35f),
            innerHighlightBlur = 5.dp,
            innerHighlightOffsetX = (-2).dp,
            innerHighlightOffsetY = (-2).dp,
            innerShadowColor = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f),
            innerShadowBlur = 5.dp,
            innerShadowOffsetX = 2.dp,
            innerShadowOffsetY = 2.dp
        )
    } else {
        Modifier
    }

    M3Surface(
        modifier = modifier.then(glassModifier),
        shape = effectiveShape,
        color = color,
        contentColor = contentColor,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        border = border,
        content = content
    )
}

