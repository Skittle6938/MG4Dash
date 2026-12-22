package app.mg4dash

import android.os.Handler
import android.os.Looper
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarWindows
import app.mg4dash.car.CarWindows.Win
import app.mg4dash.car.WindowAutoClose
import app.mg4dash.showroom.OpeningsColumn
import app.mg4dash.showroom.WindowGlass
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Windows on a fake car (28/11): the commands sent to each window and when, the doors' lock, the settings, the
 * drawing's rules and the words, and the new strings in every language.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class WindowsCarTest {
    private val sent = mutableListOf<Triple<Long, Win, Int>>()
    private var t0 = 0L
    private var driver: Float? = 0f
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Before fun fakeCar() {
        CarWindows.init(ctx)
        CarWindows.reset()
        CarWindows.testWorker = Handler(Looper.getMainLooper())
        t0 = android.os.SystemClock.elapsedRealtime()
        CarWindows.testSend = { w, v -> sent += Triple(android.os.SystemClock.elapsedRealtime() - t0, w, v); true }
        CarWindows.testDriver = { driver }
        app.mg4dash.system.Prefs(ctx).raw.edit().clear().commit()
    }

    @After fun realCar() { CarWindows.testWorker = null; CarWindows.testSend = null; CarWindows.testDriver = null }

    private fun run(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun to(w: Win) = sent.filter { it.second == w }

    @Test fun closeAllHoldsUpOnEveryWindow() {
        driver = .6f
        var done: Boolean? = null
        CarWindows.all(open = false, origin = "test") { done = it }
        run(8_000)
        for (w in listOf(Win.FRONT_RIGHT, Win.REAR_LEFT, Win.REAR_RIGHT)) {
            val cmds = to(w)
            assertEquals("ends with stop", CarWindows.STOP, cmds.last().third)
            val ups = cmds.dropLast(1)
            assertTrue(ups.all { it.third == CarWindows.UP })
            // Every 120 ms for the 5 s course: about 42 commands
            assertTrue("${ups.size} commands", ups.size in 40..44)
            ups.zipWithNext().forEach { (a, b) -> assertEquals(CarWindows.REPEAT_MS, b.first - a.first) }
            assertTrue(cmds.last().first >= CarWindows.COURSE_DEFAULT_MS)
        }
        // The driver's window too is held, never sent the auto move that "stop" cannot end (28/11)
        val fl = to(Win.FRONT_LEFT).map { it.third }
        assertFalse(fl.contains(CarWindows.AUTO_UP)); assertEquals(CarWindows.STOP, fl.last())
        assertTrue(fl.dropLast(1).all { it == CarWindows.UP })
        assertEquals(true, done)
    }

    /** #253: the log the user exports says who asked, and for each window the commands sent and refused. */
    @Test fun movesInTheExportedLog() {
        CarWindows.testDriver = { .5f }
        CarWindows.testSend = { w, _ -> w != Win.REAR_LEFT }   // refused by the car
        CarWindows.all(open = false, origin = "log test"); run(8_000)
        val log = app.mg4dash.system.Log.snapshot()   // newest first
        assertTrue("who asked", log.any { it.endsWith("I/Windows  close all (log test)") })
        val moves = log.takeWhile { !it.endsWith("close all (log test)") }
        for (w in Win.entries) {
            val line = moves.single { "I/Windows  ${w.name}: up " in it }
            assertTrue(line, if (w == Win.REAR_LEFT) " 0 sent, " in line && !line.endsWith(" 0 refused") else line.endsWith(" 0 refused"))
        }
    }

    /** The driver's window ends when its sensor reads the stop, before the course time. */
    @Test fun driverEndsAtItsSensorStop() {
        var reads = 0
        CarWindows.testDriver = { if (reads++ < 10) .5f else .0f }
        CarWindows.all(open = false, origin = "test"); run(8_000)
        val fl = to(Win.FRONT_LEFT)
        assertEquals(CarWindows.STOP, fl.last().third)
        assertTrue("ended at ${fl.last().first} ms", fl.last().first < 2_000)
    }

    @Test fun openAllHoldsDownOnEveryWindow() {
        CarWindows.testDriver = { .5f }
        CarWindows.all(open = true, origin = "test")
        run(8_000)
        Win.entries.forEach { w -> assertTrue(w.name, to(w).dropLast(1).all { it.third == CarWindows.DOWN }) }
        assertFalse(sent.any { it.third == CarWindows.AUTO_DOWN })
        val p = CarWindows.positions()
        listOf(1, 2, 3).forEach { assertEquals(1f, p[it]!!, 0f) }
    }

    /** Stop during a move: the driver's window is stopped too (28/11, it went on to its stop with the auto move). */
    @Test fun stopStopsTheDriverToo() {
        CarWindows.testDriver = { .5f }
        CarWindows.all(open = true, origin = "test"); run(1_000)
        CarWindows.stopAll("test"); run(10)
        val n = to(Win.FRONT_LEFT).size
        assertEquals(CarWindows.STOP, to(Win.FRONT_LEFT).last().third)
        run(8_000)
        assertEquals("nothing more to the driver's window", n, to(Win.FRONT_LEFT).size)
    }

    /** The windows toggle as wide as the padlock button above it, both centred in the column (28/11). */
    @Test fun toggleAsWideAsThePadlock() {
        assertEquals(72.5f, OpeningsColumn.BUTTON_DP, .01f)
        assertTrue(OpeningsColumn.BUTTON_DP < OpeningsColumn.WIDTH_DP)
    }

    @Test fun padlockFollowsTheDoors() {
        assertTrue(OpeningsColumn.padlockOpen(false))
        assertFalse(OpeningsColumn.padlockOpen(true)); assertFalse(OpeningsColumn.padlockOpen(null))
    }

    @Test fun atStopReadsTheSensor() {
        assertTrue(CarWindows.atStop(0f, open = false)); assertFalse(CarWindows.atStop(.3f, open = false))
        assertTrue(CarWindows.atStop(1f, open = true)); assertFalse(CarWindows.atStop(null, open = true))
    }

    /** Stop (28/11): every move ends at once, "stop" to all four, positions where the windows really are. */
    @Test fun stopDuringOpenAll() {
        var reads = 0
        CarWindows.testDriver = { if (reads++ == 0) .2f else .5f }
        var done: Boolean? = null
        CarWindows.all(open = true, origin = "test") { done = it }
        run(2_000)
        assertTrue(CarWindows.moving)
        val before = sent.size
        CarWindows.stopAll("test"); run(10)
        assertFalse(CarWindows.moving)
        val after = sent.drop(before)
        Win.entries.forEach { w -> assertTrue(w.name, after.any { it.second == w && it.third == CarWindows.STOP }) }
        // Nothing more once stopped
        val n = sent.size; run(8_000); assertEquals(n, sent.size)
        assertEquals(false, done)
        // About 2 s of the 5 s course: the windows without a sensor near 40 %
        val p = CarWindows.positions()
        listOf(1, 2, 3).forEach { assertEquals(.4f, p[it]!!, .03f) }
    }

    @Test fun stopDuringCloseAllFromOpen() {
        CarWindows.all(open = true, origin = "test"); run(8_000)
        CarWindows.testDriver = { .9f }
        CarWindows.all(open = false, origin = "test"); run(1_000)
        CarWindows.stopAll("test"); run(10)
        val p = CarWindows.positions()
        listOf(1, 2, 3).forEach { assertEquals(.8f, p[it]!!, .03f) }
        val n = sent.size; run(8_000); assertEquals(n, sent.size)
    }

    @Test fun stopWithNothingMovingStillSendsStop() {
        CarWindows.stopAll("test"); run(10)
        assertEquals(Win.entries.toSet(), sent.filter { it.third == CarWindows.STOP }.map { it.second }.toSet())
        assertFalse(CarWindows.moving)
    }

    /** The arrows (30/11, #156): one way set by 0.1 s, the other kept, within the bounds. */
    @Test fun aWindowsTimeSetByHand() {
        val w = CarWindows.Win.REAR_LEFT
        CarWindows.setTime(ctx, w, open = true, ms = 4_300)
        assertEquals(4_300L to 5_000L, CarWindows.calibration(w, ctx))
        CarWindows.setTime(ctx, w, open = false, ms = 5_400)
        assertEquals(4_300L to 5_400L, CarWindows.calibration(w, ctx))
        CarWindows.setTime(ctx, w, open = true, ms = 500); assertEquals(CarWindows.CAL_MIN_MS, CarWindows.courseFor(w, true, ctx))
        // A calibration stored to the nearest 0.1 s (4.19 s + 0.5 s → 4.7 s), what the arrows show
        CarWindows.setCalibration(ctx, w, 4_190, 4_640)
        assertEquals(4_700L to 5_100L, CarWindows.calibration(w, ctx))
        assertEquals(4_700L, CarWindows.courseFor(w, true, ctx)); assertEquals(5_100L, CarWindows.courseFor(w, false, ctx))
        CarWindows.setTime(ctx, w, open = false, ms = 60_000); assertEquals(CarWindows.CAL_MAX_MS, CarWindows.courseFor(w, false, ctx))
    }

    /** The common time of the versions before: copied into the windows without their own, then removed; 5 s: nothing. */
    @Test fun theOldCommonTimeMovesToTheWindows() {
        val sp = app.mg4dash.system.Prefs(ctx).raw
        CarWindows.setCalibration(ctx, CarWindows.Win.REAR_RIGHT, 3_000, 3_500)
        sp.edit().putLong("win_course_ms", 7_500).commit()
        CarWindows.migrateCommonCourse(ctx)
        assertEquals(7_500L to 7_500L, CarWindows.calibration(CarWindows.Win.FRONT_RIGHT, ctx))
        assertEquals(7_500L to 7_500L, CarWindows.calibration(CarWindows.Win.REAR_LEFT, ctx))
        assertEquals("its own kept", 3_500L to 4_000L, CarWindows.calibration(CarWindows.Win.REAR_RIGHT, ctx))
        assertNull(CarWindows.calibration(CarWindows.Win.FRONT_LEFT, ctx))
        assertFalse(sp.contains("win_course_ms"))
        CarWindows.clearCalibrations(ctx)
        sp.edit().putLong("win_course_ms", 5_000).commit()
        CarWindows.migrateCommonCourse(ctx)
        assertNull(CarWindows.calibration(CarWindows.Win.REAR_LEFT, ctx)); assertFalse(sp.contains("win_course_ms"))
    }

    /** SWI69 and SWI133 / SWI68 R71 move the windows; SWI68 R46 has no windows API and hides them. */
    @Test fun backendByFirmware() {
        val G = app.mg4dash.system.Firmware.Gen.SWI68
        assertFalse(CarWindows.noWindowsApi(app.mg4dash.system.Firmware.Gen.SWI69, "SWI69-29958-1100R45", false))
        assertFalse(CarWindows.noWindowsApi(app.mg4dash.system.Firmware.Gen.SWI133, "SWI133-1-1100R10", false))
        assertFalse(CarWindows.noWindowsApi(G, "SWI68-1-1100R71", true))
        assertTrue(CarWindows.noWindowsApi(G, "SWI68-1-1100R46", false))
        assertFalse("no revision: not hidden", CarWindows.noWindowsApi(G, "SWI68", false))
    }

    @Test fun doorsLock() {
        (1..4).forEach { assertEquals(true, CarBridge.lockedFrom(it)) }
        assertEquals(false, CarBridge.lockedFrom(0))
        assertNull(CarBridge.lockedFrom(null)); assertNull(CarBridge.lockedFrom(7))
        assertEquals(1, CarBridge.lockValue(true)); assertEquals(2, CarBridge.lockValue(false))
    }

    @Test fun settingsDefaultsAndBounds() {
        val s = WindowAutoClose.settings(ctx)
        assertFalse("off by default", s.enabled)
        assertEquals(20, s.speedKmh); assertEquals(5, s.timeMin); assertEquals(5, s.delayS)
        assertTrue(s.speedOn && s.timeOn && s.beep); assertFalse(s.both)
        assertEquals(5_000L, CarWindows.courseMs())
        WindowAutoClose.save(ctx, s.copy(speedKmh = 200, timeMin = 99, delayS = 99))
        val b = WindowAutoClose.settings(ctx)
        assertEquals(50, b.speedKmh); assertEquals(15, b.timeMin); assertEquals(30, b.delayS)
        // The beep's volume: 80 % by default, 10 to 100 %
        assertEquals(80, s.beepVolume)
        WindowAutoClose.save(ctx, s.copy(beepVolume = 0)); assertEquals(10, WindowAutoClose.settings(ctx).beepVolume)
        WindowAutoClose.save(ctx, s.copy(beepVolume = 250)); assertEquals(100, WindowAutoClose.settings(ctx).beepVolume)
        WindowAutoClose.save(ctx, s.copy(beepVolume = 45)); assertEquals(45, WindowAutoClose.settings(ctx).beepVolume)
        assertEquals(false, s.arming().requireBoth)
        assertEquals(true, s.copy(both = true).arming().requireBoth)
        assertNull(s.copy(speedOn = false).arming().speedKmh)
        assertNull(s.copy(timeOn = false).arming().afterMs)
    }

    /** The doors are never locked after the close (28/11: the car locks with the key inside). */
    @Test fun closeNeverLocks() {
        WindowAutoClose.save(ctx, WindowAutoClose.settings(ctx))
        WindowAutoClose.close(ctx); run(8_000)
        // Only window commands went out: no lock value, no other property
        assertTrue(sent.all { it.third in listOf(CarWindows.STOP, CarWindows.UP) })
        assertEquals(WindowAutoClose.Result.DONE, WindowAutoClose.last(ctx)?.first)
        assertFalse(sent.isEmpty())
    }

    /**
     * 28/11 crash: one window fully open (its picture the oldest in the cache), another still moving: each new picture
     * pushed the open one out and recycled it right before it was drawn. Every step of a whole opening, both views.
     */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun aWindowAtItsStopWhileAnotherMovesNeverDrawsARecycledPicture() {
        val glass = WindowGlass(ctx)
        val bmp = android.graphics.Bitmap.createBitmap(1600, 720, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        for (q in listOf(true, false)) {
            val (w, h) = if (q) 1600 to 720 else 1840 to 680
            val box = android.graphics.RectF(0f, 0f, 1600f, 1600f * h / w)
            for (step in 0..100) {
                val rear = step / 100f
                val layer = canvas.saveLayer(null, null)
                canvas.drawColor(android.graphics.Color.BLUE)
                glass.cut(canvas, box, w, q, 1f, rear)
                canvas.restoreToCount(layer)
                glass.draw(canvas, box, w, h, q, 1f, rear)
                // And the other way round: the rear one open, the front one moving
                glass.draw(canvas, box, w, h, q, rear, 1f)
            }
        }
    }

    /** Closed windows: nothing drawn on the car, whatever its place on the stage (the car's own picture shows). */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun closedWindowsDrawNothing() {
        val glass = WindowGlass(ctx)
        for (q in listOf(true, false)) for (shift in listOf(0f, -30f, -55f)) {
            val (w, h) = if (q) 1600 to 720 else 1840 to 680
            val bmp = android.graphics.Bitmap.createBitmap(1700, 800, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            val box = android.graphics.RectF(60f + shift, 20f, 60f + shift + 1500f, 20f + 1500f * h / w)
            glass.cut(c, box, w, q, 0f, .01f)
            glass.draw(c, box, w, h, q, 0f, .01f)
            val px = IntArray(bmp.width * bmp.height); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
            assertTrue("q=$q shift=$shift", px.all { it == 0 })
        }
    }

    @Test fun glassRules() {
        assertFalse(WindowGlass.shown(null)); assertFalse(WindowGlass.shown(.01f)); assertTrue(WindowGlass.shown(.02f))
        assertFalse(WindowGlass.onlyDark(.96f)); assertTrue(WindowGlass.onlyDark(.97f))
        assertEquals(.5f * (141 + 6), WindowGlass.shift(.5f, 141), .001f)
        assertEquals(0f, WindowGlass.shift(0f, 141), 0f)
    }

    /** The cabin seen through the open windows: a layer per view and theme, shipped with the app. */
    @Test fun cabinLayersShipped() {
        listOf("q_winin_day", "q_winin_night", "s_winin_day", "s_winin_night", "q_win_f", "q_win_r", "s_win_f", "s_win_r").forEach { n ->
            val b = ctx.assets.open("showroom/$n" + if ("winin" in n) ".png" else ".webp").use { android.graphics.BitmapFactory.decodeStream(it) }
            assertTrue(n, b != null && b.width > 0)
        }
    }

    @Test fun windowsWord() {
        assertEquals("Windows", OpeningsColumn.windowsWord(ctx, listOf(0f, 0f, null, .01f)))
        assertEquals("1 open", OpeningsColumn.windowsWord(ctx, listOf(.5f, 0f, 0f, 0f)))
        assertEquals("3 open", OpeningsColumn.windowsWord(ctx, listOf(1f, .3f, 0f, .02f)))
    }

    @Config(qualifiers = "fr")
    @Test fun windowsWordInFrench() {
        assertEquals("Vitres", OpeningsColumn.windowsWord(ctx, listOf(0f, 0f, 0f, 0f)))
        assertEquals("1 ouverte", OpeningsColumn.windowsWord(ctx, listOf(0f, 0f, 1f, 0f)))
        assertEquals("2 ouvertes", OpeningsColumn.windowsWord(ctx, listOf(1f, 1f, 0f, 0f)))
    }

    /** Every new string in every language, none empty. */
    @Test fun stringsInEveryLanguage() {
        val f = listOf(File("../i18n/strings.psv"), File("i18n/strings.psv")).first { it.isFile }
        val rows = f.readLines().associate { l -> l.substringBefore('|') to l.split('|') }
        val keys = listOf("vh_locked", "vh_unlocked", "vh_doors", "vh_windows", "vh_windows_open_one", "vh_windows_open_n", "st_tab_windows",
            "wc_panel_auto", "wc_enable", "wc_enable_desc", "wc_arm", "wc_speed", "wc_time", "wc_both", "wc_both_desc", "wc_delay", "wc_beep",
            "wc_beep_desc", "wc_last", "wc_last_none", "wc_last_done", "wc_last_partial", "wc_last_cancelled", "wc_panel_windows",
            "wc_sensor_note", "wc_mg4control", "wc_beep_volume", "wcal_down", "wcal_up", "wcal_desc", "wcal_default_desc")
        keys.forEach { assertTrue(it, it in rows) }
        keys.forEach { k -> val cols = rows.getValue(k); assertEquals(k, app.mg4dash.system.AppLanguage.CODES.size + 1, cols.size); assertTrue(k, cols.drop(1).all { it.isNotBlank() }) }
    }
}
