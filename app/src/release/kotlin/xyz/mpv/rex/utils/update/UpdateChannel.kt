package xyz.mpv.rex.utils.update

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.jeziellago.compose.markdowntext.MarkdownText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import xyz.mpv.rex.BuildConfig
import java.io.IOException

@Serializable
data class Release(
    @SerialName("tag_name") val tagName: String,
    @SerialName("name") val name: String,
    @SerialName("body") val body: String,
    @SerialName("published_at") val publishedAt: String,
    @SerialName("assets") val assets: List<Asset>,
    @SerialName("html_url") val htmlUrl: String? = null
)

/**
 * Release-channel updater implementation.
 *
 * Compiled into `release`, `debug`, and `perf`; excluded from `preview`.
 */
object UpdateChannel {
    const val RELEASE_API_URL = "https://api.github.com/repos/mpvRex/REX-Player/releases/latest"
    const val RELEASE_PAGE_URL = "https://github.com/mpvRex/REX-Player/releases/latest"

    private val TRUSTED_PATHS = mapOf(
        "github.com" to listOf("/mpvRex/REX-Player/"),
        "api.github.com" to listOf("/repos/mpvRex/REX-Player/"),
        "objects.githubusercontent.com" to listOf("/"),
    )

    fun isTrustedUrl(url: String?): Boolean =
        UpdateManager.isTrustedHttpsUrl(url, TRUSTED_PATHS)

    fun sanitizeRelease(release: Release): Release = release.copy(
        htmlUrl = release.htmlUrl?.takeIf(::isTrustedUrl),
        assets = release.assets.filter { isTrustedUrl(it.downloadUrl) }
    )

    fun withAssets(release: Release, assets: List<Asset>): Release =
        release.copy(assets = assets)

    fun currentVersionLabel(): String = BuildConfig.VERSION_NAME.replace("-dev", "")

    fun displayVersion(release: Release): String = release.tagName.removePrefix("v")

    fun versionKey(release: Release): String = release.tagName.removePrefix("v")

    /** Standard "x.y.z" comparison; unparseable segments count as 0. */
    fun isNewerVersion(remote: String, current: String): Boolean {
        val rParts = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val cParts = current.split(".").map { it.toIntOrNull() ?: 0 }

        for (i in 0 until maxOf(rParts.size, cParts.size)) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    fun isNewerThanCurrent(
        release: Release,
        currentVersionName: String = BuildConfig.VERSION_NAME
    ): Boolean = isNewerVersion(
        remote = release.tagName.removePrefix("v"),
        current = currentVersionName.replace("-dev", "")
    )

    fun resolveDownloadPageUrl(release: Release): String =
        release.htmlUrl?.takeIf(::isTrustedUrl) ?: RELEASE_PAGE_URL

    suspend fun fetchLatestRelease(client: OkHttpClient, json: Json): Release? =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(RELEASE_API_URL).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Unexpected code $response")
                val responseBody = response.body.string()
                sanitizeRelease(json.decodeFromString<Release>(responseBody))
            }
        }

    @Composable
    fun ReleaseNotesContent(release: Release) {
        MarkdownText(
            markdown = release.body,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth()
        )
    }
}
