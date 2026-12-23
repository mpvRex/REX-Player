package xyz.mpv.rex.database.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import xyz.mpv.rex.database.dao.UserStatDelta
import xyz.mpv.rex.database.dao.UserStatTotal
import xyz.mpv.rex.database.dao.UserStatisticsDao
import xyz.mpv.rex.database.entities.UserStatMetrics
import xyz.mpv.rex.database.entities.UserStatisticsEntity
import java.util.Calendar
import java.util.Locale

class UserStatisticsRepository(
  private val dao: UserStatisticsDao,
) {
  suspend fun recordMetric(
    metricKey: String,
    valueDelta: Long,
    countDelta: Long = 0L,
    nowMillis: Long = System.currentTimeMillis(),
  ) {
    val safeValue = valueDelta.coerceAtLeast(0L)
    val safeCount = countDelta.coerceAtLeast(0L)
    if (metricKey.isBlank() || (safeValue <= 0L && safeCount <= 0L)) return
    dao.addMetric(
      date = formatLocalDate(nowMillis),
      metricKey = metricKey,
      valueDelta = safeValue,
      countDelta = safeCount,
      updatedAt = nowMillis,
    )
  }

  suspend fun recordMetrics(
    deltas: List<UserStatDelta>,
    nowMillis: Long = System.currentTimeMillis(),
  ) {
    val sanitized = deltas.mapNotNull { delta ->
      val safeValue = delta.valueDelta.coerceAtLeast(0L)
      val safeCount = delta.countDelta.coerceAtLeast(0L)
      if (delta.metricKey.isBlank() || (safeValue <= 0L && safeCount <= 0L)) {
        null
      } else {
        UserStatDelta(
          metricKey = delta.metricKey,
          valueDelta = safeValue,
          countDelta = safeCount,
        )
      }
    }
    if (sanitized.isEmpty()) return
    dao.addMetrics(
      date = formatLocalDate(nowMillis),
      deltas = sanitized,
      updatedAt = nowMillis,
    )
  }

  suspend fun recordSkipSilenceSavings(
    trimSavedMs: Long,
    trimSkipCount: Long,
    fastForwardSavedMs: Long,
    fastForwardSkipCount: Long,
    subtitleFfSavedMs: Long = 0L,
    subtitleFfSkipCount: Long = 0L,
    nowMillis: Long = System.currentTimeMillis(),
  ) {
    recordMetrics(
      deltas = listOf(
        UserStatDelta(
          metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
          valueDelta = trimSavedMs,
          countDelta = trimSkipCount,
        ),
        UserStatDelta(
          metricKey = UserStatMetrics.SKIP_SILENCE_FF_SAVED_MS,
          valueDelta = fastForwardSavedMs,
          countDelta = fastForwardSkipCount,
        ),
        UserStatDelta(
          metricKey = UserStatMetrics.SKIP_SILENCE_SUB_FF_SAVED_MS,
          valueDelta = subtitleFfSavedMs,
          countDelta = subtitleFfSkipCount,
        ),
      ),
      nowMillis = nowMillis,
    )
  }

  suspend fun getDay(date: String): List<UserStatisticsEntity> = dao.getByDate(date)

  suspend fun getMetricForDay(date: String, metricKey: String): UserStatisticsEntity? =
    dao.getMetricByDate(date, metricKey)

  suspend fun getRange(startDate: String, endDate: String): List<UserStatisticsEntity> =
    dao.getByDateRange(startDate, endDate)

  suspend fun getMetricRange(
    metricKey: String,
    startDate: String,
    endDate: String,
  ): List<UserStatisticsEntity> = dao.getMetricByDateRange(metricKey, startDate, endDate)

  suspend fun getMetricsRange(
    metricKeys: List<String>,
    startDate: String,
    endDate: String,
  ): List<UserStatisticsEntity> {
    if (metricKeys.isEmpty()) return emptyList()
    return dao.getMetricsByDateRange(metricKeys, startDate, endDate)
  }

  suspend fun getTotalValueInRange(metricKey: String, startDate: String, endDate: String): Long =
    dao.getTotalValueInRange(metricKey, startDate, endDate)

  suspend fun getTotalValueInRange(
    metricKeys: List<String>,
    startDate: String,
    endDate: String,
  ): Long {
    if (metricKeys.isEmpty()) return 0L
    return dao.getTotalValueInRange(metricKeys, startDate, endDate)
  }

  suspend fun getTotalCountInRange(metricKey: String, startDate: String, endDate: String): Long =
    dao.getTotalCountInRange(metricKey, startDate, endDate)

  suspend fun getTotalCountInRange(
    metricKeys: List<String>,
    startDate: String,
    endDate: String,
  ): Long {
    if (metricKeys.isEmpty()) return 0L
    return dao.getTotalCountInRange(metricKeys, startDate, endDate)
  }

  suspend fun getCurrentWeekValue(
    metricKey: String,
    nowMillis: Long = System.currentTimeMillis(),
  ): Long {
    val (start, end) = currentIsoWeekBounds(nowMillis)
    return dao.getTotalValueInRange(metricKey, start, end)
  }

  suspend fun getCurrentWeekValue(
    metricKeys: List<String>,
    nowMillis: Long = System.currentTimeMillis(),
  ): Long {
    if (metricKeys.isEmpty()) return 0L
    val (start, end) = currentIsoWeekBounds(nowMillis)
    return dao.getTotalValueInRange(metricKeys, start, end)
  }

  suspend fun getSkipSilenceSavedMsInRange(startDate: String, endDate: String): Long =
    getTotalValueInRange(UserStatMetrics.SKIP_SILENCE_SAVED_MS_KEYS, startDate, endDate)

  suspend fun getCurrentWeekSkipSilenceSavedMs(nowMillis: Long = System.currentTimeMillis()): Long =
    getCurrentWeekValue(UserStatMetrics.SKIP_SILENCE_SAVED_MS_KEYS, nowMillis)

  suspend fun getAllTimeSkipSilenceSavedMs(): Long =
    dao.getAllTimeValue(UserStatMetrics.SKIP_SILENCE_SAVED_MS_KEYS)

  fun observeAllTimeSkipSilenceSavedMs(): Flow<Long> =
    dao.observeAllTimeValue(UserStatMetrics.SKIP_SILENCE_SAVED_MS_KEYS)

  suspend fun getAllTimeValue(metricKey: String): Long = dao.getAllTimeValue(metricKey)

  fun observeAllTimeValue(metricKey: String): Flow<Long> = dao.observeAllTimeValue(metricKey)

  suspend fun getAllTimeValue(metricKeys: List<String>): Long {
    if (metricKeys.isEmpty()) return 0L
    return dao.getAllTimeValue(metricKeys)
  }

  fun observeAllTimeValue(metricKeys: List<String>): Flow<Long> {
    if (metricKeys.isEmpty()) return flowOf(0L)
    return dao.observeAllTimeValue(metricKeys)
  }

  suspend fun getAllTimeTotals(): List<UserStatTotal> = dao.getAllTimeTotals()

  suspend fun getTotalsInRange(startDate: String, endDate: String): List<UserStatTotal> =
    dao.getTotalsInRange(startDate, endDate)

  suspend fun getAllDaily(): List<UserStatisticsEntity> = dao.getAllDaily()

  fun observeAllDaily(): Flow<List<UserStatisticsEntity>> = dao.observeAllDaily()

  suspend fun clearMetric(metricKey: String) = dao.clearMetric(metricKey)

  suspend fun clearAll() = dao.clearAll()

  companion object {
    fun formatLocalDate(epochMillis: Long): String {
      val cal = Calendar.getInstance().apply { timeInMillis = epochMillis }
      val year = cal.get(Calendar.YEAR)
      val month = cal.get(Calendar.MONTH) + 1
      val day = cal.get(Calendar.DAY_OF_MONTH)
      return String.format(Locale.US, "%04d-%02d-%02d", year, month, day)
    }

    /** Returns Monday..Sunday (`YYYY-MM-DD`) bounds for the week containing [epochMillis]. */
    fun currentIsoWeekBounds(epochMillis: Long): Pair<String, String> {
      val cal = Calendar.getInstance().apply {
        timeInMillis = epochMillis
        val daysSinceMonday = (get(Calendar.DAY_OF_WEEK) + 5) % 7
        add(Calendar.DAY_OF_YEAR, -daysSinceMonday)
      }
      val start = formatLocalDate(cal.timeInMillis)
      cal.add(Calendar.DAY_OF_YEAR, 6)
      val end = formatLocalDate(cal.timeInMillis)
      return start to end
    }
  }
}
