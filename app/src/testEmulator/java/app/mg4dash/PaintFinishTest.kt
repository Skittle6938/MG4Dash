package app.mg4dash

import app.mg4dash.showroom.CarPaint
import app.mg4dash.showroom.PaintShop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 08/12 (owner 12:04): Brighton Blue and Fizzy Orange solid, Hunter Green satin in its own colour, the other paints as they were. */
class PaintFinishTest {
    @Test fun finishes() {
        val f = CarPaint.OFFICIAL.associate { it.id to it.finish }
        assertEquals(mapOf(
            "white" to PaintShop.Finish.SOLID, "black" to PaintShop.Finish.METAL, "silver" to PaintShop.Finish.METAL,
            "grey" to PaintShop.Finish.METAL, "blue" to PaintShop.Finish.SOLID, "red" to PaintShop.Finish.METAL,
            "orange" to PaintShop.Finish.SOLID, "green" to PaintShop.Finish.SATIN,
        ), f)
        // Hunter Green keeps its own colour (owner 14:09), only more matt
        assertEquals(0x7C9277, CarPaint.byId("green").hex)
        assertTrue(CarPaint.byId("green").linear.contentEquals(CarPaint("x", "", 0x7C9277, PaintShop.Finish.SATIN).linear))
    }
}
