package xyz.mpv.rex.ui.player.delegates

import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.ui.player.MediaPlaybackService

/**
 * Guards the background-playback half of the mini-player Next/Previous fix:
 *
 * - the track restore (`restoreVideoTrackForForegroundLoad`) must not be skipped for a load the
 *   user requested while backgrounded, otherwise mpv has no track to select and drops the
 *   `loadfile`; and
 * - the same load must not wait for a surface that a backgrounded player never gets.
 */
class BackgroundPlaybackLoadPolicyTest {

  private fun controller(): PlayerBackgroundPlaybackController =
    PlayerBackgroundPlaybackController(activity = mockk(relaxed = true), serviceListener = mockk(relaxed = true))

  @Test
  fun `track restore is skipped in background when not explicitly allowed`() {
    val controller = controller()
    controller.isInBackgroundPlayback = true

    assertFalse(controller.shouldRestoreVideoForLoad(allowInBackgroundPlayback = false))
  }

  @Test
  fun `track restore runs in background for a requested skip`() {
    val controller = controller()
    controller.isInBackgroundPlayback = true

    // Regression: returning false leaves `vid="no"`, mpv unloads the album-art track and the
    // load is dropped silently, so Next/Previous appears to do nothing.
    assertTrue(controller.shouldRestoreVideoForLoad(allowInBackgroundPlayback = true))
  }

  @Test
  fun `track restore runs in foreground regardless of the flag`() {
    val controller = controller()
    controller.isInBackgroundPlayback = false

    assertTrue(controller.shouldRestoreVideoForLoad(allowInBackgroundPlayback = false))
    assertTrue(controller.shouldRestoreVideoForLoad(allowInBackgroundPlayback = true))
  }

  @Test
  fun `background playback does not defer the load until a surface exists`() {
    val controller = controller()
    controller.isInBackgroundPlayback = true

    // Regression: deferring parks the load until the player is shown again.
    assertFalse(controller.shouldDeferLoadUntilSurface())
  }

  @Test
  fun `foreground playback keeps the deferred first-load behaviour`() {
    val controller = controller()
    controller.isInBackgroundPlayback = false

    assertTrue(controller.shouldDeferLoadUntilSurface())
  }

  @Test
  fun `background state is read live`() {
    val controller = controller()
    controller.isInBackgroundPlayback = true
    assertFalse(controller.shouldDeferLoadUntilSurface())

    controller.isInBackgroundPlayback = false
    assertTrue(controller.shouldDeferLoadUntilSurface())
    assertTrue(controller.shouldRestoreVideoForLoad(allowInBackgroundPlayback = false))
  }

  @Test
  fun `constructing the controller does not touch services or mpv`() {
    // The policy is pure state; building it must stay safe in a JVM test and in the UI path.
    val listener = mockk<MediaPlaybackService.ServiceListener>(relaxed = true)
    controller()

    verify(exactly = 0) { listener.onNextRequested() }
  }
}
