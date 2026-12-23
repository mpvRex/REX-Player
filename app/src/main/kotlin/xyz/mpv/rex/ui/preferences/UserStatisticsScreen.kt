package xyz.mpv.rex.ui.preferences

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.Serializable
import xyz.mpv.rex.R
import xyz.mpv.rex.database.repository.UserStatisticsRepository
import xyz.mpv.rex.presentation.MotionStyle
import xyz.mpv.rex.presentation.Screen
import xyz.mpv.rex.presentation.components.CollapsibleHeaderScreen
import xyz.mpv.rex.presentation.components.ConfirmDialog
import xyz.mpv.rex.ui.utils.LocalBackStack
import xyz.mpv.rex.ui.utils.navigateBack

@Serializable
object UserStatisticsScreen : Screen {
  override val motion: MotionStyle
    get() = MotionStyle.Default

  @Composable
  override fun Content() {
    val backStack = LocalBackStack.current
    val viewModel: UserStatisticsViewModel =
      viewModel(factory = UserStatisticsViewModel.factory())
    val state by viewModel.uiState.collectAsState()

    // Refresh "today"/week/year bounds when returning to the screen (e.g. after midnight)
    // without waiting for a database change.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
      val observer = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
          viewModel.refresh()
        }
      }
      lifecycleOwner.lifecycle.addObserver(observer)
      try {
        awaitCancellation()
      } finally {
        lifecycleOwner.lifecycle.removeObserver(observer)
      }
    }

    UserStatisticsScreenContent(
      state = state,
      onBack = backStack::navigateBack,
      onConfirmReset = viewModel::requestClearAll,
    )
  }
}

@Composable
fun UserStatisticsScreenContent(
  state: UserStatisticsUiState,
  onBack: () -> Unit,
  onConfirmReset: () -> Unit,
) {
  val pageColor = MaterialTheme.colorScheme.surfaceContainer
  var showResetDialog by remember { mutableStateOf(false) }

  if (showResetDialog) {
    ConfirmDialog(
      title = stringResource(R.string.stats_reset_confirm_title),
      subtitle = stringResource(R.string.stats_reset_confirm_message),
      onConfirm = {
        showResetDialog = false
        onConfirmReset()
      },
      onCancel = { showResetDialog = false },
    )
  }

  CollapsibleHeaderScreen(
    containerColor = pageColor,
    title = stringResource(R.string.stats_title),
    showBackButton = true,
    onBackClick = onBack,
    actions = {
      IconButton(
        onClick = { showResetDialog = true },
        enabled = state.hasAnyData && !state.isLoading,
      ) {
        Icon(
          imageVector = Icons.Outlined.DeleteSweep,
          contentDescription = stringResource(R.string.stats_reset_action),
          tint = if (state.hasAnyData) MaterialTheme.colorScheme.onSurface
          else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
        )
      }
    },
  ) { contentModifier ->
    val navBarHeight = xyz.mpv.rex.ui.browser.LocalNavigationBarHeight.current
    val listState = rememberLazyListState()

    LazyColumn(
      state = listState,
      modifier = contentModifier,
      contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = navBarHeight + 24.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      if (state.isLoading) {
        item {
          Box(
            modifier = Modifier.fillMaxWidth().height(180.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator()
          }
        }
      } else {
        if (!state.hasAnyData) {
          item {
            Text(
              text = stringResource(R.string.stats_empty_summary),
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
              modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp),
            )
          }
        }

        // Metric families: Skip Silence today, future families append their own card below.
        item {
          SkipSilenceMetricCard(state = state)
        }
      }
    }
  }
}

/**
 * Card for the Skip Silence metric family. Shows fixed Today / This week / This year insights
 * without any tabs or period navigation, so future metric families can reuse the same
 * three-column insight row inside their own card.
 */
@Composable
private fun SkipSilenceMetricCard(state: UserStatisticsUiState) {
  val cs = MaterialTheme.colorScheme
  Surface(
    shape = RoundedCornerShape(28.dp),
    color = cs.surface,
    tonalElevation = 0.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(20.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        xyz.mpv.rex.ui.icons.Icon(
          imageVector = xyz.mpv.rex.ui.icons.RexIcons.Speed,
          contentDescription = null,
          tint = cs.primary,
          modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = stringResource(R.string.pref_audio_skip_silence_title),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
      }

      Spacer(Modifier.height(16.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        InsightColumn(
          label = stringResource(R.string.stats_range_today),
          insight = state.skipSilenceToday,
          modifier = Modifier.weight(1f),
        )
        InsightColumn(
          label = stringResource(R.string.stats_range_week),
          insight = state.skipSilenceWeek,
          modifier = Modifier.weight(1f),
        )
        InsightColumn(
          label = stringResource(R.string.stats_range_year),
          insight = state.skipSilenceYear,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun InsightColumn(
  label: String,
  insight: SkipSilenceInsight,
  modifier: Modifier = Modifier,
) {
  val cs = MaterialTheme.colorScheme
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(16.dp))
      .background(cs.surfaceContainerHigh)
      .padding(horizontal = 8.dp, vertical = 12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = cs.onSurfaceVariant,
      maxLines = 1,
    )
    Spacer(Modifier.height(6.dp))
    Text(
      text = StatisticsFormatting.formatDuration(insight.savedMs),
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
      color = cs.primary,
      maxLines = 1,
    )
    Spacer(Modifier.height(2.dp))
    Text(
      text = formatSkipCount(insight.skips),
      style = MaterialTheme.typography.labelSmall,
      color = cs.onSurfaceVariant,
      maxLines = 1,
    )
  }
}

@Composable
private fun formatSkipCount(count: Long): String {
  val safeCount = count.coerceAtLeast(0L)
  return pluralStringResource(R.plurals.stats_skips, safeCount.toInt(), safeCount)
}
