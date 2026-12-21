package app.mg4dash

import android.view.MotionEvent
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import app.mg4dash.SimpleHomeBench.at
import app.mg4dash.SimpleHomeBench.idle
import app.mg4dash.SimpleHomeBench.shown
import app.mg4dash.car.VehicleState
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.PhoneActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.shortcuts.PhoneFavorites
import app.mg4dash.system.Prefs
import app.mg4dash.ui.CallBanner
import app.mg4dash.ui.PageActivity
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class SimpleScreenTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())

    @Before fun reset() {
        prefs.raw.edit().clear().putInt("heated_seats", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
        prefs.homeStyle = Prefs.STYLE_SIMPLE
        prefs.barSide = 1
    }

    private fun PageActivity.layout() {
        idle(1)
        repeat(2) { ClimatePageBench.layout(window.decorView) }
    }
    private fun PageActivity.views() = shown(window.decorView)
    private fun PageActivity.tab(id: Int) = views().first {
        it.isClickable && at(it).top >= 600 && it.contentDescription == getString(id)
    }
    private fun PageActivity.click(id: Int) {
        assertTrue(tab(id).performClick())
        layout()
        assertTrue(tab(id).isSelected)
    }
    private fun <T : PageActivity> checkPage(type: Class<T>, simple: Boolean = true, check: T.() -> Unit = {}) {
        val c = Robolectric.buildActivity(type).setup().visible()
        try {
            c.get().apply {
                layout()
                assertEquals(simple, this.simple)
                if (simple) {
                    val bar = views().first { it.id == R.id.dock }
                    for (id in listOf(R.string.dock_phone, R.string.dock_climate, R.string.dock_energy, R.string.dock_vehicle, R.string.dock_settings)) {
                        val button = shown(bar).single { it.contentDescription == getString(id) }
                        assertTrue(button.isClickable)
                        assertTrue("the car's own screen", button.isLongClickable)
                    }
                }
                check()
            }
        } finally { c.pause().stop().destroy() }
    }

    @Test fun followsHomeUnlessOverriddenPerPage() {
        for (home in listOf(Prefs.STYLE_STANDARD, Prefs.STYLE_BIG, Prefs.STYLE_SIMPLE)) {
            prefs.homeStyle = home
            assertEquals(home == Prefs.STYLE_SIMPLE, prefs.simpleLayout(0))
            assertTrue(prefs.simpleLayout(1))
            assertFalse(prefs.simpleLayout(2))
        }
        prefs.phoneLayout = 2
        checkPage(PhoneActivity::class.java, simple = false)
        checkPage(EnergyActivity::class.java)
        prefs.homeStyle = Prefs.STYLE_BIG
        prefs.phoneLayout = 1
        prefs.themeStyle = 1
        checkPage(PhoneActivity::class.java) {
            assertEquals(612, at(tab(R.string.simple_recent)).top)
            assertFalse(prefs.softStyle)
        }
        assertFalse(prefs.simpleLayout(prefs.energyLayout))
        assertEquals(0, prefs.climateLayout)
        assertEquals(0, prefs.vehicleLayout)
    }

    @Test fun driverSideMirrorsPanesButNeverSwapsPhysicalWheels() {
        for (right in listOf(false, true)) {
            prefs.barSide = if (right) 2 else 1
            prefs.themeStyle = if (right) 1 else 2
            checkPage(VehicleActivity::class.java) {
                val driver = at(tab(R.string.wc_driving)).centerX()
                val other = at(tab(R.string.flow_opt_tyres)).centerX()
                assertEquals(right, driver > other)
                val tyres = views().filterIsInstance<TextView>()
                fun x(label: Int) = at(tyres.first { it.text.toString() == getString(label) }).centerX()
                assertTrue(x(R.string.vh_tire_fl) < x(R.string.vh_tire_fr))
                click(R.string.simple_aids)
                click(R.string.tr_filter_trips)
                assertTrue(tab(R.string.simple_aids).isSelected)
                render(VehicleState(connected = true, driveMode = 7, lasMode = 3, fcwState = 2, fcwBrakeMode = 2))
                click(R.string.simple_access)
                click(R.string.st_tab_system)
                assertTrue(tab(R.string.simple_access).isSelected)
            }
        }
    }

    @Test fun vehicleHeaderPadlockMatchesGearAndTogglesDoors() = checkPage(VehicleActivity::class.java) {
        val ui = simpleView!!
        val toggled = mutableListOf<Boolean?>()
        doorToggleForTest = { toggled += it }
        val gear = views().filterIsInstance<TextView>().single { it.text.toString() == "P" }
        val lock = views().filterIsInstance<ImageButton>().single {
            it.contentDescription in setOf(getString(R.string.vh_locked), getString(R.string.vh_unlocked), getString(R.string.vh_doors))
        }
        assertEquals("same size as gear chip", gear.width to gear.height, lock.width to lock.height)
        assertEquals("aligned vertically with gear chip", at(gear).top to at(gear).bottom, at(lock).top to at(lock).bottom)
        assertTrue("on the right of gear chip", at(lock).left > at(gear).right)

        ui.openings(1, VehicleActivity.MOCK_WINDOWS, true, true)
        assertTrue(lock.isSelected)
        assertEquals(R.drawable.ic_sc_doors, lock.tag)
        assertEquals(getString(R.string.vh_locked), lock.contentDescription)
        lock.performClick()

        ui.openings(1, VehicleActivity.MOCK_WINDOWS, false, true)
        assertFalse(lock.isSelected)
        assertEquals(R.drawable.ic_sc_doors_open, lock.tag)
        assertEquals(getString(R.string.vh_unlocked), lock.contentDescription)
        lock.performClick()

        ui.openings(1, VehicleActivity.MOCK_WINDOWS, null, true)
        assertFalse(lock.isSelected)
        assertEquals(R.drawable.ic_sc_doors, lock.tag)
        assertEquals(getString(R.string.vh_doors), lock.contentDescription)
        lock.performClick()

        assertEquals(listOf(true, false, null), toggled)
    }

    @Test fun climateWithoutHoldKeepsTheWholeDriverPaneForTemperatureAndFan() {
        prefs.homeStyle = Prefs.STYLE_STANDARD
        prefs.climateLayout = 1
        prefs.climateHoldEnabled = false
        checkPage(ClimateActivity::class.java) {
            assertFalse(views().any { it.contentDescription == getString(R.string.simple_hold) })
            val buttons = views().filterIsInstance<ImageButton>()
            val temp = buttons.first { it.contentDescription == getString(R.string.dm_temp) + " +" }
            val fan = buttons.first { it.contentDescription == getString(R.string.dm_fan) + " +" }
            assertEquals(temp.width, fan.width)
            assertEquals(temp.height, fan.height)
            assertTrue(temp.height >= 80)
            assertTrue(at(fan).left < 710)
            assertTrue(tab(R.string.simple_air).isSelected)
        }
    }

    @Test fun energyRendersChargeAndV2lEvenWhenChangingTabs() = checkPage(EnergyActivity::class.java) {
        render(VehicleState())
        render(VehicleState(connected = true, chargeStatus = 1, chargeCtrl = 1, batteryPercent = 45))
        click(R.string.simple_schedule)
        click(R.string.chg_tab)
        assertTrue(tab(R.string.simple_schedule).isSelected)
        render(VehicleState(connected = true, chargeStatus = 13, dischargeCtrl = 1, batteryPercent = 71))
        click(R.string.chg_v2l)
        assertTrue(tab(R.string.chg_tab).isSelected)
        assertTrue(views().filterIsInstance<TextView>().any { it.text.toString() == getString(R.string.simple_battery) })
        render(VehicleState(connected = true, chargeStatus = 7))
        click(R.string.vh_charge)
        click(R.string.tr_col_cons)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun climateSwipeLeavesOtherPaneAndHeatedSeatButtonsInPlace() {
        prefs.climateHoldEnabled = true
        checkPage(ClimateActivity::class.java) {
            render(ClimatePageBench.warm)
            layout()
            val labels = listOf(R.string.pf_seat_left, R.string.cl_wheel_heat, R.string.pf_seat_right).map { getString(it) }
            fun heated() = views().filterIsInstance<ImageButton>().filter { key ->
                labels.any { key.contentDescription.toString().startsWith(it) }
            }
            assertEquals(heated().map { it.contentDescription to at(it) }.toString(), 3, heated().size)
            assertTrue(heated().all { it.drawable != null && !it.contentDescription.isNullOrBlank() })
            val t = android.os.SystemClock.uptimeMillis()
            fun send(type: Int, x: Int) {
                val e = MotionEvent.obtain(t, t + (600 - x) / 4, type, x.toFloat(), 300f, 0)
                dispatchTouchEvent(e)
                e.recycle()
            }
            send(MotionEvent.ACTION_DOWN, 600)
            for (x in 560 downTo 240 step 40) send(MotionEvent.ACTION_MOVE, x)
            send(MotionEvent.ACTION_UP, 220)
            layout()
            assertTrue(tab(R.string.simple_hold).isSelected)
            assertTrue(tab(R.string.simple_air).isSelected)
            click(R.string.simple_options)
            assertTrue(tab(R.string.simple_hold).isSelected)
            assertEquals(3, heated().size)
            click(R.string.dock_climate)
            render(ClimatePageBench.warm.copy(hvacOn = false))
            render(ClimatePageBench.warm.copy(fanSpeed = 15, fanDirection = 7))
        }
    }

    @Test fun phoneCardFollowsTheCall() {
        val end = CallBanner.endCall; val accept = CallBanner.acceptCall; val hfp = CallBanner.hfpAccept
        fun wait(ms: Long) = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        val done = mutableListOf<String>()
        CallBanner.endCall = { done += "end"; true }; CallBanner.acceptCall = { done += "answer"; true }; CallBanner.hfpAccept = { done += "hfp"; true }
        try {
            checkPage(PhoneActivity::class.java) {
                fun key(id: Int) = views().filterIsInstance<TextView>().singleOrNull { it.isClickable && it.text.toString() == getString(id) }
                val ui = simpleView!!
                assertNull(key(R.string.call_hang_up))
                ui.show(CallBanner.LiveCall("Alice", active = false, ringing = true)); layout()
                assertTrue(views().filterIsInstance<TextView>().any { it.text.toString() == getString(R.string.call_incoming) })
                assertNull(key(R.string.call_hang_up))
                key(R.string.call_answer)!!.performClick()
                assertTrue("a tap meant for Call", done.isEmpty())
                wait(1100)
                key(R.string.call_decline)!!.performClick(); key(R.string.call_answer)!!.performClick()
                assertEquals(listOf("end", "answer"), done)
                // Still ringing as far as the page knows: the hands-free profile's own answer, never the car's screen
                ui.show(CallBanner.LiveCall("Alice", active = false, ringing = true)); wait(3100)
                assertEquals("hfp", done.last())
                val since = android.os.SystemClock.elapsedRealtime() - 600_000
                ui.show(CallBanner.LiveCall("Alice", active = true, since = since)); layout()
                assertNull(key(R.string.call_decline)); assertNull(key(R.string.call_answer))
                assertEquals(since, views().filterIsInstance<android.widget.Chronometer>().single().base)
                val before = done.size
                key(R.string.call_hang_up)!!.performClick()
                assertEquals("the second tap of Answer", before, done.size)
                wait(1100)
                key(R.string.call_hang_up)!!.performClick()
                assertEquals("end", done.last()); assertEquals(before + 1, done.size)
                ui.show(null); layout()
                assertNull(key(R.string.call_hang_up))
                assertNotNull(key(R.string.ph_call))
            }
        } finally { CallBanner.endCall = end; CallBanner.acceptCall = accept; CallBanner.hfpAccept = hfp }
    }

    @Test fun climateHeadingTellsHeatFromCold() = checkPage(ClimateActivity::class.java) {
        for (s in listOf(ClimatePageBench.warm, ClimatePageBench.warm.copy(hvacOn = false))) {
            render(s); layout()
            val mode = app.mg4dash.ui.ShortcutTiles.climateMode(this, s)
            val icons = views().filterIsInstance<android.widget.ImageView>().mapNotNull { it.tag as? Int }
            assertTrue((mode?.first ?: R.drawable.ic_sc_clim) in icons)
        }
    }

    private fun modesLegible() {
        checkPage(VehicleActivity::class.java) {
            val sp = resources.displayMetrics.scaledDensity
            for (id in listOf(R.string.dm_eco, R.string.simple_mode_normal, R.string.dm_sport, R.string.dm_snow, R.string.simple_mode_custom)) {
                val key = views().filterIsInstance<TextView>().first { it.isClickable && it.text.toString() == getString(id) }
                assertTrue("${resources.configuration.locales[0]} ${key.text} ${key.textSize / sp}", key.textSize / sp >= 26f)
                assertTrue(key.paint.measureText(key.text.toString()) <= key.width - key.paddingLeft - key.paddingRight + 1)
            }
        }
    }
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Test fun modesFr() = modesLegible()
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "en-w1920dp-h720dp-land-mdpi") @Test fun modesEn() = modesLegible()
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "de-w1920dp-h720dp-land-mdpi") @Test fun modesDe() = modesLegible()
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "es-w1920dp-h720dp-land-mdpi") @Test fun modesEs() = modesLegible()
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "it-w1920dp-h720dp-land-mdpi") @Test fun modesIt() = modesLegible()
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "nl-w1920dp-h720dp-land-mdpi") @Test fun modesNl() = modesLegible()
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "tr-w1920dp-h720dp-land-mdpi") @Test fun modesTr() = modesLegible()
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "cs-w1920dp-h720dp-land-mdpi") @Test fun modesCs() = modesLegible()
    @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "el-w1920dp-h720dp-land-mdpi") @Test fun modesEl() = modesLegible()

    /** In the light Soft theme a panel's button keeps a background of its own (the charge button was white on white). */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun chargeButtonStandsOutInTheLightTheme() {
        prefs.themeMode = 2; prefs.themeStyle = 2
        checkPage(EnergyActivity::class.java) {
            render(VehicleState(connected = true, chargeStatus = 7, chargeCtrl = 2, batteryPercent = 70)); layout()
            val key = views().filterIsInstance<TextView>().first { it.isClickable && it.text.toString() == getString(R.string.en_charge_now) }
            val b = android.graphics.Bitmap.createBitmap(key.width, key.height, android.graphics.Bitmap.Config.ARGB_8888)
            key.background.setBounds(0, 0, key.width, key.height); key.background.draw(android.graphics.Canvas(b))
            assertNotEquals(app.mg4dash.ui.Themes.color(this, R.color.panel), b.getPixel(key.width / 2, 8))
        }
    }

    @Test fun phoneSearchDiallerAndFavouritesShareTheWidgetSlots() {
        val person = PhoneActivity.Entry("Élodie Martin", "+33 6 12 34", "")
        assertEquals(listOf(person), PhoneActivity.search(listOf(person), "elo 612"))
        assertEquals(listOf(person), PhoneActivity.search(listOf(person), "+33 6-12"))
        assertTrue(PhoneActivity.search(listOf(person), "1233").isEmpty())
        val garage = PhoneActivity.Entry("Garage 24", "+33 1 55", "")
        assertEquals(listOf(garage), PhoneActivity.search(listOf(person, garage), "24"))
        checkPage(PhoneActivity::class.java) {
            assertFalse(views().filterIsInstance<TextView>().any { it.text == getString(R.string.ph_stock) })
            click(R.string.ph_contacts)
            views().filterIsInstance<EditText>().single().setText("alice")
            click(R.string.ph_keypad)
            fun key(value: String) = views().filterIsInstance<TextView>().first { it.isClickable && it.text.toString() == value }
            assertTrue(key("0").performLongClick())
            key("3").performClick(); key("3").performClick()
            layout()
            val star = views().filterIsInstance<ImageButton>().single { it.contentDescription == getString(R.string.simple_fav) }
            star.performClick()
            assertEquals("+33", PhoneFavorites.get(prefs, 0)?.number)
            star.performClick()
            assertNull(PhoneFavorites.get(prefs, 0))
            click(R.string.conn_bt)
            assertTrue(tab(R.string.ph_keypad).isSelected)
        }
    }
}
