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

  // Wednesday 2026-12-16 12:00 local time.
  private val now = localMillis(2026, 12, 16, 12, 0)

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
  fun `initial state reports zero insights when no data`() = runTest {
    val viewModel = createViewModel()
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertFalse(state.isLoading)
    assertFalse(state.hasAnyData)
    assertEquals(0L, state.skipSilenceToday.savedMs)
    assertEquals(0L, state.skipSilenceWeek.savedMs)
    assertEquals(0L, state.skipSilenceYear.savedMs)
    assertEquals(0L, state.skipSilenceToday.skips)
    assertEquals(0L, state.skipSilenceWeek.skips)
    assertEquals(0L, state.skipSilenceYear.skips)
  }

  @Test
  fun `insights sum skip silence rows per today, week and year`() = runTest {
    dailyFlow.value = listOf(
      // Today (Wed)
      UserStatisticsEntity(
        date = "2026-12-16",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 3_000L,
        count = 1L,
      ),
      // Earlier this week (Mon)
      UserStatisticsEntity(
        date = "2026-12-14",
        metricKey = UserStatMetrics.SKIP_SILENCE_FF_SAVED_MS,
        value = 7_000L,
        count = 2L,
      ),
      // Earlier this year
      UserStatisticsEntity(
        date = "2026-03-10",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 20_000L,
        count = 4L,
      ),
      // Previous year: only counted in hasAnyData, never in today/week/year insights
      UserStatisticsEntity(
        date = "2025-12-31",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 50_000L,
        count = 5L,
      ),
      // Other metric family: ignored by the Skip Silence card, but counts as data
      UserStatisticsEntity(
        date = "2026-12-16",
        metricKey = "watch_time.ms",
        value = 9_000L,
        count = 1L,
      ),
    )

    val viewModel = createViewModel()
    testDispatcher.scheduler.advanceUntilIdle()

    val state = viewModel.uiState.value
    assertTrue(state.hasAnyData)
    assertEquals(SkipSilenceInsight(savedMs = 3_000L, skips = 1L), state.skipSilenceToday)
    assertEquals(SkipSilenceInsight(savedMs = 10_000L, skips = 3L), state.skipSilenceWeek)
    assertEquals(SkipSilenceInsight(savedMs = 30_000L, skips = 7L), state.skipSilenceYear)
  }

  @Test
  fun `clearing stats empties insights via live observation`() = runTest {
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
    assertEquals(0L, state.skipSilenceToday.savedMs)
    assertEquals(0L, state.skipSilenceWeek.savedMs)
    assertEquals(0L, state.skipSilenceYear.savedMs)
  }

  @Test
  fun `refresh recomputes bounds for a new day via nowProvider`() = runTest {
    var currentNow = now
    val viewModel = UserStatisticsViewModel(repository = repository, nowProvider = { currentNow })
    dailyFlow.value = listOf(
      UserStatisticsEntity(
        date = "2026-12-16",
        metricKey = UserStatMetrics.SKIP_SILENCE_TRIM_SAVED_MS,
        value = 2_000L,
        count = 1L,
      ),
    )
    testDispatcher.scheduler.advanceUntilIdle()
    assertEquals(2_000L, viewModel.uiState.value.skipSilenceToday.savedMs)

    // Next day: the same data is no longer "today" but stays in the week/year.
    currentNow = localMillis(2026, 12, 17, 8, 0)
    viewModel.refresh()
    val state = viewModel.uiState.value
    assertEquals(0L, state.skipSilenceToday.savedMs)
    assertEquals(2_000L, state.skipSilenceWeek.savedMs)
    assertEquals(2_000L, state.skipSilenceYear.savedMs)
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
