package xyz.mpv.rex.ui.preferences

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.koin.core.context.GlobalContext
import xyz.mpv.rex.database.entities.UserStatMetrics
import xyz.mpv.rex.database.entities.UserStatisticsEntity
import xyz.mpv.rex.database.repository.UserStatisticsRepository

/** Totals for one metric family within a time window. */
data class SkipSilenceInsight(
  val savedMs: Long = 0L,
  val skips: Long = 0L,
)

data class UserStatisticsUiState(
  /** Skip Silence insight per fixed period; no navigation, all shown on one screen. */
  val skipSilenceToday: SkipSilenceInsight = SkipSilenceInsight(),
  val skipSilenceWeek: SkipSilenceInsight = SkipSilenceInsight(),
  val skipSilenceYear: SkipSilenceInsight = SkipSilenceInsight(),
  /** True when there is at least one non-zero value/count across all time. */
  val hasAnyData: Boolean = false,
  val isLoading: Boolean = true,
)

/**
 * Coordinator for the Statistics screen.
 *
 * Reads [UserStatisticsRepository.observeAllDaily] once and derives every displayed
 * aggregation from it, so playback writes and resets update the screen live without needing
 * an explicit refresh. The screen is a flat list of per-family insight cards; Skip Silence is
 * the first family, and future metrics can add their own windowed totals the same way.
 */
class UserStatisticsViewModel(
  private val repository: UserStatisticsRepository,
  private val nowProvider: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

  private val _uiState = MutableStateFlow(UserStatisticsUiState())
  val uiState: StateFlow<UserStatisticsUiState> = _uiState.asStateFlow()

  private var latestDaily: List<UserStatisticsEntity> = emptyList()

  init {
    observeStatistics()
  }

  private fun observeStatistics() {
    viewModelScope.launch {
      repository.observeAllDaily().collectLatest { daily ->
        latestDaily = daily
        rebuildState(daily)
      }
    }
  }

  /** Re-derives the current state (e.g. on resume after a date rollover). */
  fun refresh() {
    rebuildState(latestDaily)
  }

  fun requestClearAll() {
    viewModelScope.launch {
      repository.clearAll()
    }
  }

  /** Future extension point: reset a single metric family, e.g. skip silence. */
  fun clearMetric(metricKey: String) {
    viewModelScope.launch {
      repository.clearMetric(metricKey)
    }
  }

  private fun rebuildState(daily: List<UserStatisticsEntity>) {
    val now = nowProvider()
    val todayKey = StatisticsFormatting.dateKey(now)
    val (weekStart, weekEnd) = StatisticsFormatting.weekBounds(now)
    val (yearStart, yearEnd) = StatisticsFormatting.yearBounds(now)

    _uiState.value = UserStatisticsUiState(
      skipSilenceToday = skipSilenceInRange(daily, todayKey, todayKey),
      skipSilenceWeek = skipSilenceInRange(daily, weekStart, weekEnd),
      skipSilenceYear = skipSilenceInRange(daily, yearStart, yearEnd),
      hasAnyData = daily.any { it.value > 0L || it.count > 0L },
      isLoading = false,
    )
  }

  private fun skipSilenceInRange(
    daily: List<UserStatisticsEntity>,
    startDate: String,
    endDate: String,
  ): SkipSilenceInsight {
    val rows = daily.filter {
      it.metricKey in UserStatMetrics.SKIP_SILENCE_SAVED_MS_KEYS &&
        it.date >= startDate && it.date <= endDate
    }
    return SkipSilenceInsight(
      savedMs = rows.sumOf { it.value },
      skips = rows.sumOf { it.count },
    )
  }

  companion object {
    fun factory(): ViewModelProvider.Factory = viewModelFactory {
      initializer {
        val repository: UserStatisticsRepository = GlobalContext.get().get()
        UserStatisticsViewModel(repository)
      }
    }
  }
}
