package xyz.mpv.rex.ui.player.controls.components.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FormatClear
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import `is`.xyz.mpv.MPVLib
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import xyz.mpv.rex.R
import xyz.mpv.rex.preferences.SubtitlesPreferences
import xyz.mpv.rex.presentation.components.OutlinedNumericChooser
import xyz.mpv.rex.presentation.components.PlayerSheet
import xyz.mpv.rex.ui.theme.spacing
import kotlin.math.roundToInt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

@Composable
fun SubtitleDelayPanel(
  onDismissRequest: () -> Unit,
  modifier: Modifier = Modifier,
) {
  PlayerSheet(
    onDismissRequest = onDismissRequest,
    modifier = modifier,
    headerTitle = stringResource(R.string.player_sheets_sub_delay_card_title),
  ) {
    SubtitleDelayContent()
  }
}

@Composable
private fun SubtitleDelayContent(
  modifier: Modifier = Modifier,
) {
  val preferences = koinInject<SubtitlesPreferences>()
  val delay by MPVLib.propDouble["sub-delay"].collectAsState()
  val delayFloat by remember { derivedStateOf { (delay ?: 0.0).toFloat() } }
  val speed by MPVLib.propDouble["sub-speed"].collectAsState()
  val speedFloat by remember { derivedStateOf { (speed ?: 1.0).toFloat() } }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .padding(horizontal = MaterialTheme.spacing.medium)
      .padding(bottom = MaterialTheme.spacing.large),
    verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.medium),
  ) {
    // Stepper & Quick Adjustment Section
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small)) {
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
            Icons.Default.Subtitles,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.primary,
          )
          Text(
            text = stringResource(R.string.player_sheets_sub_delay_card_delay),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
        }
        TextButton(
          onClick = {
            MPVLib.setPropertyDouble("sub-delay", preferences.defaultSubDelay.get() / 1000.0)
            MPVLib.setPropertyDouble("sub-speed", preferences.defaultSubSpeed.get().toDouble())
          },
        ) {
          Row(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(Icons.Default.FormatClear, null, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.generic_reset))
          }
        }
      }

      OutlinedNumericChooser(
        value = delayFloat,
        onChange = { MPVLib.setPropertyDouble("sub-delay", it.toDouble()) },
        step = 0.05f,
        min = -100f,
        max = 100f,
        suffix = { Text("s") },
        valueFormatter = { "%.2f".format(it) },
      )

      // Quick adjustment chips
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        listOf(-0.5f, -0.1f, 0.0f, 0.1f, 0.5f).forEach { step ->
          FilterChip(
            selected = false,
            onClick = {
              val newDelay = if (step == 0.0f) 0.0 else (delayFloat + step).toDouble()
              MPVLib.setPropertyDouble("sub-delay", newDelay)
            },
            label = {
              Text(
                if (step == 0.0f) "0s" else if (step > 0) "+${step}s" else "${step}s",
                style = MaterialTheme.typography.labelSmall,
              )
            },
          )
        }
      }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

    // Subtitle Speed Section
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small)) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
      ) {
        Icon(
          Icons.Default.Speed,
          contentDescription = null,
          modifier = Modifier.size(20.dp),
          tint = MaterialTheme.colorScheme.primary,
        )
        Text(
          text = stringResource(R.string.player_sheets_sub_delay_card_speed),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
      }

      OutlinedNumericChooser(
        value = speedFloat,
        onChange = { MPVLib.setPropertyDouble("sub-speed", it.toDouble()) },
        max = 10f,
        step = 0.05f,
        min = 0.1f,
        suffix = { Text("x") },
        valueFormatter = { "%.2f".format(it) },
      )
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

    // Subtitle Sync Calibration Card
    OutlinedCard(
      shape = MaterialTheme.shapes.extraLarge,
      colors = androidx.compose.material3.CardDefaults.outlinedCardColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.5f),
      ),
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(MaterialTheme.spacing.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
        ) {
          Icon(
            Icons.Default.Sync,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.primary,
          )
          Text(
            text = "Subtitle Sync Assistant",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
          )
        }

        var isDirectionPositive by remember { mutableStateOf<Boolean?>(null) }
        var timerStart by remember { mutableStateOf<Long?>(null) }
        var finalDelay by remember { mutableStateOf(delayFloat) }

        LaunchedEffect(isDirectionPositive) {
          if (isDirectionPositive == null) {
            MPVLib.setPropertyDouble("sub-delay", finalDelay.toDouble())
            return@LaunchedEffect
          }
          finalDelay = delayFloat
          val startTime = System.currentTimeMillis()
          timerStart = startTime
          val startingDelay = finalDelay
          while (isDirectionPositive != null && timerStart != null) {
            val elapsed = System.currentTimeMillis() - startTime
            val direction = isDirectionPositive ?: break
            finalDelay = startingDelay + (if (direction) elapsed / 1000f else -elapsed / 1000f)
            delay(20)
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
        ) {
          Button(
            onClick = {
              isDirectionPositive = if (isDirectionPositive == null) false else null
            },
            modifier = Modifier.weight(1f),
            enabled = isDirectionPositive != false,
          ) {
            Text(stringResource(R.string.player_sheets_sub_delay_subtitle_voice_heard))
          }

          Button(
            onClick = {
              isDirectionPositive = if (isDirectionPositive == null) true else null
            },
            modifier = Modifier.weight(1f),
            enabled = isDirectionPositive != true,
          ) {
            Text(stringResource(R.string.player_sheets_sub_delay_subtitle_text_seen))
          }
        }
      }
    }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

    // Set as Default Action
    Button(
      onClick = {
        preferences.defaultSubDelay.set((delayFloat * 1000).roundToInt())
        val currentSpeed = speed ?: 1.0
        if (currentSpeed in 0.1..10.0) preferences.defaultSubSpeed.set(currentSpeed.toFloat())
      },
      modifier = Modifier.fillMaxWidth(),
    ) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacing.small),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.player_sheets_delay_set_as_default))
      }
    }
  }
}
