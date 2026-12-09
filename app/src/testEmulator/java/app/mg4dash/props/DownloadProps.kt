package app.mg4dash.props

import app.mg4dash.system.Download
import com.sun.net.httpserver.HttpServer
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.filter
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress

/**
 * E1: whatever an earlier try left (nothing, a prefix, the whole file, another content's bytes under the same URL)
 * and however the server answers a range (206, 200, 416, If-Range), the download ends with the server's bytes,
 * or with an error that removes the .part.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DownloadProps {
    enum class Left { NOTHING, PREFIX, WHOLE, OTHER_PREFIX }
    data class Case(val old: ByteArray, val now: ByteArray, val left: Left, val cut: Int, val ranges: Boolean, val tagged: Boolean) {
        override fun toString() = "Case(old=${old.size} B, now=${now.size} B, left=$left, cut=$cut, ranges=$ranges, tagged=$tagged)"
    }

    private lateinit var server: HttpServer
    @Volatile private var body = ByteArray(0)
    /** The content's tag; null: the server sends none (then If-Range cannot match: the whole file, RFC 9110 13.1.5). */
    @Volatile private var etag: String? = "\"a\""
    @Volatile private var ranges = true
    /** Bytes served at most (absolute offset), then the connection is dropped: an earlier try cut short. */
    @Volatile private var cutAt = Long.MAX_VALUE
    private val defaults = Triple(Download.networks, Download.awaitValidated, Download.sleep)

    @Before fun up() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/f.apk") { x ->
            val range = x.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toLongOrNull()
            val ifRange = x.requestHeaders.getFirst("If-Range")
            val b = body
            val tag = etag
            if (tag != null) x.responseHeaders.add("ETag", tag)
            if (range != null && ranges && (ifRange == null || (tag != null && ifRange == tag))) {
                if (range >= b.size) { x.sendResponseHeaders(416, -1); x.close(); return@createContext }
                x.responseHeaders.add("Content-Range", "bytes $range-${b.size - 1}/${b.size}")
                x.sendResponseHeaders(206, b.size - range)
                serve(x, b, range.toInt())
            } else {
                x.sendResponseHeaders(200, b.size.toLong())
                serve(x, b, 0)
            }
        }
        server.start()
        Download.networks = { listOf(Download.Pick(null, "default", true)) }
        Download.awaitValidated = { _, _ -> true }
        Download.sleep = {}
    }

    private fun serve(x: com.sun.net.httpserver.HttpExchange, b: ByteArray, from: Int) {
        val end = minOf(b.size.toLong(), cutAt).toInt()
        try { if (end > from) x.responseBody.write(b, from, end - from); if (end < b.size) x.httpContext.server.let { x.responseBody.flush(); x.close() } else x.responseBody.close() }
        catch (_: java.io.IOException) {}
    }

    @After fun down() { server.stop(0); Download.networks = defaults.first; Download.awaitValidated = defaults.second; Download.sleep = defaults.third }

    private val cases = Arb.bind(
        Arb.byteArray(Arb.int(1, 200_000), Arb.byte()), Arb.byteArray(Arb.int(1, 200_000), Arb.byte()),
        Arb.enum<Left>(), Arb.int(0, Int.MAX_VALUE), Arb.boolean(), Arb.boolean(),
    ) { old, now, left, cut, r, t -> Case(old, now, left, cut, r, t) }

    @Test fun anEarlierTryOfTheSameContent() = check(Left.NOTHING, Left.PREFIX, Left.WHOLE)
    @Test fun anAssetReplacedUnderTheSameName() = check(Left.OTHER_PREFIX)

    private fun check(vararg lefts: Left) = runBlocking<Unit> {
        val dir = RuntimeEnvironment.getApplication().cacheDir
        val url = "http://127.0.0.1:${server.address.port}/f.apk"
        checkAll(Props.config(500), cases.filter { it.left in lefts }) { c ->
            val out = File(dir, "p.apk"); val part = File(dir, "p.apk.part"); val tag = File(dir, "p.apk.url")
            out.delete(); part.delete(); tag.delete()
            // An earlier try of the same URL, by the real code (whatever it records), cut short
            val first = if (c.left == Left.OTHER_PREFIX) c.old else c.now
            body = first; etag = "\"b\""; ranges = true; cutAt = if (c.left == Left.NOTHING) 0 else (c.cut % first.size).toLong()
            try { Download.fetch(RuntimeEnvironment.getApplication(), url, out, first.size.toLong()) {} } catch (_: Download.Failure) {}
            // What it left: a prefix, or the whole file (cut by the time limit or a process death just before the rename)
            when (c.left) {
                Left.WHOLE -> { out.delete(); part.writeBytes(c.now) }
                Left.NOTHING -> part.delete()
                else -> {}
            }
            // Now: the content at that URL (another one under the same name when the asset was replaced)
            body = c.now; ranges = c.ranges; cutAt = Long.MAX_VALUE
            etag = if (!c.tagged) null else if (c.left == Left.OTHER_PREFIX) "\"b2\"" else "\"b\""
            val failed = try { Download.fetch(RuntimeEnvironment.getApplication(), url, out, c.now.size.toLong()) {}; null } catch (e: Download.Failure) { e }
            if (failed == null) assertArrayEquals("$c: the server's bytes", c.now, out.readBytes())
            else assertFalse("$c: failed (${failed.reason}) but the .part is kept", part.exists())
        }
    }
}
