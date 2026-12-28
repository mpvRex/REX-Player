package xyz.mpv.rex.domain.thumbnail

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.OutputStream
import java.nio.file.Files

class ThumbnailDiskCacheTest {

  private lateinit var tempDir: File
  private lateinit var filesDir: File
  private lateinit var cacheDir: File
  private val context = mockk<Context>(relaxed = true)
  private var nowMs: Long = 10_000_000L

  @Before
  fun setUp() {
    tempDir = Files.createTempDirectory("thumb-disk-cache-test").toFile()
    filesDir = File(tempDir, "files").apply { mkdirs() }
    cacheDir = File(tempDir, "cache").apply { mkdirs() }
    every { context.filesDir } returns filesDir
    every { context.cacheDir } returns cacheDir
    mockkStatic(Bitmap::class)
    mockkStatic(BitmapFactory::class)
  }

  @After
  fun tearDown() {
    unmockkStatic(Bitmap::class)
    unmockkStatic(BitmapFactory::class)
    tempDir.deleteRecursively()
  }

  private fun mockBitmap(width: Int, height: Int, payloadSize: Int = 100): Bitmap {
    val bmp = mockk<Bitmap>(relaxed = true)
    every { bmp.width } returns width
    every { bmp.height } returns height
    every { bmp.compress(any(), any(), any()) } answers {
      val out = thirdArg<OutputStream>()
      out.write(ByteArray(payloadSize) { 0x42 })
      true
    }
    return bmp
  }

  @Test
  fun `startup maintenance deletes legacy filesDir thumbnails, cleans stale tmp files, and trims over budget`() {
    val legacyFile = File(filesDir, "thumbnails/local/old.jpg").apply {
      parentFile?.mkdirs()
      writeBytes(ByteArray(512))
    }
    val cache = ThumbnailDiskCache(
      context = context,
      maxBytes = 500L,
      trimTargetBytes = 300L,
      clock = { nowMs },
    )
    val staleTmp = File(cache.localDir, "partial.jpg.1.tmp").apply { writeBytes(ByteArray(200)) }
    val f1 = File(cache.localDir, "a.jpg").apply {
      writeBytes(ByteArray(200))
      setLastModified(1_000_000L)
    }
    val f2 = File(cache.localDir, "b.jpg").apply {
      writeBytes(ByteArray(200))
      setLastModified(2_000_000L)
    }
    val f3 = File(cache.localDir, "c.jpg").apply {
      writeBytes(ByteArray(200))
      setLastModified(3_000_000L)
    }

    cache.performStartupMaintenance()

    assertFalse(legacyFile.exists())
    assertFalse(staleTmp.exists())
    assertFalse("Oldest file should be evicted", f1.exists())
    assertFalse("Second oldest should be evicted to hit low-water target", f2.exists())
    assertTrue("Newest file should survive", f3.exists())
    assertEquals(200L, cache.currentBytes())
  }

  @Test
  fun `writeBitmap downscales oversized bitmaps and recycles scaled copy`() {
    val original = mockBitmap(width = 1024, height = 512, payloadSize = 128)
    val scaled = mockBitmap(width = 512, height = 256, payloadSize = 64)
    every { Bitmap.createScaledBitmap(original, 512, 256, true) } returns scaled

    val cache = ThumbnailDiskCache(context = context, maxBytes = 10_000L, clock = { nowMs })
    val ok = cache.writeBitmap(cache.localDir, "scaled.jpg", original, maxDimension = 512)

    assertTrue(ok)
    verify(exactly = 1) { Bitmap.createScaledBitmap(original, 512, 256, true) }
    verify(exactly = 1) { scaled.recycle() }
    verify(exactly = 0) { original.recycle() }
    val target = File(cache.localDir, "scaled.jpg")
    assertTrue(target.exists())
    assertEquals(64L, target.length())
    assertTrue("No temp files should remain", cache.localDir.listFiles()!!.none { it.name.endsWith(".tmp") })
  }

  @Test
  fun `writeBitmap cleans up temp file and returns false on compress failure`() {
    val failing = mockk<Bitmap>(relaxed = true)
    every { failing.width } returns 256
    every { failing.height } returns 256
    every { failing.compress(any(), any(), any()) } throws RuntimeException("boom")

    val cache = ThumbnailDiskCache(context = context, maxBytes = 10_000L, clock = { nowMs })
    val ok = cache.writeBitmap(cache.localDir, "fail.jpg", failing, maxDimension = 512)

    assertFalse(ok)
    assertFalse(File(cache.localDir, "fail.jpg").exists())
    assertTrue(cache.localDir.listFiles()!!.isEmpty())
  }

  @Test
  fun `decodeFile uses RGB_565, throttles LRU touch, and keeps hit entry alive during eviction`() {
    val decodedBitmap = mockBitmap(256, 256)
    val optsSlot = slot<BitmapFactory.Options>()
    every { BitmapFactory.decodeFile(any(), capture(optsSlot)) } answers {
      if (optsSlot.captured.inJustDecodeBounds) {
        optsSlot.captured.outWidth = 256
        optsSlot.captured.outHeight = 256
        null
      } else {
        decodedBitmap
      }
    }

    val cache = ThumbnailDiskCache(
      context = context,
      maxBytes = 500L,
      trimTargetBytes = 400L,
      touchIntervalMs = 60_000L,
      clock = { nowMs },
    )
    val oldest = File(cache.localDir, "oldest.jpg").apply {
      writeBytes(ByteArray(200))
      setLastModified(1_000_000L)
    }
    val middle = File(cache.localDir, "middle.jpg").apply {
      writeBytes(ByteArray(200))
      setLastModified(2_000_000L)
    }
    cache.performStartupMaintenance()

    // Hit oldest when elapsed >= touchIntervalMs -> lastModified bumped to nowMs.
    val result1 = cache.decodeFile(oldest, 256)
    assertNotNull(result1)
    assertEquals(Bitmap.Config.RGB_565, optsSlot.captured.inPreferredConfig)
    val bumpedMtime = oldest.lastModified()
    assertTrue("Hit should bump mtime", bumpedMtime >= nowMs - 1_000L)

    // Second hit within touchIntervalMs should NOT rewrite mtime.
    nowMs += 10_000L
    assertNotNull(cache.decodeFile(oldest, 256))
    assertEquals(bumpedMtime, oldest.lastModified())

    // Writing a 200-byte entry pushes total to 600 > 500; middle (older) is evicted, oldest survives.
    nowMs += 10_000L
    val fresh = mockBitmap(256, 256, payloadSize = 200)
    assertTrue(cache.writeBitmap(cache.localDir, "newest.jpg", fresh, maxDimension = 512))

    assertFalse("Untouched middle entry should be evicted first", middle.exists())
    assertTrue("Recently hit entry should survive", oldest.exists())
    assertTrue(File(cache.localDir, "newest.jpg").exists())
    assertEquals(400L, cache.currentBytes())
  }

  @Test
  fun `decodeFile deletes corrupt file when decode returns null`() {
    every { BitmapFactory.decodeFile(any(), any()) } returns null

    val cache = ThumbnailDiskCache(context = context, maxBytes = 10_000L, clock = { nowMs })
    val corrupt = File(cache.localDir, "corrupt.jpg").apply { writeBytes(ByteArray(300)) }
    cache.performStartupMaintenance()
    assertEquals(300L, cache.currentBytes())

    val result = cache.decodeFile(corrupt, 256)

    assertNull(result)
    assertFalse("Corrupt file should be removed", corrupt.exists())
    assertEquals(0L, cache.currentBytes())
  }

  @Test
  fun `clearConnection, clearLocal, and clearAll isolate scopes and keep byte counts consistent`() {
    val cache = ThumbnailDiskCache(context = context, maxBytes = 10_000L, clock = { nowMs })
    val bmp = mockBitmap(256, 256, payloadSize = 150)

    assertTrue(cache.writeBitmap(cache.localDir, "l1.jpg", bmp, 512))
    assertTrue(cache.writeBitmap(File(cache.networkDir, "1"), "n1.jpg", bmp, 512))
    assertTrue(cache.writeBitmap(File(cache.networkDir, "2"), "n2.jpg", bmp, 512))
    assertEquals(450L, cache.currentBytes())

    cache.clearConnection(1L)
    assertFalse(File(cache.networkDir, "1").exists())
    assertTrue(File(cache.networkDir, "2/n2.jpg").exists())
    assertTrue(File(cache.localDir, "l1.jpg").exists())
    assertEquals(300L, cache.currentBytes())

    cache.clearLocal()
    assertFalse(File(cache.localDir, "l1.jpg").exists())
    assertTrue(File(cache.networkDir, "2/n2.jpg").exists())
    assertEquals(150L, cache.currentBytes())

    cache.clearAll()
    assertEquals(0L, cache.currentBytes())
  }
}
