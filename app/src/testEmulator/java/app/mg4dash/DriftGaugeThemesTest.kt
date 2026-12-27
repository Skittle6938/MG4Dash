package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import app.mg4dash.ui.DriftGaugeEffects
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.DriftGaugeThemes.ModeLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28])
class DriftGaugeThemesTest {

    @Test fun eachDrawnDialHasItsOwnLook() {
        for (l in ModeLayout.entries) assertEquals(l, DriftGaugeThemes.design(l).layout)
        assertEquals("a look each", ModeLayout.entries.size, ModeLayout.entries.map { DriftGaugeThemes.design(it).wellTop }.toSet().size)
    }

    @Test fun lerpInterpolatesCleanlyAndSnapsDiscreteEnumsAtHalf() {
        val a = DriftGaugeThemes.design(ModeLayout.NORMAL_ARC)
        val b = DriftGaugeThemes.design(ModeLayout.CUSTOM_DRIFT)

        assertNotEquals(a.layout, b.layout)

        assertEquals(a, DriftGaugeThemes.lerp(a, b, 0f))
        assertEquals(a, DriftGaugeThemes.lerp(a, b, -0.5f))
        assertEquals(b, DriftGaugeThemes.lerp(a, b, 1f))
        assertEquals(b, DriftGaugeThemes.lerp(a, b, 2f))

        val before = DriftGaugeThemes.lerp(a, b, 0.49f)
        assertEquals(a.layout, before.layout)

        val mid = DriftGaugeThemes.lerp(a, b, 0.5f)
        assertEquals(b.layout, mid.layout)
        assertEquals((a.bloomStrength + b.bloomStrength) * 0.5f, mid.bloomStrength, 0.0005f)

        val expectedRed = (Color.red(a.accent) + Color.red(b.accent)) / 2
        val expectedGreen = (Color.green(a.accent) + Color.green(b.accent)) / 2
        val expectedBlue = (Color.blue(a.accent) + Color.blue(b.accent)) / 2
        assertEquals(expectedRed.toFloat(), Color.red(mid.accent).toFloat(), 1.1f)
        assertEquals(expectedGreen.toFloat(), Color.green(mid.accent).toFloat(), 1.1f)
        assertEquals(expectedBlue.toFloat(), Color.blue(mid.accent).toFloat(), 1.1f)

        assertTrue(DriftGaugeThemes.sameVisuals(a, a.copy()))
        assertFalse(DriftGaugeThemes.sameVisuals(a, a.copy(accent = a.accent xor 0x001100)))
    }

    @Test fun theArcAndTheNeedleAreDrawn() {
        val bmp = Bitmap.createBitmap(512, 320, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bounds = RectF(0f, 0f, 512f, 320f)
        try {
            DriftGaugeEffects.drawBloomArc(canvas, bounds, 150f, 120f, 18f, Color.CYAN, bloomStrength = 1.2f)
            DriftGaugeEffects.drawRimNeedle(canvas, 256f, 160f, 68f, 120f, -0.5f, Color.WHITE, Color.MAGENTA, 1f)
        } finally {
            bmp.recycle()
        }
    }
}
