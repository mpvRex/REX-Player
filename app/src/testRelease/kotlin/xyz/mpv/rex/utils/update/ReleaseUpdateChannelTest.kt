package xyz.mpv.rex.utils.update

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.mpv.rex.BuildConfig

class ReleaseUpdateChannelTest {

    private fun makeRelease(
        tagName: String = "v5.5.0",
        htmlUrl: String? = null,
        assets: List<Asset> = emptyList()
    ): Release = Release(
        tagName = tagName,
        name = "REX Player $tagName",
        body = "Release notes",
        publishedAt = "2026-10-01T09:00:00Z",
        assets = assets,
        htmlUrl = htmlUrl
    )

    @Test
    fun isNewerVersion_comparesDottedVersions() {
        assertTrue(UpdateChannel.isNewerVersion("5.4.1", "5.4.0"))
        assertFalse(UpdateChannel.isNewerVersion("5.4.0", "5.4.1"))
        assertFalse(UpdateChannel.isNewerVersion("5.4.0", "5.4.0"))
        assertTrue(UpdateChannel.isNewerVersion("2.0", "1.9.9"))
        // Unparseable segments count as 0 on both sides
        assertFalse(UpdateChannel.isNewerVersion("5.4.x", "5.4.0-beta"))
    }

    @Test
    fun isNewerThanCurrent_revalidatesAgainstInstalledBuild() {
        val cached = makeRelease(tagName = "v5.5.0")

        assertTrue(UpdateChannel.isNewerThanCurrent(cached, currentVersionName = "5.4.0"))
        assertTrue(UpdateChannel.isNewerThanCurrent(cached, currentVersionName = "5.4.0-dev"))
        assertFalse(UpdateChannel.isNewerThanCurrent(cached, currentVersionName = "5.5.0"))
        assertFalse(UpdateChannel.isNewerThanCurrent(cached, currentVersionName = "5.6.0"))
    }

    @Test
    fun cachedReleaseIfStillNewer_restoresOnlyReleasesNewerThanTheInstalledBuild() {
        val manager = managerWithPrefs(FakePrefs())

        // Clearly newer than the test build -> restored for the restore-when-throttled path
        val newer = makeRelease(tagName = "v99.0.0")
        manager.cacheRelease(newer)
        assertEquals(newer, manager.cachedReleaseIfStillNewer())
        assertNotNull(manager.cachedRelease())

        // Cached tag matches the installed build (the self-update scenario):
        // it must not resurrect, and the stale cache entry must be dropped.
        manager.cacheRelease(makeRelease(tagName = "v" + BuildConfig.VERSION_NAME))
        assertNull(manager.cachedReleaseIfStillNewer())
        assertNull(manager.cachedRelease())
    }

    @Test
    fun isTrustedUrl_acceptsOnlyReleaseHostsAndRejectsPreviewAndCompanionHosts() {
        // Allowed release hosts
        assertTrue(UpdateChannel.isTrustedUrl("https://github.com/mpvRex/REX-Player/releases/latest"))
        assertTrue(UpdateChannel.isTrustedUrl("https://api.github.com/repos/mpvRex/REX-Player/releases/latest"))
        assertTrue(UpdateChannel.isTrustedUrl("https://objects.githubusercontent.com/x/y.apk"))

        // Reject preview & companion hosts
        assertFalse(UpdateChannel.isTrustedUrl("https://mpvrex.github.io/REX-Player/version.json"))
        assertFalse(UpdateChannel.isTrustedUrl("https://mpvrex.github.io/REX-Player/"))
        assertFalse(UpdateChannel.isTrustedUrl("https://github.com/mpvRex/REX-Ytdlp/releases/latest"))
        assertFalse(UpdateChannel.isTrustedUrl("https://api.github.com/repos/mpvRex/REX-Ytdlp/releases/latest"))

        // Reject downgrades, spoofing, userinfo, non-default ports, wrong paths, traversal
        assertFalse(UpdateChannel.isTrustedUrl("http://github.com/mpvRex/REX-Player/releases"))
        assertFalse(UpdateChannel.isTrustedUrl("https://evil.example/mpvRex/REX-Player/x.apk"))
        assertFalse(UpdateChannel.isTrustedUrl("https://github.com.evil.example/mpvRex/REX-Player/x.apk"))
        assertFalse(UpdateChannel.isTrustedUrl("https://notgithub.com/mpvRex/REX-Player/x.apk"))
        assertFalse(UpdateChannel.isTrustedUrl("https://github.com@evil.example/mpvRex/REX-Player/x.apk"))
        assertFalse(UpdateChannel.isTrustedUrl("https://github.com:8443/mpvRex/REX-Player/x.apk"))
        assertFalse(UpdateChannel.isTrustedUrl("https://github.com/someoneelse/other/x.apk"))
        assertFalse(UpdateChannel.isTrustedUrl("https://github.com/mpvRex/REX-Player/../Other/x.apk"))
        assertFalse(UpdateChannel.isTrustedUrl(null))
        assertFalse(UpdateChannel.isTrustedUrl(""))
        assertFalse(UpdateChannel.isTrustedUrl("not a url"))
    }

    @Test
    fun sanitizeRelease_dropsUntrustedAssetsAndHtmlUrl() {
        val release = makeRelease(
            tagName = "v5.5.1",
            assets = listOf(
                Asset("https://github.com/mpvRex/REX-Player/releases/download/v5.5.1/app.apk", "app.apk", 1L),
                Asset("https://mpvrex.github.io/REX-Player/app.apk", "preview.apk", 1L),
                Asset("https://evil.example/app.apk", "evil.apk", 1L),
                Asset("http://github.com/mpvRex/REX-Player/x.apk", "plain-http.apk", 1L)
            ),
            htmlUrl = "https://evil.example/phish"
        )

        val safe = UpdateChannel.sanitizeRelease(release)

        assertEquals(listOf("app.apk"), safe.assets.map { it.name })
        assertNull(safe.htmlUrl)
    }

    @Test
    fun sanitizeRelease_keepsTrustedHtmlUrl() {
        val url = "https://github.com/mpvRex/REX-Player/releases/tag/v5.5.1"
        val release = makeRelease(tagName = "v5.5.1", htmlUrl = url)
        assertEquals(url, UpdateChannel.sanitizeRelease(release).htmlUrl)
    }

    @Test
    fun resolveDownloadPageUrl_usesTrustedHtmlUrlOrReleaseFallback() {
        val trustedUrl = "https://github.com/mpvRex/REX-Player/releases/tag/v5.5.1"
        assertEquals(trustedUrl, UpdateChannel.resolveDownloadPageUrl(makeRelease(htmlUrl = trustedUrl)))
        assertEquals(UpdateChannel.RELEASE_PAGE_URL, UpdateChannel.resolveDownloadPageUrl(makeRelease(htmlUrl = null)))
        assertEquals(
            UpdateChannel.RELEASE_PAGE_URL,
            UpdateChannel.resolveDownloadPageUrl(makeRelease(htmlUrl = "https://mpvrex.github.io/REX-Player/"))
        )
    }

    @Test
    fun release_decodesGitHubReleasePayload() {
        val payload = """
            {
              "tag_name": "v5.3.0",
              "name": "REX Player 5.3.0",
              "body": "Release notes",
              "published_at": "2026-10-01 09:00 UTC",
              "html_url": "https://github.com/mpvRex/REX-Player/releases/tag/v5.3.0",
              "assets": []
            }
        """.trimIndent()

        val release = Json { ignoreUnknownKeys = true }.decodeFromString<Release>(payload)

        assertTrue(release.assets.isEmpty())
        assertEquals("Release notes", release.body)
        assertEquals("v5.3.0", release.tagName)
    }
}
