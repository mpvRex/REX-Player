package xyz.mpv.rex.utils.update

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewUpdateChannelTest {

    private fun previewRelease(
        changelog: List<ChangelogEntry> = emptyList(),
        tagName: String = "r1015",
        htmlUrl: String? = null,
        assets: List<Asset> = emptyList()
    ): Release = Release(
        tagName = tagName,
        name = "REX Player Preview $tagName",
        body = "Nightly preview build automatically generated from master branch.",
        publishedAt = "2026-10-25 12:00 UTC",
        assets = assets,
        htmlUrl = htmlUrl,
        changelog = changelog
    )

    @Test
    fun parseCommitCount_extractsIntegerFromTags() {
        assertEquals(1010, UpdateChannel.parseCommitCount("r1010"))
        assertEquals(1010, UpdateChannel.parseCommitCount("R1010"))
        assertEquals(1010, UpdateChannel.parseCommitCount("1010"))
        assertEquals(1010, UpdateChannel.parseCommitCount("v1010"))
        assertEquals(1010, UpdateChannel.parseCommitCount("  r1010  "))
        assertNull(UpdateChannel.parseCommitCount("v5.3.0"))
        assertNull(UpdateChannel.parseCommitCount("invalid"))
    }

    @Test
    fun isNewerPreviewVersion_comparesCommitCountsCorrectly() {
        // Remote is newer
        assertTrue(UpdateChannel.isNewerPreviewVersion("r1015", 1010))
        assertTrue(UpdateChannel.isNewerPreviewVersion("1015", 1010))

        // Remote is same
        assertFalse(UpdateChannel.isNewerPreviewVersion("r1010", 1010))
        assertFalse(UpdateChannel.isNewerPreviewVersion("1010", 1010))

        // Remote is older
        assertFalse(UpdateChannel.isNewerPreviewVersion("r1005", 1010))
        assertFalse(UpdateChannel.isNewerPreviewVersion("1005", 1010))

        // Current count is 0 (fallback)
        assertFalse(UpdateChannel.isNewerPreviewVersion("r1010", 0))
    }

    @Test
    fun isNewerThanCurrent_revalidatesAgainstInstalledCommitCount() {
        val cached = previewRelease(tagName = "r1015")

        assertTrue(UpdateChannel.isNewerThanCurrent(cached, currentCommitCount = 1010))
        assertFalse(UpdateChannel.isNewerThanCurrent(cached, currentCommitCount = 1015))
        assertFalse(UpdateChannel.isNewerThanCurrent(cached, currentCommitCount = 1020))
    }

    @Test
    fun cachedReleaseIfStillNewer_restoresOnlyNewerPreviewBuilds() {
        val manager = managerWithPrefs(FakePrefs())
        val installedCount = UpdateChannel.getCurrentCommitCount()
        assertTrue("Expected positive commit count in preview build", installedCount > 0)

        val newer = previewRelease(
            tagName = "r${installedCount + 10}",
            htmlUrl = UpdateChannel.PREVIEW_PAGE_URL
        )
        manager.cacheRelease(newer)
        assertEquals(newer, manager.cachedReleaseIfStillNewer())
        assertNotNull(manager.cachedRelease())

        // Cached tag matches the installed commit count -> must not resurrect, and stale cache is dropped.
        manager.cacheRelease(previewRelease(tagName = "r$installedCount"))
        assertNull(manager.cachedReleaseIfStillNewer())
        assertNull(manager.cachedRelease())
    }

    @Test
    fun previewChangelogEntries_filtersByInstalledBuildAndOrdersNewestFirst() {
        val release = previewRelease(
            listOf(
                ChangelogEntry(1011, "Improve subtitle rendering", "def4560"),
                ChangelogEntry(1005, "Older than installed build", "old1234"), // <= current, excluded
                ChangelogEntry(1015, "Fix crash on playback start (fixes #42)", "abc1230"),
                ChangelogEntry(1014, "Fix subtitle offsets on low-fps clips", "ghi7890")
            )
        )

        val entries = UpdateChannel.previewChangelogEntries(release, currentCommitCount = 1010)

        assertEquals(listOf(1015, 1014, 1011), entries.map { it.serial })
    }

    @Test
    fun previewChangelogEntries_handlesBoundaryAndEmptyResults() {
        val atInstalledBuild = previewRelease(listOf(ChangelogEntry(1010, "At installed build", "abcdef1")))
        assertTrue(UpdateChannel.previewChangelogEntries(atInstalledBuild, 1010).isEmpty())

        val nextCommit = previewRelease(listOf(ChangelogEntry(1011, "Next commit", "abcdef1")))
        assertEquals(
            listOf(1011),
            UpdateChannel.previewChangelogEntries(nextCommit, 1010).map { it.serial }
        )

        // No changelog at all
        assertTrue(UpdateChannel.previewChangelogEntries(previewRelease(), 1000).isEmpty())
    }

    @Test
    fun previewChangelogSkipped_countsCommitsOutsideWindowAndClampsNegative() {
        val window = (996..1015).map { n -> ChangelogEntry(n, "Commit $n", "abcdef1") }
        val release = previewRelease(window, tagName = "r1015")

        val shown = UpdateChannel.previewChangelogEntries(release, 800)
        assertEquals(20, shown.size)
        assertEquals(195, UpdateChannel.previewChangelogSkipped(release, 800, shown.size))

        // Whole range covered by the window -> no extra note
        val fullyCovered = UpdateChannel.previewChangelogEntries(release, 995)
        assertEquals(0, UpdateChannel.previewChangelogSkipped(release, 995, fullyCovered.size))

        // Nothing shown -> no note
        assertEquals(0, UpdateChannel.previewChangelogSkipped(release, 1015, 0))

        // Clamped at 0 if shownCount ever exceeds (latestSerial - currentCommitCount)
        assertEquals(0, UpdateChannel.previewChangelogSkipped(release, 1014, 5))
    }

    @Test
    fun parseChangelogSegments_splitsIssueReferences() {
        assertEquals(
            listOf(
                ChangelogSegment.Text("Fix crash on playback start (fixes "),
                ChangelogSegment.Ref("42"),
                ChangelogSegment.Text(")")
            ),
            UpdateChannel.parseChangelogSegments("Fix crash on playback start (fixes #42)")
        )

        assertEquals(
            listOf(
                ChangelogSegment.Text("collisions ("),
                ChangelogSegment.Ref("396"),
                ChangelogSegment.Text(") ("),
                ChangelogSegment.Ref("455"),
                ChangelogSegment.Text(")")
            ),
            UpdateChannel.parseChangelogSegments("collisions (#396) (#455)")
        )

        assertEquals(
            listOf(ChangelogSegment.Ref("12"), ChangelogSegment.Text(" lead")),
            UpdateChannel.parseChangelogSegments("#12 lead")
        )

        assertEquals(
            listOf(ChangelogSegment.Text("no references here")),
            UpdateChannel.parseChangelogSegments("no references here")
        )
    }

    @Test
    fun commitAndIssueUrls_pointToRepositoryPages() {
        assertEquals(
            "https://github.com/mpvRex/REX-Player/commit/abc1234",
            UpdateChannel.commitUrl("abc1234")
        )
        assertEquals(
            "https://github.com/mpvRex/REX-Player/issues/442",
            UpdateChannel.issueUrl("442")
        )
    }

    @Test
    fun release_decodesChangelogFromPreviewManifestAndDefaultsMissingFields() {
        val payload = """
            {
              "tag_name": "r1015",
              "name": "REX Player Preview r1015",
              "body": "Nightly preview build automatically generated from master branch.",
              "published_at": "2026-10-25 12:00 UTC",
              "html_url": "https://mpvrex.github.io/REX-Player/",
              "assets": [
                {
                  "name": "REX-Player-preview-r1015-universal.apk",
                  "browser_download_url": "https://mpvrex.github.io/REX-Player/REX-Player-preview-r1015-universal.apk",
                  "size": 100,
                  "content_type": "application/vnd.android.package-archive"
                }
              ],
              "changelog": [
                { "serial": 1015, "message": "Fix crash on playback start (fixes #42)", "sha": "abc1234" },
                { "serial": 1014, "message": "Improve subtitle rendering" }
              ]
            }
        """.trimIndent()

        val release = Json { ignoreUnknownKeys = true }.decodeFromString<Release>(payload)

        assertEquals(2, release.changelog.size)
        assertEquals(1015, release.changelog[0].serial)
        assertEquals("abc1234", release.changelog[0].sha)
        assertEquals("", release.changelog[1].sha)
        assertEquals(100L, release.assets[0].size)
    }

    @Test
    fun isTrustedUrl_acceptsOnlyPreviewHostAndRejectsReleaseHosts() {
        // Allowed preview host
        assertTrue(UpdateChannel.isTrustedUrl("https://mpvrex.github.io/REX-Player/"))
        assertTrue(UpdateChannel.isTrustedUrl("https://mpvrex.github.io/REX-Player/version.json"))
        assertTrue(UpdateChannel.isTrustedUrl("https://mpvrex.github.io/REX-Player/REX-Player-preview-r1015-universal.apk"))

        // Reject release hosts & unrelated paths
        assertFalse(UpdateChannel.isTrustedUrl("https://api.github.com/repos/mpvRex/REX-Player/releases/latest"))
        assertFalse(UpdateChannel.isTrustedUrl("https://github.com/mpvRex/REX-Player/releases/latest"))
        assertFalse(UpdateChannel.isTrustedUrl("https://objects.githubusercontent.com/x/y.apk"))
        assertFalse(UpdateChannel.isTrustedUrl("https://mpvrex.github.io/Other/x.apk"))

        // Reject downgrades, spoofing, userinfo, non-default ports, traversal
        assertFalse(UpdateChannel.isTrustedUrl("http://mpvrex.github.io/REX-Player/version.json"))
        assertFalse(UpdateChannel.isTrustedUrl("https://mpvrex.github.io.evil.example/REX-Player/version.json"))
        assertFalse(UpdateChannel.isTrustedUrl("https://mpvrex.github.io@evil.example/REX-Player/version.json"))
        assertFalse(UpdateChannel.isTrustedUrl("https://mpvrex.github.io:8443/REX-Player/version.json"))
        assertFalse(UpdateChannel.isTrustedUrl("https://mpvrex.github.io/REX-Player/../Other/x.apk"))
        assertFalse(UpdateChannel.isTrustedUrl(null))
        assertFalse(UpdateChannel.isTrustedUrl(""))
        assertFalse(UpdateChannel.isTrustedUrl("not a url"))
    }

    @Test
    fun sanitizeRelease_dropsUntrustedUrlsAndInvalidCommitShas() {
        val validSha = "0123456789abcdef0123456789abcdef01234567"
        val release = previewRelease(
            assets = listOf(
                Asset("https://mpvrex.github.io/REX-Player/app.apk", "app.apk", 10L),
                Asset("https://github.com/mpvRex/REX-Player/releases/download/v5.5.1/app.apk", "release.apk", 10L),
                Asset("https://evil.example/evil.apk", "evil.apk", 10L)
            ),
            htmlUrl = "https://github.com/mpvRex/REX-Player/releases/latest",
            changelog = listOf(
                ChangelogEntry(1015, "Valid full sha", validSha),
                ChangelogEntry(1014, "Valid short sha", "abc1234"),
                ChangelogEntry(1013, "Path traversal sha", "../../evil"),
                ChangelogEntry(1012, "Too short sha", "abc"),
                ChangelogEntry(1011, "Blank sha stays blank", "")
            )
        )

        val safe = UpdateChannel.sanitizeRelease(release)

        assertEquals(listOf("app.apk"), safe.assets.map { it.name })
        assertNull(safe.htmlUrl)
        assertEquals(listOf(validSha, "abc1234", "", "", ""), safe.changelog.map { it.sha })
    }

    @Test
    fun resolveDownloadPageUrl_usesTrustedHtmlUrlOrPreviewFallback() {
        val trusted = "https://mpvrex.github.io/REX-Player/"
        assertEquals(trusted, UpdateChannel.resolveDownloadPageUrl(previewRelease(htmlUrl = trusted)))
        assertEquals(UpdateChannel.PREVIEW_PAGE_URL, UpdateChannel.resolveDownloadPageUrl(previewRelease(htmlUrl = null)))
        assertEquals(
            UpdateChannel.PREVIEW_PAGE_URL,
            UpdateChannel.resolveDownloadPageUrl(
                previewRelease(htmlUrl = "https://github.com/mpvRex/REX-Player/releases/latest")
            )
        )
    }
}
