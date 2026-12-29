package app.mg4dash

import app.mg4dash.car.CarBridge
import app.mg4dash.system.Firmware
import app.mg4dash.system.Prefs
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** #112 / #264: the SAIC climate page looked for when the car brings the climate back, cold start included. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ClimatePageWatchTest {
    private val now = 1_000_000L

    @Before fun setUp() {
        CarBridge.resetFocusWatchForTest()
    }

    @After fun tearDown() {
        CarBridge.resetFocusWatchForTest()
    }

    @Test fun climateAlreadyOnAtStart() {
        // After a long stop: MG4Dash's first reading is already "on", no turning on is seen
        assertEquals(CarBridge.START_WATCH_MS, CarBridge.climatePageWatch(null, true, now, 0L))
        assertNull(CarBridge.climatePageWatch(null, false, now, 0L))
        assertNull(CarBridge.climatePageWatch(null, null, now, 0L))
    }

    @Test fun turnedOnByTheCarNotByMg4Dash() {
        assertEquals(CarBridge.TURN_ON_WATCH_MS, CarBridge.climatePageWatch(false, true, now, 0L))
        assertNull("asked by MG4Dash itself", CarBridge.climatePageWatch(false, true, now, now - 1_000))
        assertNull("still on", CarBridge.climatePageWatch(true, true, now, 0L))
        assertNull("turned off", CarBridge.climatePageWatch(true, false, now, 0L))
        assertNull("unread", CarBridge.climatePageWatch(false, null, now, 0L))
    }

    @Test fun saicHvacWindowDetection() {
        assertFalse(CarBridge.isSaicHvacShown(emptyList()))
        assertTrue(CarBridge.isSaicHvacShown(listOf("  mCurrentFocus=Window{123 u0 hvac page}")))
        assertTrue(CarBridge.isSaicHvacShown(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui appop=NONE",
            "    isOnScreen=true",
        )))
        assertTrue(CarBridge.isSaicHvacShown(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui appop=NONE",
            "    mViewVisibility=0x0 mHasSurface=true",
        )))
        assertFalse(CarBridge.isSaicHvacShown(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui appop=NONE",
            "    mViewVisibility=0x8 isOnScreen=false",
        )))
        assertFalse(CarBridge.isSaicHvacShown(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui appop=NONE",
            "    mHasSurface=true mViewVisibility=0x0 isVisible=false",
        )))
        assertFalse(CarBridge.isSaicHvacShown(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui.other appop=NONE",
            "    isOnScreen=true",
        )))
        assertFalse(CarBridge.isSaicHvacShown(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.example.other appop=NONE",
            "    isOnScreen=true",
        )))
    }

    @Test fun saicHvacTopYAndMidSlidePulses() {
        assertEquals(-480, CarBridge.saicHvacTopY(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui appop=SYSTEM_ALERT_WINDOW",
            "    mAttrs={(0,-480)(fillx640) gr=TOP ty=APPLICATION_OVERLAY fmt=TRANSLUCENT}",
            "    mFrame=[0,-480][1920,160] last=[0,-480][1920,160]",
            "    isOnScreen=true",
        )))
        assertEquals(-360, CarBridge.saicHvacTopY(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui appop=SYSTEM_ALERT_WINDOW",
            "    mFrame=[0,-360][1920,280] last=[0,-360][1920,280]",
            "    isVisible=true",
        )))
        assertEquals(80, CarBridge.saicHvacTopY(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui appop=SYSTEM_ALERT_WINDOW",
            "    mAttrs={(0,-120)(fillx640) gr=TOP ty=APPLICATION_OVERLAY fmt=TRANSLUCENT}",
            "    mFrame=[0,80][1920,720] last=[0,80][1920,720]",
            "    isOnScreen=true",
        )))
        assertEquals(-200, CarBridge.saicHvacTopY(listOf(
            "  Window #4 Window{def u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui appop=SYSTEM_ALERT_WINDOW",
            "    mFrame=[0,80][1920,720]",
            "    isOnScreen=false",
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui appop=SYSTEM_ALERT_WINDOW",
            "    mFrame=[0,-200][1920,440]",
            "    isOnScreen=true",
        )))
        assertEquals(-320, CarBridge.saicHvacTopY(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui appop=SYSTEM_ALERT_WINDOW",
            "    mAttrs={(0,-320)(fillx640) gr=TOP ty=APPLICATION_OVERLAY fmt=TRANSLUCENT}",
            "    mHasSurface=true mViewVisibility=0x0",
        )))
        assertNull(CarBridge.saicHvacTopY(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.android.systemui appop=SYSTEM_ALERT_WINDOW",
            "    mFrame=[0,-480][1920,160]",
            "    mViewVisibility=0x8 isOnScreen=false",
        )))
        assertNull(CarBridge.saicHvacTopY(listOf(
            "  Window #3 Window{abc u0 hvac page}:",
            "    mOwnerUid=1000 package=com.example.other appop=NONE",
            "    mFrame=[0,-480][1920,160]",
            "    isOnScreen=true",
        )))
        assertNull(CarBridge.saicHvacTopY(listOf("  mCurrentFocus=Window{123 u0 hvac page}")))

        assertTrue(CarBridge.needsMidSlidePulses(-480))
        assertTrue(CarBridge.needsMidSlidePulses(0))
        assertTrue(CarBridge.needsMidSlidePulses(79))
        assertFalse(CarBridge.needsMidSlidePulses(80))
        assertFalse(CarBridge.needsMidSlidePulses(null))
    }

    @Test fun focusTrackingDoesNotClobberNewFocusedActivity() {
        val main = Robolectric.buildActivity(MainActivity::class.java).create().get()
        val settings = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).create().get()

        CarBridge.onAppFocusChanged(main, true)
        assertTrue(CarBridge.appWindowFocused())

        // Settings takes focus before MainActivity delivers its late focus-lost callback
        CarBridge.onAppFocusChanged(settings, true)
        CarBridge.onAppFocusChanged(main, false)
        assertTrue("late focus-lost from previous activity must not clear focus", CarBridge.appWindowFocused())

        CarBridge.onAppFocusChanged(settings, false)
        assertFalse(CarBridge.appWindowFocused())
    }

    @Test fun focusLossClosesMidSlideWithoutWatchWindowAndStopsWhenSettingsRegainsFocus() = runBlocking {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).hideSaicClimate = true
        val settings = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).create().get()
        CarBridge.onAppFocusChanged(settings, true)
        CarBridge.onAppFocusChanged(settings, false)
        CarBridge.midSlideStepMs = 1L

        CarBridge.windowDumpForTest = {
            listOf(
                "  mCurrentFocus=Window{cdbd448 u0 hvac page}",
                "  Window #3 Window{cdbd448 u0 hvac page}:",
                "    mOwnerUid=1000 package=com.android.systemui appop=SYSTEM_ALERT_WINDOW",
                "    mAttrs={(0,-429)(fillx640) gr=TOP CENTER_VERTICAL ty=APPLICATION_OVERLAY fmt=TRANSLUCENT}",
                "    isOnScreen=true",
            )
        }
        val closes = AtomicInteger(0)
        CarBridge.hvacCloseForTest = { _, _ ->
            if (closes.incrementAndGet() >= 2) {
                CarBridge.onAppFocusChanged(settings, true)
            }
            true
        }

        val job = CarBridge.onAppFocusLostCheck(ctx, Firmware.Family.LEGACY)
        assertNotNull("focus-loss close must run even with no active watch window", job)
        job!!.join()
        assertEquals("initial close + 1 mid-slide pulse before Settings regained focus", 2, closes.get())
    }

    @Test fun focusLossSkipsOnA9OrWhenDisabledOrInMaintenance() {
        val ctx = RuntimeEnvironment.getApplication()
        val dumps = AtomicInteger(0)
        CarBridge.windowDumpForTest = { dumps.incrementAndGet(); emptyList() }

        Prefs(ctx).hideSaicClimate = true
        assertNull(CarBridge.onAppFocusLostCheck(ctx, Firmware.Family.A9))

        Prefs(ctx).hideSaicClimate = false
        assertNull(CarBridge.onAppFocusLostCheck(ctx, Firmware.Family.LEGACY))

        Prefs(ctx).hideSaicClimate = true
        Prefs(ctx).valetMode = true
        try {
            assertNull(CarBridge.onAppFocusLostCheck(ctx, Firmware.Family.LEGACY))
        } finally {
            Prefs(ctx).valetMode = false
        }
        assertEquals(0, dumps.get())
    }

    @Test fun dialogFocusTrackingDoesNotClobberActiveDialog() {
        val main = Robolectric.buildActivity(MainActivity::class.java).create().get()
        val dlg = android.app.AlertDialog.Builder(main).setMessage("Radio").create()
        app.mg4dash.ui.Dialogs.show(dlg)
        CarBridge.onAppFocusChanged(main, true)
        CarBridge.onWindowFocusChanged(dlg, true)
        CarBridge.onAppFocusChanged(main, false)
        assertTrue("late activity focus loss must not clear focused dialog", CarBridge.appWindowFocused())
        CarBridge.onWindowFocusChanged(dlg, false)
        assertFalse(CarBridge.appWindowFocused())
        dlg.dismiss()
    }
}
