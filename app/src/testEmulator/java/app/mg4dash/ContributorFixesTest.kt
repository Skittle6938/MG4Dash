package app.mg4dash

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarWindows
import app.mg4dash.car.CarWindows.Win
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.TowingMode
import app.mg4dash.cards.lyricsSizeStep
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.energy.EnergyMonitor.TripStep
import app.mg4dash.system.DataUsage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** The fixes of the contributors' pull requests 225 to 228, and the follow-ups made on them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ContributorFixesTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private fun run(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    @After fun realCar() {
        CarWindows.testWorker = null; CarWindows.testSend = null; CarWindows.testDriver = null
        TowingMode.setForTest(null)
        ChargeLog.setForTest(null, emptyList())
    }

    /** #226 follow-up: the towing byte (255 on SWI68 R46) is not kept on LEGACY, the tile stays offered there. */
    @Test fun towingNotDetectedOnLegacy() {
        assertFalse(CarBridge.towingDetected(legacy = true))
        assertTrue(CarBridge.towingDetected(legacy = false))
        TowingMode.setForTest(null); TowingMode.legacyForTest = true
        assertTrue("nothing kept on LEGACY: offered", TowingMode.offered())
    }

    /** #225 follow-up: one pedal with the CPM write refused, the three fallbacks all go. */
    @Test fun onePedalFallbacksAllGo() {
        val calls = mutableListOf<String>()
        fun w(name: String, ok: Boolean) = { calls += name; ok }
        assertTrue(DriveSettings.onePedalRegen(w("cpm", false), w("binder one pedal", true), w("cpm regen", false), w("binder regen", false)))
        assertEquals(listOf("cpm", "binder one pedal", "cpm regen", "binder regen"), calls)
        calls.clear()
        assertFalse(DriveSettings.onePedalRegen(w("cpm", false), w("binder one pedal", false), w("cpm regen", false), w("binder regen", false)))
        assertEquals(4, calls.size)
        calls.clear()
        assertTrue("CPM done: nothing else", DriveSettings.onePedalRegen(w("cpm", true), w("b", true), w("c", true), w("d", true)))
        assertEquals(listOf("cpm"), calls)
    }

    /** #225: stop during the closing of "close then open": the window is not opened afterwards. */
    @Test fun stopDuringCloseThenOpenOpensNothing() {
        CarWindows.init(ctx); CarWindows.reset(position = null)
        CarWindows.testWorker = Handler(Looper.getMainLooper())
        val sent = mutableListOf<Pair<Win, Int>>()
        CarWindows.testSend = { w, v -> sent += w to v; true }
        CarWindows.testDriver = { null }
        app.mg4dash.system.Prefs(ctx).raw.edit().clear().commit()
        CarWindows.moveTo(listOf(.5f, .5f, .5f, .5f), "test")
        run(1_000)
        assertTrue("closing first", sent.any { it.first == Win.REAR_LEFT && it.second == CarWindows.UP })
        CarWindows.stopAll("test"); run(10)
        val n = sent.size
        run(20_000)
        val after = sent.drop(n)
        assertTrue("nothing opened after the stop: $after", after.none { it.second == CarWindows.DOWN || it.second == CarWindows.AUTO_DOWN })
    }

    /** #225: odometer unreadable past the wait: one trip opened, its start set at the first reading, never a second. */
    @Test fun unreadableOdometerOpensOneTrip() {
        var started = false; var startKm = -1; var trips = 0
        fun pass(km: Int?) {
            when (EnergyMonitor.tripStep(started, slept = false, waitKm = false, resumable = false, km = km, startKm = startKm)) {
                TripStep.NEW -> { started = true; trips++; startKm = km ?: -1 }
                TripStep.START_KM -> startKm = km!!
                else -> {}
            }
        }
        repeat(70) { pass(null) }
        assertEquals(1, trips); assertEquals(-1, startKm)
        pass(12_000)
        assertEquals(1, trips); assertEquals(12_000, startKm)
        repeat(10) { pass(12_001) }
        assertEquals(1, trips); assertEquals(12_000, startKm)
        // A long pause still opens a new one
        assertEquals(TripStep.NEW, EnergyMonitor.tripStep(true, slept = true, waitKm = false, resumable = false, km = 12_050, startKm = 12_000))
    }

    /** #226: normal end of the set point limits test with the climate switched off: nothing sent again. */
    @Test fun probeNormalEndSendsNothing() {
        val tested = listOf(20f, 15.5f, 20f, 31.5f)
        assertFalse("set point back to the driver's: kept as is", CarBridge.putBackAfterProbe(20f, 20f, tested, driverTemp = false))
        assertFalse("SWI69 rounding", CarBridge.putBackAfterProbe(20.5f, 20f, tested, driverTemp = false))
        assertTrue("stopped on a test value: put back", CarBridge.putBackAfterProbe(15.5f, 20f, tested, driverTemp = false))
        assertFalse("unread", CarBridge.putBackAfterProbe(null, 20f, tested, driverTemp = false))
    }

    /** #228: a reset on the 3rd keeps the days of the month before. */
    @Test fun resetOnThe3rdKeepsTheMonthBefore() {
        fun day(m: Int, d: Int, h: Int = 0) = Calendar.getInstance().apply { clear(); set(2026, m, d, h, 0) }
        val reset = day(Calendar.DECEMBER, 3, 10).timeInMillis
        for (d in listOf(day(Calendar.NOVEMBER, 29), day(Calendar.NOVEMBER, 30)))
            assertEquals("November untouched", d.timeInMillis, DataUsage.readFrom(d, reset))
        assertEquals("before the reset, same month: from the reset", reset, DataUsage.readFrom(day(Calendar.DECEMBER, 2), reset))
        assertEquals(reset, DataUsage.readFrom(day(Calendar.DECEMBER, 3), reset))
        val d4 = day(Calendar.DECEMBER, 4)
        assertEquals(d4.timeInMillis, DataUsage.readFrom(d4, reset))
        assertEquals("no reset", d4.timeInMillis, DataUsage.readFrom(d4, 0L))
    }

    /** #227: an empty filter, then a swipe on the deck: no crash. */
    @Test fun emptyFilterThenSwipe() {
        app.mg4dash.system.Prefs(ctx).raw.edit().putBoolean("tutorial_shortcuts_seen", true).commit()
        ChargeLog.setForTest(null, ChargeSamples.history().filter { it.kind != app.mg4dash.energy.ChargeKind.V2L })
        val a = Robolectric.buildActivity(app.mg4dash.pages.ChargeHistoryActivity::class.java).setup().visible().get()
        run(1_000)
        val v2l = a.getString(R.string.chg_f_v2l)
        all(a.window.decorView).first { (it as? TextView)?.text?.toString() == v2l }.performClick()
        run(1_000)
        val deck = all(a.window.decorView).first { it.javaClass.simpleName == "Deck" }
        val t = SystemClock.uptimeMillis()
        for ((action, x) in listOf(MotionEvent.ACTION_DOWN to 600f, MotionEvent.ACTION_MOVE to 400f, MotionEvent.ACTION_MOVE to 200f, MotionEvent.ACTION_UP to 200f))
            deck.dispatchTouchEvent(MotionEvent.obtain(t, t + 50, action, x, 200f, 0))
        run(1_000)
        assertFalse(a.isFinishing)
    }

    /** #225: the lyrics size slider shows the size set, 105 % included. */
    @Test fun lyricsSliderSteps() {
        assertEquals(4, lyricsSizeStep(.90f))
        assertEquals(7, lyricsSizeStep(1.05f))
        assertEquals(12, lyricsSizeStep(1.30f))
        assertEquals(0, lyricsSizeStep(.70f)); assertEquals(14, lyricsSizeStep(1.40f))
    }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
}
