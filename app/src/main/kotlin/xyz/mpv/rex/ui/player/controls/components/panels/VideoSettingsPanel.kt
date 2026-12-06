package xyz.mpv.rex.ui.player.controls.components.panels

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import `is`.xyz.mpv.MPVLib
import org.koin.compose.koinInject
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.DecoderPreferences
import xyz.mpv.rex.preferences.preference.collectAsState
import xyz.mpv.rex.preferences.preference.deleteAndGet
import xyz.mpv.rex.presentation.components.PlayerSheet
import xyz.mpv.rex.presentation.components.SliderItem
import xyz.mpv.rex.ui.player.FilterPreset
import xyz.mpv.rex.ui.player.VideoFilters
import xyz.mpv.rex.ui.theme.spacing
import androidx.compose.runtime.getValue
import androidx.compose.foundation.verticalScroll


@Composable
fun VideoSettingsPanel(
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
) {
  PlayerSheet(
    onDismissRequest = onDismissRequest,
    modifier = modifier,
    headerTitle = stringResource(R.string.player_sheets_video_settings_title),
  ) {
    VideoSettingsContent()
  }
}

@Composable
private fun VideoSettingsContent(
  modifier: Modifier = Modifier,
) {
  val decoderPreferences = koinInject<DecoderPreferences>()

  Column(
    modifier = modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .padding(horizontal = MaterialTheme.spacing.medium)
      .padding(bottom = MaterialTheme.spacing.large),
    verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
  ) {
    VideoSettingsPresetsSection(decoderPreferences)

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

    VideoSettingsAdjustmentsSection(decoderPreferences)
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VideoSettingsPresetsSection(
  decoderPreferences: DecoderPreferences,
) {
  val brightness by decoderPreferences.brightnessFilter.collectAsState()
  val saturation by decoderPreferences.saturationFilter.collectAsState()
  val contrast by decoderPreferences.contrastFilter.collectAsState()
  val gamma by decoderPreferences.gammaFilter.collectAsState()
  val hue by decoderPreferences.hueFilter.collectAsState()
  val sharpness by decoderPreferences.sharpnessFilter.collectAsState()

  val currentPreset = FilterPreset.entries.find { preset ->
    preset.brightness == brightness &&
      preset.saturation == saturation &&
      preset.contrast == contrast &&
      preset.gamma == gamma &&
      preset.hue == hue &&
      preset.sharpness == sharpness
  } ?: FilterPreset.NONE.takeIf {
    brightness == 0 && saturation == 0 && contrast == 0 && gamma == 0 && hue == 0 && sharpness == 0
  }

  Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small)) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
    ) {
      Icon(
        Icons.Default.AutoAwesome,
        contentDescription = null,
        modifier = Modifier.size(20.dp),
        tint = MaterialTheme.colorScheme.primary,
      )
      Text(
        text = stringResource(R.string.video_settings_filter_presets_title),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
      )
    }

    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      FilterPreset.entries.forEach { preset ->
        FilterChip(
          selected = currentPreset == preset,
          onClick = {
            decoderPreferences.brightnessFilter.set(preset.brightness)
            decoderPreferences.saturationFilter.set(preset.saturation)
            decoderPreferences.contrastFilter.set(preset.contrast)
            decoderPreferences.gammaFilter.set(preset.gamma)
            decoderPreferences.hueFilter.set(preset.hue)
            decoderPreferences.sharpnessFilter.set(preset.sharpness)

            MPVLib.setPropertyInt("brightness", preset.brightness)
            MPVLib.setPropertyInt("saturation", preset.saturation)
            MPVLib.setPropertyInt("contrast", preset.contrast)
            MPVLib.setPropertyInt("gamma", preset.gamma)
            MPVLib.setPropertyInt("hue", preset.hue)
            MPVLib.setPropertyInt("sharpen", preset.sharpness)
          },
          label = { Text(stringResource(preset.displayNameRes)) },
        )
      }
    }
  }
}

@Composable
private fun VideoSettingsAdjustmentsSection(
  decoderPreferences: DecoderPreferences,
) {
  Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.smaller)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
      ) {
        Icon(
          Icons.Default.Tune,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
          tint = MaterialTheme.colorScheme.primary,
        )
        Text(
          text = stringResource(R.string.player_sheets_filters_title),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
      }
      TextButton(
        onClick = {
          VideoFilters.entries.forEach {
            MPVLib.setPropertyInt(it.mpvProperty, it.preference(decoderPreferences).deleteAndGet())
          }
        },
      ) {
        Text(stringResource(R.string.generic_reset))
      }
    }

    VideoFilters.entries.forEach { filter ->
      val value by filter.preference(decoderPreferences).collectAsState()
      SliderItem(
        label = stringResource(filter.titleRes),
        value = value,
        valueText = value.toString(),
        onChange = {
          filter.preference(decoderPreferences).set(it)
          MPVLib.setPropertyInt(filter.mpvProperty, it)
        },
        max = filter.max,
        min = filter.min,
      )
    }

    if (!decoderPreferences.gpuNext.get()) {
      Text(
        text = stringResource(R.string.player_sheets_filters_warning),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.outline,
        modifier = Modifier.padding(top = 4.dp),
      )
    }
  }
}

