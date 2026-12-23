package xyz.mpv.rex.ui.preferences

import xyz.mpv.rex.database.repository.UserStatisticsRepository
import java.util.Calendar
import kotlin.math.roundToLong

/**
 * Pure formatting and date-bounds helpers for the Statistics screen.
 *
 * Kept free of Android/Compose dependencies so the logic can be unit tested on the JVM and
 * reused by any future statistics UI.
 */
object StatisticsFormatting {
  private const val MINUTE_MS = 60_000L
  private const val HOUR_MS = 60 * MINUTE_MS

  /**
   * Adaptive duration:
   * - `0s` (also for zero/negative values)
   * - `42s` (sub-minute, rounded to nearest second)
   * - `3m 15s` or `3m`
   * - `1h 12m` or `1h`
   */
  fun formatDuration(ms: Long): String {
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

  /** `YYYY-MM-DD` for the local calendar day containing [epochMillis]. */
  fun dateKey(epochMillis: Long): String =
    UserStatisticsRepository.formatLocalDate(epochMillis)

  /** Monday..Sunday `YYYY-MM-DD` bounds for the local week containing [epochMillis]. */
  fun weekBounds(epochMillis: Long): Pair<String, String> =
    UserStatisticsRepository.currentIsoWeekBounds(epochMillis)

  /** Jan 1..Dec 31 `YYYY-MM-DD` bounds for the local calendar year containing [epochMillis]. */
  fun yearBounds(epochMillis: Long): Pair<String, String> {
    val cal = Calendar.getInstance().apply {
      timeInMillis = epochMillis
      set(Calendar.MONTH, Calendar.JANUARY)
      set(Calendar.DAY_OF_MONTH, 1)
    }
    val start = UserStatisticsRepository.formatLocalDate(cal.timeInMillis)
    cal.set(Calendar.MONTH, Calendar.DECEMBER)
    cal.set(Calendar.DAY_OF_MONTH, 31)
    val end = UserStatisticsRepository.formatLocalDate(cal.timeInMillis)
    return start to end
  }
}
