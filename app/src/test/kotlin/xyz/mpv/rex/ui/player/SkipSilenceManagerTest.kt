package xyz.mpv.rex.ui.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.ui.player.managers.AudioFilterLabels
import xyz.mpv.rex.ui.player.managers.AudioFilterManager
import xyz.mpv.rex.ui.player.managers.SkipSilenceConfig
import xyz.mpv.rex.ui.player.managers.SkipSilenceManager
import xyz.mpv.rex.ui.player.managers.SkipSilenceState
import xyz.mpv.rex.ui.player.managers.parseAstatsDbLevel

@OptIn(ExperimentalCoroutinesApi::class)
class SkipSilenceManagerTest {

  private fun createFilterManager(
    commands: MutableList<List<String>>,
    afState: MutableList<String>,
  ): AudioFilterManager = AudioFilterManager(
    canAccessMpv = { true },
    getPropertyString = { if (it == "af") afState.joinToString(",") else null },
    setPropertyString = { _, _ -> },
    executeCommand = { cmd ->
      val list = cmd.toList()
      commands.add(list)
      if (list.size == 3 && list[0] == "af") {
        val label = list[2].substringBefore(":")
        when (list[1]) {
          "pre" -> {
            val idx = afState.indexOfFirst { it.substringBefore(":") == label }
            if (idx >= 0) afState[idx] = list[2] else afState.add(0, list[2])
          }
          "remove" -> afState.removeAll { it.substringBefore(":") == label }
        }
      }
    },
  )

  @Test
  fun `parseAstatsDbLevel handles numeric, negative infinity, and invalid values`() {
    assertEquals(-35.5, parseAstatsDbLevel("-35.500000")!!, 0.0001)
    assertEquals(0.0, parseAstatsDbLevel("0.000000")!!, 0.0001)
    assertEquals(Double.NEGATIVE_INFINITY, parseAstatsDbLevel("-inf")!!, 0.0)
    assertEquals(Double.NEGATIVE_INFINITY, parseAstatsDbLevel(" -INF ")!!, 0.0)
    assertNull(parseAstatsDbLevel(""))
    assertNull(parseAstatsDbLevel(null))
    assertNull(parseAstatsDbLevel("nan"))
    assertNull(parseAstatsDbLevel("-nan"))
  }

  @Test
  fun `pure digital silence (-inf) triggers boost after minDurationMs and restores immediately on speech`() = runTest {
    val commands = mutableListOf<List<String>>()
    val afState = mutableListOf<String>()
    val boosts = mutableListOf<Float?>()

    val manager = SkipSilenceManager(
      scope = this,
      audioFilterManager = createFilterManager(commands, afState),
      onSilenceBoostChanged = { boosts.add(it) },
      readCurrentLevelDb = { null },
    )

    manager.updateConfig(SkipSilenceConfig(enabled = true, boostSpeed = 2.5f, thresholdDb = -30, minDurationMs = 500))
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)
    assertEquals(listOf(listOf("af", "pre", AudioFilterLabels.SKIP_SILENCE_FILTER_SPEC)), commands)

    manager.onLevelMetadataChanged("-inf")
    assertEquals(SkipSilenceState.PENDING_SILENCE, manager.state.value)
    assertTrue(boosts.isEmpty())

    advanceTimeBy(499)
    runCurrent()
    assertEquals(SkipSilenceState.PENDING_SILENCE, manager.state.value)
    assertTrue(boosts.isEmpty())

    advanceTimeBy(1)
    runCurrent()
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)
    assertEquals(listOf<Float?>(2.5f), boosts)

    manager.onLevelMetadataChanged("-12.4")
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)
    assertEquals(listOf<Float?>(2.5f, null), boosts)
  }

  @Test
  fun `brief quiet dip shorter than minDurationMs does not trigger boost`() = runTest {
    val boosts = mutableListOf<Float?>()
    val manager = SkipSilenceManager(
      scope = this,
      audioFilterManager = createFilterManager(mutableListOf(), mutableListOf()),
      onSilenceBoostChanged = { boosts.add(it) },
      readCurrentLevelDb = { null },
    )

    manager.updateConfig(SkipSilenceConfig(enabled = true, boostSpeed = 2.5f, thresholdDb = -30, minDurationMs = 500))
    manager.onLevelMetadataChanged("-42.0")
    advanceTimeBy(300)
    runCurrent()
    assertEquals(SkipSilenceState.PENDING_SILENCE, manager.state.value)

    manager.onLevelMetadataChanged("-18.0")
    advanceTimeBy(500)
    runCurrent()
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)
    assertTrue(boosts.isEmpty())
  }

  @Test
  fun `seek cancels boost immediately and ignores pre-seek metadata during settle cooldown`() = runTest {
    val boosts = mutableListOf<Float?>()
    var polledLevel: String? = "-14.0"
    val manager = SkipSilenceManager(
      scope = this,
      audioFilterManager = createFilterManager(mutableListOf(), mutableListOf()),
      onSilenceBoostChanged = { boosts.add(it) },
      readCurrentLevelDb = { polledLevel },
      postSeekSettleMs = 150L,
    )

    manager.updateConfig(SkipSilenceConfig(enabled = true, boostSpeed = 2.5f, thresholdDb = -30, minDurationMs = 500))
    manager.onLevelMetadataChanged("-45.0")
    advanceTimeBy(500)
    runCurrent()
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)

    manager.onSeekStarted()
    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)
    assertEquals(listOf<Float?>(2.5f, null), boosts)

    manager.onPlaybackRestart()
    manager.onLevelMetadataChanged("-inf")
    advanceTimeBy(100)
    runCurrent()
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)

    advanceTimeBy(50)
    runCurrent()
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)
    assertEquals(listOf<Float?>(2.5f, null), boosts)

    polledLevel = "-inf"
    manager.onSeekStarted()
    manager.onPlaybackRestart()
    advanceTimeBy(150)
    runCurrent()
    assertEquals(SkipSilenceState.PENDING_SILENCE, manager.state.value)
    advanceTimeBy(500)
    runCurrent()
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)
    assertEquals(listOf<Float?>(2.5f, null, 2.5f), boosts)
  }

  @Test
  fun `pause, buffering, eof, file-start, and aid=no all cancel boost immediately`() = runTest {
    val boosts = mutableListOf<Float?>()
    val manager = SkipSilenceManager(
      scope = this,
      audioFilterManager = createFilterManager(mutableListOf(), mutableListOf()),
      onSilenceBoostChanged = { boosts.add(it) },
      readCurrentLevelDb = { null },
      postSeekSettleMs = 0L,
    )

    manager.updateConfig(SkipSilenceConfig(enabled = true, boostSpeed = 2.5f, thresholdDb = -30, minDurationMs = 200))

    manager.onLevelMetadataChanged("-45.0")
    advanceTimeBy(200)
    runCurrent()
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)
    manager.onPauseChanged(true)
    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)
    assertEquals(null, boosts.last())
    manager.onPauseChanged(false)
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)

    manager.onLevelMetadataChanged("-45.0")
    advanceTimeBy(200)
    runCurrent()
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)
    manager.onPausedForCacheChanged(true)
    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)
    assertEquals(null, boosts.last())
    manager.onPausedForCacheChanged(false)

    manager.onLevelMetadataChanged("-45.0")
    advanceTimeBy(200)
    runCurrent()
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)
    manager.onEofChanged(true)
    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)
    assertEquals(null, boosts.last())
    manager.onEofChanged(false)

    manager.onLevelMetadataChanged("-45.0")
    advanceTimeBy(200)
    runCurrent()
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)
    manager.onAudioTrackChanged("no")
    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)
    assertEquals(null, boosts.last())

    manager.onLevelMetadataChanged("-inf")
    advanceTimeBy(500)
    runCurrent()
    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)

    manager.onAudioTrackChanged("1")
    manager.onStartFile()
    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)
    manager.onFileLoaded()
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)
  }

  @Test
  fun `live config tuning updates boost speed or exits boost without recreating audio filter`() = runTest {
    val commands = mutableListOf<List<String>>()
    val afState = mutableListOf<String>()
    val boosts = mutableListOf<Float?>()
    val manager = SkipSilenceManager(
      scope = this,
      audioFilterManager = createFilterManager(commands, afState),
      onSilenceBoostChanged = { boosts.add(it) },
      readCurrentLevelDb = { null },
    )

    manager.updateConfig(SkipSilenceConfig(enabled = true, boostSpeed = 2.5f, thresholdDb = -30, minDurationMs = 500))
    assertEquals(1, commands.size)

    manager.onLevelMetadataChanged("-35.0")
    advanceTimeBy(500)
    runCurrent()
    assertEquals(listOf<Float?>(2.5f), boosts)

    manager.updateConfig(SkipSilenceConfig(enabled = true, boostSpeed = 3.5f, thresholdDb = -30, minDurationMs = 500))
    assertEquals(listOf<Float?>(2.5f, 3.5f), boosts)
    assertEquals(1, commands.size)

    manager.updateConfig(SkipSilenceConfig(enabled = true, boostSpeed = 3.5f, thresholdDb = -40, minDurationMs = 500))
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)
    assertEquals(listOf<Float?>(2.5f, 3.5f, null), boosts)
    assertEquals(1, commands.size)

    manager.teardown()
    assertEquals(SkipSilenceState.IDLE, manager.state.value)
    assertEquals(listOf("af", "remove", AudioFilterLabels.SKIP_SILENCE), commands.last())
  }
}
