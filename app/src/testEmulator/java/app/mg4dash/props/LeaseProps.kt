package app.mg4dash.props

import android.content.pm.PackageInfo
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.AirlinkUpdater
import app.mg4dash.system.Download
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** E4: MG4Link's "one at a time" flag is given back whatever moment Settings goes away (Back, day/night recreation). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class LeaseProps {
    private val c = RuntimeEnvironment.getApplication()
    private val networks = Download.networks
    @After fun restore() { Download.networks = networks; AirlinkUpdater.end() }

    private fun views(v: View): Sequence<View> = sequenceOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).asSequence().flatMap { views(g.getChildAt(it)) } } ?: emptySequence())

    @Test fun theFlagIsGivenBack() = runBlocking<Unit> {
        shadowOf(c.packageManager).installPackage(PackageInfo().apply { packageName = AirlinkUpdater.PKG; versionName = "2.3.0"; longVersionCode = 1_000_000L })
        checkAll(Props.config(30), Arb.boolean()) { answerBeforeLeaving ->
            val asked = CountDownLatch(1); val answer = CountDownLatch(1)
            // The check blocks on its first network list until told to go on (then finds no network: a failed check)
            Download.networks = { asked.countDown(); answer.await(10, TimeUnit.SECONDS); emptyList() }
            val ctl = Robolectric.buildActivity(SettingsActivity::class.java).setup()
            val root = ctl.get().window.decorView
            val line = views(root).first { it is TextView && it.text?.toString() == AirlinkUpdater.NAME }.parent.parent as ViewGroup
            views(line).filterIsInstance<Button>().first().performClick()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            check(asked.await(10, TimeUnit.SECONDS)) { "the check did not start: " + views(line).filterIsInstance<TextView>().joinToString { it.text } }
            if (answerBeforeLeaving) { answer.countDown(); Thread.sleep(200); shadowOf(android.os.Looper.getMainLooper()).idle() }
            ctl.pause().stop().destroy()
            answer.countDown(); Thread.sleep(200); shadowOf(android.os.Looper.getMainLooper()).idle()
            val stuck = AirlinkUpdater.running
            AirlinkUpdater.end()
            assertFalse("Settings left ${if (answerBeforeLeaving) "after" else "during"} the check: MG4Link stays busy", stuck)
        }
    }
}
