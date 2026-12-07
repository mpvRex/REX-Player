package xyz.mpv.rex.utils.update

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import dev.jeziellago.compose.markdowntext.MarkdownText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import xyz.mpv.rex.BuildConfig
import xyz.mpv.rex.R
import java.io.IOException

@Serializable
data class Release(
    @SerialName("tag_name") val tagName: String,
    @SerialName("name") val name: String,
    @SerialName("body") val body: String,
    @SerialName("published_at") val publishedAt: String,
    @SerialName("assets") val assets: List<Asset>,
    @SerialName("html_url") val htmlUrl: String? = null,
    @SerialName("changelog") val changelog: List<ChangelogEntry> = emptyList()
)

@Serializable
data class ChangelogEntry(
    @SerialName("serial") val serial: Int,
    @SerialName("message") val message: String,
    @SerialName("sha") val sha: String = ""
)

/** A piece of a changelog message: plain text, or an "#123" issue/PR reference. */
sealed interface ChangelogSegment {
    data class Text(val text: String) : ChangelogSegment
    data class Ref(val number: String) : ChangelogSegment
}

/**
 * Preview-channel updater implementation.
 *
 * Compiled exclusively into the `preview` build type; never included in `release`.
 */
object UpdateChannel {
    const val PREVIEW_PAGE_URL = "https://mpvrex.github.io/REX-Player/"
    const val PREVIEW_JSON_URL = "https://mpvrex.github.io/REX-Player/version.json"
    const val REPO_COMMIT_URL = "https://github.com/mpvRex/REX-Player/commit"
    const val REPO_ISSUE_URL = "https://github.com/mpvRex/REX-Player/issues"

    private val TRUSTED_PATHS = mapOf(
        "mpvrex.github.io" to listOf("/REX-Player/"),
    )
    private val VALID_SHA = Regex("^[0-9a-fA-F]{7,40}$")
    private val ISSUE_REF = Regex("""#(\d+)""")

    fun isTrustedUrl(url: String?): Boolean =
        UpdateManager.isTrustedHttpsUrl(url, TRUSTED_PATHS)

    fun sanitizeRelease(release: Release): Release = release.copy(
        htmlUrl = release.htmlUrl?.takeIf(::isTrustedUrl),
        assets = release.assets.filter { isTrustedUrl(it.downloadUrl) },
        changelog = release.changelog.map { entry ->
            if (entry.sha.isEmpty() || VALID_SHA.matches(entry.sha)) entry
            else entry.copy(sha = "")
        }
    )

    fun withAssets(release: Release, assets: List<Asset>): Release =
        release.copy(assets = assets)

    fun getCurrentCommitCount(): Int {
        if (BuildConfig.GIT_COUNT > 0) return BuildConfig.GIT_COUNT
        val suffix = BuildConfig.VERSION_NAME.substringAfterLast('-', "")
        return suffix.toIntOrNull() ?: 0
    }

    fun parseCommitCount(tag: String): Int? {
        val clean = tag.trim().removePrefix("r").removePrefix("R").removePrefix("v").removePrefix("V")
        return clean.toIntOrNull()
    }

    fun isNewerPreviewVersion(remoteTag: String, currentCommitCount: Int): Boolean {
        val remoteCount = parseCommitCount(remoteTag) ?: return false
        return currentCommitCount > 0 && remoteCount > currentCommitCount
    }

    fun currentVersionLabel(): String = "r${getCurrentCommitCount()}"

    fun displayVersion(release: Release): String =
        parseCommitCount(release.tagName)?.let { "r$it" } ?: release.tagName.trim()

    fun versionKey(release: Release): String = release.tagName.trim().removePrefix("v")

    fun isNewerThanCurrent(
        release: Release,
        currentCommitCount: Int = getCurrentCommitCount()
    ): Boolean = isNewerPreviewVersion(release.tagName, currentCommitCount)

    fun resolveDownloadPageUrl(release: Release): String =
        release.htmlUrl?.takeIf(::isTrustedUrl) ?: PREVIEW_PAGE_URL

    fun commitUrl(sha: String): String = "$REPO_COMMIT_URL/$sha"

    fun issueUrl(number: String): String = "$REPO_ISSUE_URL/$number"

    /** Splits a commit subject into plain text and "#123" issue/PR reference segments. */
    fun parseChangelogSegments(message: String): List<ChangelogSegment> {
        val segments = mutableListOf<ChangelogSegment>()
        var index = 0
        for (match in ISSUE_REF.findAll(message)) {
            if (match.range.first > index) {
                segments += ChangelogSegment.Text(message.substring(index, match.range.first))
            }
            segments += ChangelogSegment.Ref(match.groupValues[1])
            index = match.range.last + 1
        }
        if (index < message.length) {
            segments += ChangelogSegment.Text(message.substring(index))
        }
        return segments
    }

    /** Commits between the installed build (serial > currentCommitCount) and the available build. */
    fun previewChangelogEntries(release: Release, currentCommitCount: Int): List<ChangelogEntry> {
        return release.changelog
            .filter { it.serial > currentCommitCount }
            .sortedByDescending { it.serial }
    }

    /**
     * Commits between the installed build and the release tag that are not listed in the
     * changelog window (capped by the workflow; merge commits are excluded too).
     */
    fun previewChangelogSkipped(
        release: Release,
        currentCommitCount: Int,
        shownCount: Int
    ): Int {
        if (shownCount <= 0) return 0
        val latestSerial = parseCommitCount(release.tagName)
            ?: release.changelog.maxOfOrNull { it.serial }
            ?: return 0
        return ((latestSerial - currentCommitCount) - shownCount).coerceAtLeast(0)
    }

    suspend fun fetchLatestRelease(client: OkHttpClient, json: Json): Release? =
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(PREVIEW_JSON_URL).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw IOException("Unexpected code $response")
                val bodyString = response.body.string()
                if (bodyString.isBlank()) throw IOException("Empty preview update manifest")
                sanitizeRelease(json.decodeFromString<Release>(bodyString))
            }
        }

    @Composable
    fun ReleaseNotesContent(release: Release) {
        PreviewChangelogNotes(release)
    }
}

/**
 * Preview changelog rendered as native Compose text so only issue/PR ids are accented:
 * commit subjects keep the normal text color (clicking opens the GitHub commit page) and
 * "#123" references are bold + blue (clicking opens the issue/PR page).
 */
@Composable
private fun PreviewChangelogNotes(release: Release) {
    val context = LocalContext.current
    val currentCommitCount = UpdateChannel.getCurrentCommitCount()
    val entries = UpdateChannel.previewChangelogEntries(release, currentCommitCount)
    if (entries.isEmpty()) {
        MarkdownText(
            markdown = release.body,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth()
        )
        return
    }

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val refStyle = SpanStyle(
        color = if (isDark) Color(0xFF8AB4F8) else Color(0xFF1A73E8),
        fontWeight = FontWeight.Bold
    )
    val messageStyle = MaterialTheme.typography.bodyMedium.copy(
        color = MaterialTheme.colorScheme.onSurface
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.update_whats_changed),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(bottom = 6.dp)
        )
        entries.forEach { entry ->
            val annotated = remember(entry, refStyle, context) {
                buildChangelogAnnotatedString(entry, refStyle) { url ->
                    openUrl(context, url)
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp)
            ) {
                Text(text = "•", style = messageStyle)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "r${entry.serial}",
                    style = messageStyle,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = annotated,
                    style = messageStyle,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        val skipped = UpdateChannel.previewChangelogSkipped(release, currentCommitCount, entries.size)
        if (skipped > 0) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.update_more_commits, skipped),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun buildChangelogAnnotatedString(
    entry: ChangelogEntry,
    refStyle: SpanStyle,
    onOpenUrl: (String) -> Unit
): AnnotatedString = buildAnnotatedString {
    val message = entry.message.trim()
    if (message.isEmpty()) return@buildAnnotatedString
    for (segment in UpdateChannel.parseChangelogSegments(message)) {
        when (segment) {
            is ChangelogSegment.Text -> {
                if (entry.sha.isNotBlank()) {
                    val commitUrl = UpdateChannel.commitUrl(entry.sha)
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = "commit",
                            linkInteractionListener = { onOpenUrl(commitUrl) }
                        )
                    ) {
                        append(segment.text)
                    }
                } else {
                    append(segment.text)
                }
            }
            is ChangelogSegment.Ref -> {
                val issueUrl = UpdateChannel.issueUrl(segment.number)
                withLink(
                    LinkAnnotation.Clickable(
                        tag = "issue",
                        styles = TextLinkStyles(style = refStyle),
                        linkInteractionListener = { onOpenUrl(issueUrl) }
                    )
                ) {
                    append("#${segment.number}")
                }
            }
        }
    }
}

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
