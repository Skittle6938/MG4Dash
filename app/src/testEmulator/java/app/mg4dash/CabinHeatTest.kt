package app.mg4dash

import app.mg4dash.showroom.CabinHeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Heated seats and wheel on the climate page (29/11): the layers' places, the levels, the wheel's touch outline. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CabinHeatTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test fun bothSidesAndEveryLayerShipped() {
        for (rhd in listOf(false, true)) assertNotNull(CabinHeat.spec(ctx, rhd))
        val names = ctx.assets.list("showroom")!!.toSet()
        for (k in listOf("l", "l_day", "r", "r_day")) {
            assertTrue(k, app.mg4dash.showroom.Patched.exists(ctx, "cabin_${k}_tall.webp"))
            for (part in listOf("wheel", "seat_l", "seat_r")) assertTrue("$k $part", "cabin_${k}_heat_$part.webp" in names)
        }
    }

    @Test fun levelsAsTheNoteSays() {
        val s = CabinHeat.spec(ctx, false)!!
        assertEquals(0f, CabinHeat.seatStrength(s, 0), 0f)
        assertEquals(.36f, CabinHeat.seatStrength(s, 1), 1e-3f)
        assertEquals(.62f, CabinHeat.seatStrength(s, 2), 1e-3f)
        assertEquals(.92f, CabinHeat.seatStrength(s, 3), 1e-3f)
        // The wheel in the seats' level 1 orange (owner, 29/11)
        assertEquals(.36f, s.wheelLevel, 1e-3f)
    }

    @Test fun wheelTouchedAnywhereOnItHubIncluded() {
        val l = CabinHeat.spec(ctx, false)!!
        assertTrue("hub", CabinHeat.inWheel(l, 700f, 650f))
        assertTrue("rim", CabinHeat.inWheel(l, 700f, 400f))
        assertFalse("the screen", CabinHeat.inWheel(l, 1300f, 600f))
        // Right-hand drive: the wheel on the right
        val r = CabinHeat.spec(ctx, true)!!
        assertTrue(CabinHeat.inWheel(r, 1700f, 650f))
        assertFalse(CabinHeat.inWheel(r, 700f, 650f))
    }

    /** The airflow tags and seats in the streams' colour: orange heating, blue cooling (29/11). */
    @Test fun streamColours() {
        val heat = app.mg4dash.showroom.AirFlow.colour(heat = true, day = false)
        val cool = app.mg4dash.showroom.AirFlow.colour(heat = false, day = false)
        assertTrue("orange", android.graphics.Color.red(heat) > android.graphics.Color.blue(heat))
        assertTrue("blue", android.graphics.Color.blue(cool) > android.graphics.Color.red(cool))
    }
}
