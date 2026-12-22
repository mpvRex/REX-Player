package xyz.mpv.rex.ui.preferences

import xyz.mpv.rex.database.entities.UserStatisticsEntity
import xyz.mpv.rex.database.repository.UserStatisticsRepository
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Pure formatting and aggregation helpers for the Statistics screen.
 *
 * Kept free of Android/Compose dependencies so the logic can be unit tested on the JVM and
 * reused by any future statistics UI.
 */
object StatisticsFormatting {
  private const val MINUTE_MS = 60_000L
  private const val HOUR_MS = 60 * MINUTE_MS

  /**
   * Adaptive duration for saved-time totals:
   * - `0s` (also for zero/negative values)
   * - `42s` (sub-minute, rounded to nearest second)
   * - `3m 15s` or `3m`
   * - `1h 12m` or `1h`
   */
  fun formatDurationSaved(ms: Long): String {
    if (ms <= 0L) return "0s"

    val totalSeconds = ((ms.toDouble() / 1000.0).roundToLong()).coerceAtLeast(1L)
    if (totalSeconds < 60L) return "${totalSeconds}s"

    val totalMinutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    if (totalMinutes < 60L) {
      return if (seconds == 0L) "${totalMinutes}m" else "${totalMinutes}m ${seconds}s"
    }

    val hours = totalMinutes / 60L
    val minutes = totalMinutes % 60L
    return if (minutes == 0L) "${hours}h" else "${hours}h ${minutes}m"
  }
}

/** Selected time window on the Statistics screen. */
enum class StatisticsRange {
  TODAY,
  WEEK,
  ALL_TIME,
}

/** One day bucket of the weekly chart, always in Monday..Sunday order. */
data class DailyStatBucket(
  val date: String,
  val value: Long,
)

/**
 * Computes the Monday..Sunday date keys for the week containing [anchorEpochMillis].
 * Delegates the calendar math to [UserStatisticsRepository.currentIsoWeekBounds] so UI and
 * storage agree on local-timezone week boundaries.
 */
fun weekDateKeys(anchorEpochMillis: Long): List<String> {
  val (start, end) = UserStatisticsRepository.currentIsoWeekBounds(anchorEpochMillis)
  val keys = mutableListOf<String>()
  var cursor = parseDateMillis(start)
  val endMillis = parseDateMillis(end)
  while (cursor != null && endMillis != null && cursor <= endMillis) {
    keys.add(UserStatisticsRepository.formatLocalDate(cursor))
    cursor =
      Calendar.getInstance().apply {
        timeInMillis = cursor
        add(Calendar.DAY_OF_YEAR, 1)
      }.timeInMillis
  }
  return keys
}

/**
 * 7-day buckets (Mon..Sun) for the week containing [anchorEpochMillis], missing days = 0L.
 * When [metricKeys] is `null` all metric families are summed; pass a family's keys to chart
 * that family only.
 */
fun buildWeekBuckets(
  anchorEpochMillis: Long,
  dailyStats: List<UserStatisticsEntity>,
  metricKeys: List<String>? = null,
): List<DailyStatBucket> {
  val keys = weekDateKeys(anchorEpochMillis)
  val valueByDate = dailyStats
    .asSequence()
    .filter { metricKeys == null || it.metricKey in metricKeys }
    .filter { it.date in keys }
    .groupBy { it.date }
    .mapValues { (_, rows) -> rows.sumOf { it.value } }

  return keys.map { date ->
    DailyStatBucket(
      date = date,
      value = valueByDate[date] ?: 0L,
    )
  }
}

/**
 * Shifts a week anchor by [deltaWeeks] without ever moving past the current week.
 * Returns the anchor for the new week (start-of-week local time).
 */
fun shiftWeekAnchor(
  anchorEpochMillis: Long,
  deltaWeeks: Int,
  nowEpochMillis: Long = System.currentTimeMillis(),
): Long {
  if (deltaWeeks == 0) return anchorEpochMillis

  val currentWeekStart = weekStartMillis(nowEpochMillis)
  val targetStart =
    Calendar.getInstance().apply {
      timeInMillis = weekStartMillis(anchorEpochMillis)
      add(Calendar.DAY_OF_YEAR, deltaWeeks * 7)
    }.timeInMillis

  return minOf(targetStart, currentWeekStart)
}

/** Local-time Monday 00:00 of the week containing [epochMillis]. */
fun weekStartMillis(epochMillis: Long): Long {
  val (start, _) = UserStatisticsRepository.currentIsoWeekBounds(epochMillis)
  return parseDateMillis(start) ?: epochMillis
}

/** Parses a `YYYY-MM-DD` local date to local-midnight epoch millis. */
fun parseDateMillis(date: String): Long? {
  val parts = date.split("-")
  if (parts.size != 3) return null
  val year = parts[0].toIntOrNull() ?: return null
  val month = parts[1].toIntOrNull() ?: return null
  val day = parts[2].toIntOrNull() ?: return null
  return Calendar.getInstance().apply {
    clear()
    set(year, month - 1, day)
  }.timeInMillis
}

/**
 * Human label for a week range, e.g. `Dec 15 – 21, 2026` or `Dec 29, 2026 – Jan 4, 2027`.
 */
fun formatWeekRangeLabel(buckets: List<DailyStatBucket>): String {
  if (buckets.isEmpty()) return ""
  val first = parseDateMillis(buckets.first().date) ?: return buckets.first().date
  val last = parseDateMillis(buckets.last().date) ?: return buckets.last().date

  val calFirst = Calendar.getInstance().apply { timeInMillis = first }
  val calLast = Calendar.getInstance().apply { timeInMillis = last }
  val sameMonth = calFirst.get(Calendar.YEAR) == calLast.get(Calendar.YEAR) &&
    calFirst.get(Calendar.MONTH) == calLast.get(Calendar.MONTH)
  val sameYear = calFirst.get(Calendar.YEAR) == calLast.get(Calendar.YEAR)

  return when {
    sameMonth -> String.format(
      Locale.getDefault(),
      "%s %d – %d, %d",
      calFirst.monthNameShort(),
      calFirst.get(Calendar.DAY_OF_MONTH),
      calLast.get(Calendar.DAY_OF_MONTH),
      calFirst.get(Calendar.YEAR),
    )
    sameYear -> String.format(
      Locale.getDefault(),
      "%s %d – %s %d, %d",
      calFirst.monthNameShort(),
      calFirst.get(Calendar.DAY_OF_MONTH),
      calLast.monthNameShort(),
      calLast.get(Calendar.DAY_OF_MONTH),
      calFirst.get(Calendar.YEAR),
    )
    else -> String.format(
      Locale.getDefault(),
      "%s %d, %d – %s %d, %d",
      calFirst.monthNameShort(),
      calFirst.get(Calendar.DAY_OF_MONTH),
      calFirst.get(Calendar.YEAR),
      calLast.monthNameShort(),
      calLast.get(Calendar.DAY_OF_MONTH),
      calLast.get(Calendar.YEAR),
    )
  }
}

/** Short locale-aware weekday label (e.g. Mon..Sun) for a `YYYY-MM-DD` key; empty if unparsable. */
fun weekdayShortLabel(date: String): String {
  val millis = parseDateMillis(date) ?: return ""
  return Calendar.getInstance().apply { timeInMillis = millis }.dayNameShort()
}

private fun Calendar.monthNameShort(): String =
  String.format(Locale.getDefault(), "%tb", time)

private fun Calendar.dayNameShort(): String =
  String.format(Locale.getDefault(), "%ta", time)
