package xyz.mpv.rex.ui.preferences

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.mpv.rex.database.entities.UserStatisticsEntity
import java.util.Calendar

class StatisticsFormattingTest {

  @Test
  fun `formatDuration handles zero and negative as 0s`() {
    assertEquals("0s", StatisticsFormatting.formatDuration(0L))
    assertEquals("0s", StatisticsFormatting.formatDuration(-1L))
    assertEquals("0s", StatisticsFormatting.formatDuration(-60_000L))
  }

  @Test
  fun `formatDuration rounds sub-second values up to 1s and down near seconds`() {
    assertEquals("1s", StatisticsFormatting.formatDuration(1L))
    assertEquals("1s", StatisticsFormatting.formatDuration(499L))
    assertEquals("1s", StatisticsFormatting.formatDuration(500L))
    assertEquals("42s", StatisticsFormatting.formatDuration(42_000L))
    assertEquals("59s", StatisticsFormatting.formatDuration(59_499L))
  }

  @Test
  fun `formatDuration formats minutes with and without trailing seconds`() {
    assertEquals("1m", StatisticsFormatting.formatDuration(60_000L))
    assertEquals("3m 15s", StatisticsFormatting.formatDuration(195_000L))
    assertEquals("59m", StatisticsFormatting.formatDuration(59 * 60_000L))
    assertEquals("59m 59s", StatisticsFormatting.formatDuration(59 * 60_000L + 59_000L))
  }

  @Test
  fun `formatDuration formats hours with and without trailing minutes`() {
    assertEquals("1h", StatisticsFormatting.formatDuration(60 * 60_000L))
    assertEquals("1h 12m", StatisticsFormatting.formatDuration(72 * 60_000L))
    assertEquals("2h", StatisticsFormatting.formatDuration(120 * 60_000L))
    // Seconds are dropped once hours are shown.
    assertEquals("1h 2m", StatisticsFormatting.formatDuration(60 * 60_000L + 2 * 60_000L + 40_000L))
  }

  @Test
  fun `dateKey and weekBounds follow local calendar boundaries`() {
    // Wednesday 2026-12-16 12:00 local time.
    val wednesday = localMillis(2026, 12, 16, 12, 0)
    assertEquals("2026-12-16", StatisticsFormatting.dateKey(wednesday))
    assertEquals("2026-12-14" to "2026-12-20", StatisticsFormatting.weekBounds(wednesday))

    // Sunday 23:30 local still belongs to its own Monday..Sunday week.
    val sunday = localMillis(2026, 12, 20, 23, 30)
    assertEquals("2026-12-14" to "2026-12-20", StatisticsFormatting.weekBounds(sunday))
  }

  @Test
  fun `yearBounds cover the full local calendar year`() {
    val midYear = localMillis(2026, 12, 16, 12, 0)
    assertEquals("2026-01-01" to "2026-12-31", StatisticsFormatting.yearBounds(midYear))

    val newYear = localMillis(2027, 1, 1, 0, 0)
    assertEquals("2027-01-01" to "2027-12-31", StatisticsFormatting.yearBounds(newYear))
  }

  private fun localMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
    Calendar.getInstance().apply {
      clear()
      set(year, month - 1, day, hour, minute)
    }.timeInMillis
}
