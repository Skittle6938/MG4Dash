package app.mg4dash.system

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import app.mg4dash.BuildConfig
import app.mg4dash.MainActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.launch

/**
 * MG4Dash update from GitHub releases (pre-releases included).
 * APK download, then installation through PackageInstaller (system uid): Android
 * itself checks that the APK is signed with the same key. After installation, home
 * is relaunched ([Relaunch]).
 */
object Updater {
    private const val TAG = "Update"
    private const val API = "https://api.github.com/repos/Skittle6938/MG4Dash/releases?per_page=10"
    /** Latest non-beta release (GitHub ignores pre-releases and drafts). */
    private const val API_STABLE = "https://api.github.com/repos/Skittle6938/MG4Dash/releases/latest"

    /** A check gives up after this, whatever the networks (27/11, #137); room for two 10 s name lookups and the 4G (02/12). */
    const val CHECK_MS = 35_000L

    /** "No internet" for a failed check: no network resolved GitHub's name and Android has no validated network (02/12). */
    fun saysOffline(e: Throwable, validated: Boolean): Boolean = e is Download.NoInternet && !validated

    /** The check tried once more after a failure only with updates on Wi-Fi only (02/12), this long after. */
    fun retryCheck(wifiOnly: Boolean): Boolean = wifiOnly
    const val RETRY_MS = 5_000L

    data class Release(val version: String, val url: String, val size: Long, val notes: String)

    private data class Cached(val release: Release?, val at: Long)
    private val cache = java.util.concurrent.ConcurrentHashMap<Pair<String, Boolean>, Cached>()
    internal const val CACHE_MS = 10 * 60_000L
    internal const val MANUAL_CACHE_MS = 2 * 60_000L
    internal const val DEFAULT_RATE_LIMIT_MS = 5 * 60_000L
    @Volatile private var rateLimitedUntil = 0L

    internal fun clearCacheForTest() { cache.clear(); rateLimitedUntil = 0L }

    /**
     * Latest published release (pre-releases included if [beta]), or null if none. Network: off the main thread.
     * Results are cached per repository, channel, and [tagPrefix] for [maxAgeMs] to avoid unnecessary GitHub requests.
     * When GitHub's API refuses or cannot be reached while github.com answers (#201: a mobile network sharing one
     * address between many users runs out of the 60 checks an hour), the latest one read from its pages, pre-releases
     * included if [beta] (#238).
     */
    fun latest(
        beta: Boolean = true,
        api: String = API,
        maxAgeMs: Long = CACHE_MS,
        tagPrefix: String = "",
        fallbackToPre: Boolean = false,
    ): Release? {
        val now = System.currentTimeMillis()
        val cacheId = if (tagPrefix.isEmpty() && !fallbackToPre) api else "$api|$tagPrefix|${if (fallbackToPre) "pre" else ""}"
        val key = cacheId to beta
        cache[key]?.let { if (now - it.at in 0 until maxAgeMs) return it.release }
        val limitUntil = rateLimitedUntil
        if (now < limitUntil) throw RateLimited(limitUntil)
        val result = try {
            orFromPage(api, beta, tagPrefix, fallbackToPre) {
                val ts = System.currentTimeMillis()
                val tagKey = if (tagPrefix.isEmpty()) api else "$api|$tagPrefix"
                val tags = tagsDue(tagKey, ts)
                latest(beta, api, tags, tagPrefix, fallbackToPre, ::get).also { if (tags) tagsReadAt[tagKey] = ts }
            }
        } catch (e: RateLimited) {
            val ts = System.currentTimeMillis()
            val until = e.resetAt?.takeIf { it > ts } ?: (ts + DEFAULT_RATE_LIMIT_MS)
            rateLimitedUntil = maxOf(rateLimitedUntil, until)
            throw e
        }
        cache[key] = Cached(result, System.currentTimeMillis())
        return result
    }

    /**
     * [block], or when it fails (not for want of any internet) the latest release of github.com's pages. With [beta],
     * never the official one in place of the newest beta (#238: "up to date" was said to a car one beta behind): the
     * failure is told when the pages do not give it either.
     */
    private fun orFromPage(
        api: String,
        beta: Boolean,
        tagPrefix: String = "",
        fallbackToPre: Boolean = false,
        block: () -> Release?,
    ): Release? = within(CHECK_MS) {
        orPages(block) {
            if (beta || tagPrefix.isNotEmpty()) fromFeed(api, tagPrefix, includePre = beta, fallbackToPre = fallbackToPre, page = ::page, size = ::size)
            else fromPage(api, ::location, ::page, ::size)
        }
    }
    internal fun orPages(block: () -> Release?, pages: () -> Release?): Release? = try { block() } catch (e: Exception) {
        if (e is Download.NoInternet) throw e
        val page = try { pages() } catch (p: Exception) { Log.w(TAG, "release page: ${p.message}"); null }
        if (page == null) throw e
        Log.i(TAG, "${page.version} read from the release page (API: ${e.message})")
        page
    }

    /** When the tags were last read, per API: at most every [TAGS_MS] (#201: each request counts against the limit). */
    private val tagsReadAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    internal const val TAGS_MS = 30 * 60_000L
    internal fun tagsDue(api: String, now: Long): Boolean = tagsReadAt[api]?.let { now - it !in 0 until TAGS_MS } ?: true

    internal fun latest(beta: Boolean, api: String, fetch: (String) -> String): Release? =
        latest(beta, api, true, "", false, fetch)

    /** [tags]: also read the newest tag (at most every [TAGS_MS] outside tests). */
    internal fun latest(
        beta: Boolean,
        api: String,
        tags: Boolean,
        tagPrefix: String = "",
        fallbackToPre: Boolean = false,
        fetch: (String) -> String,
    ): Release? {
        val arr = JSONArray(fetch(api))
        val stableListed = listed(beta, arr, tagPrefix)
        val allowPre = beta || (fallbackToPre && stableListed == null)
        val listed = stableListed ?: if (allowPre && !beta) listed(true, arr, tagPrefix) else null
        // GitHub's list can miss new releases for a while (02/12: beta6 and beta7 absent for hours while their tags and
        // pages existed): the newest tag as a fallback, never an error of its own
        val tagged = if (!tags) null else try { fromTags(api, allowPre, listed?.version, fetch, tagPrefix) } catch (e: Exception) { Log.w(TAG, "tags fallback: ${e.message}"); null }
        if (tagged != null) Log.i(TAG, "${tagged.version} found by its tag, not yet in GitHub's release list")
        return tagged ?: listed
    }

    /** Extracts the numeric version from [tag] matching [tagPrefix] (default: optional leading 'v'). */
    internal fun extractVersion(tag: String, tagPrefix: String = ""): String? {
        val v = if (tagPrefix.isEmpty()) tag.trimStart('v')
        else if (tag.startsWith(tagPrefix)) tag.removePrefix(tagPrefix) else return null
        return v.takeIf { it.firstOrNull()?.isDigit() == true }
    }

    /**
     * The newest tag of [api]'s repository when it is newer than [listed]: its release (GET releases/tags/<tag>) if it
     * exists, is not a draft, has an APK and is allowed by [beta]; null otherwise. One small request, the second only
     * when a newer tag exists.
     */
    internal fun fromTags(api: String, beta: Boolean, listed: String?, fetch: (String) -> String, tagPrefix: String = ""): Release? {
        val base = api.substringBefore("/releases")
        val tags = JSONArray(fetch("$base/tags?per_page=30"))
        val names = (0 until tags.length()).mapNotNull { tags.optJSONObject(it)?.optString("name") }
            .filter { extractVersion(it, tagPrefix) != null }
        var newest: String? = null
        for (n in names) {
            val v = extractVersion(n, tagPrefix) ?: continue
            val bestV = newest?.let { extractVersion(it, tagPrefix) }
            if (bestV == null || isNewer(v, bestV)) newest = n
        }
        newest ?: return null
        val newestVer = extractVersion(newest, tagPrefix) ?: return null
        if (listed != null && !isNewer(newestVer, listed)) return null
        val r = JSONObject(fetch("$base/releases/tags/$newest"))
        if (r.optBoolean("draft")) return null
        if (!beta && r.optBoolean("prerelease")) return null
        return parse(r, tagPrefix)
    }

    /** The highest release of GitHub's list. */
    private fun listed(beta: Boolean, arr: JSONArray, tagPrefix: String = ""): Release? {
        // The highest version, not the first one: GitHub lists the same day's releases by tag name,
        // so 1.7.3-beta9 came before 1.7.3-beta10 and beta 9 did not see beta 10
        var best: Release? = null
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            if (r.optBoolean("draft")) continue
            if (!beta && r.optBoolean("prerelease")) continue
            val rel = parse(r, tagPrefix) ?: continue
            if (best == null || isNewer(rel.version, best.version)) best = rel
        }
        return best
    }

    /** Latest non-beta release, even older than the last ten pre-releases. Network: off the main thread. */
    fun latestStable(): Release? = orFromPage(API_STABLE, beta = false) { parse(JSONObject(get(API_STABLE))) }

    /**
     * A server's refusal that holds for every network (4xx but a timeout or a limit): [Download.firstWorking] does
     * not ask again over the next one (each request counts against GitHub's limit, #201).
     */
    class HttpRefused(val code: Int) : java.io.IOException("HTTP $code"), Download.Final
    internal fun httpError(code: Int): Exception =
        if (code in 400..499 && code != 408 && code != 425 && code != 429) HttpRefused(code) else IllegalStateException("HTTP $code")

    /** When the whole check (API, then the release page) must be over: one limit, not one per request. */
    private val deadline = ThreadLocal<Long?>()
    private fun <T> within(ms: Long, block: () -> T): T {
        if (deadline.get() != null) return block()
        deadline.set(System.nanoTime() / 1_000_000 + ms)
        try { return block() } finally { deadline.remove() }
    }
    /** The time left of the check under way, or [CHECK_MS]; none left ends it. */
    private fun left(): Long {
        val end = deadline.get() ?: return CHECK_MS
        return (end - System.nanoTime() / 1_000_000).takeIf { it > 0 } ?: throw java.io.IOException("check: ${CHECK_MS / 1000} s gone")
    }

    /** Tests: where the release pages are read. */
    @androidx.annotation.VisibleForTesting internal var pageHost = "https://github.com"

    /**
     * The latest official release from github.com's pages, without the API (#201): releases/latest redirects to its
     * tag, whose asset list gives the APK; [size] its length. Null when the page has no APK.
     */
    internal fun fromPage(api: String, location: (String) -> String?, page: (String) -> String, size: (String) -> Long): Release? {
        val base = "$pageHost/" + api.substringAfter("/repos/").substringBefore("/releases")
        val tag = location("$base/releases/latest")?.substringAfter("/releases/tag/", "")?.substringBefore('?')?.takeIf { it.isNotEmpty() } ?: return null
        return fromAssets(base, tag, page, size)
    }

    internal fun fromFeed(api: String, page: (String) -> String, size: (String) -> Long): Release? =
        fromFeed(api, tagPrefix = "", includePre = true, fallbackToPre = false, page = page, size = size)

    /** The highest release of github.com's release feed, pre-releases included when [includePre] (or when [fallbackToPre] and no stable exists), without the API (#238). Null without one or without an APK. */
    internal fun fromFeed(
        api: String,
        tagPrefix: String,
        includePre: Boolean,
        fallbackToPre: Boolean = false,
        page: (String) -> String,
        size: (String) -> Long,
    ): Release? {
        val base = "$pageHost/" + api.substringAfter("/repos/").substringBefore("/releases")
        var newestStable: String? = null
        var newestAny: String? = null
        // The notes are escaped in the feed: a link written in them is not an entry's
        for (m in Regex("href=\"" + Regex.escape("$base/releases/tag/") + "([^\"/?#]+)\"").findAll(page("$base/releases.atom"))) {
            val tag = m.groupValues[1]
            val decoded = java.net.URLDecoder.decode(tag, "UTF-8")
            val ver = extractVersion(decoded, tagPrefix) ?: continue
            val bestAny = newestAny?.let { extractVersion(java.net.URLDecoder.decode(it, "UTF-8"), tagPrefix) }
            if (bestAny == null || isNewer(ver, bestAny)) newestAny = tag
            if ('-' !in ver) {
                val bestStable = newestStable?.let { extractVersion(java.net.URLDecoder.decode(it, "UTF-8"), tagPrefix) }
                if (bestStable == null || isNewer(ver, bestStable)) newestStable = tag
            }
        }
        val chosen = when {
            includePre -> newestAny
            newestStable != null -> newestStable
            fallbackToPre -> newestAny
            else -> null
        }
        return fromAssets(base, chosen ?: return null, page, size, tagPrefix)
    }

    /** The release [tag] with the APK of its asset list, or null. */
    private fun fromAssets(base: String, tag: String, page: (String) -> String, size: (String) -> Long, tagPrefix: String = ""): Release? {
        val path = Regex("""href="(/[^"]+/releases/download/[^"]+?\.apk)"""").find(page("$base/releases/expanded_assets/$tag"))?.groupValues?.get(1) ?: return null
        val url = "$pageHost$path"
        val decoded = java.net.URLDecoder.decode(tag, "UTF-8")
        val ver = extractVersion(decoded, tagPrefix) ?: decoded.trimStart('v')
        return Release(ver, url, try { size(url) } catch (_: Exception) { 0L }, "")
    }

    /** The redirection's target of [url] (not followed), or null. */
    private fun location(url: String): String? = web(url, "release page") { c ->
        c.instanceFollowRedirects = false
        if (c.responseCode !in 300..399) throw httpError(c.responseCode)
        c.getHeaderField("Location")
    }

    private fun page(url: String): String = web(url, "asset list") { c ->
        if (c.responseCode != 200) throw httpError(c.responseCode)
        c.inputStream.bufferedReader().use { r -> CharArray(400_000).let { b -> var n = 0; while (n < b.size) { val k = r.read(b, n, b.size - n); if (k < 0) break; n += k }; String(b, 0, n) } }
    }

    private fun size(url: String): Long = web(url, "APK size") { c ->
        c.requestMethod = "HEAD"
        if (c.responseCode != 200) throw httpError(c.responseCode)
        c.contentLengthLong.coerceAtLeast(0L)
    }

    private fun <T> web(url: String, what: String, block: (HttpURLConnection) -> T): T = DataUsage.tag(DataUsage.Use.UPDATES) {
        Download.firstWorking(app.mg4dash.Tr.app, what, host = URL(url).host, totalMs = left()) { net ->
            val c = (if (net != null) net.openConnection(URL(url)) else URL(url).openConnection()) as HttpURLConnection
            try { c.connectTimeout = 8000; c.readTimeout = 15000; c.setRequestProperty("User-Agent", "MG4Dash"); block(c) } finally { c.disconnect() }
        }
    }

    /**
     * GitHub refused: too many checks from this address (#201). [resetAt]: when it allows them again (ms), if told.
     * Final: the other networks are not tried, each try would count too.
     */
    class RateLimited(val resetAt: Long?) : java.io.IOException("GitHub rate limit" + (resetAt?.let { " until $it" } ?: "")), Download.Final

    /** A 403 or 429 that is GitHub's limit (X-RateLimit-Remaining 0, Retry-After, or 429), with its end; null otherwise. */
    internal fun rateLimit(code: Int, remaining: String?, reset: String?, retryAfter: String?, now: Long): RateLimited? {
        if (code != 403 && code != 429) return null
        if (code == 403 && remaining?.trim() != "0" && retryAfter == null) return null
        val at = reset?.trim()?.toLongOrNull()?.times(1000) ?: retryAfter?.trim()?.toLongOrNull()?.let { now + it * 1000 }
        return RateLimited(at)
    }

    /** A secure connection refused because the head unit's clock is wrong: a certificate "expired" or "not yet valid", or a clock before [CLOCK_FLOOR]. */
    internal fun clockWrong(e: Throwable, now: Long): Boolean {
        var c: Throwable? = e
        var tls = false
        while (c != null) {
            if (c is java.security.cert.CertificateExpiredException || c is java.security.cert.CertificateNotYetValidException) return true
            if (c is javax.net.ssl.SSLException || c is java.security.cert.CertificateException) tls = true
            c = c.cause.takeIf { it !== c }
        }
        return tls && now < CLOCK_FLOOR
    }
    /** 1 Dec 2026: no clock of a car running this version is right before it. */
    internal const val CLOCK_FLOOR = 1_796_083_200_000L

    /** What a failed check says: GitHub's limit and when to try again, the clock, no internet at all, or a plain failure. */
    fun errorText(context: Context, e: Throwable?): String {
        val now = System.currentTimeMillis()
        return when {
            e is RateLimited -> e.resetAt?.takeIf { it > now }?.let {
                context.getString(app.mg4dash.R.string.st_update_rate_limited, android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(it)))
            } ?: context.getString(app.mg4dash.R.string.st_update_rate_limited_later)
            e != null && clockWrong(e, now) -> context.getString(app.mg4dash.R.string.st_update_clock)
            e != null && saysOffline(e, Download.anyValidated(context)) -> context.getString(app.mg4dash.R.string.st_update_no_internet)
            else -> context.getString(app.mg4dash.R.string.st_update_error)
        }
    }

    private fun get(api: String): String = DataUsage.tag(DataUsage.Use.UPDATES) {
        Download.firstWorking(app.mg4dash.Tr.app, "check ${URL(api).path.substringAfter("/repos/").substringBefore("/releases")}",
            host = URL(api).host, totalMs = left()) { getUntagged(api, it) }
    }
    private fun getUntagged(api: String, net: android.net.Network?): String {
        val c = (if (net != null) net.openConnection(URL(api)) else URL(api).openConnection()) as HttpURLConnection
        try {
            c.connectTimeout = 8000; c.readTimeout = 15000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "MG4Dash")
            val code = c.responseCode
            rateLimit(code, c.getHeaderField("X-RateLimit-Remaining"), c.getHeaderField("X-RateLimit-Reset"),
                c.getHeaderField("Retry-After"), System.currentTimeMillis())?.let { throw it }
            if (code != 200) throw httpError(code)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    /** Release with its APK, or null if it has none or its tag does not match [tagPrefix]. */
    private fun parse(r: JSONObject, tagPrefix: String = ""): Release? {
        val ver = extractVersion(r.optString("tag_name"), tagPrefix) ?: return null
        val assets = r.optJSONArray("assets") ?: return null
        for (j in 0 until assets.length()) {
            val a = assets.getJSONObject(j)
            if (a.getString("name").endsWith(".apk")) {
                return Release(ver, a.getString("browser_download_url"),
                    a.optLong("size"), r.optString("body"))
            }
        }
        return null
    }

    /** Name of the language blocks in the release notes (#73): `<details><summary>Français</summary> … </details>`. */
    private val LANG_NAMES = mapOf("fr" to "Français", "de" to "Deutsch", "es" to "Español", "it" to "Italiano", "nl" to "Nederlands", "tr" to "Türkçe", "cs" to "Čeština", "el" to "Ελληνικά", "pt" to "Português")

    /**
     * Notes in the head unit's language (#73): this language's collapsible block if it exists, otherwise the
     * English text (everything before the first block). Old notes without blocks stay unchanged.
     */
    fun localNotes(md: String, lang: String = java.util.Locale.getDefault().language): String {
        val english = md.substringBefore("<details>").trim()
        val name = LANG_NAMES[lang] ?: return english
        val re = Regex("""<details>\s*<summary>\s*""" + Regex.escape(name) + """\s*</summary>(.*?)</details>""", RegexOption.DOT_MATCHES_ALL)
        return re.find(md)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: english
    }

    /** Release notes as plain text (GitHub markdown without bold or code, "•" bullets), in the head unit's language. */
    fun plainNotes(md: String): String = localNotes(md)
        .replace("**", "").replace("`", "")
        .lines().joinToString("\n") { l -> l.trim().let { if (it.startsWith("- ")) "•  " + it.drop(2) else it } }
        .trim()

    /**
     * true if [remote] is newer than the installed version (numeric comparison 0.8.2 < 0.8.10).
     * With equal numbers, the final version wins over the beta (1.4.1-beta3 < 1.4.1), and betas
     * follow by their number (1.4.1-beta0 < 1.4.1-beta1; "-beta" with no number counts as 0).
     * A local build ([local] ending in "-dev", docs/RELEASE.md) sits just below its version: 1.9.0-dev is offered
     * 1.9.0 and everything after it, never the betas before 1.9.0.
     */
    fun isNewer(remote: String, local: String = BuildConfig.VERSION_NAME): Boolean {
        if (local.endsWith(DEV)) { val base = local.removeSuffix(DEV); return remote == base || isNewer(remote, base) }
        // A tag that is not a version is never offered
        val r = Version.parse(remote) ?: return false
        // The installed side is read leniently (review 12/12): a local name such as "2.2.5-beta9-debug" or
        // "2.3.0.dev" is still offered the releases after its leading version
        val l = Version.parse(local) ?: Version.parseLeading(local) ?: return false
        return r > l
    }

    /**
     * A release's version, SemVer's order: the numbers, then a final above any pre-release of the same numbers, then
     * the label (alpha, beta, rc), then its number. "v"/"V" in front and "+build" after are left out.
     */
    internal data class Version(val core: List<Int>, val label: String?, val n: Int) : Comparable<Version> {
        override fun compareTo(other: Version): Int {
            for (i in 0 until maxOf(core.size, other.core.size)) {
                val c = core.getOrElse(i) { 0 }.compareTo(other.core.getOrElse(i) { 0 }); if (c != 0) return c
            }
            if (label == null || other.label == null) return if (label == other.label) 0 else if (label == null) 1 else -1
            val l = rank(label).compareTo(rank(other.label)).takeIf { it != 0 } ?: label.compareTo(other.label)
            return if (l != 0) l else n.compareTo(other.n)
        }
        override fun toString() = core.joinToString(".") + (label?.let { "-$it$n" } ?: "")

        companion object {
            private val FORM = Regex("""[vV]?(\d+(?:\.\d+)*)(?:-([A-Za-z]+)\.?(\d*))?(?:\+[0-9A-Za-z.-]*)?""")
            private val LABELS = listOf("alpha", "beta", "rc")
            private fun rank(l: String) = LABELS.indexOf(l).let { if (it < 0) LABELS.size else it }
            /** Null when [s] is not a version (or a number too large): such a tag is skipped, never read as 0. */
            /** The leading version of a non-standard installed name ("2.2.5-beta9-debug" is 2.2.5-beta9); null without one. */
            fun parseLeading(s: String): Version? {
                val m = LEADING.find(s.trim())?.takeIf { it.range.first == 0 } ?: return null
                return parse(m.value)
            }
            private val LEADING = Regex("""[vV]?\d+(?:\.\d+)*(?:-(?:alpha|beta|rc)\.?\d*)?""", RegexOption.IGNORE_CASE)

            fun parse(s: String): Version? {
                val m = FORM.matchEntire(s.trim()) ?: return null
                val core = m.groupValues[1].split('.').map { it.toIntOrNull() ?: return null }
                val label = m.groupValues[2].ifEmpty { null }?.lowercase()
                val n = m.groupValues[3].ifEmpty { "0" }.toIntOrNull() ?: return null
                return Version(core, label, if (label == null) 0 else n)
            }
        }
    }

    private const val DEV = "-dev"

    /** Warning shown at the top of update windows: download size, advised connection. */
    fun dataWarning(context: Context, r: Release): String = context.getString(app.mg4dash.R.string.upd_data_warning,
        String.format(java.util.Locale.getDefault(), "%.1f", r.size / 1_000_000f))

    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Only one MG4Dash update at a time: a double press, or the startup window and the settings
     * together, started two downloads into the same file and two installations, with one
     * recompilation in the middle of the other (risk of damaged compiled code). false if one is already running.
     */
    fun begin(): Boolean = busy.compareAndSet(false, true).also { if (!it) Log.i(TAG, "update already running, ignored") }

    /** End of a failed update (on success, MG4Dash restarts). */
    fun end() { busy.set(false) }

    /** Downloads the APK; [progress] receives 0..100, [step] each try and each block. Network: off the main thread. */
    fun download(context: Context, r: Release, fileName: String = "update.apk", step: (Download.Step) -> Unit = {}, progress: (Int) -> Unit): File =
        DataUsage.tag(DataUsage.Use.UPDATES) {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val out = File(dir, fileName)
            var last = -1
            Download.fetch(context, r.url, out, r.size) { s ->
                step(s)
                if (s is Download.Step.Receiving && s.pct != last) { last = s.pct; progress(s.pct) }
            }
            Log.i(TAG, "downloaded ${r.version} (${out.length()} bytes)")
            out
        }

    /** What MG4Dash's update does now, for Settings and the startup window (#update). */
    sealed class State {
        object Idle : State()
        data class Connecting(val attempt: Int, val waitS: Int) : State()
        /** No network with a working internet: the download goes on as soon as one is back. */
        object Waiting : State()
        data class Downloading(val pct: Int, val done: Long, val total: Long) : State()
        object Installing : State()
        /** Stopped, with its reason; [release] can be tried again. */
        data class Failed(val message: String, val release: Release) : State()
        val busy: Boolean get() = this is Connecting || this is Waiting || this is Downloading || this is Installing
    }

    private val _state = kotlinx.coroutines.flow.MutableStateFlow<State>(State.Idle)
    val state: kotlinx.coroutines.flow.StateFlow<State> = _state
    private var installing: Release? = null
    private val work = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)

    /**
     * Downloads and installs [r], whichever screen asked, out of its life: leaving Settings no longer stops it.
     * false if one is already running (the screens show it instead).
     */
    /** False when refused: one already running, or maintenance mode ([InstallGate.allowed]). */
    fun start(context: Context, r: Release): Boolean {
        if (!InstallGate.allowed(context)) { Log.i(TAG, "update refused: maintenance mode"); return false }
        if (!begin()) return false
        val app = context.applicationContext
        installing = r
        _state.value = State.Connecting(1, 0)
        work.launch {
            try {
                val apk = download(app, r, step = { s ->
                    _state.value = when (s) {
                        is Download.Step.Connecting -> State.Connecting(s.attempt, s.waitS)
                        is Download.Step.Waiting -> State.Waiting
                        is Download.Step.Receiving -> State.Downloading(s.pct, s.done, s.total)
                    }
                }) {}
                _state.value = State.Installing
                install(app, apk)
            } catch (e: Throwable) {
                Log.w(TAG, "failed: ${e.message}")
                fail(app, message(app, e))
            }
        }
        return true
    }

    /** Installs an already-downloaded [apk] for [r] without touching the network (used by [UpdateAll]). */
    fun startLocal(context: Context, r: Release, apk: File): Boolean {
        if (!InstallGate.allowed(context)) { Log.i(TAG, "update refused: maintenance mode"); return false }
        if (!begin()) return false
        val app = context.applicationContext
        installing = r
        _state.value = State.Installing
        work.launch {
            try {
                install(app, apk)
            } catch (e: Throwable) {
                Log.w(TAG, "failed: ${e.message}")
                fail(app, message(app, e))
            }
        }
        return true
    }

    /**
     * What "Try again" does after a failed download (02/12): the same release again only while it is still newer
     * than this version; otherwise (installed meanwhile, or older than a later one) the failure is forgotten and the
     * button checks GitHub afresh, never an old failure kept on screen.
     */
    internal fun retries(failed: State?, installed: String = BuildConfig.VERSION_NAME): Release? =
        (failed as? State.Failed)?.release?.takeIf { isNewer(it.version, installed) }

    /** The failure shown forgotten: back to idle (nothing running). */
    fun forget() { if (_state.value is State.Failed) _state.value = State.Idle }

    private fun fail(context: Context, message: String) {
        val r = installing
        Log.w(TAG, "download of ${r?.version} stopped: $message")
        end()
        _state.value = if (r != null) State.Failed(message, r) else State.Idle
    }

    /** The reason shown to the driver. */
    fun message(context: Context, e: Throwable): String {
        val f = e as? Download.Failure ?: (e.cause as? Download.Failure)
        fun mb(b: Long) = String.format(java.util.Locale.getDefault(), "%.1f", b / 1_000_000f)
        return when (f?.reason) {
            Download.Reason.NO_ANSWER, Download.Reason.NETWORK_GONE -> context.getString(app.mg4dash.R.string.upd_err_no_answer)
            Download.Reason.STALLED -> context.getString(app.mg4dash.R.string.upd_err_stalled, mb(f.done), mb(f.total))
            Download.Reason.TOO_SLOW -> context.getString(app.mg4dash.R.string.upd_err_slow, mb(f.done), mb(f.total))
            Download.Reason.NO_WIFI -> context.getString(app.mg4dash.R.string.upd_err_no_wifi)
            Download.Reason.BUSY -> context.getString(app.mg4dash.R.string.st_update_busy)
            else -> context.getString(app.mg4dash.R.string.st_update_error)
        }
    }

    /** The state as a line of text. */
    fun stateText(context: Context, s: State): String? = when (s) {
        is State.Idle -> null
        is State.Connecting -> if (s.waitS > 0) context.getString(app.mg4dash.R.string.upd_retry, s.attempt, Download.TRIES, s.waitS)
            else context.getString(app.mg4dash.R.string.upd_connecting)
        is State.Waiting -> context.getString(app.mg4dash.R.string.upd_waiting_network)
        is State.Downloading -> context.getString(app.mg4dash.R.string.st_update_downloading, s.pct)
        is State.Installing -> context.getString(app.mg4dash.R.string.st_update_installing)
        is State.Failed -> s.message
    }
    /** Installs the downloaded APK; MG4Dash is stopped then relaunched by Android. */
    fun install(context: Context, apk: File) {
        // Not killed by its own install: it recompiles cleanly before restarting (see Result)
        val id = InstallSession.install(context, context.packageName, apk, InstallSession.INTERNAL or InstallSession.DONT_KILL) { InstallSession.broadcast(context, it, Intent(context, Result::class.java)) }
        Log.i(TAG, "install started (session $id)")
    }

    /** Installation result (log). */
    class Result : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            Log.i(TAG, "install result: $status $msg")
            if (status != PackageInstaller.STATUS_SUCCESS) { fail(context, context.getString(app.mg4dash.R.string.upd_err_install)); return }
            // No more recompilation here: as MG4Dash is often home, Android could relaunch it while
            // it rewrote its compiled code, which then stayed damaged (screen stuck at the next start,
            // reproduced on 31/10). With MG4Dash Rescue v4, it takes over: MG4Dash stopped, recompiled cleanly (the
            // install's code sometimes does not load, 19/11), relaunched and watched; an older one: restarted as before.
            if (Rescue.handOverUpdate(context)) return
            restart(context)
        }
    }

    /** Recompiles MG4Dash in "speed" mode (equivalent of adb shell cmd package compile -m speed -f). */
    fun recompile(context: Context) {
        try {
            val pm = Class.forName("android.app.ActivityThread").getMethod("getPackageManager").invoke(null)
            val m = pm.javaClass.methods.first { it.name == "performDexOptMode" && it.parameterTypes.size == 6 }
            val ok = m.invoke(pm, context.packageName, false, "speed", true, true, null)
            Log.i(TAG, "recompile: $ok")
        } catch (e: Throwable) {
            Log.w(TAG, "recompile failed: ${(e.cause ?: e).message}")
        }
    }

    /** Restarts MG4Dash on the new version. */
    private fun restart(context: Context) {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val pi = PendingIntent.getActivity(context, 1, intent, PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        (context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager)
            .set(android.app.AlarmManager.RTC, System.currentTimeMillis() + 1500, pi)
        RescueLink.beforeStop()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    /** After an update, MG4Dash home is reopened. */
    class Relaunch : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
            Log.i(TAG, "update installed: ${BuildConfig.VERSION_NAME}")
            // The home preference can be dropped during the install: checked now and once things have settled
            HomeSwitcher.ensureHome(context, "update")
            val appCtx = context.applicationContext
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ HomeSwitcher.ensureHome(appCtx, "update, 5 s later") }, 5_000)
            // The rescue recompiles it cleanly and relaunches it (opening it now would run it meanwhile). Told here too:
            // Android does not tell the rescue of an install by USB or ADB (seen on the car, 19/11); for an update from
            // the app it already was, and the rescue does it once per install
            if (Rescue.handOverUpdate(context)) return
            context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
