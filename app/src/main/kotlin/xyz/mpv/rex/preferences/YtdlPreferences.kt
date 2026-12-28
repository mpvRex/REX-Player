package xyz.mpv.rex.preferences

import xyz.mpv.rex.domain.ytdl.MpvYtdlConfig
import xyz.mpv.rex.domain.ytdl.MpvYtdlConfigParser
import xyz.mpv.rex.domain.ytdl.model.StreamExtractionOptions
import xyz.mpv.rex.preferences.preference.PreferenceStore

class YtdlPreferences(
    private val preferenceStore: PreferenceStore,
    private val advancedPreferences: AdvancedPreferences? = null,
) {
    val qualityPreference = preferenceStore.getString("ytdl_quality", "auto")
    val customFormat = preferenceStore.getString("ytdl_custom_format", "")
    val customUserAgent = preferenceStore.getString("ytdl_custom_user_agent", "")
    val proxy = preferenceStore.getString("ytdl_proxy", "")
    val cookiesFile = preferenceStore.getString("ytdl_cookies_file", "")
    val geoBypass = preferenceStore.getBoolean("ytdl_geo_bypass", true)
    val preferNightly = preferenceStore.getBoolean("ytdl_prefer_nightly", false)
    val autoDetectWebPages = preferenceStore.getBoolean("ytdl_auto_detect_web_pages", true)
    val customDomains = preferenceStore.getString("ytdl_custom_domains", "")

    fun getParsedCustomDomains(): Set<String> {
        return customDomains.get()
            .split(",", "\n", " ", ";")
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()
    }

    fun getMpvYtdlConfig(): MpvYtdlConfig =
        MpvYtdlConfigParser.parse(advancedPreferences?.mpvConf?.get())

    fun hasMpvConfFormatOverride(): Boolean =
        getMpvYtdlConfig().effectiveFormat != null

    fun hasFormatOverride(): Boolean =
        hasMpvConfFormatOverride() || customFormat.get().isNotBlank()

    fun buildExtractionOptions(
        mpvConfig: MpvYtdlConfig = getMpvYtdlConfig(),
    ): StreamExtractionOptions {
        val format = mpvConfig.effectiveFormat
            ?: customFormat.get().takeIf { it.isNotBlank() }
            ?: resolutionFormat(qualityPreference.get())

        val userAgent = if (mpvConfig.lastRawOptionValue("user-agent") != null) {
            mpvConfig.lastNonBlankRawOption("user-agent")
        } else {
            customUserAgent.get().takeIf { it.isNotBlank() }
        }
        val proxyUrl = if (mpvConfig.lastRawOptionValue("proxy") != null) {
            mpvConfig.lastNonBlankRawOption("proxy")
        } else {
            proxy.get().takeIf { it.isNotBlank() }
        }
        val cookiesPath = if (mpvConfig.lastRawOptionValue("cookies") != null) {
            mpvConfig.lastNonBlankRawOption("cookies")
        } else {
            cookiesFile.get().takeIf { it.isNotBlank() }
        }

        return StreamExtractionOptions(
            format = format,
            userAgent = userAgent,
            referer = mpvConfig.lastNonBlankRawOption("referer"),
            proxy = proxyUrl,
            cookiesFilePath = cookiesPath,
            extractorArgs = mpvConfig.lastNonBlankRawOption("extractor-args"),
            geoBypass = MpvYtdlConfigParser.resolveGeoBypass(mpvConfig) ?: geoBypass.get(),
            rawOptions = mpvConfig.rawOptions,
        )
    }

    private fun resolutionFormat(pref: String): String = when (pref) {
        "2160" -> "bestvideo[height<=2160][vcodec^=avc1]+bestaudio[acodec^=mp4a]/bestvideo[height<=2160][vcodec^=vp9]+bestaudio/bestvideo[height<=2160]+bestaudio/best[height<=2160]"
        "1440" -> "bestvideo[height<=1440][vcodec^=avc1]+bestaudio[acodec^=mp4a]/bestvideo[height<=1440][vcodec^=vp9]+bestaudio/bestvideo[height<=1440]+bestaudio/best[height<=1440]"
        "1080" -> "bestvideo[height<=1080][vcodec^=avc1]+bestaudio[acodec^=mp4a]/bestvideo[height<=1080][vcodec^=vp9]+bestaudio/bestvideo[height<=1080]+bestaudio/best[height<=1080]"
        "720" -> "bestvideo[height<=720][vcodec^=avc1]+bestaudio[acodec^=mp4a]/bestvideo[height<=720][vcodec^=vp9]+bestaudio/bestvideo[height<=720]+bestaudio/best[height<=720]"
        "480" -> "bestvideo[height<=480][vcodec^=avc1]+bestaudio/bestvideo[height<=480]+bestaudio/best[height<=480]"
        "360" -> "bestvideo[height<=360][vcodec^=avc1]+bestaudio/bestvideo[height<=360]+bestaudio/best[height<=360]"
        "240" -> "bestvideo[height<=240][vcodec^=avc1]+bestaudio/bestvideo[height<=240]+bestaudio/best[height<=240]"
        "144" -> "bestvideo[height<=144][vcodec^=avc1]+bestaudio/bestvideo[height<=144]+bestaudio/best[height<=144]"
        "audio_only" -> "bestaudio/best"
        "auto" -> DEFAULT_FORMAT
        else -> {
            val h = pref.toIntOrNull()
            if (h != null && h > 0) {
                "bestvideo[height<=$h][vcodec^=avc1]+bestaudio[acodec^=mp4a]/bestvideo[height<=$h][vcodec^=vp9]+bestaudio/bestvideo[height<=$h]+bestaudio/best[height<=$h]"
            } else {
                DEFAULT_FORMAT
            }
        }
    }

    companion object {
        private const val DEFAULT_FORMAT =
            "bestvideo[height<=1080][vcodec^=avc1]+bestaudio[acodec^=mp4a]/bestvideo[height<=1080][vcodec^=vp9]+bestaudio/bestvideo[height<=1080]+bestaudio/best[height<=1080]/best"
    }
}
