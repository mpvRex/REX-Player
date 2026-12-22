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

data class UserStatisticsUiState(
  val selectedRange: StatisticsRange = StatisticsRange.WEEK,
  val weekAnchorMillis: Long = System.currentTimeMillis(),
  val isCurrentWeek: Boolean = true,
  val weekBuckets: List<DailyStatBucket> = emptyList(),
  val selectedDayDate: String? = null,
  val selectedDayValue: Long = 0L,
  /** Total across all metric families for the currently selected range (hero number). */
  val heroValue: Long = 0L,
  /** Skip Silence totals for the currently selected range. */
  val skipSilenceTotalMs: Long = 0L,
  val skipSilenceTrimSavedMs: Long = 0L,
  val skipSilenceTrimSkips: Long = 0L,
  val skipSilenceFastForwardSavedMs: Long = 0L,
  val skipSilenceFastForwardSkips: Long = 0L,
  val skipSilenceTotalSkips: Long = 0L,
  /** True when there is at least one non-zero value/count across all time. */
  val hasAnyData: Boolean = false,
  val isLoading: Boolean = true,
)

/**
 * Coordinator for the Statistics screen.
 *
 * Reads [UserStatisticsRepository.observeAllDaily] once and derives every displayed
 * aggregation from it, so playback writes and resets update the screen live without needing
 * an explicit refresh. The hero total and weekly chart span all metric families; per-family
 * cards (Skip Silence today, future metrics later) read their own keys from the same daily
 * snapshot.
 */
class UserStatisticsViewModel(
  private val repository: UserStatisticsRepository,
  private val nowProvider: () -> Long = { System.currentTimeMillis() },
) : ViewModel() {

  private val _uiState = MutableStateFlow(UserStatisticsUiState())
  val uiState: StateFlow<UserStatisticsUiState> = _uiState.asStateFlow()

  private var latestDaily: List<UserStatisticsEntity> = emptyList()

  init {
    val now = nowProvider()
    val currentWeekStart = weekStartMillis(now)
    _uiState.value = _uiState.value.copy(
      selectedRange = StatisticsRange.WEEK,
      weekAnchorMillis = currentWeekStart,
      isCurrentWeek = true,
    )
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

  /** Re-derives the current state (e.g. on resume) without changing the selected range. */
  fun refresh() {
    rebuildState(latestDaily)
  }

  fun selectRange(range: StatisticsRange) {
    _uiState.value = _uiState.value.copy(selectedRange = range, selectedDayDate = null)
    rebuildState(latestDaily)
  }

  fun selectWeek(weekAnchorMillis: Long) {
    val now = nowProvider()
    val currentWeekStart = weekStartMillis(now)
    val clamped = minOf(weekStartMillis(weekAnchorMillis), currentWeekStart)
    _uiState.value = _uiState.value.copy(
      selectedRange = StatisticsRange.WEEK,
      weekAnchorMillis = clamped,
      selectedDayDate = null,
    )
    rebuildState(latestDaily)
  }

  fun previousWeek() {
    val state = _uiState.value
    selectWeek(shiftWeekAnchor(state.weekAnchorMillis, -1, nowProvider()))
  }

  fun nextWeek() {
    val state = _uiState.value
    if (!state.isCurrentWeek) {
      selectWeek(shiftWeekAnchor(state.weekAnchorMillis, 1, nowProvider()))
    }
  }

  fun selectDay(date: String?) {
    val state = _uiState.value
    if (date == null) {
      _uiState.value = state.copy(selectedDayDate = null, selectedDayValue = 0L)
      return
    }
    val bucket = state.weekBuckets.firstOrNull { it.date == date } ?: return
    val isDeselecting = state.selectedDayDate == date
    _uiState.value = state.copy(
      selectedDayDate = if (isDeselecting) null else date,
      selectedDayValue = if (isDeselecting) 0L else bucket.value,
    )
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
    val today = UserStatisticsRepository.formatLocalDate(now)
    val state = _uiState.value
    val currentWeekStart = weekStartMillis(now)
    val anchor = minOf(weekStartMillis(state.weekAnchorMillis), currentWeekStart)

    // The weekly chart and hero total aggregate every metric family recorded in the table,
    // so new metricKey families appear automatically without touching this screen.
    val weekBuckets = buildWeekBuckets(anchor, daily)
    val hasAnyData = daily.any { it.value > 0L || it.count > 0L }

    val rangeTotal = totalsForRange(state.selectedRange, today, anchor, daily)
    val (rangeStart, rangeEnd) = rangeDateBounds(state.selectedRange, today, anchor)
    val skipTotals = if (rangeStart == null || rangeEnd == null) {
      daily.filter { it.metricKey in UserStatMetrics.SKIP_SILENCE_SAVED_MS_KEYS }
    } else {
      daily.filter {
        it.metricKey in UserStatMetrics.SKIP_SILENCE_SAVED_MS_KEYS &&
          it.date >= rangeStart && it.date <= rangeEnd
      }
    }

    val trimRows = skipTotals.filter { it.metricKey == UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS }
    val ffRows = skipTotals.filter { it.metricKey == UserStatMetrics.SKIP_SILENCE_FF_SAVED_MS }
    val trimSaved = trimRows.sumOf { it.value }
    val trimSkips = trimRows.sumOf { it.count }
    val ffSaved = ffRows.sumOf { it.value }
    val ffSkips = ffRows.sumOf { it.count }

    val selectedDayDate = state.selectedDayDate?.takeIf { date ->
      weekBuckets.any { it.date == date }
    }
    val selectedDayValue = weekBuckets.firstOrNull { it.date == selectedDayDate }?.value ?: 0L

    _uiState.value = state.copy(
      weekAnchorMillis = anchor,
      isCurrentWeek = anchor == currentWeekStart,
      weekBuckets = weekBuckets,
      selectedDayDate = selectedDayDate,
      selectedDayValue = selectedDayValue,
      heroValue = rangeTotal,
      skipSilenceTotalMs = trimSaved + ffSaved,
      skipSilenceTrimSavedMs = trimSaved,
      skipSilenceTrimSkips = trimSkips,
      skipSilenceFastForwardSavedMs = ffSaved,
      skipSilenceFastForwardSkips = ffSkips,
      skipSilenceTotalSkips = trimSkips + ffSkips,
      hasAnyData = hasAnyData,
      isLoading = false,
    )
  }

  private fun totalsForRange(
    range: StatisticsRange,
    today: String,
    weekAnchor: Long,
    daily: List<UserStatisticsEntity>,
  ): Long {
    val (start, end) = rangeDateBounds(range, today, weekAnchor)
    return daily
      .filter { start == null || it.date >= start }
      .filter { end == null || it.date <= end }
      .sumOf { it.value }
  }

  private fun rangeDateBounds(
    range: StatisticsRange,
    today: String,
    weekAnchor: Long,
  ): Pair<String?, String?> = when (range) {
    StatisticsRange.TODAY -> today to today
    StatisticsRange.WEEK -> weekDateKeys(weekAnchor).let { keys ->
      keys.firstOrNull() to keys.lastOrNull()
    }
    StatisticsRange.ALL_TIME -> null to null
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
