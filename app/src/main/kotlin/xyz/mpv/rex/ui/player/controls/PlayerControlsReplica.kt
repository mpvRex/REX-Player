package xyz.mpv.rex.ui.player.controls

import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.ControlStyle
import xyz.mpv.rex.preferences.LayoutNode
import xyz.mpv.rex.preferences.LayoutRegion
import xyz.mpv.rex.preferences.LocalControlStyle
import xyz.mpv.rex.preferences.PlayerButton
import xyz.mpv.rex.preferences.PlayerLayout
import xyz.mpv.rex.preferences.surfaceColors
import xyz.mpv.rex.ui.player.PlayerViewModel.LayoutSelection
import xyz.mpv.rex.ui.player.controls.components.ControlsButton
import xyz.mpv.rex.ui.player.controls.components.ControlsGroup
import xyz.mpv.rex.ui.theme.spacing

/**
 * A pixel-faithful, completely inert copy of the player's controls.
 *
 * It draws everything the player draws in the same places, but no button is wired to anything: taps
 * only report a [LayoutSelection]. That is the whole point of the editor - the real player is never
 * an edit surface, so no playback action can ever fire while the user is arranging controls.
 */
@Composable
fun PlayerControlsReplica(
  layout: PlayerLayout,
  selection: LayoutSelection?,
  isPortrait: Boolean,
  mediaTitle: String?,
  hasPlaylist: Boolean,
  position: () -> Float,
  duration: Float,
  timeline: ReplicaTimeline,
  onSelect: (LayoutSelection) -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(modifier = modifier.fillMaxSize()) {
    if (isPortrait) {
      ReplicaPortrait(
        layout = layout,
        selection = selection,
        mediaTitle = mediaTitle,
        hasPlaylist = hasPlaylist,
        position = position,
        duration = duration,
        timeline = timeline,
        onSelect = onSelect,
      )
    } else {
      ReplicaLandscape(
        layout = layout,
        selection = selection,
        mediaTitle = mediaTitle,
        hasPlaylist = hasPlaylist,
        position = position,
        duration = duration,
        timeline = timeline,
        onSelect = onSelect,
      )
    }
  }
}

// ============================ Landscape ============================

@Composable
private fun BoxScope.ReplicaLandscape(
  layout: PlayerLayout,
  selection: LayoutSelection?,
  mediaTitle: String?,
  hasPlaylist: Boolean,
  position: () -> Float,
  duration: Float,
  timeline: ReplicaTimeline,
  onSelect: (LayoutSelection) -> Unit,
) {
  // Mirrors PlayerControls' landscape constraints:
  //   TOP_LEFT    top = small,  start = large
  //   TOP_RIGHT   top = small,  end   = large
  //   seekbar     bottom = medium, start/end = large
  //   BOTTOM_LEFT bottom = small above the seekbar, start = medium
  //   BOTTOM_RIGHT bottom = small above the seekbar, end = medium
  //   transport   centred on both axes
  ReplicaTopLeftLandscape(
    mediaTitle = mediaTitle,
    hasPlaylist = hasPlaylist,
    onSelect = onSelect,
    modifier =
      Modifier
        .align(Alignment.TopStart)
        .padding(top = MaterialTheme.spacing.small, start = MaterialTheme.spacing.large),
  )

  ReplicaRegion(
    region = LayoutRegion.TOP_RIGHT,
    layout = layout,
    selection = selection,
    onSelect = onSelect,
    spacing = MaterialTheme.spacing.small,
    modifier =
      Modifier
        .align(Alignment.TopEnd)
        .padding(top = MaterialTheme.spacing.small, end = MaterialTheme.spacing.large),
  )

  ReplicaTransport(
    paused = timeline.paused,
    hasPrevious = timeline.hasPrevious,
    hasNext = timeline.hasNext,
    controlsAtBottom = timeline.controlsAtBottom,
    modifier = Modifier.align(Alignment.Center),
  )

  ReplicaSeekbar(
    position = position,
    duration = duration,
    timeline = timeline,
    modifier =
      Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .padding(
          start = MaterialTheme.spacing.large,
          end = MaterialTheme.spacing.large,
          // The player places the seekbar `medium` above the bottom edge; the corner regions sit
          // `small` above that same edge, i.e. above the seekbar, as in the player.
          bottom = MaterialTheme.spacing.medium,
        ),
  )

  ReplicaRegion(
    region = LayoutRegion.BOTTOM_LEFT,
    layout = layout,
    selection = selection,
    onSelect = onSelect,
    spacing = MaterialTheme.spacing.small,
    modifier =
      Modifier
        .align(Alignment.BottomStart)
        .padding(bottom = MaterialTheme.spacing.small + REPLICA_SEEKBAR_HEIGHT, start = MaterialTheme.spacing.medium),
  )

  ReplicaRegion(
    region = LayoutRegion.BOTTOM_RIGHT,
    layout = layout,
    selection = selection,
    onSelect = onSelect,
    spacing = MaterialTheme.spacing.small,
    modifier =
      Modifier
        .align(Alignment.BottomEnd)
        .padding(bottom = MaterialTheme.spacing.small + REPLICA_SEEKBAR_HEIGHT, end = MaterialTheme.spacing.medium),
  )
}

/** Height reserved for the seekbar row, matching `Seekbar`'s non-glass `height(48.dp)` plus the gap. */
private val REPLICA_SEEKBAR_HEIGHT = 48.dp + 12.dp

/**
 * The playback facts the replica needs in order to look like the player without being able to
 * control it. Captured when the editor opens; the replica never changes any of them.
 */
data class ReplicaTimeline(
  val paused: Boolean,
  val hasPrevious: Boolean,
  val hasNext: Boolean,
  val controlsAtBottom: Boolean,
  val chapters: List<dev.vivvvek.seeker.Segment>,
  val bookmarks: List<dev.vivvvek.seeker.Segment>,
  val seekbarStyle: xyz.mpv.rex.preferences.SeekbarStyle,
  val invertPosition: Boolean,
  val invertDuration: Boolean,
  val speed: Float,
  val speedAdjustedRemaining: Boolean,
)

/**
 * The player's own seekbar, drawn with the real position and duration. Swiping it does nothing -
 * [SeekbarWithTimers] is given an `onValueChange` that ignores the value - so it looks and moves
 * like the player's while remaining inert.
 */
@Composable
private fun ReplicaSeekbar(
  position: () -> Float,
  duration: Float,
  timeline: ReplicaTimeline,
  modifier: Modifier = Modifier,
) {
  xyz.mpv.rex.ui.player.controls.components.SeekbarWithTimers(
    position = position,
    duration = duration,
    onValueChange = { /* inert: the replica never seeks */ },
    onValueChangeFinished = { /* inert */ },
    timersInverted = Pair(timeline.invertPosition, timeline.invertDuration),
    positionTimerOnClick = { /* inert */ },
    durationTimerOnCLick = { /* inert */ },
    chapters = timeline.chapters.toImmutableListReplica(),
    bookmarks = timeline.bookmarks.toImmutableListReplica(),
    paused = timeline.paused,
    readAheadValue = position,
    seekbarStyle = timeline.seekbarStyle,
    speed = { timeline.speed },
    speedAdjustedRemaining = timeline.speedAdjustedRemaining,
    modifier = modifier,
  )
}

private fun List<dev.vivvvek.seeker.Segment>.toImmutableListReplica(): kotlinx.collections.immutable.ImmutableList<dev.vivvvek.seeker.Segment> =
  kotlinx.collections.immutable.persistentListOf(*toTypedArray())

// ============================ Portrait ============================

@Composable
private fun BoxScope.ReplicaPortrait(
  layout: PlayerLayout,
  selection: LayoutSelection?,
  mediaTitle: String?,
  hasPlaylist: Boolean,
  position: () -> Float,
  duration: Float,
  timeline: ReplicaTimeline,
  onSelect: (LayoutSelection) -> Unit,
) {
  ReplicaTopRowPortrait(
    mediaTitle = mediaTitle,
    hasPlaylist = hasPlaylist,
    onSelect = onSelect,
    modifier = Modifier.align(Alignment.TopCenter),
  )

  ReplicaTransport(
    paused = timeline.paused,
    hasPrevious = timeline.hasPrevious,
    hasNext = timeline.hasNext,
    controlsAtBottom = timeline.controlsAtBottom,
    modifier = Modifier.align(Alignment.Center),
  )

  ReplicaSeekbar(
    position = position,
    duration = duration,
    timeline = timeline,
    modifier =
      Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .padding(horizontal = MaterialTheme.spacing.large)
        .padding(bottom = REPLICA_SEEKBAR_HEIGHT),
  )

  ReplicaRegion(
    region = LayoutRegion.PORTRAIT_BOTTOM,
    layout = layout,
    selection = selection,
    onSelect = onSelect,
    spacing = MaterialTheme.spacing.extraSmall,
    modifier =
      Modifier
        .align(Alignment.BottomCenter)
        .fillMaxWidth()
        .padding(
          start = MaterialTheme.spacing.medium,
          end = MaterialTheme.spacing.medium,
          bottom = REPLICA_SEEKBAR_HEIGHT + MaterialTheme.spacing.small,
        ),
  )
}

// ============================ Shared pieces ============================

/** The top-left landscape capsule: back button, divider and the title. Inert. */
@Composable
private fun ReplicaTopLeftLandscape(
  mediaTitle: String?,
  hasPlaylist: Boolean,
  onSelect: (LayoutSelection) -> Unit,
  modifier: Modifier = Modifier,
) {
  val style = LocalControlStyle.current
  val section = LayoutSelection(LayoutRegion.TOP_LEFT, nodeId = "top-left")
  ReplicaSelectable(
    selected = false,
    onSelect = { onSelect(section) },
    modifier = modifier,
  ) {
    ControlsGroup(
      modifier = Modifier.width(IntrinsicSize.Max).height(ControlStyle.CAPSULE_HEIGHT),
    ) {
      ControlsButton(icon = Icons.AutoMirrored.Default.ArrowBack, onClick = {}, modifier = Modifier.size(38.dp))
      if (style.showBackground) {
        Box(
          modifier =
            Modifier
              .width(1.dp)
              .height(16.dp)
              .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        )
      }
      Row(
        modifier =
          Modifier
            .fillMaxHeight()
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          mediaTitle ?: "",
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.weight(1f, fill = false),
        )
        if (hasPlaylist) {
          Text(
            " • playlist",
            maxLines = 1,
            style = MaterialTheme.typography.bodySmall,
            color = style.surfaceColors(inDock = true).content.copy(alpha = 0.75f),
          )
        }
      }
    }
  }
}

@Composable
private fun ReplicaTopRowPortrait(
  mediaTitle: String?,
  hasPlaylist: Boolean,
  onSelect: (LayoutSelection) -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(modifier = modifier.fillMaxWidth().padding(MaterialTheme.spacing.medium)) {
    ReplicaSelectable(
      selected = false,
      onSelect = { onSelect(LayoutSelection(LayoutRegion.TOP_LEFT, nodeId = "top-left")) },
      modifier = Modifier.align(Alignment.CenterStart),
    ) {
      ControlsGroup(modifier = Modifier.size(width = 200.dp, height = ControlStyle.CAPSULE_HEIGHT)) {
        ControlsButton(icon = Icons.AutoMirrored.Default.ArrowBack, onClick = {}, modifier = Modifier.size(38.dp))
        Row(
          modifier = Modifier.padding(horizontal = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            mediaTitle ?: "",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
          )
          if (hasPlaylist) {
            Text(" • playlist", maxLines = 1, style = MaterialTheme.typography.bodySmall)
          }
        }
      }
    }
    ReplicaSelectable(
      selected = false,
      onSelect = { onSelect(LayoutSelection(LayoutRegion.TOP_RIGHT, nodeId = "more")) },
      modifier = Modifier.align(Alignment.CenterEnd),
    ) {
      ControlsGroup(modifier = Modifier.height(ControlStyle.CAPSULE_HEIGHT)) {
        ControlsButton(icon = PlayerButton.MORE_OPTIONS.icon, onClick = {}, modifier = Modifier.size(38.dp))
      }
    }
  }
}

/**
 * Previous / play / next, laid out exactly like the player's centre transport. Every click is a
 * no-op, so nothing plays, pauses or skips.
 */
@Composable
private fun ReplicaTransport(
  paused: Boolean,
  hasPrevious: Boolean,
  hasNext: Boolean,
  controlsAtBottom: Boolean,
  modifier: Modifier = Modifier,
) {
  val style = LocalControlStyle.current
  val colors = style.surfaceColors(inDock = true)
  val contentColor = colors.content
  val buttonShadow =
    Brush.radialGradient(
      0.0f to Color.Black.copy(alpha = 0.3f),
      0.7f to Color.Transparent,
      1.0f to Color.Transparent,
    )

  Box(modifier = modifier, contentAlignment = Alignment.Center) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(if (controlsAtBottom) 16.dp else 28.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      ReplicaTransportIcon(
        icon = Icons.Default.SkipPrevious,
        enabled = hasPrevious,
        contentColor = contentColor,
        size = if (controlsAtBottom) 36.dp else 44.dp,
        iconSize = if (controlsAtBottom) 24.dp else 32.dp,
      )

      // The hero play/pause button: circle with a soft shadow, like the player when the control
      // background is hidden. Uses the same animated vector drawable as the player.
      Box(
        modifier =
          Modifier
            .size(if (controlsAtBottom) 42.dp else 58.dp)
            .clip(CircleShape)
            .background(brush = buttonShadow, shape = CircleShape),
        contentAlignment = Alignment.Center,
      ) {
        Image(
          painter = rememberAnimatedVectorPainter(
            AnimatedImageVector.animatedVectorResource(R.drawable.anim_play_to_pause),
            !paused,
          ),
          contentDescription = null,
          colorFilter = ColorFilter.tint(contentColor),
          modifier =
            Modifier
              .fillMaxSize()
              .padding(if (controlsAtBottom) 6.dp else MaterialTheme.spacing.small),
        )
      }

      ReplicaTransportIcon(
        icon = Icons.Default.SkipNext,
        enabled = hasNext,
        contentColor = contentColor,
        size = if (controlsAtBottom) 36.dp else 44.dp,
        iconSize = if (controlsAtBottom) 24.dp else 32.dp,
      )
    }
  }
}

/** A circular transport icon that fades like the player's when the action is unavailable. */
@Composable
private fun ReplicaTransportIcon(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  enabled: Boolean,
  contentColor: Color,
  size: androidx.compose.ui.unit.Dp,
  iconSize: androidx.compose.ui.unit.Dp,
) {
  val interaction = remember { MutableInteractionSource() }
  Box(
    modifier =
      Modifier
        .size(size)
        .clip(CircleShape)
        .clickable(interactionSource = interaction, indication = null, onClick = {}),
    contentAlignment = Alignment.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = contentColor.copy(alpha = if (enabled) 0.85f else 0.35f),
      modifier = Modifier.size(iconSize),
    )
  }
}

/**
 * One layout region, drawn exactly as [RegionRenderer] draws it for the real player: groups become
 * `ControlsGroup` capsules, bare buttons stand alone. An empty region draws nothing, matching the
 * player. Taps only report a selection.
 */
@Composable
private fun ReplicaRegion(
  region: LayoutRegion,
  layout: PlayerLayout,
  selection: LayoutSelection?,
  onSelect: (LayoutSelection) -> Unit,
  spacing: androidx.compose.ui.unit.Dp,
  modifier: Modifier = Modifier,
) {
  val nodes = layout[region].nodes
  if (nodes.isEmpty()) return
  Row(
    modifier = modifier,
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(spacing),
  ) {
    nodes.forEach { node ->
      when (node) {
        is LayoutNode.Group -> {
          if (node.buttons.isEmpty()) return@forEach
          ReplicaSelectable(
            selected = false,
            onSelect = { onSelect(LayoutSelection(region, node.id, null)) },
          ) {
            ControlsGroup {
              node.buttons.forEach { button ->
                val selected =
                  selection?.region == region && selection.nodeId == node.id && selection.button == button
                Box(modifier = Modifier.replicaButtonRing(selected)) {
                  ReplicaButton(button = button, isActive = false) {
                    onSelect(LayoutSelection(region, node.id, button))
                  }
                }
              }
            }
          }
        }
        is LayoutNode.Button -> {
          val selected = selection?.region == region && selection.nodeId == node.id
          Box(modifier = Modifier.replicaButtonRing(selected)) {
            ReplicaButton(button = node.button, isActive = false) {
              onSelect(LayoutSelection(region, node.id, node.button))
            }
          }
        }
      }
    }
  }
}

/** Draws a selection ring over a button without changing its size. */
@Composable
private fun Modifier.replicaButtonRing(selected: Boolean): Modifier {
  if (!selected) return this
  return this
    .clip(RoundedCornerShape(ControlStyle.coerceRadius(ControlStyle.MAX_CORNER_RADIUS - 2f).dp))
    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f))
}

/** Wraps a container so a tap selects it. Inert otherwise. */
@Composable
private fun ReplicaSelectable(
  selected: Boolean,
  onSelect: () -> Unit,
  modifier: Modifier = Modifier,
  content: @Composable BoxScope.() -> Unit,
) {
  val interaction = remember { MutableInteractionSource() }
  Box(
    modifier =
      modifier.clickable(interactionSource = interaction, indication = null, onClick = onSelect),
    content = content,
  )
}
