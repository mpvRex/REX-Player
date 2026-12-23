package xyz.mpv.rex.database.entities

import androidx.room.Entity
import androidx.room.Index

/**
 * Daily bucket for extensible user statistics.
 *
 * Storing one row per local calendar day (`YYYY-MM-DD`) and [metricKey] supports exact daily
 * lookups, arbitrary weekly/monthly range sums, and all-time totals without schema migrations
 * when new metrics are added.
 */
@Entity(
  tableName = "user_statistics",
  primaryKeys = ["date", "metricKey"],
  indices = [Index(value = ["metricKey", "date"])],
)
data class UserStatisticsEntity(
  val date: String,
  val metricKey: String,
  val value: Long = 0L,
  val count: Long = 0L,
  val updatedAt: Long = 0L,
)

/**
 * Canonical metric keys stored in [UserStatisticsEntity].
 */
object UserStatMetrics {
  const val SKIP_SILENCE_TRIM_SAVED_MS = "skip_silence.trim_saved_ms"
  const val SKIP_SILENCE_FF_SAVED_MS = "skip_silence.ff_saved_ms"
  const val SKIP_SILENCE_SUB_FF_SAVED_MS = "skip_silence.sub_ff_saved_ms"

  val SKIP_SILENCE_SAVED_MS_KEYS = listOf(
    SKIP_SILENCE_TRIM_SAVED_MS,
    SKIP_SILENCE_FF_SAVED_MS,
    SKIP_SILENCE_SUB_FF_SAVED_MS,
  )
}
