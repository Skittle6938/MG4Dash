package app.mg4dash

import android.content.ComponentName
import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.WindowManager
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.StateCell
import app.mg4dash.cards.CarCard
import app.mg4dash.climate.ClimatePopup
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.system.Firmware
import app.mg4dash.system.Prefs
import app.mg4dash.system.WheelKeyFilter
import app.mg4dash.system.WheelNative
import app.mg4dash.system.WheelPress
import app.mg4dash.system.WheelShortcuts
import app.mg4dash.system.WheelSide
import app.mg4dash.ui.PopupLeds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * MG4Dash's own climate pop-up (#255): opened by the short press alone, the joystick its own while it is open, and the car's
 * pop-up again wherever that does not hold.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class ClimatePopupTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val star = WheelSide.RIGHT
    /** What the pop-up did for the joystick. */
    private val keys = mutableListOf<String>()

    private fun advance(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
    private fun firmware(gen: Firmware.Gen?) = Firmware::class.java.getDeclaredField("cached").apply { isAccessible = true }.set(Firmware, gen)
    @Suppress("UNCHECKED_CAST")
    private val car get() = CarProps::class.java.getDeclaredField("mock").apply { isAccessible = true }.get(CarProps) as MutableMap<Int, Number>
    /** The car's wheel: 0 on the screen, 2 on the climate, the car's own pop-up open. */
    private fun wheelOn(function: Int) { car[CarProps.SWC_FUNCTION] = function }
    private fun press(down: Boolean) { WheelShortcuts.report(c, star, down, false); advance(0) }
    private fun tap() { press(true); press(false) }
    /** A joystick key as the filter gets it; true: the car never hears of it. */
    private fun key(code: Int, down: Boolean): Boolean = ClimatePopup.key(code, down).also { advance(0) }
    private fun services() = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
    private fun set(side: WheelSide, press: WheelPress, what: String?) { WheelShortcuts.set(c, side, press, what); advance(0) }

    /** The pop-up on the right star's short press, on a car whose joystick was seen. */
    private fun ready(long: String? = null, double: String? = null) {
        WheelKeyFilter.prove(c)
        set(star, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        if (long != null) set(star, WheelPress.LONG, long)
        if (double != null) set(star, WheelPress.DOUBLE, double)
        assertTrue(ClimatePopup.own(c))
    }

    private fun window(): PopupLeds.LampsView {
        val type = Class.forName("android.view.WindowManagerGlobal")
        val views = type.getDeclaredField("mViews").apply { isAccessible = true }.get(type.getMethod("getInstance").invoke(null)) as List<*>
        return views.filterIsInstance<PopupLeds.LampsView>().single()
    }
    private fun params() = window().layoutParams as WindowManager.LayoutParams

    @Before fun fresh() {
        firmware(Firmware.Gen.SWI69)
        c.getSharedPreferences("mg4_wheel_hardware", Context.MODE_PRIVATE).edit().clear().commit()
        Prefs(c).wheelClimateLong = true; Prefs(c).valetMode = false
        ClimatePopup.resetForTest(); PopupLeds.resetForTest()
        WheelSide.values().forEach { WheelShortcuts.clear(c, it) }
        Settings.Secure.putString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, "")
        WheelKeyFilter.connected = true; WheelKeyFilter.seen = false
        VehicleActivity.MOCK_GEAR = 1; wheelOn(0); record()
        advance(1_000)
    }

    private fun record() {
        ClimatePopup.commands = object : ClimatePopup.Commands {
            override fun short(code: Int) { keys += "$code" }
            override fun held(code: Int) { keys += "$code held" }
        }
    }

    /** MG4Dash stopped and started again: only what it keeps is left. */
    private fun nextStart() { ClimatePopup.resetForTest(); PopupLeds.resetForTest(); record(); ClimatePopup.start(c); advance(0) }

    @After fun back() {
        ClimatePopup.resetForTest(); PopupLeds.resetForTest()
        WheelSide.values().forEach { WheelShortcuts.clear(c, it) }
        WheelKeyFilter.connected = false; WheelKeyFilter.seen = false
        Prefs(c).wheelClimateLong = true; Prefs(c).valetMode = false
        VehicleActivity.MOCK_GEAR = 1; car.remove(CarProps.SWC_FUNCTION)
        firmware(null)
    }

    // ---- The star ----

    @Test fun opensAtThePressWithNothingElseOnTheStar() {
        ready()
        press(true)
        assertTrue(ClimatePopup.shown); assertEquals(true, PopupLeds.shownForTest())
        press(false); assertTrue("its release changes nothing", ClimatePopup.shown)
        tap()
        assertFalse(ClimatePopup.shown); assertNull(PopupLeds.shownForTest())
    }

    /** #255: a star held for its long press never opens the pop-up. */
    @Test fun aHeldStarRunsItsLongPressOnly() {
        ready(long = "page/ENERGY")
        shadowOf(RuntimeEnvironment.getApplication()).clearNextStartedActivities()
        press(true); advance(400); assertFalse(ClimatePopup.shown)
        advance(200); press(false); advance(1_000)
        assertFalse(ClimatePopup.shown); assertNull(PopupLeds.shownForTest())
        assertEquals(EnergyActivity::class.java.name, shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity?.component?.className)
        press(true); assertFalse("a short one, known at the release", ClimatePopup.shown)
        press(false); assertTrue(ClimatePopup.shown)
    }

    @Test fun aDoublePressRunsItsOwnShortcutOnly() {
        ready(double = "page/ENERGY")
        tap(); advance(299); assertFalse(ClimatePopup.shown)
        advance(1); assertTrue(ClimatePopup.shown)
        tap(); advance(300); assertFalse(ClimatePopup.shown)
        tap(); advance(100); tap(); advance(1_000)
        assertFalse(ClimatePopup.shown)
    }

    // ---- The joystick ----

    /** The car's until the pop-up opens, the pop-up's alone while it is open: neither the volume nor the station moves. */
    @Test fun theJoystickIsThePopupsOnlyWhileItIsOpen() {
        ready()
        assertFalse(key(297, true)); assertFalse(key(297, false))
        tap()
        for (code in 297..301) { assertTrue("$code pressed", key(code, true)); advance(80); assertTrue("$code released", key(code, false)) }
        assertEquals((297..301).map { "$it" }, keys)
        tap()
        assertFalse(key(298, true)); assertFalse(key(298, false))
        assertEquals(5, keys.size)
    }

    @Test fun aHeldKeyActsOnceAndNeverAsAShortOne() {
        ready(); tap()
        assertTrue(key(297, true)); advance(300); assertTrue("repeated by the wheel", key(297, true)); advance(300)
        assertEquals(listOf("297 held"), keys)
        advance(700); assertTrue(key(297, false)); advance(100)
        assertEquals(listOf("297 held"), keys)
    }

    @Test fun aKeyPressedBeforeItOpenedStaysTheCars() {
        ready()
        assertFalse(key(297, true)); tap()
        assertFalse("its repeat", key(297, true)); assertFalse("its release", key(297, false))
        assertTrue("the next press", key(297, true)); key(297, false)
        assertEquals(listOf("297"), keys)
    }

    @Test fun aTakenKeyIsTakenToItsRelease() {
        ready(); tap()
        assertTrue(key(299, true)); tap(); assertFalse(ClimatePopup.shown)
        assertTrue("the car acts on the release: never given alone", key(299, false))
        assertFalse(key(299, true)); key(299, false)
    }

    /** What each key does; with the climate off, nothing is changed unseen. */
    @Test fun whatEachKeyDoes() {
        val state = (CarBridge::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(CarBridge) as StateCell).flow
        val before = state.value
        val sent = mutableListOf<String>()
        CarBridge.cycleSink = { label, target -> sent += "$label $target" }
        fun short(code: Int): List<String> { sent.clear(); ClimatePopup.Car.short(code); return sent.toList() }
        fun held(code: Int): List<String> { sent.clear(); ClimatePopup.Car.held(code); return sent.toList() }
        try {
            state.value = before.copy(hvacOn = true, autoOn = false, acOn = false, driverTemp = 21f, fanSpeed = 3, recirc = 1, defrostFront = false, defrostRear = false)
            short(297); assertEquals(22f, state.value.driverTemp)
            short(298); assertEquals(21f, state.value.driverTemp)
            short(300); assertEquals(4, state.value.fanSpeed)
            short(299); assertEquals(3, state.value.fanSpeed)
            assertEquals(listOf("auto 1"), short(301))
            assertEquals(listOf("defrostFront 1"), held(297)); assertEquals(listOf("defrostRear 1"), held(298))
            held(299); assertEquals("recirculated air", 0, state.value.recirc)
            assertEquals(listOf("ac 1"), held(300)); assertEquals(listOf("power 0"), held(301))
            state.value = state.value.copy(hvacOn = false)
            short(297); assertEquals("no set point on the panel", 21f, state.value.driverTemp)
            assertEquals("switched on in AUTO", listOf("power 1", "auto 1"), short(301))
            for (code in 297..301) assertEquals("$code held", emptyList<String>(), held(code))
        } finally { CarBridge.cycleSink = null; state.value = before }
    }

    // ---- Its end ----

    @Test fun closesByItselfAfterTheLastKey() {
        ready(); tap()
        advance(ClimatePopup.OPEN_MS - 100); assertTrue(ClimatePopup.shown)
        key(300, true); key(300, false)
        advance(ClimatePopup.OPEN_MS - 100); assertTrue("counted from the key", ClimatePopup.shown); assertEquals(true, PopupLeds.shownForTest())
        advance(100); assertFalse(ClimatePopup.shown); assertNull(PopupLeds.shownForTest())
        // Pressed just as it closed: it was for the pop-up, which comes back
        assertTrue(key(300, true)); key(300, false)
        assertTrue(ClimatePopup.shown); assertEquals(true, PopupLeds.shownForTest())
        advance(ClimatePopup.OPEN_MS + ClimatePopup.EDGE_MS)
        assertFalse("the car's again", key(300, true)); key(300, false)
        assertFalse(ClimatePopup.shown); assertEquals(2, keys.size)
        // The star pressed to close it just as it closed: not opened again
        tap(); advance(ClimatePopup.OPEN_MS); assertFalse(ClimatePopup.shown)
        tap(); assertFalse(ClimatePopup.shown); assertNull(PopupLeds.shownForTest())
        tap(); assertTrue(ClimatePopup.shown)
    }

    @Test fun aTouchBesideClosesIt() {
        fun touch(x: Float, y: Float) {
            val t = SystemClock.uptimeMillis()
            for (a in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val e = MotionEvent.obtain(t, t, a, x, y, 0)
                window().dispatchTouchEvent(e); e.recycle()
            }
            advance(0)
        }
        ready(); tap()
        assertEquals("on the screen", 0, params().x)
        assertEquals("it takes the touches", 0, params().flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        touch(960f, 360f); assertTrue("on the panel", ClimatePopup.shown)
        touch(100f, 360f); assertFalse(ClimatePopup.shown); assertNull(PopupLeds.shownForTest())
        assertTrue("off the screen", params().x >= 1920)
        assertTrue("and deaf to touches", (params().flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
    }

    @Test fun neverOverTheReversingCamera() {
        ready(); tap(); VehicleActivity.MOCK_GEAR = CarCard.GEAR_R
        advance(400); assertFalse(ClimatePopup.shown); assertNull(PopupLeds.shownForTest())
        tap(); assertFalse("nor opened there", ClimatePopup.shown); assertNull(PopupLeds.shownForTest())
    }

    // ---- The car's own pop-up where this does not hold ----

    /** The car's until the filter has seen this car's joystick once, and never changed under an open pop-up. */
    @Test fun theCarsUntilTheJoystickIsSeen() {
        set(star, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        assertFalse(ClimatePopup.own(c)); tap(); assertFalse(ClimatePopup.shown)
        val filter = Robolectric.buildService(WheelKeyFilter::class.java).create().get()
        assertFalse(filter.wheelKey(286, true)); assertFalse(filter.wheelKey(24, true)); advance(2 * ClimatePopup.HANDS_MS)
        assertFalse("another key proves nothing", ClimatePopup.own(c))
        wheelOn(2)
        assertFalse("the car's", filter.wheelKey(297, true)); assertFalse(filter.wheelKey(297, false))
        advance(ClimatePopup.HANDS_MS); assertFalse("the car's pop-up is open", ClimatePopup.own(c))
        wheelOn(0); advance(ClimatePopup.HANDS_MS); assertTrue(ClimatePopup.own(c))
        tap(); assertTrue(filter.wheelKey(297, true)); assertTrue(filter.wheelKey(297, false))
        assertFalse("a star is never taken", filter.wheelKey(286, true))
    }

    /** The same on every firmware known, whatever the car's own "no function". */
    @Test fun theSameOnEveryFirmware() {
        ready()
        for (gen in Firmware.Gen.values()) { firmware(gen); assertEquals("$gen", gen != Firmware.Gen.UNKNOWN, ClimatePopup.own(c)) }
    }

    /** The car opens its own at the same press, its star still on the climate: left to the car, and given up at the second time. */
    @Test fun theCarsOwnPopupTakesOver() {
        ready()
        repeat(2) {
            assertTrue(ClimatePopup.own(c))
            tap(); wheelOn(2); advance(400)
            assertFalse(ClimatePopup.shown); assertEquals("a drawing over the car's", false, PopupLeds.shownForTest())
            assertFalse("the joystick is the car's", key(297, true)); key(297, false)
            wheelOn(0); PopupLeds.resetForTest(); advance(300)
        }
        assertFalse(ClimatePopup.own(c))
    }

    @Test fun theCarsPopupByItsOtherStarCountsForNothing() {
        ready()
        repeat(3) {
            tap(); ClimatePopup.otherStar(); wheelOn(2); advance(400)
            assertFalse(ClimatePopup.shown); assertTrue(ClimatePopup.own(c))
            wheelOn(0); PopupLeds.resetForTest(); advance(300)
        }
    }

    /** Joystick keys the car still hears of while the pop-up is open: in two openings in a row, its own pop-up comes back. */
    @Test fun keysPastTheFilterGiveTheCarsPopupBack() {
        fun heard(down: Boolean = true) = ClimatePopup.escaped(c, 297, down, long = false).also { advance(0) }
        ready(); tap()
        assertFalse("pressed before it opened", heard())
        advance(ClimatePopup.SETTLE_MS)
        repeat(3) { assertTrue(heard()); assertTrue(heard(down = false)) }
        assertTrue("one opening counts once", ClimatePopup.own(c))
        // Keys really taken since: forgotten
        repeat(2) { advance(10); assertTrue(key(298, true)); key(298, false) }
        tap(); assertFalse("closed: the car's keys", heard())
        tap(); advance(ClimatePopup.SETTLE_MS); assertTrue(heard()); assertTrue(ClimatePopup.own(c)); tap()
        tap(); advance(ClimatePopup.SETTLE_MS); assertTrue(heard())
        assertFalse(ClimatePopup.own(c)); assertFalse(ClimatePopup.shown)
    }

    /** What did not hold is tried again at the next start; twice in a row, not until the setting is switched off and on. */
    @Test fun aFailureIsTriedAgainAtTheNextStart() {
        fun fail() { ClimatePopup.fail(c, "a test"); advance(0); assertFalse(ClimatePopup.own(c)) }
        ready(); fail(); assertFalse("no key to follow", "WheelKeyFilter" in services())
        nextStart(); assertTrue(ClimatePopup.own(c)); assertTrue("WheelKeyFilter" in services())
        // Keys really taken since: forgotten
        tap(); repeat(2) { advance(10); assertTrue(key(297, true)); key(297, false) }
        fail(); nextStart(); assertTrue(ClimatePopup.own(c))
        fail(); nextStart(); assertFalse("twice in a row", ClimatePopup.own(c))
        ClimatePopup.tryAgain(c); assertTrue(ClimatePopup.own(c))
    }

    /** MG4Dash just started, the key filter not running yet: never open without the joystick. */
    @Test fun neverOpenWithoutTheJoystick() {
        WheelKeyFilter.connected = false; ready()
        tap(); assertFalse(ClimatePopup.shown)
        advance(1_000); WheelKeyFilter.connected = true; ClimatePopup.filterRuns(c); advance(0)
        assertTrue("as soon as it runs", ClimatePopup.shown)
        WheelKeyFilter.connected = false; ClimatePopup.filterGone(c); advance(0)
        assertFalse("it stopped", ClimatePopup.shown); assertFalse(key(297, true)); key(297, false)
        tap(); advance(ClimatePopup.WAIT_MS); WheelKeyFilter.connected = true; ClimatePopup.filterRuns(c); advance(0)
        assertFalse("too late: forgotten", ClimatePopup.shown)
    }

    @Test fun theCarsWhileTheFilterDoesNotRun() {
        ready(); WheelKeyFilter.connected = false; ClimatePopup.start(c)
        advance(ClimatePopup.LOST_MS - 1); assertTrue(ClimatePopup.own(c))
        advance(1); assertFalse(ClimatePopup.own(c))
        WheelKeyFilter.connected = true; ClimatePopup.filterRuns(c); advance(0); assertTrue(ClimatePopup.own(c))
    }

    @Test fun offWithItsSettingAndWithoutAStar() {
        ready(); tap()
        Prefs(c).wheelClimateLong = false; ClimatePopup.refresh(c); advance(0)
        assertFalse(ClimatePopup.own(c)); assertFalse(ClimatePopup.shown); assertNull(PopupLeds.shownForTest())
        Prefs(c).wheelClimateLong = true; ClimatePopup.refresh(c); assertTrue(ClimatePopup.own(c))
        set(star, WheelPress.SHORT, null); assertFalse(ClimatePopup.own(c))
    }

    /** Maintenance mode and the uninstall: the star on the pop-up opens the car's own again, no other star is touched. */
    @Test fun givenBackToTheCar() {
        ready(); set(WheelSide.LEFT, WheelPress.SHORT, "page/ENERGY"); tap()
        assertTrue("WheelKeyFilter" in services())
        val back = mutableListOf<WheelSide>()
        WheelNative.givenBack = { back += it }
        try {
            ClimatePopup.giveBack(c); advance(0)
            assertEquals(listOf(star), back); assertFalse(ClimatePopup.shown)
            assertFalse("the key filter off", "WheelKeyFilter" in services())
            Prefs(c).valetMode = true; assertFalse(ClimatePopup.own(c)); Prefs(c).valetMode = false
            back.clear(); set(star, WheelPress.SHORT, null); ClimatePopup.giveBack(c)
            assertTrue("a star cut by the driver stays cut", back.isEmpty())
        } finally { WheelNative.givenBack = null }
    }

    // ---- The key filter in Android's list ----

    @Test fun theOtherAppsServicesStayInTheList() {
        val me = ComponentName(c, WheelKeyFilter::class.java); val other = "com.other/com.other.Service"
        assertEquals(me.flattenToString(), WheelKeyFilter.list(null, me, true))
        assertEquals("$other:${me.flattenToString()}", WheelKeyFilter.list(other, me, true))
        assertNull("already there, written short", WheelKeyFilter.list("$other:${me.flattenToShortString()}", me, true))
        assertEquals(other, WheelKeyFilter.list("${me.flattenToShortString()}:$other", me, false))
        assertEquals("", WheelKeyFilter.list(me.flattenToString(), me, false))
        assertNull(WheelKeyFilter.list(other, me, false)); assertNull(WheelKeyFilter.list("", me, false))
    }

    @Test fun theFilterIsOnForThePopupOnly() {
        val cr = c.contentResolver; val other = "com.other/com.other.Service"
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, other)
        WheelKeyFilter.ensure(c); assertEquals("no star on it", other, services())
        set(star, WheelPress.SHORT, WheelShortcuts.HVAC_POPUP)
        assertTrue(services().startsWith("$other:")); assertTrue("WheelKeyFilter" in services())
        assertEquals(1, Settings.Secure.getInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0))
        set(star, WheelPress.SHORT, "page/ENERGY"); assertEquals(other, services())
        assertEquals("the other app's still on", 1, Settings.Secure.getInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0))
        // Switched on by hand (a star learnt by an earlier version): never switched off
        val both = "$other:" + ComponentName(c, WheelKeyFilter::class.java).flattenToString()
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, both)
        WheelKeyFilter.ensure(c); assertEquals(both, services())
        WheelKeyFilter.switchOff(c); assertEquals(both, services())
    }
}
