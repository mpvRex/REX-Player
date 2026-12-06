package xyz.mpv.rex.utils.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class SystemCjkFontResolverTest {

  private fun newTempDir(): File =
    Files.createTempDirectory("sys_cjk_font_test").toFile().also { it.deleteOnExit() }

  private fun buildMinimalSfnt(familyId1: String, typographicId16: String? = null): ByteArray {
    val entries = buildList {
      add(1 to familyId1)
      if (typographicId16 != null) add(16 to typographicId16)
    }

    val stringStorage = ByteArrayOutputStream()
    val nameRecords = ByteArrayOutputStream()
    val nrOut = DataOutputStream(nameRecords)
    for ((nameId, value) in entries) {
      val bytes = value.toByteArray(StandardCharsets.UTF_16BE)
      nrOut.writeShort(3) // platformID = Windows
      nrOut.writeShort(1) // encodingID = Unicode BMP
      nrOut.writeShort(0x0409) // languageID = en-US
      nrOut.writeShort(nameId)
      nrOut.writeShort(bytes.size)
      nrOut.writeShort(stringStorage.size())
      stringStorage.write(bytes)
    }
    nrOut.flush()

    val nameTable = ByteArrayOutputStream()
    val ntOut = DataOutputStream(nameTable)
    val stringOffset = 6 + entries.size * 12
    ntOut.writeShort(0) // format
    ntOut.writeShort(entries.size)
    ntOut.writeShort(stringOffset)
    ntOut.write(nameRecords.toByteArray())
    ntOut.write(stringStorage.toByteArray())
    ntOut.flush()
    val nameBytes = nameTable.toByteArray()

    // SFNT header (12) + 1 table record (16) = 28 bytes before table data
    val sfnt = ByteArrayOutputStream()
    val sOut = DataOutputStream(sfnt)
    sOut.writeInt(0x00010000) // sfntVersion 1.0
    sOut.writeShort(1) // numTables
    sOut.writeShort(16) // searchRange
    sOut.writeShort(0) // entrySelector
    sOut.writeShort(0) // rangeShift
    sOut.writeInt(0x6E616D65) // "name"
    sOut.writeInt(0) // checkSum (unused by parser)
    sOut.writeInt(28) // offset
    sOut.writeInt(nameBytes.size) // length
    sOut.write(nameBytes)
    sOut.flush()
    return sfnt.toByteArray()
  }

  private fun buildMinimalTtc(vararg families: String): ByteArray {
    val sfnts = families.map { buildMinimalSfnt(it) }
    val headerSize = 12 + sfnts.size * 4
    var currentOffset = headerSize

    val out = ByteArrayOutputStream()
    val dos = DataOutputStream(out)
    dos.writeInt(0x74746366) // "ttcf"
    dos.writeInt(0x00010000) // version 1.0
    dos.writeInt(sfnts.size)
    for (sfnt in sfnts) {
      dos.writeInt(currentOffset)
      currentOffset += sfnt.size
    }
    for (sfnt in sfnts) {
      // Patch "name" table offset inside each embedded SFNT so it is relative to TTC start
      val patched = sfnt.copyOf()
      val baseOffset = currentOffset - sfnts.drop(sfnts.indexOf(sfnt)).sumOf { it.size }
      val patchedTableOffset = baseOffset + 28
      patched[12 + 8] = ((patchedTableOffset ushr 24) and 0xFF).toByte()
      patched[12 + 9] = ((patchedTableOffset ushr 16) and 0xFF).toByte()
      patched[12 + 10] = ((patchedTableOffset ushr 8) and 0xFF).toByte()
      patched[12 + 11] = (patchedTableOffset and 0xFF).toByte()
      dos.write(patched)
    }
    dos.flush()
    return out.toByteArray()
  }

  @Test
  fun classifyCjkLocale_mapsRegionsAccurately() {
    assertEquals(SystemCjkFontResolver.CjkRegion.ZH_TW, SystemCjkFontResolver.classifyCjkLocale("zh", "Hant", "TW"))
    assertEquals(SystemCjkFontResolver.CjkRegion.ZH_TW, SystemCjkFontResolver.classifyCjkLocale("zh", "Hant", ""))
    assertEquals(SystemCjkFontResolver.CjkRegion.ZH_HK, SystemCjkFontResolver.classifyCjkLocale("zh", "Hant", "HK"))
    assertEquals(SystemCjkFontResolver.CjkRegion.ZH_HK, SystemCjkFontResolver.classifyCjkLocale("zh", "Hant", "MO"))
    assertEquals(SystemCjkFontResolver.CjkRegion.ZH_CN, SystemCjkFontResolver.classifyCjkLocale("zh", "Hans", "CN"))
    assertEquals(SystemCjkFontResolver.CjkRegion.JA, SystemCjkFontResolver.classifyCjkLocale("ja", "Jpan", "JP"))
    assertEquals(SystemCjkFontResolver.CjkRegion.KO, SystemCjkFontResolver.classifyCjkLocale("ko", "Kore", "KR"))
    assertNull(SystemCjkFontResolver.classifyCjkLocale("en", "Latn", "US"))
  }

  @Test
  fun selectBestCjkCandidate_excludesPanCjkLoclAndPrefersNotoSans() {
    val dir = newTempDir()
    val miSans = File(dir, "MiSansVF.ttf").apply { writeBytes(byteArrayOf(0, 1, 0, 0)) }
    val notoSerif = File(dir, "NotoSerifCJK-Regular.ttc").apply { writeBytes(byteArrayOf(0, 1, 0, 0)) }
    val notoSansBold = File(dir, "NotoSansCJK-Bold.ttc").apply { writeBytes(byteArrayOf(0, 1, 0, 0)) }
    val notoSansRegular = File(dir, "NotoSansCJK-Regular.ttc").apply { writeBytes(byteArrayOf(0, 1, 0, 0)) }

    val candidates = listOf(
      SystemCjkFontResolver.FontCandidate(miSans, 0, setOf("zh-Hans", "zh-Hant"), 400, false),
      SystemCjkFontResolver.FontCandidate(notoSerif, 3, setOf("zh-Hant", "zh-Bopo"), 400, false),
      SystemCjkFontResolver.FontCandidate(notoSansBold, 3, setOf("zh-Hant", "zh-Bopo"), 700, false),
      SystemCjkFontResolver.FontCandidate(notoSansRegular, 3, setOf("zh-Hant", "zh-Bopo"), 400, false),
    )

    val selected = SystemCjkFontResolver.selectBestCjkCandidate(candidates, SystemCjkFontResolver.CjkRegion.ZH_TW)
    assertEquals(notoSansRegular, selected?.file)
    assertEquals(3, selected?.ttcIndex)
  }

  @Test
  fun readSfntFamilyName_readsTtfAndMultiFaceTtc() {
    val dir = newTempDir()
    val ttf = File(dir, "single.ttf").apply {
      writeBytes(buildMinimalSfnt(familyId1 = "Legacy Name", typographicId16 = "Noto Sans CJK TC"))
    }
    assertEquals("Noto Sans CJK TC", SystemCjkFontResolver.readSfntFamilyName(ttf, 0))
    assertNull(SystemCjkFontResolver.readSfntFamilyName(ttf, 1))

    val ttc = File(dir, "collection.ttc").apply {
      writeBytes(buildMinimalTtc("Noto Sans CJK JP", "Noto Sans CJK KR", "Noto Sans CJK SC", "Noto Sans CJK TC"))
    }
    assertEquals("Noto Sans CJK JP", SystemCjkFontResolver.readSfntFamilyName(ttc, 0))
    assertEquals("Noto Sans CJK SC", SystemCjkFontResolver.readSfntFamilyName(ttc, 2))
    assertEquals("Noto Sans CJK TC", SystemCjkFontResolver.readSfntFamilyName(ttc, 3))
    assertNull(SystemCjkFontResolver.readSfntFamilyName(ttc, 4))
  }

  @Test
  fun syncSymlink_createsSkipsAndDeletesIdempotently() {
    val fontsDir = File(newTempDir(), "fonts")
    val targetA = File("/system/fonts/NotoSansCJK-Regular.ttc")
    val targetB = File("/system/fonts/NotoSansCJK-VF.otf.ttc")
    var currentLink: String? = null
    var createCount = 0

    val create: (String, String) -> Unit = { target, _ ->
      currentLink = target
      createCount++
    }
    val read: (String) -> String? = { currentLink }

    SystemCjkFontResolver.syncSymlink(fontsDir, targetA, createSymlink = create, readSymlink = read)
    assertEquals(targetA.absolutePath, currentLink)
    assertEquals(1, createCount)

    // Calling again with same target is a no-op
    SystemCjkFontResolver.syncSymlink(fontsDir, targetA, createSymlink = create, readSymlink = read)
    assertEquals(1, createCount)

    // Changing target updates link
    SystemCjkFontResolver.syncSymlink(fontsDir, targetB, createSymlink = create, readSymlink = read)
    assertEquals(targetB.absolutePath, currentLink)
    assertEquals(2, createCount)

    // Clearing target removes link file if present on disk
    val realLinkFile = File(fontsDir, SystemCjkFontResolver.SYSTEM_CJK_FALLBACK_FILENAME).apply {
      writeText("placeholder")
    }
    SystemCjkFontResolver.syncSymlink(fontsDir, null, createSymlink = create, readSymlink = read)
    assertFalse(realLinkFile.exists())
    assertTrue(fontsDir.isDirectory)
  }
}
