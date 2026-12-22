package xyz.mpv.rex.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import xyz.mpv.rex.database.entities.UserStatisticsEntity

data class UserStatDelta(
  val metricKey: String,
  val valueDelta: Long = 0L,
  val countDelta: Long = 0L,
)

data class UserStatTotal(
  val metricKey: String,
  val totalValue: Long,
  val totalCount: Long,
)

@Dao
interface UserStatisticsDao {
  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertIfAbsent(entity: UserStatisticsEntity): Long

  @Query(
    """
    UPDATE user_statistics
    SET value = value + :valueDelta,
        count = count + :countDelta,
        updatedAt = :updatedAt
    WHERE date = :date AND metricKey = :metricKey
    """,
  )
  suspend fun incrementExisting(
    date: String,
    metricKey: String,
    valueDelta: Long,
    countDelta: Long,
    updatedAt: Long,
  ): Int

  @Transaction
  suspend fun addMetric(
    date: String,
    metricKey: String,
    valueDelta: Long,
    countDelta: Long,
    updatedAt: Long,
  ) {
    val rowId = insertIfAbsent(
      UserStatisticsEntity(
        date = date,
        metricKey = metricKey,
        value = valueDelta,
        count = countDelta,
        updatedAt = updatedAt,
      ),
    )
    if (rowId == -1L) {
      incrementExisting(
        date = date,
        metricKey = metricKey,
        valueDelta = valueDelta,
        countDelta = countDelta,
        updatedAt = updatedAt,
      )
    }
  }

  @Transaction
  suspend fun addMetrics(
    date: String,
    deltas: List<UserStatDelta>,
    updatedAt: Long,
  ) {
    for (delta in deltas) {
      addMetric(
        date = date,
        metricKey = delta.metricKey,
        valueDelta = delta.valueDelta,
        countDelta = delta.countDelta,
        updatedAt = updatedAt,
      )
    }
  }

  @Query("SELECT * FROM user_statistics WHERE date = :date ORDER BY metricKey ASC")
  suspend fun getByDate(date: String): List<UserStatisticsEntity>

  @Query("SELECT * FROM user_statistics WHERE date = :date AND metricKey = :metricKey LIMIT 1")
  suspend fun getMetricByDate(date: String, metricKey: String): UserStatisticsEntity?

  @Query("SELECT * FROM user_statistics WHERE date >= :startDate AND date <= :endDate ORDER BY date ASC, metricKey ASC")
  suspend fun getByDateRange(startDate: String, endDate: String): List<UserStatisticsEntity>

  @Query(
    """
    SELECT * FROM user_statistics
    WHERE metricKey = :metricKey AND date >= :startDate AND date <= :endDate
    ORDER BY date ASC
    """,
  )
  suspend fun getMetricByDateRange(
    metricKey: String,
    startDate: String,
    endDate: String,
  ): List<UserStatisticsEntity>

  @Query(
    """
    SELECT * FROM user_statistics
    WHERE metricKey IN (:metricKeys) AND date >= :startDate AND date <= :endDate
    ORDER BY date ASC, metricKey ASC
    """,
  )
  suspend fun getMetricsByDateRange(
    metricKeys: List<String>,
    startDate: String,
    endDate: String,
  ): List<UserStatisticsEntity>

  @Query(
    """
    SELECT COALESCE(SUM(value), 0) FROM user_statistics
    WHERE metricKey = :metricKey AND date >= :startDate AND date <= :endDate
    """,
  )
  suspend fun getTotalValueInRange(metricKey: String, startDate: String, endDate: String): Long

  @Query(
    """
    SELECT COALESCE(SUM(value), 0) FROM user_statistics
    WHERE metricKey IN (:metricKeys) AND date >= :startDate AND date <= :endDate
    """,
  )
  suspend fun getTotalValueInRange(
    metricKeys: List<String>,
    startDate: String,
    endDate: String,
  ): Long

  @Query(
    """
    SELECT COALESCE(SUM(count), 0) FROM user_statistics
    WHERE metricKey = :metricKey AND date >= :startDate AND date <= :endDate
    """,
  )
  suspend fun getTotalCountInRange(metricKey: String, startDate: String, endDate: String): Long

  @Query(
    """
    SELECT COALESCE(SUM(count), 0) FROM user_statistics
    WHERE metricKey IN (:metricKeys) AND date >= :startDate AND date <= :endDate
    """,
  )
  suspend fun getTotalCountInRange(
    metricKeys: List<String>,
    startDate: String,
    endDate: String,
  ): Long

  @Query("SELECT COALESCE(SUM(value), 0) FROM user_statistics WHERE metricKey = :metricKey")
  suspend fun getAllTimeValue(metricKey: String): Long

  @Query("SELECT COALESCE(SUM(value), 0) FROM user_statistics WHERE metricKey = :metricKey")
  fun observeAllTimeValue(metricKey: String): Flow<Long>

  @Query("SELECT COALESCE(SUM(value), 0) FROM user_statistics WHERE metricKey IN (:metricKeys)")
  suspend fun getAllTimeValue(metricKeys: List<String>): Long

  @Query("SELECT COALESCE(SUM(value), 0) FROM user_statistics WHERE metricKey IN (:metricKeys)")
  fun observeAllTimeValue(metricKeys: List<String>): Flow<Long>

  @Query("SELECT COALESCE(SUM(count), 0) FROM user_statistics WHERE metricKey IN (:metricKeys)")
  suspend fun getAllTimeCount(metricKeys: List<String>): Long

  @Query(
    """
    SELECT metricKey, COALESCE(SUM(value), 0) AS totalValue, COALESCE(SUM(count), 0) AS totalCount
    FROM user_statistics
    GROUP BY metricKey
    ORDER BY metricKey ASC
    """,
  )
  suspend fun getAllTimeTotals(): List<UserStatTotal>

  @Query(
    """
    SELECT metricKey, COALESCE(SUM(value), 0) AS totalValue, COALESCE(SUM(count), 0) AS totalCount
    FROM user_statistics
    WHERE date >= :startDate AND date <= :endDate
    GROUP BY metricKey
    ORDER BY metricKey ASC
    """,
  )
  suspend fun getTotalsInRange(startDate: String, endDate: String): List<UserStatTotal>

  @Query("SELECT * FROM user_statistics ORDER BY date DESC, metricKey ASC")
  suspend fun getAllDaily(): List<UserStatisticsEntity>

  @Query("SELECT * FROM user_statistics ORDER BY date DESC, metricKey ASC")
  fun observeAllDaily(): Flow<List<UserStatisticsEntity>>

  @Query("DELETE FROM user_statistics WHERE metricKey = :metricKey")
  suspend fun clearMetric(metricKey: String)

  @Query("DELETE FROM user_statistics")
  suspend fun clearAll()
}
