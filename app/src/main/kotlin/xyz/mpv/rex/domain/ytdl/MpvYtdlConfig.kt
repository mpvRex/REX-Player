package xyz.mpv.rex.domain.ytdl

/**
 * Subset of `mpv.conf` yt-dlp settings parsed for the external REX Ytdlp add-on.
 *
 * Because REX Player bypasses libmpv's built-in `ytdl_hook` and resolves web
 * streams over IPC, `ytdl-format` and `ytdl-raw-options` in `mpv.conf` must be
 * parsed explicitly and forwarded to the add-on.
 */
data class MpvYtdlConfig(
    val format: String? = null,
    val rawOptions: List<Pair<String, String>> = emptyList(),
) {
    /**
     * Returns the last non-null value assigned to any of [keys] (case-insensitive),
     * or `null` if none of the keys are present.
     */
    fun lastRawOptionValue(vararg keys: String): String? {
        for (i in rawOptions.lastIndex downTo 0) {
            val (key, value) = rawOptions[i]
            if (keys.any { key.equals(it, ignoreCase = true) }) {
                return value
            }
        }
        return null
    }

    /**
     * Returns the last non-blank value assigned to any of [keys] (case-insensitive).
     */
    fun lastNonBlankRawOption(vararg keys: String): String? =
        lastRawOptionValue(*keys)?.takeIf { it.isNotBlank() }

    /**
     * Resolves a boolean yt-dlp flag (e.g. `geo-bypass` / `no-geo-bypass`) by walking
     * [rawOptions] in order so the last flag wins. Returns `null` if unset.
     */
    fun resolveBooleanOption(
        positiveKeys: Set<String>,
        negativeKeys: Set<String>,
    ): Boolean? {
        var result: Boolean? = null
        for ((key, _) in rawOptions) {
            val lower = key.lowercase()
            when {
                lower in positiveKeys -> result = true
                lower in negativeKeys -> result = false
            }
        }
        return result
    }

    /**
     * Effective format selector specified by `mpv.conf`, giving `format` in
     * `ytdl-raw-options` priority over `ytdl-format` (matching mpv's `ytdl_hook`).
     */
    val effectiveFormat: String?
        get() = lastNonBlankRawOption("format") ?: format?.takeIf { it.isNotBlank() }

    companion object {
        val EMPTY = MpvYtdlConfig()
    }
}

object MpvYtdlConfigParser {
    private val VALID_OPTION_KEY = Regex("^[A-Za-z0-9][A-Za-z0-9_-]*$")

    private val GEO_BYPASS_ON = setOf("geo-bypass")
    private val GEO_BYPASS_OFF = setOf("no-geo-bypass")

    private val WRITE_SUBS_ON = setOf("write-subs", "write-sub")
    private val WRITE_SUBS_OFF = setOf("no-write-subs", "no-write-sub")

    private val WRITE_AUTO_SUBS_ON = setOf(
        "write-auto-subs",
        "write-auto-sub",
        "write-automatic-subs",
        "write-automatic-sub",
    )
    private val WRITE_AUTO_SUBS_OFF = setOf(
        "no-write-auto-subs",
        "no-write-auto-sub",
        "no-write-automatic-subs",
        "no-write-automatic-sub",
    )

    fun parse(content: String?): MpvYtdlConfig {
        if (content.isNullOrBlank()) return MpvYtdlConfig.EMPTY

        var format: String? = null
        val rawOptions = mutableListOf<Pair<String, String>>()
        var inActiveSection = true

        for (rawLine in content.lineSequence()) {
            val line = stripComment(rawLine).trim()
            if (line.isEmpty()) continue

            if (line.startsWith("[") && line.endsWith("]")) {
                val sectionName = line.substring(1, line.length - 1).trim()
                inActiveSection = sectionName.equals("default", ignoreCase = true)
                continue
            }
            if (!inActiveSection) continue

            val normalized = line.removePrefix("--").trimStart()
            val eqIndex = normalized.indexOf('=')
            if (eqIndex <= 0) continue

            val optionName = normalized.substring(0, eqIndex).trim().lowercase()
            val rawValue = normalized.substring(eqIndex + 1).trim()

            when (optionName) {
                "ytdl-format", "ytdl-format-set" -> {
                    format = unquoteMpvString(rawValue).takeIf { it.isNotBlank() }
                }

                "ytdl-format-clr" -> {
                    format = null
                }

                "ytdl-raw-options", "ytdl-raw-options-set" -> {
                    rawOptions.clear()
                    rawOptions.addAll(parseKeyValueList(rawValue))
                }

                "ytdl-raw-options-append" -> {
                    parseSingleKeyValue(rawValue)?.let { rawOptions.add(it) }
                }

                "ytdl-raw-options-add" -> {
                    rawOptions.addAll(parseKeyValueList(rawValue))
                }

                "ytdl-raw-options-pre" -> {
                    rawOptions.addAll(0, parseKeyValueList(rawValue))
                }

                "ytdl-raw-options-del", "ytdl-raw-options-remove" -> {
                    val keysToRemove = splitRespectingQuotes(rawValue)
                        .map { unquoteMpvString(it).removePrefix("--").trim().lowercase() }
                        .filter { it.isNotEmpty() }
                        .toSet()
                    if (keysToRemove.isNotEmpty()) {
                        rawOptions.removeAll { (k, _) -> k.lowercase() in keysToRemove }
                    }
                }

                "ytdl-raw-options-clr" -> {
                    rawOptions.clear()
                }
            }
        }

        return MpvYtdlConfig(
            format = format,
            rawOptions = rawOptions,
        )
    }

    /**
     * Parses an mpv `KEYVALUELIST` string such as:
     * `force-ipv4=,format-sort="+size,+res,+br",sub-langs="en.*,-.*-orig,-live_chat",write-subs=`
     */
    fun parseKeyValueList(rawValue: String): List<Pair<String, String>> {
        val trimmed = rawValue.trim()
        if (trimmed.isEmpty()) return emptyList()
        val unwrapped = unwrapOuterQuotes(trimmed)
        val normalized = if (unwrapped.length == trimmed.length - 2 && trimmed.startsWith('"')) {
            unescapeDoubleQuoted(unwrapped)
        } else {
            unwrapped
        }
        if (normalized.isEmpty()) return emptyList()
        return splitRespectingQuotes(normalized).mapNotNull(::parseSingleKeyValue)
    }

    fun parseSingleKeyValue(rawEntry: String): Pair<String, String>? {
        val entry = unwrapOuterQuotes(rawEntry.trim())
        if (entry.isEmpty()) return null

        val eqIndex = entry.indexOf('=')
        val rawKey: String
        val rawVal: String
        if (eqIndex < 0) {
            rawKey = entry
            rawVal = ""
        } else {
            rawKey = entry.substring(0, eqIndex)
            rawVal = entry.substring(eqIndex + 1)
        }

        val key = rawKey.trim().removePrefix("--").trim()
        if (key.isEmpty() || !VALID_OPTION_KEY.matches(key)) return null

        val value = unquoteMpvString(rawVal.trim())
        return key to value
    }

    fun resolveGeoBypass(config: MpvYtdlConfig): Boolean? =
        config.resolveBooleanOption(GEO_BYPASS_ON, GEO_BYPASS_OFF)

    fun resolveWriteSubs(config: MpvYtdlConfig): Boolean? =
        config.resolveBooleanOption(WRITE_SUBS_ON, WRITE_SUBS_OFF)

    fun resolveWriteAutoSubs(config: MpvYtdlConfig): Boolean? =
        config.resolveBooleanOption(WRITE_AUTO_SUBS_ON, WRITE_AUTO_SUBS_OFF)

    /**
     * Applies yt-dlp-style `sub-langs` selection (e.g. `en.*,-.*-orig,-live_chat`)
     * to a map of `lang -> url`.
     *
     * Positive patterns add matching tracks in pattern order; `-pattern` removes
     * matching tracks. `all` matches every language. Invalid regex patterns fall
     * back to literal/wildcard matching so user typos never crash playback.
     */
    fun filterSubtitlesByLangs(
        subtitles: Map<String, String>,
        subLangsSpec: String?,
    ): Map<String, String> {
        if (subtitles.isEmpty() || subLangsSpec.isNullOrBlank()) return subtitles

        val tokens = subLangsSpec
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return subtitles

        val hasPositiveToken = tokens.any { !it.startsWith("-") }
        val selected = LinkedHashMap<String, String>()
        if (!hasPositiveToken) {
            selected.putAll(subtitles)
        }

        for (token in tokens) {
            val isExclusion = token.startsWith("-")
            val patternText = if (isExclusion) token.substring(1).trim() else token
            if (patternText.isEmpty()) continue

            val matcher = compileLangMatcher(patternText)
            if (isExclusion) {
                selected.keys.removeAll { lang -> matcher(lang) }
            } else {
                for ((lang, url) in subtitles) {
                    if (lang !in selected && matcher(lang)) {
                        selected[lang] = url
                    }
                }
            }
        }

        return selected
    }

    private fun compileLangMatcher(pattern: String): (String) -> Boolean {
        if (pattern.equals("all", ignoreCase = true)) {
            return { true }
        }
        val regex = runCatching {
            Regex("^(?:$pattern)$", RegexOption.IGNORE_CASE)
        }.getOrElse {
            val glob = pattern.split('*').joinToString(".*") { Regex.escape(it) }
            Regex("^$glob$", RegexOption.IGNORE_CASE)
        }
        return { lang -> regex.matches(lang) }
    }

    /**
     * Strips `# ...` comments that are outside quotes and at start-of-line or
     * preceded by whitespace (matching mpv's config parser).
     */
    private fun stripComment(line: String): String {
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '%' && !inSingle && !inDouble) {
                val skip = lengthPrefixedEnd(line, i)
                if (skip > i) {
                    i = skip
                    continue
                }
            }
            if (inDouble && c == '\\' && i + 1 < line.length) {
                i += 2
                continue
            }
            when (c) {
                '"' -> if (!inSingle) inDouble = !inDouble
                '\'' -> if (!inDouble) inSingle = !inSingle
                '#' -> if (!inSingle && !inDouble && (i == 0 || line[i - 1].isWhitespace())) {
                    return line.substring(0, i)
                }
            }
            i++
        }
        return line
    }

    private fun splitRespectingQuotes(input: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        var i = 0

        while (i < input.length) {
            val c = input[i]
            if (c == '%' && !inSingle && !inDouble) {
                val skip = lengthPrefixedEnd(input, i)
                if (skip > i) {
                    current.append(input, i, skip)
                    i = skip
                    continue
                }
            }
            if (inDouble && c == '\\' && i + 1 < input.length) {
                current.append(c)
                current.append(input[i + 1])
                i += 2
                continue
            }
            when (c) {
                '"' -> {
                    if (!inSingle) inDouble = !inDouble
                    current.append(c)
                }

                '\'' -> {
                    if (!inDouble) inSingle = !inSingle
                    current.append(c)
                }

                ',' -> {
                    if (!inSingle && !inDouble) {
                        parts.add(current.toString())
                        current.clear()
                    } else {
                        current.append(c)
                    }
                }

                else -> current.append(c)
            }
            i++
        }

        if (current.isNotEmpty()) {
            parts.add(current.toString())
        }
        return parts
    }

    private fun unwrapOuterQuotes(value: String): String {
        if (value.length < 2) return value
        val quote = value.first()
        if ((quote != '"' && quote != '\'') || value.last() != quote) return value

        var i = 1
        while (i < value.length - 1) {
            val c = value[i]
            if (quote == '"' && c == '\\' && i + 1 < value.length) {
                i += 2
                continue
            }
            if (c == quote) {
                // Closing quote appears before end of string, so value is not wrapped as a whole.
                return value
            }
            i++
        }
        return value.substring(1, value.length - 1)
    }

    private fun unquoteMpvString(value: String): String {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return ""

        if (trimmed.startsWith("%")) {
            val end = lengthPrefixedEnd(trimmed, 0)
            if (end == trimmed.length) {
                val secondPercent = trimmed.indexOf('%', startIndex = 1)
                return trimmed.substring(secondPercent + 1, end)
            }
        }

        val quote = trimmed.first()
        if (trimmed.length >= 2 && (quote == '"' || quote == '\'') && trimmed.last() == quote) {
            val inner = unwrapOuterQuotes(trimmed)
            if (inner.length == trimmed.length - 2) {
                return if (quote == '"') unescapeDoubleQuoted(inner) else inner
            }
        }
        return trimmed
    }

    private fun unescapeDoubleQuoted(input: String): String {
        val out = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '\\' && i + 1 < input.length) {
                val next = input[i + 1]
                when (next) {
                    '\\', '"', '\'' -> out.append(next)
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> out.append('\r')
                    else -> {
                        out.append(c)
                        out.append(next)
                    }
                }
                i += 2
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    /**
     * Returns the index immediately after a valid mpv `%N%<N bytes>` literal
     * starting at [start], or [start] if not a length-prefixed literal.
     */
    private fun lengthPrefixedEnd(input: String, start: Int): Int {
        val secondPercent = input.indexOf('%', startIndex = start + 1)
        if (secondPercent <= start + 1) return start
        val lenStr = input.substring(start + 1, secondPercent)
        if (!lenStr.all(Char::isDigit)) return start
        val targetBytes = lenStr.toIntOrNull() ?: return start
        if (targetBytes == 0) return secondPercent + 1
        var byteCount = 0
        var idx = secondPercent + 1
        while (idx < input.length && byteCount < targetBytes) {
            val codePoint = input.codePointAt(idx)
            byteCount += when {
                codePoint <= 0x7F -> 1
                codePoint <= 0x7FF -> 2
                codePoint <= 0xFFFF -> 3
                else -> 4
            }
            idx += Character.charCount(codePoint)
        }
        return if (byteCount == targetBytes) idx else start
    }
}
