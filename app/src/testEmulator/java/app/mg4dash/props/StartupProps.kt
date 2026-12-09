package app.mg4dash.props

import app.mg4dash.media.MediaHub
import app.mg4dash.media.StartupSequence
import app.mg4dash.media.StartupSequence.Action
import app.mg4dash.media.StartupSequence.Input
import app.mg4dash.media.StartupSequence.Mode
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.orNull
import io.kotest.property.arbitrary.shuffle
import io.kotest.property.arbitrary.subsequence
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import app.mg4dash.system.Prefs
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** C1, C2, C7: the startup sequence and the source choices. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StartupProps {
    private val radio = "com.saicmotor.radio"; private val bt = "com.android.bluetooth"; private val usb = "com.saicmotor.media"
    private val aa = "com.allgo.remoteui.mediabrowserservice"; private val app = "com.spotify.music"
    private val car = setOf(radio, bt, usb)
    private val all = listOf(radio, bt, usb, aa, app)

    internal data class Start(val mode: Mode, val play: Boolean, val firstAt: Long, val driverAt: Long, val sound: Boolean, val soundLen: Long,
                     val avail: List<String>, val carSource: String?, val playing: Boolean)

    internal val starts = Arb.bind(
        Arb.choice(Arb.shuffle(all).map { Mode.Auto(it) as Mode }, Arb.element(all).map { Mode.Fixed(it) as Mode }, Arb.constant(Mode.Car as Mode)),
        Arb.boolean(), Arb.long(0, 5_000), Arb.long(0, 60_000), Arb.boolean(), Arb.long(0, 40_000),
        Arb.subsequence(all), Arb.element(all).orNull(0.2), Arb.boolean(),
    ) { m, p, first, driver, s, len, av, cs, pl -> Start(m, p, first, driver, s, len, av, cs, pl) }

    /**
     * C1: the driver's action (MediaHub's userAt, relative to the sequence's arming) at any time from 0, the first
     * step at any time after the arming: the sequence ends at the first step that sees it, and from it on sends
     * neither a switch nor a play.
     */
    @Test fun theDriversActionEndsTheSequence() = runBlocking<Unit> {
        checkAll(Props.config(), starts) { s ->
            val seq = StartupSequence(s.mode, s.play, radio)
            var t = s.firstAt
            while (t <= 120_000 && !seq.done) {
                val seen = if (t >= s.driverAt) s.driverAt else null
                val a = seq.step(Input(t, soundExpected = s.sound, soundBusy = s.sound && t < s.soundLen,
                    soundEndAt = if (s.sound && t >= s.soundLen) s.soundLen else null, available = s.avail, carSource = s.carSource,
                    playing = s.playing, userAt = seen))
                if (seen != null) {
                    assertTrue("$s at $t: ${a}", a.none { it is Action.Switch || it is Action.Play })
                    assertTrue("$s at $t: the driver's action seen, the sequence goes on (${seq.phase})", seq.done)
                }
                t += 1_000
            }
        }
    }

    /**
     * C2: a lost source is only ever replaced by one MG4Dash can make the car's source: radio, Bluetooth, USB, or
     * wired Android Auto (its play key gives it the sound, autoSwitch), never CarPlay nor an app of the history.
     */
    @Test fun aReplacementIsACarSource() = runBlocking<Unit> {
        checkAll(Props.config(), Arb.shuffle(all), Arb.element(all), Arb.subsequence(all), Arb.boolean()) { order, cur, avail, carPlay ->
            val r = MediaHub.replacement(order, cur, avail, carPlay)
            assertTrue("replacement($order, $cur, $avail, carPlay $carPlay) = $r", r == null || r in car || r == aa && !carPlay)
        }
    }

    /** C7: the start source setting, whatever was restored from a profile or a backup, gives a source order. */
    @Test fun anyStartSourceGivesAnOrder() = runBlocking<Unit> {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        val f = MediaHub::class.java.getDeclaredMethod("fallbackOrder", Int::class.javaPrimitiveType, Prefs::class.java).apply { isAccessible = true }
        checkAll(Props.config(), Arb.int()) { i ->
            val order = try { f.invoke(MediaHub, i, prefs) as List<*> } catch (e: java.lang.reflect.InvocationTargetException) { throw AssertionError("start source $i: ${e.cause}") }
            assertTrue("start source $i: $order", order.isNotEmpty())
        }
    }
}
