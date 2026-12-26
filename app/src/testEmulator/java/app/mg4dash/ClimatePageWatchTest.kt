package app.mg4dash

import app.mg4dash.car.CarBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #112 / #264: the SAIC climate page looked for when the car brings the climate back, cold start included. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ClimatePageWatchTest {
    private val now = 1_000_000L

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
}
