package xyz.mpv.rex.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the mini-player Next/Previous stall: a backgrounded player has no surface, and the
 * only place a deferred load is flushed is `surfaceCreated()`, which never fires again while
 * the player stays backgrounded.
 */
class OptionedLoadGateTest {

  @Test
  fun `foreground without surface defers the load until surfaceCreated`() {
    // Cold start: the SurfaceView is not ready yet. Waiting is correct here — the first frame
    // is attached as soon as the surface exists.
    assertFalse(OptionedLoadGate.shouldLoadImmediately(surfaceValid = false, deferWhenSurfaceMissing = true))
  }

  @Test
  fun `foreground with surface loads immediately`() {
    assertTrue(OptionedLoadGate.shouldLoadImmediately(surfaceValid = true, deferWhenSurfaceMissing = true))
  }

  @Test
  fun `background jump without surface loads immediately`() {
    // Regression: returning false here parks a mini-player Next/Previous in
    // `pendingOptionedLoad` forever, so the old file keeps playing. This is the bug.
    assertTrue(OptionedLoadGate.shouldLoadImmediately(surfaceValid = false, deferWhenSurfaceMissing = false))
  }

  @Test
  fun `background jump with surface loads immediately`() {
    assertTrue(OptionedLoadGate.shouldLoadImmediately(surfaceValid = true, deferWhenSurfaceMissing = false))
  }

  @Test
  fun `not deferring only changes the missing-surface case`() {
    // The override must not be able to park anything the normal path would run.
    for (surfaceValid in listOf(false, true)) {
      if (OptionedLoadGate.shouldLoadImmediately(surfaceValid, deferWhenSurfaceMissing = true)) {
        assertTrue(OptionedLoadGate.shouldLoadImmediately(surfaceValid, deferWhenSurfaceMissing = false))
      }
    }
  }
}
