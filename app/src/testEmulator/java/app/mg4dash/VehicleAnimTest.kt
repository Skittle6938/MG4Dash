package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import app.mg4dash.car.CarBridge
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarStage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/**
 * 07/12 : on the Vehicle page nothing comes before the car (its floor, lamps, pool of light, indicators, tyre
 * labels), at the opening and at each switch between three-quarter and profile; the car alive as on the home's card,
 * only with the card's Animations option and never in maintenance.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class VehicleAnimTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private var reads = 0
    private val reader = VehicleActivity.motionReader

    @Before fun setUp() {
        app.mg4dash.system.Prefs(ctx).raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).commit()
        reads = 0
        VehicleActivity.motionReader = { reads++; Triple(1, 30f, 4500) }
    }

    @After fun tearDown() {
        VehicleActivity.motionReader = reader
        app.mg4dash.system.Prefs(ctx).raw.edit().clear().commit(); CarLook(ctx).stock()
    }

    private val frame = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)

    private fun stageOf(a: VehicleActivity): CarStage {
        val page = (a.javaClass.getDeclaredField("controller\$delegate").apply { isAccessible = true }.get(a) as Lazy<*>).value!!
        return page.javaClass.getDeclaredField("stage").apply { isAccessible = true }.get(page) as CarStage
    }

    private fun <T : View> find(v: View, c: Class<T>): T? {
        if (c.isInstance(v)) return c.cast(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), c)?.let { return it }
        return null
    }

    private fun lay(root: View) {
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
    }

    /** No pixel drawn by this view on its own. */
    private fun blank(v: View): Boolean {
        if (v.width <= 0 || v.height <= 0) return true
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        return px.all { it ushr 24 == 0 }
    }

    /**
     * Frame by frame for [ms]: while the car has not appeared (no picture, or its fade not begun) none of what goes
     * with it draws a pixel, and once it appears all of it follows the car's own fade; returns the frames seen hidden.
     */
    private fun watch(a: VehicleActivity, ms: Long): Int {
        val stage = stageOf(a); val root = a.window.decorView
        val floor = find(root, app.mg4dash.showroom.FloorOverlay::class.java)!!
        val beam = find(root, app.mg4dash.showroom.BeamOverlay::class.java)!!
        var hidden = 0
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            lay(root)
            val k = stage.car.appear()
            if (stage.car.picture == null) assertEquals("no picture, nothing shown", 0f, k)
            assertEquals("the lamps with the car", k, stage.lights.shown(), 0f)
            if (k == 0f) {
                hidden++
                // The clock runs while drawing: a view is checked only if the car is still hidden once it is drawn
                fun none(what: String, v: View) { val b = blank(v); if (stage.car.appear() == 0f) assertTrue(what, b) }
                none("the car itself (and its floor) not drawn", stage.car)
                none("lamps", stage.lights)
                none("indicators, stop lights, wheels", stage.motion)
                none("the page's floor", floor)
                none("the pool of light", beam)
                val beamNow = stage.lights.beam()
                if (stage.car.appear() == 0f) assertTrue("no beam", beamNow == null)
                assertEquals("tyre labels", 0f, stage.front.view.alpha); assertEquals(0f, stage.rear.view.alpha)
                assertEquals("title", 0f, stage.head.alpha)
            }
            // The title's two lines: both laid out at their place and shown whenever the title shows (07/12)
            if (stage.head.alpha > 0f) for (t in listOf(stage.title, stage.name)) {
                assertTrue("title line laid out", t.width > 0 && t.text.isNotEmpty() && !t.isLayoutRequested)
                assertTrue("title line inside its column", t.left >= 0 && t.right <= stage.head.width)
            }
            // A frame of the screen, as on the car
            root.draw(Canvas(frame))
            shadowOf(Looper.getMainLooper()).idleFor(16, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
        root.draw(Canvas(frame)); shadowOf(Looper.getMainLooper()).idle(); root.draw(Canvas(frame))
        lay(root)
        assertEquals("shown at the end", 1f, stage.car.appear())
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("tyre labels shown at the end", 1f, stage.front.view.alpha)
        return hidden
    }

    @Test fun nothingBeforeTheCarAtOpeningAndAtEachSwitch() {
        // With the lights on, so the lamps and the pool of light would show if drawn before the car
        VehicleActivity.MOCK_LIGHTS = true
        try {
            for (q in listOf(true, false)) {
                CarLook(ctx).threeQuarter = q
                val a = Robolectric.buildActivity(VehicleActivity::class.java).setup().get()
                watch(a, 3_000)
                val stage = stageOf(a)
                repeat(2) {
                    // A tap on the car: the other view, hidden again until its picture appears
                    CarLook(ctx).threeQuarter = !CarLook(ctx).threeQuarter; stage.refresh(); lay(a.window.decorView)
                    // The new view comes from nothing, everything with it: its fade starts, the labels at the same point
                    val k = stage.car.appear()
                    assertTrue("appearing at the switch", k < 1f)
                    assertTrue("labels with it", stage.front.view.alpha <= stage.car.appear() + 1e-3f)
                    watch(a, 1_500)
                }
            }
        } finally { VehicleActivity.MOCK_LIGHTS = false }
    }

    @Test fun otherViewPaintedAhead() {
        CarLook(ctx).threeQuarter = true
        val a = Robolectric.buildActivity(VehicleActivity::class.java).setup().get()
        watch(a, 3_000)
        // Painted ahead: shown at the switch without waiting for a paint (its fade starts at once)
        val stage = stageOf(a)
        CarLook(ctx).threeQuarter = false; stage.refresh(); lay(a.window.decorView)
        assertTrue("profile ready at once", stage.car.picture != null)
    }

    @Test fun animationsOffReadsNothing() {
        app.mg4dash.cards.CardPrefs(ctx, app.mg4dash.ui.HomeSlots.Card.CAR).setBool(app.mg4dash.cards.CarCard.ANIMATIONS, false)
        assertTrue(!VehicleActivity.motionOn(ctx))
        val a = Robolectric.buildActivity(VehicleActivity::class.java).setup().get()
        watch(a, 2_000)
        assertEquals("no read with the option off", 0, reads)
        stageOf(a).motion.let { assertTrue("nothing set", it.shownSignal == app.mg4dash.showroom.CarMotion.Signal.NONE && !it.shownBrake && !it.turning) }
    }

    @Test fun vehicleShowsTheConnectionFilmBeforeChargingAndKeepsTheCableWhenPaused() {
        val before = CarBridge.state.value
        CarBridge.testState { it.copy(chargeCableConnected = false, chargeStatus = 0, dischargeCtrl = null) }
        CarLook(ctx).threeQuarter = true
        val controller = Robolectric.buildActivity(VehicleActivity::class.java).setup()
        try {
            val a = controller.get()
            watch(a, 2_500)
            val car = stageOf(a).car
            car.floor = false
            val looper = shadowOf(Looper.getMainLooper())
            val scratch = Bitmap.createBitmap(car.width, car.height, Bitmap.Config.ARGB_8888)
            fun capture(): Bitmap {
                scratch.eraseColor(0)
                car.draw(Canvas(scratch))
                return scratch
            }
            val unplugged = capture().copy(Bitmap.Config.ARGB_8888, false)
            CarBridge.testState { it.copy(chargeCableConnected = true) }
            // Asset loading is asynchronous. Once the first moving frame arrives, the rest uses the test clock.
            for (attempt in 0 until 80) {
                if (!capture().sameAs(unplugged)) break
                looper.idleFor(35, TimeUnit.MILLISECONDS)
                Thread.sleep(10)
            }
            val connecting = capture().copy(Bitmap.Config.ARGB_8888, false)
            assertTrue("the cable moves while charge status still says unplugged", !connecting.sameAs(unplugged))
            looper.idleFor(3_000, TimeUnit.MILLISECONDS)
            val docked = capture().copy(Bitmap.Config.ARGB_8888, false)
            assertTrue("the film settles with the cable docked", !docked.sameAs(connecting) && !docked.sameAs(unplugged))
            assertEquals(0, CarBridge.state.value.chargeStatus)

            CarBridge.testState { it.copy(chargeStatus = 1) }
            looper.idleFor(850, TimeUnit.MILLISECONDS)
            assertTrue("charging lights up the already docked cable", !capture().sameAs(docked))
            CarBridge.testState { it.copy(chargeStatus = 9) }
            looper.idle()
            assertTrue("a charging pause leaves the cable docked and unlit", capture().sameAs(docked))
            CarBridge.testState { it.copy(chargeCableConnected = false) }
            looper.idle()
            assertTrue("a physical unplug removes the cable", capture().sameAs(unplugged))
        } finally {
            controller.pause().stop().destroy()
            CarBridge.testState { before }
        }
    }

    @Test fun maintenanceReadsNothing() {
        app.mg4dash.system.Prefs(ctx).valetMode = true
        assertTrue(!VehicleActivity.motionOn(ctx))
        val a = Robolectric.buildActivity(VehicleActivity::class.java).setup().get()
        // The page as it is in maintenance (its car may not even be built): run it a while, nothing read
        repeat(150) { lay(a.window.decorView); shadowOf(Looper.getMainLooper()).idleFor(16, TimeUnit.MILLISECONDS) }
        assertEquals("no read in maintenance", 0, reads)
    }

    @Test fun onByDefaultReadsAndShows() {
        assertTrue(VehicleActivity.motionOn(ctx))
        val c = Robolectric.buildActivity(VehicleActivity::class.java).setup()
        watch(c.get(), 2_000)
        assertTrue("read while shown", reads > 0)
        val m = stageOf(c.get()).motion
        assertTrue("indicator, stop lights, wheels", m.shownSignal != app.mg4dash.showroom.CarMotion.Signal.NONE && m.shownBrake && m.turning)
        // Page no longer shown: no more reads, everything stopped
        c.pause().stop()
        val before = reads
        shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS)
        assertEquals("no read once hidden", before, reads)
        assertTrue("stopped", m.shownSignal == app.mg4dash.showroom.CarMotion.Signal.NONE && !m.shownBrake && !m.turning)
    }
}
