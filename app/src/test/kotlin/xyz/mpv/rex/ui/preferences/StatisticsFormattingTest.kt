package xyz.mpv.rex.ui.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.database.entities.UserStatMetrics
import xyz.mpv.rex.database.entities.UserStatisticsEntity
import java.util.Calendar

class StatisticsFormattingTest {

  @Test
  fun `formatDurationSaved handles zero and negative as 0s`() {
    assertEquals("0s", StatisticsFormatting.formatDurationSaved(0L))
    assertEquals("0s", StatisticsFormatting.formatDurationSaved(-1L))
    assertEquals("0s", StatisticsFormatting.formatDurationSaved(-60_000L))
  }

  @Test
  fun `formatDurationSaved rounds sub-second values up to 1s and down near seconds`() {
    assertEquals("1s", StatisticsFormatting.formatDurationSaved(1L))
    assertEquals("1s", StatisticsFormatting.formatDurationSaved(499L))
    assertEquals("1s", StatisticsFormatting.formatDurationSaved(500L))
    assertEquals("42s", StatisticsFormatting.formatDurationSaved(42_000L))
    assertEquals("59s", StatisticsFormatting.formatDurationSaved(59_499L))
  }

  @Test
  fun `formatDurationSaved formats minutes with and without trailing seconds`() {
    assertEquals("1m", StatisticsFormatting.formatDurationSaved(60_000L))
    assertEquals("3m 15s", StatisticsFormatting.formatDurationSaved(195_000L))
    assertEquals("59m", StatisticsFormatting.formatDurationSaved(59 * 60_000L))
    assertEquals("59m 59s", StatisticsFormatting.formatDurationSaved(59 * 60_000L + 59_000L))
  }

  @Test
  fun `formatDurationSaved formats hours with and without trailing minutes`() {
    assertEquals("1h", StatisticsFormatting.formatDurationSaved(60 * 60_000L))
    assertEquals("1h 12m", StatisticsFormatting.formatDurationSaved(72 * 60_000L))
    assertEquals("2h", StatisticsFormatting.formatDurationSaved(120 * 60_000L))
    // Seconds are dropped once hours are shown.
    assertEquals("1h 2m", StatisticsFormatting.formatDurationSaved(60 * 60_000L + 2 * 60_000L + 40_000L))
  }

  @Test
  fun `weekDateKeys returns Monday through Sunday in order`() {
    // 2026-12-16 is a Wednesday.
    val wednesday = localMillis(2026, 12, 16, 12, 0)
    val keys = weekDateKeys(wednesday)
    assertEquals(7, keys.size)
    assertEquals("2026-12-14", keys.first())
    assertEquals("2026-12-20", keys.last())
    assertEquals(
      listOf(
        "2026-12-14",
        "2026-12-15",
        "2026-12-16",
        "2026-12-17",
        "2026-12-18",
        "2026-12-19",
        "2026-12-20",
      ),
      keys,
    )
  }

  @Test
  fun `sunday resolves back to its own Monday`() {
    // 2026-12-20 is a Sunday at 23:30.
    val sunday = localMillis(2026, 12, 20, 23, 30)
    val keys = weekDateKeys(sunday)
    assertEquals("2026-12-14", keys.first())
    assertEquals("2026-12-20", keys.last())
  }

  @Test
  fun `buildWeekBuckets fills missing days with zero and sums all metrics per day by default`() {
    val wednesday = localMillis(2026, 12, 16, 12, 0)
    val daily = listOf(
      UserStatisticsEntity(
        date = "2026-12-14",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 1_000L,
        count = 1L,
      ),
      UserStatisticsEntity(
        date = "2026-12-14",
        metricKey = UserStatMetrics.SKIP_SILENCE_FF_SAVED_MS,
        value = 500L,
        count = 2L,
      ),
      UserStatisticsEntity(
        date = "2026-12-16",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 2_000L,
        count = 1L,
      ),
      // Out-of-week day must be ignored.
      UserStatisticsEntity(
        date = "2026-12-21",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 9_000L,
        count = 1L,
      ),
      // Other metric families (future metrics) are included in the generic weekly total.
      UserStatisticsEntity(
        date = "2026-12-15",
        metricKey = "watch_time.ms",
        value = 5_000L,
        count = 1L,
      ),
    )

    val buckets = buildWeekBuckets(wednesday, daily)
    assertEquals(7, buckets.size)
    assertEquals(
      listOf(1_500L, 5_000L, 2_000L, 0L, 0L, 0L, 0L),
      buckets.map { it.value },
    )
  }

  @Test
  fun `buildWeekBuckets can be restricted to a single metric family`() {
    val wednesday = localMillis(2026, 12, 16, 12, 0)
    val daily = listOf(
      UserStatisticsEntity(
        date = "2026-12-14",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 1_500L,
        count = 1L,
      ),
      UserStatisticsEntity(
        date = "2026-12-15",
        metricKey = "watch_time.ms",
        value = 5_000L,
        count = 1L,
      ),
    )

    val buckets = buildWeekBuckets(wednesday, daily, UserStatMetrics.SKIP_SILENCE_SAVED_MS_KEYS)
    assertEquals(
      listOf(1_500L, 0L, 0L, 0L, 0L, 0L, 0L),
      buckets.map { it.value },
    )
  }

  @Test
  fun `shiftWeekAnchor moves back and forward but clamps at current week`() {
    val now = localMillis(2026, 12, 16, 12, 0) // Wednesday, week starts 2026-12-14
    val anchor = weekStartMillis(now)

    val previous = shiftWeekAnchor(anchor, -1, now)
    assertEquals("2026-12-07", xyz.mpv.rex.database.repository.UserStatisticsRepository.formatLocalDate(previous))

    val next = shiftWeekAnchor(previous, 1, now)
    assertEquals("2026-12-14", xyz.mpv.rex.database.repository.UserStatisticsRepository.formatLocalDate(next))

    // Attempting to step into the future is clamped to the current week.
    val future = shiftWeekAnchor(anchor, 4, now)
    assertEquals("2026-12-14", xyz.mpv.rex.database.repository.UserStatisticsRepository.formatLocalDate(future))
  }

  @Test
  fun `formatWeekRangeLabel formats same-month week`() {
    val buckets = buildWeekBuckets(localMillis(2026, 12, 16, 12, 0), emptyList())
    val label = formatWeekRangeLabel(buckets)
    assertNotNull(label)
    assertTrue("Expected month and year in \"$label\"", label.contains("Dec") && label.contains("2026"))
    assertTrue("Expected day range in \"$label\"", label.contains("14") && label.contains("20"))
  }

  private fun localMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
    Calendar.getInstance().apply {
      clear()
      set(year, month - 1, day, hour, minute)
    }.timeInMillis
}
