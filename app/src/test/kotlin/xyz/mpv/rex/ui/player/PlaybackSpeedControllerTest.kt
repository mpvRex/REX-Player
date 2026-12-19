package xyz.mpv.rex.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.ui.player.managers.PlaybackSpeedController
import xyz.mpv.rex.ui.player.managers.resolveEffectiveSpeed

class PlaybackSpeedControllerTest {

  @Test
  fun `resolveEffectiveSpeed prioritizes gesture over max(base, boost) over base`() {
    assertEquals(1.25f, resolveEffectiveSpeed(1.25f, null, null), 0.0001f)
    assertEquals(2.5f, resolveEffectiveSpeed(1.25f, null, 2.5f), 0.0001f)
    // Silence must never slow playback down when user base speed is already faster.
    assertEquals(3.0f, resolveEffectiveSpeed(3.0f, null, 2.5f), 0.0001f)
    // Gesture override always wins (even if slower than silence boost).
    assertEquals(2.0f, resolveEffectiveSpeed(1.25f, 2.0f, 2.5f), 0.0001f)
    assertEquals(0.5f, resolveEffectiveSpeed(3.0f, 0.5f, 2.5f), 0.0001f)
  }

  @Test
  fun `silence boost leaves baseSpeed unchanged and deduplicates identical mpv writes`() {
    val writes = mutableListOf<Float>()
    val controller = PlaybackSpeedController(
      initialBaseSpeed = 1.25f,
      canAccessMpv = { true },
      setMpvSpeed = { writes.add(it) },
    )
    controller.syncSessionStart(currentMpvSpeed = 1.25f, defaultSpeed = 1.25f)

    controller.setSilenceBoostSpeed(2.5f)
    assertEquals(1.25f, controller.baseSpeed.value, 0.0001f)
    assertEquals(2.5f, controller.effectiveSpeed.value, 0.0001f)
    assertTrue(controller.isSkippingSilence.value)
    assertEquals(listOf(2.5f), writes)

    // Duplicate boost write is deduplicated.
    controller.setSilenceBoostSpeed(2.5f)
    assertEquals(listOf(2.5f), writes)

    // Clearing boost restores baseSpeed.
    controller.setSilenceBoostSpeed(null)
    assertEquals(1.25f, controller.baseSpeed.value, 0.0001f)
    assertEquals(1.25f, controller.effectiveSpeed.value, 0.0001f)
    assertFalse(controller.isSkippingSilence.value)
    assertEquals(listOf(2.5f, 1.25f), writes)
  }

  @Test
  fun `base speed higher than boost speed does not slow down and isSkippingSilence stays false`() {
    val writes = mutableListOf<Float>()
    val controller = PlaybackSpeedController(
      initialBaseSpeed = 3.0f,
      canAccessMpv = { true },
      setMpvSpeed = { writes.add(it) },
    )
    controller.syncSessionStart(currentMpvSpeed = 3.0f, defaultSpeed = 3.0f)

    controller.setSilenceBoostSpeed(2.5f)

    assertEquals(3.0f, controller.effectiveSpeed.value, 0.0001f)
    assertFalse(controller.isSkippingSilence.value)
    assertTrue(writes.isEmpty())
  }

  @Test
  fun `gesture hold during silence boost restores cleanly on release without locking at boosted speed`() {
    val writes = mutableListOf<Float>()
    val controller = PlaybackSpeedController(
      initialBaseSpeed = 1.0f,
      canAccessMpv = { true },
      setMpvSpeed = { writes.add(it) },
    )
    controller.syncSessionStart(currentMpvSpeed = 1.0f, defaultSpeed = 1.0f)

    controller.setSilenceBoostSpeed(2.5f)
    assertEquals(2.5f, controller.effectiveSpeed.value, 0.0001f)

    controller.startGestureSpeed(2.0f)
    assertEquals(2.0f, controller.effectiveSpeed.value, 0.0001f)
    assertFalse(controller.isSkippingSilence.value)

    // Silence ends while finger is still held.
    controller.setSilenceBoostSpeed(null)
    assertEquals(2.0f, controller.effectiveSpeed.value, 0.0001f)

    // Finger lifts -> cleanly returns to baseSpeed 1.0f.
    controller.endGestureSpeed()
    assertEquals(1.0f, controller.baseSpeed.value, 0.0001f)
    assertEquals(1.0f, controller.effectiveSpeed.value, 0.0001f)
    assertEquals(listOf(2.5f, 2.0f, 1.0f), writes)
  }

  @Test
  fun `speed lock preserves locked gesture speed on release and clears on reset or base speed change`() {
    val writes = mutableListOf<Float>()
    val controller = PlaybackSpeedController(
      initialBaseSpeed = 1.0f,
      canAccessMpv = { true },
      setMpvSpeed = { writes.add(it) },
    )
    controller.syncSessionStart(currentMpvSpeed = 1.0f, defaultSpeed = 1.0f)

    controller.startGestureSpeed(2.0f)
    controller.updateGestureSpeed(2.5f)
    controller.setSpeedLocked(true)
    controller.endGestureSpeed()

    // Locked speed stays active and visible via userSpeed while baseSpeed remains 1.0f.
    assertTrue(controller.isSpeedLocked.value)
    assertEquals(1.0f, controller.baseSpeed.value, 0.0001f)
    assertEquals(2.5f, controller.userSpeed.value, 0.0001f)
    assertEquals(2.5f, controller.effectiveSpeed.value, 0.0001f)

    // Reset clears lock and returns to 1.0f.
    controller.resetSpeed()
    assertFalse(controller.isSpeedLocked.value)
    assertNull(controller.gestureOverrideSpeed.value)
    assertEquals(1.0f, controller.userSpeed.value, 0.0001f)
    assertEquals(1.0f, controller.effectiveSpeed.value, 0.0001f)

    // Locking again and then manually picking a new speed clears lock and applies manual speed.
    controller.startGestureSpeed(2.0f)
    controller.setSpeedLocked(true)
    controller.endGestureSpeed()
    controller.setBaseSpeed(1.5f)
    assertFalse(controller.isSpeedLocked.value)
    assertNull(controller.gestureOverrideSpeed.value)
    assertEquals(1.5f, controller.baseSpeed.value, 0.0001f)
    assertEquals(1.5f, controller.effectiveSpeed.value, 0.0001f)
  }

  @Test
  fun `late async mpv speed echo of silence boost after boost cleared does not corrupt baseSpeed`() {
    val writes = mutableListOf<Float>()
    val controller = PlaybackSpeedController(
      initialBaseSpeed = 1.25f,
      canAccessMpv = { true },
      setMpvSpeed = { writes.add(it) },
    )
    controller.syncSessionStart(currentMpvSpeed = 1.25f, defaultSpeed = 1.25f)

    // Boost starts and ends before mpv's async event_thread delivers the 2.5f property change.
    controller.setSilenceBoostSpeed(2.5f)
    controller.setSilenceBoostSpeed(null)
    assertEquals(listOf(2.5f, 1.25f), writes)

    // Late 2.5f echo arrives while silenceBoostSpeed is already null -> MUST be ignored.
    controller.onMpvSpeedObserved(2.5f)
    assertEquals(1.25f, controller.baseSpeed.value, 0.0001f)

    // Matching 1.25f echo arrives -> ignored.
    controller.onMpvSpeedObserved(1.25f)
    assertEquals(1.25f, controller.baseSpeed.value, 0.0001f)

    // Genuine external Lua / keyboard speed change (e.g. ']' -> 1.375f) DOES sync into baseSpeed.
    controller.onMpvSpeedObserved(1.375f)
    assertEquals(1.375f, controller.baseSpeed.value, 0.0001f)
    assertEquals(1.375f, controller.userSpeed.value, 0.0001f)
    // Should not write back to mpv since mpv already has 1.375f.
    assertEquals(listOf(2.5f, 1.25f), writes)
  }

  @Test
  fun `restoreBaseSpeedForExit clears active boost and restores baseSpeed on mpv`() {
    val writes = mutableListOf<Float>()
    val controller = PlaybackSpeedController(
      initialBaseSpeed = 1.5f,
      canAccessMpv = { true },
      setMpvSpeed = { writes.add(it) },
    )
    controller.syncSessionStart(currentMpvSpeed = 1.5f, defaultSpeed = 1.5f)

    controller.setSilenceBoostSpeed(2.5f)
    assertEquals(2.5f, controller.effectiveSpeed.value, 0.0001f)

    controller.restoreBaseSpeedForExit()
    assertEquals(1.5f, controller.effectiveSpeed.value, 0.0001f)
    assertFalse(controller.isSkippingSilence.value)
    assertEquals(listOf(2.5f, 1.5f), writes)
  }
}
