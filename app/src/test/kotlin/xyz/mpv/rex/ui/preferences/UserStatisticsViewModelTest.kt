package xyz.mpv.rex.ui.preferences

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import xyz.mpv.rex.database.entities.UserStatMetrics
import xyz.mpv.rex.database.entities.UserStatisticsEntity
import xyz.mpv.rex.database.repository.UserStatisticsRepository
import java.util.Calendar

@OptIn(ExperimentalCoroutinesApi::class)
class UserStatisticsViewModelTest {

  private val testDispatcher = StandardTestDispatcher()
  private val repository = mockk<UserStatisticsRepository>(relaxed = true)
  private val dailyFlow = MutableStateFlow<List<UserStatisticsEntity>>(emptyList())

  // Wednesday 2026-12-16 12:00 local time; current week = 2026-12-14..2026-12-20.
  private val now = localMillis(2026, 12, 16, 12, 0)
  private val currentWeekStartDate = "2026-12-14"

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    every { repository.observeAllDaily() } returns dailyFlow
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun createViewModel(): UserStatisticsViewModel =
    UserStatisticsViewModel(repository = repository, nowProvider = { now })

  @Test
  fun `initial state is current week and empty when no data`() = runTest {
    val viewModel = createViewModel()
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(StatisticsRange.WEEK, state.selectedRange)
    assertTrue(state.isCurrentWeek)
    assertFalse(state.isLoading)
    assertFalse(state.hasAnyData)
    assertEquals(7, state.weekBuckets.size)
    assertEquals(currentWeekStartDate, state.weekBuckets.first().date)
    assertEquals("2026-12-20", state.weekBuckets.last().date)
    assertTrue(state.weekBuckets.all { it.value == 0L })
    assertEquals(0L, state.heroValue)
  }

  @Test
  fun `week buckets and skip silence breakdown are derived from observed rows`() = runTest {
    dailyFlow.value = listOf(
      UserStatisticsEntity(
        date = "2026-12-14",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 10_000L,
        count = 2L,
      ),
      UserStatisticsEntity(
        date = "2026-12-14",
        metricKey = UserStatMetrics.SKIP_SILENCE_FF_SAVED_MS,
        value = 5_000L,
        count = 3L,
      ),
      UserStatisticsEntity(
        date = "2026-12-10",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 4_000L,
        count = 1L,
      ),
    )

    val viewModel = createViewModel()
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.hasAnyData)
    assertEquals(15_000L, state.weekBuckets.first().value)
    assertEquals(15_000L, state.heroValue)
    assertEquals(10_000L, state.skipSilenceTrimSavedMs)
    assertEquals(2L, state.skipSilenceTrimSkips)
    assertEquals(5_000L, state.skipSilenceFastForwardSavedMs)
    assertEquals(3L, state.skipSilenceFastForwardSkips)
    assertEquals(15_000L, state.skipSilenceTotalMs)
    assertEquals(5L, state.skipSilenceTotalSkips)
  }

  @Test
  fun `range selection updates hero totals for today, week and all time`() = runTest {
    dailyFlow.value = listOf(
      // today (Wed)
      UserStatisticsEntity(
        date = "2026-12-16",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 3_000L,
        count = 1L,
      ),
      // earlier this week (Mon)
      UserStatisticsEntity(
        date = "2026-12-14",
        metricKey = UserStatMetrics.SKIP_SILENCE_FF_SAVED_MS,
        value = 7_000L,
        count = 1L,
      ),
      // last week
      UserStatisticsEntity(
        date = "2026-12-10",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 20_000L,
        count = 1L,
      ),
    )

    val viewModel = createViewModel()
    testDispatcher.scheduler.advanceUntilIdle()

    viewModel.selectRange(StatisticsRange.TODAY)
    assertEquals(3_000L, viewModel.uiState.value.heroValue)

    viewModel.selectRange(StatisticsRange.WEEK)
    assertEquals(10_000L, viewModel.uiState.value.heroValue)

    viewModel.selectRange(StatisticsRange.ALL_TIME)
    assertEquals(30_000L, viewModel.uiState.value.heroValue)
  }

  @Test
  fun `week navigation steps back and clamps to the current week`() = runTest {
    val viewModel = createViewModel()
    testDispatcher.scheduler.advanceUntilIdle()

    assertTrue(viewModel.uiState.value.isCurrentWeek)

    viewModel.previousWeek()
    val previous = viewModel.uiState.value
    assertFalse(previous.isCurrentWeek)
    assertEquals("2026-12-07", previous.weekBuckets.first().date)
    assertEquals("2026-12-13", previous.weekBuckets.last().date)

    // nextWeek should return to the current week and become disabled.
    viewModel.nextWeek()
    val backToCurrent = viewModel.uiState.value
    assertTrue(backToCurrent.isCurrentWeek)
    assertEquals(currentWeekStartDate, backToCurrent.weekBuckets.first().date)

    // Calling nextWeek while on the current week is a no-op.
    viewModel.nextWeek()
    assertEquals(currentWeekStartDate, viewModel.uiState.value.weekBuckets.first().date)
  }

  @Test
  fun `selectWeek in the future is clamped to the current week`() = runTest {
    val viewModel = createViewModel()
    testDispatcher.scheduler.advanceUntilIdle()

    val futureAnchor = localMillis(2027, 1, 11, 0, 0)
    viewModel.selectWeek(futureAnchor)

    val state = viewModel.uiState.value
    assertTrue(state.isCurrentWeek)
    assertEquals(currentWeekStartDate, state.weekBuckets.first().date)
  }

  @Test
  fun `selected day toggles and exposes its value`() = runTest {
    dailyFlow.value = listOf(
      UserStatisticsEntity(
        date = "2026-12-15",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 4_500L,
        count = 1L,
      ),
    )
    val viewModel = createViewModel()
    testDispatcher.scheduler.advanceUntilIdle()

    viewModel.selectDay("2026-12-15")
    assertEquals("2026-12-15", viewModel.uiState.value.selectedDayDate)
    assertEquals(4_500L, viewModel.uiState.value.selectedDayValue)

    viewModel.selectDay("2026-12-15")
    assertEquals(null, viewModel.uiState.value.selectedDayDate)
    assertEquals(0L, viewModel.uiState.value.selectedDayValue)
  }

  @Test
  fun `clearing stats empties the screen via live observation`() = runTest {
    dailyFlow.value = listOf(
      UserStatisticsEntity(
        date = "2026-12-16",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 6_000L,
        count = 1L,
      ),
    )
    val viewModel = createViewModel()
    testDispatcher.scheduler.advanceUntilIdle()
    assertTrue(viewModel.uiState.value.hasAnyData)

    // Simulate the repository clearing all rows and Room re-emitting the flow.
    dailyFlow.value = emptyList()
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.hasAnyData)
    assertEquals(0L, state.heroValue)
    assertEquals(0L, state.skipSilenceTotalMs)
    assertEquals(0L, state.skipSilenceTotalSkips)
  }

  @Test
  fun `requestClearAll and clearMetric delegate to the repository`() = runTest {
    val viewModel = createViewModel()
    testDispatcher.scheduler.advanceUntilIdle()

    viewModel.requestClearAll()
    viewModel.clearMetric(UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS)
    testDispatcher.scheduler.advanceUntilIdle()

    io.mockk.coVerify(exactly = 1) { repository.clearAll() }
    io.mockk.coVerify(exactly = 1) {
      repository.clearMetric(UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS)
    }
  }

  private fun localMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
    Calendar.getInstance().apply {
      clear()
      set(year, month - 1, day, hour, minute)
    }.timeInMillis
}
