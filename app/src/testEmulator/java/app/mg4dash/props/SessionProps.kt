package app.mg4dash.props

import app.mg4dash.system.AirlinkUpdater
import app.mg4dash.system.RadioDashUpdater
import app.mg4dash.system.Updater
import io.kotest.property.Arb
import io.kotest.property.arbitrary.element
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** E5: an install session is committed or abandoned, whatever fails while it is filled. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SessionProps {
    private val c = RuntimeEnvironment.getApplication()
    enum class Who { DASH, RADIO, LINK }
    enum class Fault { FILE_GONE, NOT_A_FILE }

    @Test fun noSessionLeftBehind() = runBlocking<Unit> {
        val pi = c.packageManager.packageInstaller
        checkAll(Props.config(300), Arb.element(Who.entries), Arb.element(Fault.entries)) { who, fault ->
            val apk = File(c.cacheDir, "x.apk").also { it.deleteRecursively(); if (fault == Fault.NOT_A_FILE) it.mkdirs() }
            try {
                when (who) {
                    Who.DASH -> Updater.install(c, apk)
                    Who.RADIO -> RadioDashUpdater.install(c, apk, "1.0")
                    Who.LINK -> AirlinkUpdater.install(c, apk, "1.0")
                }
            } catch (_: Exception) {}
            val left = pi.mySessions.filter { it.isActive || !it.isSealed }
            pi.mySessions.forEach { runCatching { pi.abandonSession(it.sessionId) } }
            assertTrue("$who, $fault: ${left.size} session(s) left open", left.isEmpty())
        }
    }
}
