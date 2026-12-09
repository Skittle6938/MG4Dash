package app.mg4dash

import app.mg4dash.system.Download
import app.mg4dash.system.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #201: GitHub's limit told plainly, the release page without the API, the clock, fewer requests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UpdaterRateLimitTest {
    private val api = "https://api.github.com/repos/o/r/releases?per_page=10"
    private val now = 1_800_000_000_000L

    @Test fun theLimitIsRecognised() {
        assertEquals(1_800_003_600_000L, Updater.rateLimit(403, "0", "1800003600", null, now)!!.resetAt)
        assertEquals(now + 60_000, Updater.rateLimit(429, null, null, "60", now)!!.resetAt)
        assertNotNull("429 alone", Updater.rateLimit(429, null, null, null, now))
        assertNull("403 for another reason", Updater.rateLimit(403, "12", "1800003600", null, now))
        assertNull(Updater.rateLimit(404, "0", null, null, now))
        assertNull(Updater.rateLimit(200, "0", null, null, now))
    }

    @Test fun theLimitStopsTheOtherNetworks() {
        val picks = listOf(Download.Pick(null, "wifi", true), Download.Pick(null, "4g", true))
        var tries = 0
        try {
            Download.firstWorking(RuntimeEnvironment.getApplication(), "check", null, 0L, picks) { tries++; throw Updater.RateLimited(null) }
        } catch (_: Updater.RateLimited) { }
        assertEquals(1, tries)
    }

    @Test fun theReleasePage() {
        val html = """<li><a href="/o/r/releases/download/v1.9.1/MG4Dash-1.9.1.apk" rel="nofollow">MG4Dash-1.9.1.apk</a></li>
            <li><a href="/o/r/releases/download/v1.9.1/SHA256SUMS">SHA256SUMS</a></li>"""
        val r = Updater.fromPage(api, { if (it == "https://github.com/o/r/releases/latest") "https://github.com/o/r/releases/tag/v1.9.1" else null },
            { if (it == "https://github.com/o/r/releases/expanded_assets/v1.9.1") html else error("HTTP 404") }, { 8_000_000L })!!
        assertEquals("1.9.1", r.version)
        assertEquals("https://github.com/o/r/releases/download/v1.9.1/MG4Dash-1.9.1.apk", r.url)
        assertEquals(8_000_000L, r.size)
        assertNull("no APK", Updater.fromPage(api, { "https://github.com/o/r/releases/tag/v1.9.1" }, { "<li>SHA256SUMS</li>" }, { 0L }))
        assertNull("no redirection", Updater.fromPage(api, { null }, { html }, { 0L }))
        assertEquals("size unknown", 0L, Updater.fromPage(api, { "https://github.com/o/r/releases/tag/v1.9.1" }, { html }, { error("x") })!!.size)
    }

    @Test fun theClock() {
        val expired = javax.net.ssl.SSLHandshakeException("x").apply { initCause(java.security.cert.CertificateExpiredException()) }
        assertTrue(Updater.clockWrong(expired, now))
        assertTrue("TLS with a clock in the past", Updater.clockWrong(javax.net.ssl.SSLHandshakeException("x"), Updater.CLOCK_FLOOR - 1))
        assertFalse("TLS with a right clock", Updater.clockWrong(javax.net.ssl.SSLHandshakeException("x"), now))
        assertFalse(Updater.clockWrong(java.io.IOException("reset"), Updater.CLOCK_FLOOR - 1))
    }

    @Test fun theTagsAtMostEveryHalfHour() {
        val a = "https://api.github.com/repos/o/tags-test/releases"
        assertTrue(Updater.tagsDue(a, now))
        val f = Updater::class.java.getDeclaredField("tagsReadAt").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") (f.get(Updater) as MutableMap<String, Long>)[a] = now
        assertFalse(Updater.tagsDue(a, now + 60_000))
        assertTrue(Updater.tagsDue(a, now + Updater.TAGS_MS))
        assertTrue("clock moved back", Updater.tagsDue(a, now - 1))
        var asked = 0
        Updater.latest(true, "https://api.github.com/repos/o/r/releases?per_page=10", false) { asked++; "[]" }
        assertEquals("the list only", 1, asked)
    }

    @Test fun theMessages() {
        val ctx = RuntimeEnvironment.getApplication()
        assertTrue(Updater.errorText(ctx, Updater.RateLimited(System.currentTimeMillis() + 3_600_000)).contains("GitHub limits"))
        assertEquals(ctx.getString(R.string.st_update_rate_limited_later), Updater.errorText(ctx, Updater.RateLimited(null)))
        assertEquals(ctx.getString(R.string.st_update_error), Updater.errorText(ctx, java.io.IOException("HTTP 500")))
    }
}
