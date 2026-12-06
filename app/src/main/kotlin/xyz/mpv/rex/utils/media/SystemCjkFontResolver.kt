package xyz.mpv.rex.utils.media

import android.content.Context
import android.content.res.Resources
import android.graphics.fonts.FontStyle
import android.graphics.fonts.SystemFonts
import android.icu.util.ULocale
import android.os.Build
import android.system.Os
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Resolves the device/app's CJK regional sans-serif system font (e.g. `Noto Sans CJK TC` for `zh-TW`)
 * and exposes it to libass via a symlink in `filesDir/fonts/`.
 *
 * Why this is needed: libass in `mpvRex-libmpv` has no system font provider, and the bundled
 * `subfont.ttf` (`Go Noto Current-Regular`) defaults to `ZHS` (Simplified Chinese) glyphs when
 * HarfBuzz receives no language tag — which is always the case for WebVTT/SRT tracks on Android
 * because Bionic `setlocale` stays `"C.UTF-8"` regardless of the system locale.
 */
object SystemCjkFontResolver {
  private const val TAG = "SystemCjkFontResolver"

  /**
   * Uses `.ttc` (not `.ttf`/`.otf`) so it is ignored by [loadCustomFontEntries],
   * [clearFontFiles], and the player's custom font dropdown.
   */
  internal const val SYSTEM_CJK_FALLBACK_FILENAME = "_system_cjk_fallback.ttc"

  internal enum class CjkRegion(
    val expectedTtcIndex: Int,
    val expectedFamily: String,
    val primaryLanguage: String,
  ) {
    JA(0, "Noto Sans CJK JP", "ja"),
    KO(1, "Noto Sans CJK KR", "ko"),
    ZH_CN(2, "Noto Sans CJK SC", "zh"),
    ZH_TW(3, "Noto Sans CJK TC", "zh"),
    ZH_HK(4, "Noto Sans CJK HK", "zh"),
  }

  internal data class FontCandidate(
    val file: File,
    val ttcIndex: Int,
    val localeTags: Set<String>,
    val weight: Int,
    val isItalic: Boolean,
  )

  internal data class ResolvedCjkFont(
    val region: CjkRegion,
    val file: File,
    val ttcIndex: Int,
    val familyName: String,
  )

  private val SYSTEM_NOTO_CJK_PATHS = listOf(
    "/system/fonts/NotoSansCJK-VF.otf.ttc",
    "/system/fonts/NotoSansCJK-Regular.ttc",
    "/product/fonts/NotoSansCJK-VF.otf.ttc",
    "/product/fonts/NotoSansCJK-Regular.ttc",
  )

  private val lock = Any()

  @Volatile
  private var cachedKey: String? = null

  @Volatile
  private var cachedFont: ResolvedCjkFont? = null

  /** Clears the cached resolution so the next lookup re-evaluates app and system locales. */
  fun invalidateCache() {
    synchronized(lock) {
      cachedKey = null
      cachedFont = null
    }
  }

  /**
   * Ensures `filesDir/fonts/_system_cjk_fallback.ttc` points to the resolved system CJK font
   * (or is removed when the active locales have no CJK preference). Safe to call on any thread.
   */
  fun prepare(context: Context) {
    val resolved = resolve(context)
    val fontsDir = File(context.filesDir, "fonts")
    runCatching {
      syncSymlink(
        fontsDir = fontsDir,
        targetFile = resolved?.file,
        createSymlink = { target, link -> Os.symlink(target, link) },
        readSymlink = { link -> runCatching { Os.readlink(link) }.getOrNull() },
      )
    }.onFailure { e ->
      Log.w(TAG, "Failed to maintain system CJK font symlink", e)
    }
  }

  /**
   * Returns the effective `sub-font` / `secondary-sub-font` value: [preferredFont] when the user
   * chose an explicit custom font, or the resolved regional CJK system font family when using Default.
   */
  fun resolveEffectiveSubtitleFont(context: Context, preferredFont: String): String {
    if (preferredFont.isNotBlank()) return preferredFont
    return resolve(context)?.familyName.orEmpty()
  }

  /** Returns the resolved regional CJK font family for Default, or `""` if none applies. */
  fun resolveDefaultFontFamily(context: Context): String =
    resolve(context)?.familyName.orEmpty()

  internal fun resolve(context: Context): ResolvedCjkFont? {
    val locales = collectOrderedLocales(context)
    val region = detectCjkRegion(locales)
    val key = "${region?.name.orEmpty()}|${locales.joinToString(",") { it.toLanguageTag() }}"
    synchronized(lock) {
      if (cachedKey == key) return cachedFont
      val resolved = region?.let(::resolveForRegion)
      cachedKey = key
      cachedFont = resolved
      return resolved
    }
  }

  private fun collectOrderedLocales(context: Context): List<Locale> {
    val result = mutableListOf<Locale>()
    val appConfigLocales = context.resources.configuration.locales
    for (i in 0 until appConfigLocales.size()) {
      result.add(appConfigLocales[i])
    }
    val sysLocales = Resources.getSystem().configuration.locales
    for (i in 0 until sysLocales.size()) {
      result.add(sysLocales[i])
    }
    return result
  }

  private fun detectCjkRegion(locales: List<Locale>): CjkRegion? {
    for (locale in locales) {
      val likely = ULocale.addLikelySubtags(ULocale.forLocale(locale))
      classifyCjkLocale(
        language = likely.language,
        script = likely.script,
        country = likely.country,
      )?.let { return it }
    }
    return null
  }

  internal fun classifyCjkLocale(language: String, script: String, country: String): CjkRegion? {
    val lang = language.lowercase(Locale.ROOT)
    val scr = script.lowercase(Locale.ROOT)
    val ctry = country.uppercase(Locale.ROOT)
    return when (lang) {
      "ja" -> CjkRegion.JA
      "ko" -> CjkRegion.KO
      "zh" -> when {
        ctry == "HK" || ctry == "MO" -> CjkRegion.ZH_HK
        scr == "hant" || ctry == "TW" -> CjkRegion.ZH_TW
        else -> CjkRegion.ZH_CN
      }
      else -> null
    }
  }

  private fun resolveForRegion(region: CjkRegion): ResolvedCjkFont? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      val candidates = SystemFonts.getAvailableFonts().mapNotNull { font ->
        val file = font.file ?: return@mapNotNull null
        val localeList = font.localeList
        if (localeList.isEmpty) return@mapNotNull null
        val tags = buildSet {
          for (i in 0 until localeList.size()) {
            add(localeList[i].toLanguageTag())
          }
        }
        val style = font.style
        FontCandidate(
          file = file,
          ttcIndex = font.ttcIndex,
          localeTags = tags,
          weight = style.weight,
          isItalic = style.slant != FontStyle.FONT_SLANT_UPRIGHT,
        )
      }
      selectBestCjkCandidate(candidates, region)?.let { best ->
        val family = readSfntFamilyName(best.file, best.ttcIndex) ?: region.expectedFamily
        return ResolvedCjkFont(region, best.file, best.ttcIndex, family)
      }
    }

    for (path in SYSTEM_NOTO_CJK_PATHS) {
      val file = File(path)
      if (file.isFile && file.canRead()) {
        val family = readSfntFamilyName(file, region.expectedTtcIndex)
        if (!family.isNullOrBlank()) {
          return ResolvedCjkFont(region, file, region.expectedTtcIndex, family)
        }
      }
    }
    return null
  }

  internal fun selectBestCjkCandidate(
    candidates: List<FontCandidate>,
    region: CjkRegion,
  ): FontCandidate? {
    return candidates
      .asSequence()
      .filter { it.file.isFile && it.file.canRead() }
      .filter { matchesRegionWithoutPanCjkLocl(it.localeTags, region) }
      .minByOrNull { scoreCandidate(it, region) }
  }

  private fun matchesRegionWithoutPanCjkLocl(localeTags: Set<String>, region: CjkRegion): Boolean {
    val normalized = localeTags.map { it.lowercase(Locale.ROOT) }
    val hasHans = normalized.any { it == "zh-hans" || it.startsWith("zh-hans-") || it == "zh-cn" || it == "zh-sg" }
    val hasHant = normalized.any { it == "zh-hant" || it.startsWith("zh-hant-") || it == "zh-tw" || it == "zh-hk" || it == "zh-mo" || it == "zh-bopo" }
    val hasJa = normalized.any { it == "ja" || it.startsWith("ja-") }
    val hasKo = normalized.any { it == "ko" || it.startsWith("ko-") }

    // Exclude pan-CJK single-face `locl` fonts (e.g. MiSansVF) that claim multiple CJK scripts on one face:
    // without hb_language in libass they fall back to ZHS glyphs.
    val scriptCount = listOf(hasHans, hasHant, hasJa, hasKo).count { it }
    if (scriptCount != 1) return false

    return when (region) {
      CjkRegion.JA -> hasJa
      CjkRegion.KO -> hasKo
      CjkRegion.ZH_CN -> hasHans
      CjkRegion.ZH_TW -> hasHant && normalized.none { it == "zh-hk" || it == "zh-mo" }
      CjkRegion.ZH_HK -> hasHant && (normalized.any { it == "zh-hk" || it == "zh-mo" } || normalized.none { it == "zh-tw" })
    }
  }

  private fun scoreCandidate(candidate: FontCandidate, region: CjkRegion): Int {
    val name = candidate.file.name.lowercase(Locale.ROOT)
    var score = 0
    if (candidate.isItalic) score += 10_000
    if (name.contains("serif")) score += 5_000
    if (!name.contains("noto") && !name.contains("sans")) score += 1_000
    if (candidate.ttcIndex != region.expectedTtcIndex) score += 100
    score += kotlin.math.abs(candidate.weight - 400)
    return score
  }

  internal fun syncSymlink(
    fontsDir: File,
    targetFile: File?,
    linkFileName: String = SYSTEM_CJK_FALLBACK_FILENAME,
    createSymlink: (targetPath: String, linkPath: String) -> Unit,
    readSymlink: (linkPath: String) -> String?,
  ) {
    synchronized(fontsDirLock) {
      val linkFile = File(fontsDir, linkFileName)
      val currentTarget = readSymlink(linkFile.absolutePath)
      if (targetFile == null) {
        if (currentTarget != null || linkFile.exists()) {
          linkFile.delete()
        }
        return
      }
      if (!fontsDir.isDirectory) fontsDir.mkdirs()
      if (!fontsDir.isDirectory) return
      if (currentTarget == targetFile.absolutePath) return
      if (currentTarget != null || linkFile.exists()) {
        linkFile.delete()
      }
      createSymlink(targetFile.absolutePath, linkFile.absolutePath)
    }
  }

  /**
   * Reads the English family name (`nameID = 16` preferred, falling back to `nameID = 1`) from an
   * SFNT or TrueType Collection (`.ttc`) file using targeted random-access seeks.
   */
  internal fun readSfntFamilyName(file: File, ttcIndex: Int = 0): String? {
    if (ttcIndex < 0 || !file.isFile || !file.canRead()) return null
    return runCatching {
      RandomAccessFile(file, "r").use { raf ->
        val fileLen = raf.length()
        if (fileLen < 12) return@use null
        val tag = raf.readInt()
        val sfntOffset: Long = when (tag) {
          0x74746366 -> { // "ttcf"
            raf.readInt() // version
            val numFonts = raf.readInt().toLong() and 0xFFFFFFFFL
            if (ttcIndex >= numFonts || 12L + (ttcIndex + 1L) * 4L > fileLen) return@use null
            raf.seek(12L + ttcIndex * 4L)
            raf.readInt().toLong() and 0xFFFFFFFFL
          }
          0x00010000, 0x4F54544F, 0x74727565 -> { // 1.0, "OTTO", "true"
            if (ttcIndex != 0) return@use null
            0L
          }
          else -> return@use null
        }

        if (sfntOffset + 12L > fileLen) return@use null
        raf.seek(sfntOffset + 4L)
        val numTables = raf.readUnsignedShort()
        raf.seek(sfntOffset + 12L)

        var nameTableOffset = -1L
        var nameTableLength = -1L
        for (i in 0 until numTables) {
          if (raf.filePointer + 16L > fileLen) break
          val tableTag = raf.readInt()
          raf.readInt() // checksum
          val offset = raf.readInt().toLong() and 0xFFFFFFFFL
          val length = raf.readInt().toLong() and 0xFFFFFFFFL
          if (tableTag == 0x6E616D65) { // "name"
            nameTableOffset = offset
            nameTableLength = length
            break
          }
        }
        if (nameTableOffset < 0 || nameTableLength < 6 || nameTableOffset + nameTableLength > fileLen) {
          return@use null
        }

        raf.seek(nameTableOffset)
        raf.readUnsignedShort() // format
        val count = raf.readUnsignedShort()
        val stringStorageOffset = raf.readUnsignedShort()
        if (6L + count * 12L > nameTableLength) return@use null

        var bestPriority = Int.MAX_VALUE
        var bestName: String? = null

        for (i in 0 until count) {
          raf.seek(nameTableOffset + 6L + i * 12L)
          val platformId = raf.readUnsignedShort()
          val encodingId = raf.readUnsignedShort()
          val languageId = raf.readUnsignedShort()
          val nameId = raf.readUnsignedShort()
          val strLen = raf.readUnsignedShort()
          val strOff = raf.readUnsignedShort()

          if (nameId != 1 && nameId != 16) continue
          val priority = when {
            platformId == 3 && (encodingId == 1 || encodingId == 10) && languageId == 0x0409 ->
              if (nameId == 16) 0 else 1
            platformId == 1 && encodingId == 0 && languageId == 0 ->
              if (nameId == 16) 2 else 3
            platformId == 3 && (encodingId == 1 || encodingId == 10) ->
              if (nameId == 16) 4 else 5
            else -> continue
          }
          if (priority >= bestPriority) continue

          val absStrOffset = nameTableOffset + stringStorageOffset + strOff
          if (strLen <= 0 || absStrOffset + strLen > nameTableOffset + nameTableLength) continue
          val bytes = ByteArray(strLen)
          raf.seek(absStrOffset)
          raf.readFully(bytes)
          val decoded = when (platformId) {
            3, 0 -> String(bytes, StandardCharsets.UTF_16BE)
            else -> String(bytes, StandardCharsets.ISO_8859_1)
          }.trim()
          if (decoded.isNotEmpty()) {
            bestPriority = priority
            bestName = decoded
            if (bestPriority == 0) break
          }
        }
        bestName
      }
    }.getOrNull()
  }
}
