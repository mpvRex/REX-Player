package xyz.mpv.rex.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MPVPipHelperTest {

  @Test
  fun computeNaturalVideoAspect_handlesRotationAndPar() {
    assertEquals(16.0 / 9.0, computeNaturalVideoAspect(1920, 1080, 1.0, 0)!!, 1e-6)
    assertEquals(9.0 / 16.0, computeNaturalVideoAspect(1920, 1080, 1.0, 90)!!, 1e-6)
    assertEquals(9.0 / 16.0, computeNaturalVideoAspect(1920, 1080, 1.0, 270)!!, 1e-6)
    assertEquals(16.0 / 9.0, computeNaturalVideoAspect(1440, 1080, 4.0 / 3.0, 0)!!, 1e-6)
    assertNull(computeNaturalVideoAspect(0, 1080, 1.0, 0))
  }

  @Test
  fun resolvePipAspectDimensions_stretchModeUsesNaturalAspectInsteadOfStretchedOutput() {
    // Portrait phone (1080x2400 = 0.45) stretching a 16:9 video must report 16:9 for PiP.
    val result = resolvePipAspectDimensions(
      isStretchedMode = true,
      naturalAspect = 16.0 / 9.0,
      outWidth = 1080,
      outHeight = 2400,
    )
    assertEquals(17778 to 10_000, result)
  }

  @Test
  fun resolvePipAspectDimensions_stretchModeTallPortraitVideoPreservesTallAspect() {
    // Landscape phone (1612x720) stretching a 720x1612 (0.4466) video must report ~0.4466, not 2.24.
    val result = resolvePipAspectDimensions(
      isStretchedMode = true,
      naturalAspect = 720.0 / 1612.0,
      outWidth = 1612,
      outHeight = 720,
    )
    assertEquals(4467 to 10_000, result)
  }

  @Test
  fun resolvePipAspectDimensions_nonStretchPreservesExactDimensionsIncludingTallPortrait() {
    assertEquals(
      1920 to 1080,
      resolvePipAspectDimensions(
        isStretchedMode = false,
        naturalAspect = null,
        outWidth = 1920,
        outHeight = 1080,
      ),
    )
    assertEquals(
      720 to 1612,
      resolvePipAspectDimensions(
        isStretchedMode = false,
        naturalAspect = null,
        outWidth = 720,
        outHeight = 1612,
      ),
    )
  }

  @Test
  fun resolvePipAspectDimensions_clampsExtremeRatiosAndRejectsInvalidInput() {
    assertEquals(
      23900 to 10_000,
      resolvePipAspectDimensions(
        isStretchedMode = true,
        naturalAspect = 3.0,
        outWidth = 1920,
        outHeight = 1080,
      ),
    )
    assertEquals(
      4200 to 10_000,
      resolvePipAspectDimensions(
        isStretchedMode = false,
        naturalAspect = null,
        outWidth = 300,
        outHeight = 1000,
      ),
    )
    assertNull(
      resolvePipAspectDimensions(
        isStretchedMode = true,
        naturalAspect = null,
        outWidth = 1920,
        outHeight = 1080,
      ),
    )
    assertNull(
      resolvePipAspectDimensions(
        isStretchedMode = true,
        naturalAspect = Double.NaN,
        outWidth = 1920,
        outHeight = 1080,
      ),
    )
  }
}
