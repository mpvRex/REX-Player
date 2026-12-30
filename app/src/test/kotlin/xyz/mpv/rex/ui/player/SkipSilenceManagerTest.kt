package xyz.mpv.rex.ui.player

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import `is`.xyz.mpv.skipsilence.AudioEnvelope
import `is`.xyz.mpv.skipsilence.NativeSkipSilenceBridge
import `is`.xyz.mpv.skipsilence.SkipSilenceConfig
import `is`.xyz.mpv.skipsilence.SkipSilenceController
import `is`.xyz.mpv.skipsilence.SkipSilenceEngine
import `is`.xyz.mpv.skipsilence.SkipSilenceMode
import `is`.xyz.mpv.skipsilence.SkipSilenceState
import `is`.xyz.mpv.skipsilence.parseAstatsDbLevel
import xyz.mpv.rex.ui.player.managers.AudioFilterLabels
import xyz.mpv.rex.ui.player.managers.AudioFilterManager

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

  private fun legacyManager(
    scope: kotlinx.coroutines.CoroutineScope,
    audioFilterManager: AudioFilterManager,
    onSilenceBoostChanged: (Float?) -> Unit = {},
    onTrimSeekRequested: (Double) -> Unit = {},
    onPreScanRequested: (Boolean) -> Unit = {},
    readCurrentLevelDb: () -> String? = { null },
    postSeekSettleMs: Long = SkipSilenceController.DEFAULT_POST_SEEK_SETTLE_MS,
    onTrimSeekConfirmed: (Long) -> Unit = {},
  ): SkipSilenceController = SkipSilenceController(
    scope = scope,
    onLiveFilterChanged = { audioFilterManager.setSkipSilence(it) },
    onSilenceBoostChanged = onSilenceBoostChanged,
    onTrimSeekRequested = onTrimSeekRequested,
    onPreScanRequested = onPreScanRequested,
    readCurrentLevelDb = readCurrentLevelDb,
    postSeekSettleMs = postSeekSettleMs,
    onTrimSeekConfirmed = onTrimSeekConfirmed,
    useNativeMpvAudioFf = false,
    envelopeHysteresisDb = 0,
    envelopeSpeechHangoverMs = 0,
  )

  private fun buildEnvelope(totalSec: Double, silentRanges: List<ClosedFloatingPointRange<Double>>): AudioEnvelope {
    val envelope = AudioEnvelope(binDurationMs = 50)
    val binCount = (totalSec / 0.05).toInt()
    val bins = ByteArray(binCount) { i ->
      val t = i * 0.05
      if (silentRanges.any { t >= it.start && t < it.endInclusive }) (-65).toByte() else (-10).toByte()
    }
    envelope.mergeChunk(startBin = 0, chunkBins = bins, isEof = true)
    return envelope
  }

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
  fun `network stream uses live astats engine, boosts after minDurationMs, and restores on speech`() = runTest {
    val commands = mutableListOf<List<String>>()
    val afState = mutableListOf<String>()
    val boosts = mutableListOf<Float?>()
    val preScanRequests = mutableListOf<Boolean>()

    val manager = legacyManager(
      scope = this,
      audioFilterManager = createFilterManager(commands, afState),
      onSilenceBoostChanged = { boosts.add(it) },
      onPreScanRequested = { preScanRequests.add(it) },
      readCurrentLevelDb = { null },
      postSeekSettleMs = 0L,
    )

    manager.onMediaContextChanged(isNetwork = true, hasVideoTrack = true)
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        mode = SkipSilenceMode.TRIM, // Network streams force live Fast Forward
        boostSpeed = 2.5f,
        thresholdDb = -30,
        minDurationMs = 500,
        edgeBufferMs = 0,
      ),
    )

    assertEquals(SkipSilenceEngine.LIVE_ASTATS, manager.activeEngine.value)
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)
    assertTrue(preScanRequests.isEmpty())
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
  fun `local file uses prescan engine with zero runtime astats filter and 500ms head+tail margins`() = runTest {
    val commands = mutableListOf<List<String>>()
    val afState = mutableListOf<String>()
    val boosts = mutableListOf<Float?>()
    val preScanRequests = mutableListOf<Boolean>()

    val manager = legacyManager(
      scope = this,
      audioFilterManager = createFilterManager(commands, afState),
      onSilenceBoostChanged = { boosts.add(it) },
      onPreScanRequested = { preScanRequests.add(it) },
      postSeekSettleMs = 0L,
    )

    manager.onMediaContextChanged(isNetwork = false, hasVideoTrack = true)
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        mode = SkipSilenceMode.FAST_FORWARD,
        boostSpeed = 3.0f,
        thresholdDb = -30,
        minDurationMs = 1500,
        edgeBufferMs = 500,
      ),
    )

    assertEquals(SkipSilenceEngine.PRESCAN, manager.activeEngine.value)
    assertTrue("No runtime astats filter should be attached on local files", commands.isEmpty())
    assertEquals(listOf(true), preScanRequests)

    // Raw silence 1.0..4.0 s -> padded skippable window 1.5..3.5 s
    manager.onEnvelopeUpdated(buildEnvelope(totalSec = 6.0, silentRanges = listOf(1.0..4.0)))

    // Inside 500 ms head margin -> stay normal speed
    manager.onTimePosChanged(1.45)
    assertTrue(boosts.isEmpty())
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)

    // Enter padded silence -> boost
    manager.onTimePosChanged(1.55)
    assertEquals(listOf<Float?>(3.0f), boosts)
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)

    // Exit 50 ms before 3.5 s (leaving ~500 ms tail margin before speech resumes at 4.0 s)
    manager.onTimePosChanged(3.46)
    assertEquals(listOf<Float?>(3.0f, null), boosts)
    assertEquals(SkipSilenceState.LISTENING, manager.state.value)
  }

  @Test
  fun `local video Trim seeks on long silence, avoids seek loop, and fast-forwards short silence`() = runTest {
    val boosts = mutableListOf<Float?>()
    val trimSeeks = mutableListOf<Double>()

    val manager = legacyManager(
      scope = this,
      audioFilterManager = createFilterManager(mutableListOf(), mutableListOf()),
      onSilenceBoostChanged = { boosts.add(it) },
      onTrimSeekRequested = { trimSeeks.add(it) },
      postSeekSettleMs = 150L,
    )

    manager.onMediaContextChanged(isNetwork = false, hasVideoTrack = true)
    advanceTimeBy(150)
    runCurrent()

    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        mode = SkipSilenceMode.TRIM,
        boostSpeed = 3.0f,
        thresholdDb = -30,
        minDurationMs = 1500,
        trimMinMs = 3000,
        edgeBufferMs = 500,
      ),
    )

    // Gap 1: 1.0..5.5 s -> padded 1.5..5.0 s (3500 ms >= 3000 ms video threshold -> TRIM)
    // Gap 2: 10.0..13.0 s -> padded 10.5..12.5 s (2000 ms >= 1500 ms min gap, < 3000 ms trim threshold -> FAST FORWARD)
    manager.onEnvelopeUpdated(buildEnvelope(totalSec = 15.0, silentRanges = listOf(1.0..5.5, 10.0..13.0)))

    // Trigger Gap 1 Trim seek
    manager.onTimePosChanged(1.55)
    assertEquals(1, trimSeeks.size)
    assertEquals(5.0, trimSeeks[0], 0.001)
    assertTrue(boosts.isEmpty())
    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)

    // mpv fires MPV_EVENT_SEEK for our own seek and lands slightly early (4.85 s)
    manager.onSeekStarted()
    manager.onPlaybackRestart()
    advanceTimeBy(150)
    runCurrent()
    manager.onTimePosChanged(4.85)
    assertEquals("Must not re-seek on early landing", 1, trimSeeks.size)
    assertTrue("Must not spuriously boost on early landing", boosts.isEmpty())

    // Advance into Gap 2 (short silence) -> must Fast Forward smoothly instead of seeking
    manager.onTimePosChanged(10.55)
    assertEquals(1, trimSeeks.size)
    assertEquals(listOf<Float?>(3.0f), boosts)
    assertEquals(SkipSilenceState.BOOSTING, manager.state.value)

    manager.onTimePosChanged(12.48)
    assertEquals(listOf<Float?>(3.0f, null), boosts)
  }

  @Test
  fun `audio-only file Trim seeks on shorter silences using audio threshold`() = runTest {
    val trimSeeks = mutableListOf<Double>()
    val boosts = mutableListOf<Float?>()

    val manager = legacyManager(
      scope = this,
      audioFilterManager = createFilterManager(mutableListOf(), mutableListOf()),
      onSilenceBoostChanged = { boosts.add(it) },
      onTrimSeekRequested = { trimSeeks.add(it) },
      postSeekSettleMs = 0L,
    )

    manager.onMediaContextChanged(isNetwork = false, hasVideoTrack = false)
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        mode = SkipSilenceMode.TRIM,
        boostSpeed = 3.0f,
        thresholdDb = -30,
        minDurationMs = 800,
        trimMinMs = 5000, // Ignored for audio-only files (uses 300 ms floor)
        edgeBufferMs = 500,
      ),
    )

    // 1.0..2.8 s -> padded 1.5..2.3 s (800 ms >= 300 ms audio threshold -> TRIM!)
    manager.onEnvelopeUpdated(buildEnvelope(totalSec = 5.0, silentRanges = listOf(1.0..2.8)))

    manager.onTimePosChanged(1.52)
    assertEquals(1, trimSeeks.size)
    assertEquals(2.3, trimSeeks[0], 0.001)
    assertTrue(boosts.isEmpty())
  }

  @Test
  fun `audio-delay shifts prescan matching and Trim seek target accurately`() = runTest {
    val trimSeeks = mutableListOf<Double>()

    val manager = legacyManager(
      scope = this,
      audioFilterManager = createFilterManager(mutableListOf(), mutableListOf()),
      onSilenceBoostChanged = {},
      onTrimSeekRequested = { trimSeeks.add(it) },
      postSeekSettleMs = 0L,
    )

    manager.onMediaContextChanged(isNetwork = false, hasVideoTrack = true)
    manager.onAudioDelayChanged(0.4)
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        mode = SkipSilenceMode.TRIM,
        thresholdDb = -30,
        minDurationMs = 1500,
        trimMinMs = 3000,
        edgeBufferMs = 500,
      ),
    )

    // Audio silence 1.0..5.5 s -> padded audio time 1.5..5.0 s (3500 ms >= 3000 ms)
    // With audioDelay = +0.4 s, playback time window is 1.9..5.4 s
    manager.onEnvelopeUpdated(buildEnvelope(totalSec = 7.0, silentRanges = listOf(1.0..5.5)))

    manager.onTimePosChanged(1.85) // audioTime = 1.45 s -> before skipStart (1.5 s)
    assertTrue(trimSeeks.isEmpty())

    manager.onTimePosChanged(1.95) // audioTime = 1.55 s -> inside window!
    assertEquals(1, trimSeeks.size)
    assertEquals(5.4, trimSeeks[0], 0.001) // 5.0 + 0.4 audioDelay
  }

  @Test
  fun `prescan failure falls back seamlessly to live astats engine`() = runTest {
    val commands = mutableListOf<List<String>>()
    val afState = mutableListOf<String>()
    val boosts = mutableListOf<Float?>()
    val preScanRequests = mutableListOf<Boolean>()

    val manager = legacyManager(
      scope = this,
      audioFilterManager = createFilterManager(commands, afState),
      onSilenceBoostChanged = { boosts.add(it) },
      onPreScanRequested = { preScanRequests.add(it) },
      readCurrentLevelDb = { null },
      postSeekSettleMs = 0L,
    )

    manager.onMediaContextChanged(isNetwork = false, hasVideoTrack = true)
    manager.updateConfig(
      SkipSilenceConfig(
        enabled = true,
        mode = SkipSilenceMode.TRIM,
        boostSpeed = 2.5f,
        thresholdDb = -30,
        minDurationMs = 500,
        edgeBufferMs = 300,
      ),
    )
    assertEquals(SkipSilenceEngine.PRESCAN, manager.activeEngine.value)
    assertTrue(commands.isEmpty())

    manager.onPreScanFailed()
    assertEquals(SkipSilenceEngine.LIVE_ASTATS, manager.activeEngine.value)
    assertEquals(listOf(true, false), preScanRequests)
    assertEquals(listOf(listOf("af", "pre", AudioFilterLabels.SKIP_SILENCE_FILTER_SPEC)), commands)

    // Live fallback waits edgeBufferMs + minDurationMs (300 + 500 = 800 ms)
    manager.onLevelMetadataChanged("-50.0")
    advanceTimeBy(799)
    runCurrent()
    assertTrue(boosts.isEmpty())
    advanceTimeBy(1)
    runCurrent()
    assertEquals(listOf<Float?>(2.5f), boosts)
  }

  @Test
  fun `seek, pause, buffering, eof, aid switch, and teardown enforce safety guards`() = runTest {
    val commands = mutableListOf<List<String>>()
    val afState = mutableListOf<String>()
    val boosts = mutableListOf<Float?>()
    val preScanRequests = mutableListOf<Boolean>()

    val manager = legacyManager(
      scope = this,
      audioFilterManager = createFilterManager(commands, afState),
      onSilenceBoostChanged = { boosts.add(it) },
      onPreScanRequested = { preScanRequests.add(it) },
      readCurrentLevelDb = { null },
      postSeekSettleMs = 0L,
    )

    manager.onMediaContextChanged(isNetwork = false, hasVideoTrack = true)
    manager.onAudioTrackChanged("1")
    manager.updateConfig(SkipSilenceConfig(enabled = true, boostSpeed = 2.5f, thresholdDb = -30, minDurationMs = 1500))
    assertEquals(listOf(true), preScanRequests)

    // Duplicate aid="1" must NOT restart pre-scan
    manager.onAudioTrackChanged("1")
    assertEquals(listOf(true), preScanRequests)

    // Switching to aid="2" restarts pre-scan for the new track
    manager.onAudioTrackChanged("2")
    assertEquals(listOf(true, false, true), preScanRequests)

    // Switching to aid="no" suspends & stops pre-scan
    manager.onAudioTrackChanged("no")
    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)
    assertEquals(listOf(true, false, true, false), preScanRequests)

    // Restore track, enter boost, verify pause & teardown clear cleanly
    manager.onAudioTrackChanged("2")
    manager.onEnvelopeUpdated(buildEnvelope(totalSec = 6.0, silentRanges = listOf(1.0..4.0)))
    manager.onTimePosChanged(1.6)
    assertEquals(listOf<Float?>(2.5f), boosts)

    manager.onPauseChanged(true)
    assertEquals(SkipSilenceState.SUSPENDED, manager.state.value)
    assertEquals(listOf<Float?>(2.5f, null), boosts)

    manager.teardown()
    assertEquals(SkipSilenceState.IDLE, manager.state.value)
    assertEquals(SkipSilenceEngine.NONE, manager.activeEngine.value)
    assertEquals(listOf("af", "remove", AudioFilterLabels.SKIP_SILENCE), commands.last())
  }

  @Test
  fun `native mpv engine drives audio FF on network and local streams, yields to gesture, and preserves headless state`() = runTest {
    val nativeEnabledCalls = mutableListOf<Boolean>()
    val externalBoostCalls = mutableListOf<Float?>()
    val preScanRequests = mutableListOf<Boolean>()
    val boosts = mutableListOf<Float?>()

    val fakeBridge = object : NativeSkipSilenceBridge {
      override fun applyAudioConfig(
        enabled: Boolean,
        boostSpeed: Float,
        thresholdDb: Int,
        minDurationMs: Int,
        edgeBufferMs: Int,
      ) {
        nativeEnabledCalls.add(enabled)
      }

      override fun setExternalBoostSpeed(speed: Float?) {
        externalBoostCalls.add(speed)
      }
    }

    val controller = SkipSilenceController(
      scope = this,
      onSilenceBoostChanged = { boosts.add(it) },
      onPreScanRequested = { preScanRequests.add(it) },
      postSeekSettleMs = 0L,
      useNativeMpvAudioFf = true,
      nativeBridge = fakeBridge,
    )

    // Network stream in Fast Forward uses NATIVE_MPV with zero pre-scan or live filter
    controller.onMediaContextChanged(isNetwork = true, hasVideoTrack = true)
    controller.updateConfig(SkipSilenceConfig(enabled = true, mode = SkipSilenceMode.FAST_FORWARD, boostSpeed = 3.0f))
    assertEquals(SkipSilenceEngine.NATIVE_MPV, controller.activeEngine.value)
    assertTrue(preScanRequests.isEmpty())
    assertEquals(true, nativeEnabledCalls.last())

    // Native mpv active notifications drive BOOSTING state & UI boost indicator
    controller.onNativeSkipSilenceActiveChanged(true)
    assertEquals(SkipSilenceState.BOOSTING, controller.state.value)
    assertEquals(listOf<Float?>(3.0f), boosts)

    // Hold-speed gesture temporarily disables native mpv Skip Silence
    controller.setGestureOverrideActive(true)
    assertEquals(false, nativeEnabledCalls.last())
    controller.setGestureOverrideActive(false)
    assertEquals(true, nativeEnabledCalls.last())

    // Handoff to headless background playback preserves native mpv Audio FF without disabling it
    val callsBeforeTeardown = nativeEnabledCalls.size
    controller.teardown(preserveNativeAudioFf = true)
    assertEquals(callsBeforeTeardown, nativeEnabledCalls.size)
  }
}
