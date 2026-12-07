package app.mg4dash

import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.system.ProfileAtReady
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Themes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

/**
 * #193 review: a car read given up on after its bound (null) means "unknown": every caller keeps what it had and
 * does nothing on it. Never a theme switch, a bar jumping side, a profile skipped or a button vanishing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UnansweredKeepsValueTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private var saved = 0L

    @Before fun short() { saved = CarProps.mainWaitMs; CarProps.mainWaitMs = 50; Themes.resetNight() }

    @After fun reset() {
        CarProps.testGate?.countDown()
        CarProps.testStalled = emptySet(); CarProps.testGate = null
        CarProps.mainWaitMs = saved
        val end = System.currentTimeMillis() + 5_000
        while (listOf(Themes.SIDE_LIGHTS, Themes.DAY_NIGHT, 0x2140f412).any { CarProps.stuckOn(it) } && System.currentTimeMillis() < end) Thread.sleep(10)
        Themes.resetNight()
    }

    private fun stall(vararg ids: Int) { CarProps.testGate = CountDownLatch(1); CarProps.testStalled = ids.toSet() }

    @Test fun theAutomaticThemeKeepsTheCurrentLook() {
        Prefs(ctx).nightBySun = false
        // Night read: side lights on
        CarProps.setIntArea(Themes.SIDE_LIGHTS, 0, 3, "test")
        assertTrue(Themes.isNight(ctx))
        // The car service stops answering: still night, no switch to the light look
        stall(Themes.SIDE_LIGHTS)
        assertNull(Themes.rawNight(ctx))
        repeat(3) { assertTrue("unknown: the look kept", Themes.isNight(ctx)) }
        // The lights' own read answers "off" but the day / night one does not: still unknown
        CarProps.testGate?.countDown(); CarProps.testStalled = emptySet()
        val end = System.currentTimeMillis() + 5_000
        while (CarProps.stuckOn(Themes.SIDE_LIGHTS) && System.currentTimeMillis() < end) Thread.sleep(10)
        CarProps.setIntArea(Themes.SIDE_LIGHTS, 0, 0, "test")
        stall(Themes.DAY_NIGHT)
        assertNull(Themes.rawNight(ctx))
        assertTrue(Themes.isNight(ctx))
    }

    @Test fun theVerticalBarKeepsItsLastSide() {
        val p = Prefs(ctx)
        p.barSide = 0
        p.raw.edit().putBoolean("rhd_cached", true).commit()
        // The driving side unreadable (no answer, or none yet): the last side read, a right-hand drive kept right
        assertTrue(app.mg4dash.ui.Dock.rightSide(ctx))
    }

    @Test fun theChargeButtonKeepsItsLastState() {
        // Seen once: the property answers on this car
        val keep = CarBridge.chargeProperty()
        stall(0x2140f412)
        assertEquals("no answer in time: the last state kept", keep, CarBridge.chargeProperty())
        assertTrue(CarProps.unanswered(0x2140f412))
    }

    @Test fun readyUnknownSkipsNothingAndIsAskedAgain() {
        val w = ProfileAtReady.Watch()
        assertEquals(ProfileAtReady.Decision.NONE, w.step(false, null, 0))
        // Unknown: nothing decided, nothing forgotten
        assertEquals(ProfileAtReady.Decision.NONE, w.step(null, null, 1_000))
        assertEquals(ProfileAtReady.Decision.NONE, w.step(null, null, 2_000))
        // Asked again: READY now, the first since the start, the profile sent
        assertEquals(ProfileAtReady.Decision.FIRST_READY, w.step(true, null, 3_000))
        // The climate cycle: an unknown READY is no end of the trip
        assertFalse(app.mg4dash.climate.AcCycle.endsWithTrip(true, null, false))
    }

    @Test fun theGearAndReadyAreReadOffTheMainThread() {
        // Their every reader runs on a worker: there a read waits for its answer, never a null for a timeout
        fun src(path: String) = listOf(java.io.File("src/main/java/app/mg4dash/$path"), java.io.File("app/src/main/java/app/mg4dash/$path"))
            .first { it.exists() }.readText()
        assertTrue(src("cards/CarCard.kt").contains("withContext(Dispatchers.IO) { if (BuildConfig.MOCK) VehicleActivity.MOCK_GEAR else try { app.mg4dash.car.ReadyState.gearRaw()"))
        assertTrue(src("system/ProfileAtReady.kt").contains("HandlerThread(\"profile-ready\")"))
        assertTrue(src("chrono/ChronoEngine.kt").contains("CoroutineScope(SupervisorJob() + Dispatchers.Default)"))
        // A gear unknown never cancels a run
        assertTrue(src("chrono/ChronoEngine.kt").contains("if (gear0 != null && gear != null && gear != gear0)"))
        // And on the main thread they are bounded: unknown, as a property
        CarProps.mainWaitMs = 50
        val gate = CountDownLatch(1)
        assertNull(CarProps.bounded(app.mg4dash.car.ReadyState.GEAR_READ) { gate.await(); 1 })
        assertTrue(CarProps.unanswered(app.mg4dash.car.ReadyState.GEAR_READ))
        gate.countDown()
    }

    @Test fun readThreadsAreFewNamedDaemons() {
        CarProps.mainWaitMs = 50
        val gate = CountDownLatch(1)
        for (id in 1000..1010) CarProps.bounded(id) { gate.await(); 1 }
        repeat(200) { CarProps.bounded(2000 + it) { it } }
        val threads = Thread.getAllStackTraces().keys.filter { it.name == "car-read" }
        assertTrue("at most ${CarProps.MAX_THREADS}: ${threads.size}", threads.size <= CarProps.MAX_THREADS)
        assertTrue(threads.all { it.isDaemon })
        assertTrue(CarProps.readThreads() <= CarProps.MAX_THREADS)
        gate.countDown()
        val end = System.currentTimeMillis() + 5_000
        while ((1000..1010).any { CarProps.stuckOn(it) } && System.currentTimeMillis() < end) Thread.sleep(10)
        assertTrue((1000..1010).none { CarProps.stuckOn(it) })
    }
}
