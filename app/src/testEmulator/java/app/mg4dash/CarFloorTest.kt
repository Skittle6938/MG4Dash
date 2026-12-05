package app.mg4dash

import app.mg4dash.showroom.CarFloor
import app.mg4dash.showroom.PaintShop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The floor under the car (05/12): its camera puts the visible wheels on the render's ground anchors (car.json). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarFloorTest {
    @Test fun theWheelsLandOnTheGroundAnchors() {
        val meta = PaintShop.meta(RuntimeEnvironment.getApplication())
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) {
            val an = meta.getValue(view).anchors
            for ((wheel, y) in listOf("front" to -1.273f, "rear" to 1.462f)) {
                val g = an.getJSONObject(wheel).getJSONArray("ground")
                val (u, v) = CarFloor.project(view, .895f, y)!!
                assertEquals("$view $wheel u", g.getDouble(0).toFloat(), u, 2f)
                assertEquals("$view $wheel v", g.getDouble(1).toFloat(), v, 2f)
            }
        }
        assertNull(CarFloor.project(PaintShop.View.TOP, 0f, 0f))
    }

    @Test fun oneShadowUnderTheCarNothingFarAway() {
        for (light in listOf(true, false)) {
            val under = CarFloor.texel(0f, 0f, light, 0xE9EBEA)
            val far = CarFloor.texel(5.9f, 5.9f, light, 0xE9EBEA)
            assertTrue("shadow under the car", (under ushr 24) > 100)
            assertEquals("nothing at the edge", 0, far ushr 24)
            assertTrue(CarFloor.shadowDistance(0f, 0f) < 0f && CarFloor.shadowDistance(2f, 0f) > 0f)
        }
    }
}
