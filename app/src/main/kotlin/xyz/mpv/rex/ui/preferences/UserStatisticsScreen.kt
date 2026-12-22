package xyz.mpv.rex.ui.preferences

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Timer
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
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
import xyz.mpv.rex.ui.preferences.components.ExpressiveSegmentedButton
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

    // Refresh the "today"/current-week bounds when returning to the screen (e.g. after
    // midnight) without waiting for a database change.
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
      onRangeSelected = viewModel::selectRange,
      onPreviousWeek = viewModel::previousWeek,
      onNextWeek = viewModel::nextWeek,
      onDaySelected = viewModel::selectDay,
      onConfirmReset = viewModel::requestClearAll,
    )
  }
}

@Composable
fun UserStatisticsScreenContent(
  state: UserStatisticsUiState,
  onBack: () -> Unit,
  onRangeSelected: (StatisticsRange) -> Unit,
  onPreviousWeek: () -> Unit,
  onNextWeek: () -> Unit,
  onDaySelected: (String?) -> Unit,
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
      item {
        ExpressiveSegmentedButton(
          options = listOf(
            stringResource(R.string.stats_range_today),
            stringResource(R.string.stats_range_week),
            stringResource(R.string.stats_range_all_time),
          ),
          selectedIndex = state.selectedRange.ordinal,
          onSelect = { index -> onRangeSelected(StatisticsRange.entries[index]) },
          modifier = Modifier.fillMaxWidth(),
          showCheckIcon = false,
        )
      }

      if (state.selectedRange == StatisticsRange.WEEK) {
        item {
          WeekStepper(
            state = state,
            onPreviousWeek = onPreviousWeek,
            onNextWeek = onNextWeek,
          )
        }
      }

      if (state.isLoading) {
        item {
          Box(
            modifier = Modifier.fillMaxWidth().height(180.dp),
            contentAlignment = Alignment.Center,
          ) {
            CircularProgressIndicator()
          }
        }
      } else if (!state.hasAnyData) {
        item {
          EmptyStatisticsCard()
        }
      } else {
        item {
          HeroSummaryCard(state = state)
        }

        if (state.selectedRange == StatisticsRange.WEEK) {
          item {
            WeeklyBarChart(
              state = state,
              onDaySelected = onDaySelected,
            )
          }
        }

        item {
          Text(
            text = stringResource(R.string.stats_section_metrics),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 4.dp),
          )
        }

        item {
          SkipSilenceMetricCard(state = state)
        }
      }
    }
  }
}

@Composable
private fun WeekStepper(
  state: UserStatisticsUiState,
  onPreviousWeek: () -> Unit,
  onNextWeek: () -> Unit,
) {
  val label = remember(state.weekBuckets) { formatWeekRangeLabel(state.weekBuckets) }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(24.dp))
      .background(MaterialTheme.colorScheme.surface)
      .padding(horizontal = 8.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    IconButton(onClick = onPreviousWeek) {
      Icon(
        imageVector = Icons.Filled.ChevronLeft,
        contentDescription = stringResource(R.string.stats_week_previous),
      )
    }
    Text(
      text = label,
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
      textAlign = TextAlign.Center,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.weight(1f),
    )
    IconButton(
      onClick = onNextWeek,
      enabled = !state.isCurrentWeek,
    ) {
      Icon(
        imageVector = Icons.Filled.ChevronRight,
        contentDescription = stringResource(R.string.stats_week_next),
        tint = if (state.isCurrentWeek) {
          MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        } else {
          MaterialTheme.colorScheme.onSurface
        },
      )
    }
  }
}

@Composable
private fun HeroSummaryCard(state: UserStatisticsUiState) {
  Surface(
    shape = RoundedCornerShape(28.dp),
    color = MaterialTheme.colorScheme.surface,
    tonalElevation = 0.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(24.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          imageVector = Icons.Outlined.Timer,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = stringResource(R.string.stats_total),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Spacer(Modifier.height(8.dp))
      Text(
        text = StatisticsFormatting.formatDurationSaved(state.heroValue),
        style = MaterialTheme.typography.displayMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        text = when (state.selectedRange) {
          StatisticsRange.TODAY -> stringResource(R.string.stats_range_today)
          StatisticsRange.WEEK -> formatWeekRangeLabel(state.weekBuckets)
          StatisticsRange.ALL_TIME -> stringResource(R.string.stats_range_all_time)
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun WeeklyBarChart(
  state: UserStatisticsUiState,
  onDaySelected: (String?) -> Unit,
) {
  val cs = MaterialTheme.colorScheme
  val today = UserStatisticsRepository.formatLocalDate(System.currentTimeMillis())
  val maxValue = state.weekBuckets.maxOfOrNull { it.value }?.coerceAtLeast(1L) ?: 1L
  val selectedBucket = state.weekBuckets.firstOrNull { it.date == state.selectedDayDate }

  Surface(
    shape = RoundedCornerShape(28.dp),
    color = cs.surface,
    tonalElevation = 0.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.padding(20.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = stringResource(R.string.stats_week_chart_title),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold,
        )
        if (selectedBucket != null) {
          Text(
            text = "${weekdayShortLabel(selectedBucket.date)}: " +
              StatisticsFormatting.formatDurationSaved(selectedBucket.value),
            style = MaterialTheme.typography.labelMedium,
            color = cs.primary,
          )
        }
      }
      Spacer(Modifier.height(16.dp))

      if (maxValue <= 1L && state.weekBuckets.all { it.value <= 0L }) {
        Text(
          text = stringResource(R.string.stats_week_chart_empty),
          style = MaterialTheme.typography.bodyMedium,
          color = cs.onSurfaceVariant,
          modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
          textAlign = TextAlign.Center,
        )
      } else {
        Row(
          modifier = Modifier.fillMaxWidth().height(168.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.Bottom,
        ) {
          state.weekBuckets.forEach { bucket ->
            val isToday = bucket.date == today && state.isCurrentWeek
            val isSelected = bucket.date == state.selectedDayDate
            val fraction = (bucket.value.coerceAtLeast(0L).toFloat() / maxValue.toFloat())
              .coerceIn(0f, 1f)
            val dayLabel = weekdayShortLabel(bucket.date)
            val dayValue = StatisticsFormatting.formatDurationSaved(bucket.value)
            val description = "$dayLabel: $dayValue"

            Column(
              modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) {
                  onDaySelected(if (isSelected) null else bucket.date)
                }
                .semantics { contentDescription = description },
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement = Arrangement.Bottom,
            ) {
              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .weight(1f),
                contentAlignment = Alignment.BottomCenter,
              ) {
                val minFraction = if (bucket.value > 0L) 0.04f else 0.02f
                Box(
                  modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(fraction.coerceAtLeast(minFraction))
                    .clip(RoundedCornerShape(percent = 50))
                    .background(
                      when {
                        isSelected -> cs.tertiary
                        isToday -> cs.primary
                        else -> cs.primary.copy(alpha = 0.38f)
                      },
                    ),
                )
              }
              Spacer(Modifier.height(8.dp))
              Text(
                text = dayLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (isToday) cs.primary else cs.onSurfaceVariant,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun EmptyStatisticsCard() {
  Surface(
    shape = RoundedCornerShape(28.dp),
    color = MaterialTheme.colorScheme.surface,
    tonalElevation = 0.dp,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().padding(28.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Icon(
        imageVector = Icons.Outlined.Timer,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(36.dp),
      )
      Spacer(Modifier.height(12.dp))
      Text(
        text = stringResource(R.string.stats_empty_title),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        text = stringResource(R.string.stats_empty_summary),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
    }
  }
}

/**
 * Card for the Skip Silence metric family. Future metric families can add their own
 * `MetricCard` composable reading their keys from the same `UiState`/daily snapshot.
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
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.pref_audio_skip_silence_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            text = stringResource(R.string.stats_total),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
          )
        }
        Text(
          text = StatisticsFormatting.formatDurationSaved(state.skipSilenceTotalMs),
          style = MaterialTheme.typography.headlineSmall,
          fontWeight = FontWeight.Bold,
          color = cs.primary,
        )
      }

      Spacer(Modifier.height(16.dp))
      MetricBreakdownRow(
        label = stringResource(R.string.pref_audio_skip_silence_mode_trim),
        savedText = StatisticsFormatting.formatDurationSaved(state.skipSilenceTrimSavedMs),
        countText = formatSkipCount(state.skipSilenceTrimSkips),
      )
      Spacer(Modifier.height(8.dp))
      MetricBreakdownRow(
        label = stringResource(R.string.pref_audio_skip_silence_mode_fast_forward),
        savedText = StatisticsFormatting.formatDurationSaved(state.skipSilenceFastForwardSavedMs),
        countText = formatSkipCount(state.skipSilenceFastForwardSkips),
      )
      Spacer(Modifier.height(12.dp))
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(R.string.stats_skip_silence_total_skips),
          style = MaterialTheme.typography.bodyMedium,
          color = cs.onSurfaceVariant,
        )
        Text(
          text = formatSkipCount(state.skipSilenceTotalSkips),
          style = MaterialTheme.typography.titleSmall,
          fontWeight = FontWeight.SemiBold,
        )
      }
    }
  }
}

@Composable
private fun MetricBreakdownRow(
  label: String,
  savedText: String,
  countText: String,
) {
  val cs = MaterialTheme.colorScheme
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(cs.surfaceContainerHigh)
      .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
      )
      Text(
        text = countText,
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
      )
    }
    Text(
      text = savedText,
      style = MaterialTheme.typography.titleMedium,
      fontWeight = FontWeight.SemiBold,
    )
  }
}

@Composable
private fun formatSkipCount(count: Long): String {
  val safeCount = count.coerceAtLeast(0L)
  return pluralStringResource(R.plurals.stats_skips, safeCount.toInt(), safeCount)
}
