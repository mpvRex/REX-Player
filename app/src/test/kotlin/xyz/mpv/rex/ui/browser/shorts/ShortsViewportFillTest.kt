package xyz.mpv.rex.ui.browser.shorts

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortsViewportFillTest {

    // Typical portrait surface between status bar and bottom navigation bar.
    private val viewportAspect = 0.53f

    @Test
    fun `9-16 portrait fills screen`() {
        // Side crop at 0.53 viewport: 1 - 0.53 / 0.5625 ≈ 5.8% — well under threshold.
        assertTrue(shouldFillShortsViewport(9f / 16f, viewportAspect))
    }

    @Test
    fun `just under threshold fills, just over fits`() {
        // 0.62: crop ≈ 14.5% (fills); 0.63: crop ≈ 15.9% (fits whole frame).
        assertTrue(shouldFillShortsViewport(0.62f, viewportAspect))
        assertFalse(shouldFillShortsViewport(0.63f, viewportAspect))
    }

    @Test
    fun `3-4 and 4-5 portrait fit whole frame`() {
        assertFalse(shouldFillShortsViewport(3f / 4f, viewportAspect))
        assertFalse(shouldFillShortsViewport(4f / 5f, viewportAspect))
    }

    @Test
    fun `square and landscape videos never fill`() {
        assertFalse(shouldFillShortsViewport(1f, viewportAspect))
        assertFalse(shouldFillShortsViewport(16f / 9f, viewportAspect))
    }

    @Test
    fun `video taller than viewport already fills width`() {
        assertFalse(shouldFillShortsViewport(9f / 21f, viewportAspect))
    }

    @Test
    fun `landscape viewport never fills`() {
        assertFalse(shouldFillShortsViewport(9f / 16f, 16f / 9f))
    }

    @Test
    fun `unknown aspects never fill`() {
        assertFalse(shouldFillShortsViewport(0f, viewportAspect))
        assertFalse(shouldFillShortsViewport(9f / 16f, 0f))
        assertFalse(shouldFillShortsViewport(-1f, viewportAspect))
    }
}
