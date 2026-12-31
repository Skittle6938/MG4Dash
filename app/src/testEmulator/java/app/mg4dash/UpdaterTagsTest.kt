package app.mg4dash

import app.mg4dash.system.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The tags fallback of the update check (02/12): GitHub's release list missed beta6 and beta7 for hours while their
 * tags and release pages existed. The newest tag is used only when its release is valid; any failure keeps the list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UpdaterTagsTest {
    private val api = "https://api.github.com/repos/o/r/releases?per_page=10"
    private val base = "https://api.github.com/repos/o/r"

    private fun release(tag: String, pre: Boolean = true, draft: Boolean = false, apk: Boolean = true) =
        """{"tag_name":"$tag","prerelease":$pre,"draft":$draft,"body":"notes","assets":[""" +
            (if (apk) """{"name":"MG4Dash-${tag.trimStart('v')}.apk","browser_download_url":"https://x/$tag.apk","size":5}""" else "") + "]}"

    private val list = "[" + release("v1.8.1-beta5") + "]"
    private val tags = """[{"name":"v1.8.1-beta7"},{"name":"v1.8.1-beta6"},{"name":"v1.8.1-beta5"}]"""

    /** A fake GitHub: [pages] by URL, anything else an HTTP 404. */
    private fun github(pages: Map<String, String>): (String) -> String = { url -> pages[url] ?: throw IllegalStateException("HTTP 404") }

    @Test fun newerTagWithAValidRelease() {
        val r = Updater.latest(true, api, github(mapOf(api to list, "$base/tags?per_page=30" to tags,
            "$base/releases/tags/v1.8.1-beta7" to release("v1.8.1-beta7"))))
        assertEquals("1.8.1-beta7", r!!.version)
    }

    @Test fun tagWithoutReleaseKeepsTheList() {
        val r = Updater.latest(true, api, github(mapOf(api to list, "$base/tags?per_page=30" to tags)))
        assertEquals("404 on the release: the list's", "1.8.1-beta5", r!!.version)
    }

    @Test fun preReleaseRefusedWithoutBetas() {
        val stable = "[" + release("v1.8.0", pre = false) + "]"
        val r = Updater.latest(false, api, github(mapOf(api to stable, "$base/tags?per_page=30" to tags,
            "$base/releases/tags/v1.8.1-beta7" to release("v1.8.1-beta7"))))
        assertEquals("1.8.0", r!!.version)
    }

    @Test fun listAlreadyNewerThanTheTags() {
        val newer = "[" + release("v1.8.1-beta8") + "]"
        var asked = 0
        val r = Updater.latest(true, api) { url -> if (url.contains("/releases/tags/")) asked++; github(mapOf(api to newer, "$base/tags?per_page=30" to tags))(url) }
        assertEquals("1.8.1-beta8", r!!.version)
        assertEquals("no second request", 0, asked)
    }

    @Test fun tagsUnreachableKeepTheList() {
        val r = Updater.latest(true, api) { url -> if (url == api) list else throw java.io.IOException("no network") }
        assertEquals("1.8.1-beta5", r!!.version)
    }

    @Test fun draftOrNoApkIgnored() {
        assertNull(Updater.fromTags(api, true, "1.8.1-beta5", github(mapOf("$base/tags?per_page=30" to tags,
            "$base/releases/tags/v1.8.1-beta7" to release("v1.8.1-beta7", draft = true)))))
        assertNull(Updater.fromTags(api, true, "1.8.1-beta5", github(mapOf("$base/tags?per_page=30" to tags,
            "$base/releases/tags/v1.8.1-beta7" to release("v1.8.1-beta7", apk = false)))))
    }

    @Test fun carplayTagPrefixIsolatesMg4PlayFromMg4Link() {
        val mixedList = "[" +
            release("v2.3.3-beta5", pre = true) + "," +
            release("carplay-v0.1.0-beta1", pre = true) + "," +
            release("carplay-v0.1.0-beta2", pre = true) + "]"
        val mixedTags = """[{"name":"v2.3.3-beta5"},{"name":"carplay-v0.1.0-beta2"},{"name":"carplay-v0.1.0-beta1"}]"""
        val gh = github(mapOf(
            api to mixedList,
            "$base/tags?per_page=30" to mixedTags,
            "$base/releases/tags/v2.3.3-beta5" to release("v2.3.3-beta5"),
            "$base/releases/tags/carplay-v0.1.0-beta2" to release("carplay-v0.1.0-beta2"),
        ))

        val link = Updater.latest(true, api, true, tagPrefix = "", fetch = gh)
        val play = Updater.latest(true, api, true, tagPrefix = "carplay-v", fetch = gh)
        assertEquals("2.3.3-beta5", link?.version)
        assertEquals("0.1.0-beta2", play?.version)

        // Stable-only query returns null while MG4Play only has pre-releases,
        // whereas fallbackToPre = true returns the pre-release in a single pass.
        assertNull(Updater.latest(false, api, true, tagPrefix = "carplay-v", fallbackToPre = false, fetch = gh))
        assertEquals("0.1.0-beta2", Updater.latest(false, api, true, tagPrefix = "carplay-v", fallbackToPre = true, fetch = gh)?.version)
    }
}
