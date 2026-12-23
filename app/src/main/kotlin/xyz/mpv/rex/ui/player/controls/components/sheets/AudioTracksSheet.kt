package xyz.mpv.rex.ui.player.controls.components.sheets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.AudioChannels
import xyz.mpv.rex.preferences.AudioPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.ui.player.TrackNode
import xyz.mpv.rex.ui.player.managers.SkipSilenceConfig
import xyz.mpv.rex.ui.player.managers.SkipSilenceMode
import xyz.mpv.rex.ui.player.managers.SkipSilenceSource
import xyz.mpv.rex.ui.player.managers.SubtitleTrackStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import org.koin.compose.koinInject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun AudioTracksSheet(
  tracks: ImmutableList<TrackNode>,
  onSelect: (TrackNode) -> Unit,
  onAddAudioTrack: () -> Unit,
  onOpenDelayPanel: () -> Unit,
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
  alternateTracks: ImmutableList<xyz.mpv.rex.domain.ytdl.model.AudioTrack> = persistentListOf(),
  onSelectAlternate: (xyz.mpv.rex.domain.ytdl.model.AudioTrack) -> Unit = {},
  onAudioChannelsChange: (AudioChannels) -> Unit = {},
  skipSilenceEnabled: Boolean = false,
  onSkipSilenceEnabledChange: (Boolean) -> Unit = {},
  isNetworkStream: Boolean = false,
  subtitleTrackStatus: SubtitleTrackStatus = SubtitleTrackStatus.NO_TRACK,
) {
  val audioPreferences = koinInject<AudioPreferences>()
  val audioChannels by audioPreferences.audioChannels.collectAsState()
  val skipSilenceMode by audioPreferences.skipSilenceMode.collectAsState()
  val skipSilenceSource by audioPreferences.skipSilenceSource.collectAsState()
  val skipSilenceSpeed by audioPreferences.skipSilenceSpeed.collectAsState()
  val skipSilenceThresholdDb by audioPreferences.skipSilenceThresholdDb.collectAsState()
  val skipSilenceMinDurationMs by audioPreferences.skipSilenceMinDurationMs.collectAsState()
  val skipSilenceSubGapDelayMs by audioPreferences.skipSilenceSubGapDelayMs.collectAsState()
  val skipSilenceIgnoreSdh by audioPreferences.skipSilenceIgnoreSdh.collectAsState()

  GenericTracksSheet(
    tracks,
    title = stringResource(R.string.pref_audio),
    onDismissRequest = onDismissRequest,
    header = {
      AddTrackRow(
        stringResource(R.string.player_sheets_add_ext_audio),
        onAddAudioTrack,
        actions = {
          IconButton(onClick = onOpenDelayPanel) {
            Icon(Icons.Default.MoreTime, null)
          }
        },
      )
    },
    track = {
      AudioTrackCard(
        track = it,
        isSelected = it.isSelected,
        onClick = { onSelect(it) },
      )
    },
    footer = {
      Column {
        if (alternateTracks.isNotEmpty()) {
          Text(
            text = "Other audio languages",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(vertical = 4.dp),
          )
          for (track in alternateTracks) {
            AlternateAudioRow(
              track = track,
              onClick = { onSelectAlternate(track) },
            )
          }
        }
        androidx.compose.material3.Surface(
        modifier = Modifier
          .fillMaxWidth()
          .padding(vertical = 8.dp),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
      ) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp)
        ) {
          Text(
            text = stringResource(id = R.string.pref_audio_channels),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
          )
          Spacer(modifier = Modifier.height(8.dp))
          androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            AudioChannels.entries.forEach {
              FilterChip(
                selected = audioChannels == it,
                onClick = {
                  audioPreferences.audioChannels.set(it)
                  onAudioChannelsChange(it)
                },
                label = { Text(text = stringResource(id = it.title)) },
                leadingIcon = null,
              )
            }
          }
        }
      }

      SkipSilenceCard(
        enabled = skipSilenceEnabled,
        onEnabledChange = onSkipSilenceEnabledChange,
        source = skipSilenceSource,
        onSourceChange = { audioPreferences.skipSilenceSource.set(it) },
        subtitleTrackStatus = subtitleTrackStatus,
        mode = skipSilenceMode,
        onModeChange = { audioPreferences.skipSilenceMode.set(it) },
        isNetworkStream = isNetworkStream,
        speed = skipSilenceSpeed,
        onSpeedChange = { audioPreferences.skipSilenceSpeed.set(it) },
        thresholdDb = skipSilenceThresholdDb,
        onThresholdDbChange = { audioPreferences.skipSilenceThresholdDb.set(it) },
        minDurationMs = skipSilenceMinDurationMs,
        onMinDurationMsChange = { audioPreferences.skipSilenceMinDurationMs.set(it) },
        subGapDelayMs = skipSilenceSubGapDelayMs,
        onSubGapDelayMsChange = { audioPreferences.skipSilenceSubGapDelayMs.set(it) },
        ignoreSdh = skipSilenceIgnoreSdh,
        onIgnoreSdhChange = { audioPreferences.skipSilenceIgnoreSdh.set(it) },
      )
      }
    },
    modifier = modifier,
  )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SkipSilenceCard(
  enabled: Boolean,
  onEnabledChange: (Boolean) -> Unit,
  source: SkipSilenceSource,
  onSourceChange: (SkipSilenceSource) -> Unit,
  subtitleTrackStatus: SubtitleTrackStatus,
  mode: SkipSilenceMode,
  onModeChange: (SkipSilenceMode) -> Unit,
  isNetworkStream: Boolean,
  speed: Float,
  onSpeedChange: (Float) -> Unit,
  thresholdDb: Int,
  onThresholdDbChange: (Int) -> Unit,
  minDurationMs: Int,
  onMinDurationMsChange: (Int) -> Unit,
  subGapDelayMs: Int,
  onSubGapDelayMsChange: (Int) -> Unit,
  ignoreSdh: Boolean,
  onIgnoreSdhChange: (Boolean) -> Unit,
) {
  val isSubtitleSource = source == SkipSilenceSource.SUBTITLE_GAPS
  val effectiveMode = if (isNetworkStream || isSubtitleSource) SkipSilenceMode.FAST_FORWARD else mode
  val clampedSpeed = speed.coerceIn(SkipSilenceConfig.MIN_BOOST_SPEED, SkipSilenceConfig.MAX_BOOST_SPEED)
  val clampedThreshold = thresholdDb.coerceIn(SkipSilenceConfig.MIN_THRESHOLD_DB, SkipSilenceConfig.MAX_THRESHOLD_DB)
  val clampedDuration = minDurationMs.coerceIn(SkipSilenceConfig.MIN_DURATION_MS, SkipSilenceConfig.MAX_DURATION_MS)
  val clampedSubGapDelay = subGapDelayMs.coerceIn(SkipSilenceConfig.MIN_SUB_GAP_DELAY_MS, SkipSilenceConfig.MAX_SUB_GAP_DELAY_MS)

  androidx.compose.material3.Surface(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 8.dp),
    shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(id = R.string.pref_audio_skip_silence_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
          )
          Spacer(modifier = Modifier.height(2.dp))
          Text(
            text = when {
              !enabled -> stringResource(id = R.string.pref_audio_skip_silence_summary)
              isSubtitleSource -> stringResource(
                id = R.string.pref_audio_skip_silence_inline_summary_sub,
                clampedSpeed,
                clampedSubGapDelay / 1000f,
              )
              effectiveMode == SkipSilenceMode.TRIM -> stringResource(
                id = R.string.pref_audio_skip_silence_inline_summary_trim,
                clampedDuration / 1000f,
                clampedThreshold,
              )
              else -> stringResource(
                id = R.string.pref_audio_skip_silence_inline_summary,
                clampedSpeed,
                clampedThreshold,
              )
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Switch(
          checked = enabled,
          onCheckedChange = onEnabledChange,
        )
      }

      AnimatedVisibility(visible = enabled) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          // Detection source (Audio vs Subtitle gaps)
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text = stringResource(id = R.string.pref_audio_skip_silence_source_title),
              style = MaterialTheme.typography.labelLarge,
              color = MaterialTheme.colorScheme.onSurface,
            )
            androidx.compose.foundation.layout.FlowRow(
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              FilterChip(
                selected = !isSubtitleSource,
                onClick = { onSourceChange(SkipSilenceSource.AUDIO) },
                label = { Text(text = stringResource(id = R.string.pref_audio)) },
              )
              FilterChip(
                selected = isSubtitleSource,
                onClick = { onSourceChange(SkipSilenceSource.SUBTITLE_GAPS) },
                label = { Text(text = stringResource(id = R.string.pref_audio_skip_silence_source_subtitles)) },
              )
            }
            if (isSubtitleSource) {
              val statusRes = when (subtitleTrackStatus) {
                SubtitleTrackStatus.USABLE -> null
                SubtitleTrackStatus.NO_TRACK -> R.string.pref_audio_skip_silence_sub_status_no_track
                SubtitleTrackStatus.BITMAP_TRACK,
                SubtitleTrackStatus.UNSUPPORTED_TRACK -> R.string.pref_audio_skip_silence_sub_status_unsupported
                SubtitleTrackStatus.FORCED_TRACK -> R.string.pref_audio_skip_silence_sub_status_forced
                SubtitleTrackStatus.HIDDEN -> R.string.pref_audio_skip_silence_sub_status_hidden
              }
              if (statusRes != null) {
                Text(
                  text = stringResource(id = statusRes),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }

          // Skip mode (Fast forward vs Trim)
          if (!isSubtitleSource) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text(
                text = stringResource(id = R.string.pref_audio_skip_silence_mode_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
              )
              androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                FilterChip(
                  selected = effectiveMode == SkipSilenceMode.FAST_FORWARD,
                  onClick = { onModeChange(SkipSilenceMode.FAST_FORWARD) },
                  label = { Text(text = stringResource(id = R.string.pref_audio_skip_silence_mode_fast_forward)) },
                )
                FilterChip(
                  selected = effectiveMode == SkipSilenceMode.TRIM,
                  enabled = !isNetworkStream,
                  onClick = { onModeChange(SkipSilenceMode.TRIM) },
                  label = { Text(text = stringResource(id = R.string.pref_audio_skip_silence_mode_trim)) },
                )
              }
              if (isNetworkStream) {
                Text(
                  text = stringResource(id = R.string.pref_audio_skip_silence_trim_local_only),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              } else if (effectiveMode == SkipSilenceMode.TRIM) {
                Text(
                  text = stringResource(id = R.string.pref_audio_skip_silence_trim_short_gap_note),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }

          // Silence skip speed
          Column {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = stringResource(id = R.string.pref_audio_skip_silence_speed_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
              )
              Text(
                text = String.format(Locale.US, "%.2fx", clampedSpeed),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
              )
            }
            Slider(
              value = clampedSpeed,
              onValueChange = { raw ->
                val snapped = ((raw * 4f).roundToInt() / 4f)
                  .coerceIn(SkipSilenceConfig.MIN_BOOST_SPEED, SkipSilenceConfig.MAX_BOOST_SPEED)
                onSpeedChange(snapped)
              },
              valueRange = SkipSilenceConfig.MIN_BOOST_SPEED..SkipSilenceConfig.MAX_BOOST_SPEED,
              modifier = Modifier.fillMaxWidth(),
            )
            androidx.compose.foundation.layout.FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              listOf(2.0f, 3.0f, 4.0f, 5.0f).forEach { preset ->
                FilterChip(
                  selected = abs(clampedSpeed - preset) < 0.01f,
                  onClick = { onSpeedChange(preset) },
                  label = { Text(text = "${preset.toInt()}x") },
                )
              }
            }
          }

          if (isSubtitleSource) {
            // Delay before speeding up after subtitle text clears
            Column {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = stringResource(id = R.string.pref_audio_skip_silence_sub_delay_title),
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                  text = String.format(Locale.US, "%.1f s", clampedSubGapDelay / 1000f),
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
              Slider(
                value = clampedSubGapDelay.toFloat(),
                onValueChange = { raw ->
                  val snapped = ((raw / SkipSilenceConfig.SUB_GAP_DELAY_STEP_MS).roundToInt() * SkipSilenceConfig.SUB_GAP_DELAY_STEP_MS)
                    .coerceIn(SkipSilenceConfig.MIN_SUB_GAP_DELAY_MS, SkipSilenceConfig.MAX_SUB_GAP_DELAY_MS)
                  onSubGapDelayMsChange(snapped)
                },
                valueRange = SkipSilenceConfig.MIN_SUB_GAP_DELAY_MS.toFloat()..SkipSilenceConfig.MAX_SUB_GAP_DELAY_MS.toFloat(),
                modifier = Modifier.fillMaxWidth(),
              )
            }

            // Ignore SDH / non-speech cues
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Text(
                text = stringResource(id = R.string.pref_audio_skip_silence_ignore_sdh_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
              )
              Switch(
                checked = ignoreSdh,
                onCheckedChange = onIgnoreSdhChange,
              )
            }
          } else {
            // Noise threshold
            Column {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = stringResource(id = R.string.pref_audio_skip_silence_threshold_title),
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                  text = "$clampedThreshold dB",
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
              Slider(
                value = clampedThreshold.toFloat(),
                onValueChange = { raw ->
                  val snapped = ((raw / SkipSilenceConfig.THRESHOLD_STEP_DB).roundToInt() * SkipSilenceConfig.THRESHOLD_STEP_DB)
                    .coerceIn(SkipSilenceConfig.MIN_THRESHOLD_DB, SkipSilenceConfig.MAX_THRESHOLD_DB)
                  onThresholdDbChange(snapped)
                },
                valueRange = SkipSilenceConfig.MIN_THRESHOLD_DB.toFloat()..SkipSilenceConfig.MAX_THRESHOLD_DB.toFloat(),
                modifier = Modifier.fillMaxWidth(),
              )
              androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
              ) {
                listOf(-40, -30, -20).forEach { preset ->
                  FilterChip(
                    selected = clampedThreshold == preset,
                    onClick = { onThresholdDbChange(preset) },
                    label = { Text(text = "$preset dB") },
                  )
                }
              }
            }

            // Minimum silence duration
            Column {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = stringResource(id = R.string.pref_audio_skip_silence_min_duration_title),
                  style = MaterialTheme.typography.labelLarge,
                  color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                  text = String.format(Locale.US, "%.1f s", clampedDuration / 1000f),
                  style = MaterialTheme.typography.labelLarge,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.primary,
                )
              }
              Slider(
                value = clampedDuration.toFloat(),
                onValueChange = { raw ->
                  val snapped = ((raw / SkipSilenceConfig.MIN_DURATION_STEP_MS).roundToInt() * SkipSilenceConfig.MIN_DURATION_STEP_MS)
                    .coerceIn(SkipSilenceConfig.MIN_DURATION_MS, SkipSilenceConfig.MAX_DURATION_MS)
                  onMinDurationMsChange(snapped)
                },
                valueRange = SkipSilenceConfig.MIN_DURATION_MS.toFloat()..SkipSilenceConfig.MAX_DURATION_MS.toFloat(),
                modifier = Modifier.fillMaxWidth(),
              )
            }
          }
        }
      }
    }
  }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AudioTrackCard(
  track: TrackNode,
  isSelected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val title = getTrackTitle(track)
  val containerColor = if (isSelected) {
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
  } else {
    MaterialTheme.colorScheme.surfaceContainerHigh
  }
  val borderColor = if (isSelected) {
    MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
  } else androidx.compose.ui.graphics.Color.Transparent

  androidx.compose.material3.Surface(
    modifier = modifier.fillMaxWidth(),
    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    color = containerColor,
    border = if (isSelected) androidx.compose.foundation.BorderStroke(1.dp, borderColor) else null,
    onClick = onClick,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      RadioButton(
        selected = isSelected,
        onClick = onClick,
      )
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
          color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        )
        val badges = remember(track) {
          buildList {
            track.lang?.takeIf { it.isNotBlank() }?.let { add(it.uppercase()) }
            track.codec?.takeIf { it.isNotBlank() }?.let { add(it.uppercase()) }
            track.demuxChannels?.takeIf { it.isNotBlank() }?.let { add(it) }
              ?: track.audioChannels?.takeIf { it > 0 }?.let {
                add(when (it) {
                  1L -> "Mono"
                  2L -> "Stereo"
                  6L -> "5.1"
                  8L -> "7.1"
                  else -> "${it}ch"
                })
              }
            if (track.default == true) add("Default")
            if (track.forced == true) add("Forced")
            if (track.external == true) add("External")
            if (track.visualImpaired == true) add("Descriptive")
          }
        }
        if (badges.isNotEmpty()) {
          androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            for (badge in badges) {
              androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
                color = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                        else MaterialTheme.colorScheme.surfaceContainerHighest,
              ) {
                Text(
                  text = badge,
                  style = MaterialTheme.typography.labelSmall,
                  fontWeight = FontWeight.SemiBold,
                  color = if (isSelected) MaterialTheme.colorScheme.primary
                          else MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun AudioTrackRow(
  title: String,
  isSelected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val containerColor = if (isSelected) {
    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
  } else {
    MaterialTheme.colorScheme.surfaceContainerHigh
  }
  val borderColor = if (isSelected) {
    MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
  } else androidx.compose.ui.graphics.Color.Transparent

  androidx.compose.material3.Surface(
    modifier = modifier.fillMaxWidth(),
    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    color = containerColor,
    border = if (isSelected) androidx.compose.foundation.BorderStroke(1.dp, borderColor) else null,
    onClick = onClick,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      RadioButton(
        selected = isSelected,
        onClick = onClick,
      )
      Text(
        text = title,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
        color = if (isSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
      )
    }
  }
}

/**
 * A selectable alternate audio language that has NOT been attached to mpv yet.
 * Picking it attaches the stream on demand.
 */
@Composable
fun AlternateAudioRow(
  track: xyz.mpv.rex.domain.ytdl.model.AudioTrack,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  androidx.compose.material3.Surface(
    modifier = modifier
      .fillMaxWidth()
      .padding(vertical = 2.dp),
    shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    onClick = onClick,
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        Icons.Default.Add,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = track.label ?: track.lang ?: "Audio",
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Medium,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
    }
  }
}
