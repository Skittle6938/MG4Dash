package app.mg4dash

import app.mg4dash.showroom.CarPaint
import app.mg4dash.showroom.PaintShop
import org.junit.Assert.assertEquals
import org.junit.Test

/** 08/12 (owner 12:04): Brighton Blue a plain paint, Fizzy Orange a discreet metallic, the other paints as they were. */
class PaintFinishTest {
    @Test fun finishes() {
        val f = CarPaint.OFFICIAL.associate { it.id to it.finish }
        assertEquals(mapOf(
            "white" to PaintShop.Finish.SOLID, "black" to PaintShop.Finish.METAL, "silver" to PaintShop.Finish.METAL,
            "grey" to PaintShop.Finish.METAL, "blue" to PaintShop.Finish.PLAIN, "red" to PaintShop.Finish.METAL,
            "orange" to PaintShop.Finish.SOFT_METAL, "green" to PaintShop.Finish.SATIN,
        ), f)
    }
}
