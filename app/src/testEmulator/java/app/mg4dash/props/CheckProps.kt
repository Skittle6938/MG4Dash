package app.mg4dash.props

import app.mg4dash.system.Download
import app.mg4dash.system.Updater
import com.sun.net.httpserver.HttpServer
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** E7: a refusal that holds for every network (4xx) is asked once, not once per network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CheckProps {
    private lateinit var server: HttpServer
    private val hits = ConcurrentHashMap<String, AtomicInteger>()
    @Volatile private var code = 404
    private val networks = Download.networks
    private val host = Updater.pageHost

    @Before fun up() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { x ->
            hits.getOrPut(x.requestURI.path) { AtomicInteger() }.incrementAndGet()
            x.sendResponseHeaders(code, -1); x.close()
        }
        server.start()
        Updater.pageHost = "http://127.0.0.1:${server.address.port}"
    }
    @After fun down() { server.stop(0); Download.networks = networks; Updater.pageHost = host }

    @Test fun aRefusalIsAskedOnce() = runBlocking<Unit> {
        checkAll(Props.config(200), Arb.element(400, 401, 403, 404, 410, 451), Arb.int(1, 3), Arb.boolean()) { status, nets, beta ->
            code = status; hits.clear()
            Download.networks = { List(nets) { Download.Pick(null, "net $it", true) } }
            val api = "http://127.0.0.1:${server.address.port}/repos/o/r${System.nanoTime()}/releases?per_page=10"
            try { Updater.latest(beta, api) } catch (_: Exception) {}
            val most = hits.maxOfOrNull { it.value.get() } ?: 0
            assertTrue("HTTP $status over $nets network(s): asked $most times (${hits.mapValues { it.value.get() }})", most <= 1)
        }
    }
}
