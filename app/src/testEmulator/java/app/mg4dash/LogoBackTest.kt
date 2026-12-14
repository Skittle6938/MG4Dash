package app.mg4dash

import app.mg4dash.ui.LogoBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Background of downloaded logos in the media card (owner's rule, 14/12/2026, the same as Radio Dash's player): the
 * logo's colour only for a plate (straight edges, one colour all around), otherwise the theme's background, white or
 * almost black when the logo's edge is lost on it. Plain JVM, the same cases as MG4Radio's LogoBackTest.
 */
class LogoBackTest {
    private val dark = 0xFF121214.toInt(); private val light = 0xFFFFFFFF.toInt()
    private val red = 0xFFE30613.toInt(); private val blue = 0xFF0057B8.toInt(); private val white = 0xFFFFFFFF.toInt()
    private val navy = 0xFF1A2B5C.toInt(); private val yellow = 0xFFFFD500.toInt()
    private val w = 120

    private fun canvas() = IntArray(w * w)

    private fun rect(px: IntArray, x0: Int, y0: Int, x1: Int, y1: Int, c: Int) {
        for (y in y0..y1) for (x in x0..x1) px[y * w + x] = c
    }

    /** Rectangle with corners of radius [r]. */
    private fun rounded(px: IntArray, x0: Int, y0: Int, x1: Int, y1: Int, r: Int, c: Int) {
        for (y in y0..y1) for (x in x0..x1) {
            val cx = minOf(maxOf(x, x0 + r), x1 - r); val cy = minOf(maxOf(y, y0 + r), y1 - r)
            val dx = x - cx; val dy = y - cy
            if (dx * dx + dy * dy <= r * r) px[y * w + x] = c
        }
    }

    private fun disc(px: IntArray, cx: Int, cy: Int, r: Int, c: Int) {
        for (y in 0 until w) for (x in 0 until w) if ((x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r) px[y * w + x] = c
    }

    private fun shape(px: IntArray) = LogoBack.shape(px, w, w)

    @Test fun aSquareOrRectanglePlateKeepsItsColour() {
        val px = canvas()
        rect(px, 10, 30, 109, 89, red)
        rect(px, 40, 50, 80, 70, white)   // the station's name inside the plate
        val s = shape(px)
        assertEquals(red, s.plate)
        assertEquals(red, LogoBack.backing(s, dark))
        assertEquals(red, LogoBack.backing(s, light))
        // A full square too, and barely rounded corners (radius 3 over 100 points) stay straight
        val square = canvas(); rect(square, 10, 10, 109, 109, blue)
        assertEquals(blue, shape(square).plate)
        val soft = canvas(); rounded(soft, 10, 10, 109, 109, 3, blue)
        assertEquals(blue, shape(soft).plate)
    }

    @Test fun roundedOrRoundLogosAreNotPlates() {
        val r = canvas(); rounded(r, 10, 10, 109, 109, 20, red)
        assertNull(shape(r).plate)
        val round = canvas(); disc(round, 60, 60, 50, red)
        assertNull(shape(round).plate)
        // Too small to judge: not a plate
        val tiny = canvas(); rect(tiny, 0, 0, 9, 9, red)
        assertNull(shape(tiny).plate)
    }

    @Test fun aPlateNeedsOneColourAllAround() {
        val halves = canvas(); rect(halves, 10, 10, 59, 109, red); rect(halves, 60, 10, 109, 109, blue)
        assertNull(shape(halves).plate)
        // A one-point line of another colour all around: it would show on a white background
        val framed = canvas(); rect(framed, 10, 10, 109, 109, red); rect(framed, 11, 11, 108, 108, white)
        assertNull(shape(framed).plate)
        // Almost see-through anti-aliasing on the first row does not count
        val faint = canvas(); rect(faint, 9, 9, 110, 110, 0x10E30613); rect(faint, 10, 10, 109, 109, red)
        assertEquals(red, shape(faint).plate)
    }

    @Test fun otherShapesSitOnTheThemeUnlessTheirEdgeIsLost() {
        val r = canvas(); disc(r, 60, 60, 50, red)
        assertEquals(dark, LogoBack.backing(shape(r), dark))
        assertEquals(light, LogoBack.backing(shape(r), light))
        // Navy on the dark theme: lost, white background; on the light theme, the theme's background
        val n = canvas(); disc(n, 60, 60, 50, navy)
        assertEquals(LogoBack.WHITE, LogoBack.backing(shape(n), dark))
        assertEquals(light, LogoBack.backing(shape(n), light))
        // Yellow or white on the light theme: lost, almost black background
        val y = canvas(); disc(y, 60, 60, 50, yellow)
        assertEquals(LogoBack.BLACK, LogoBack.backing(shape(y), light))
        assertEquals(dark, LogoBack.backing(shape(y), dark))
        val wh = canvas(); disc(wh, 60, 60, 50, white)
        assertEquals(LogoBack.BLACK, LogoBack.backing(shape(wh), light))
        assertEquals(dark, LogoBack.backing(shape(wh), dark))
        // Only a third of the edge lost (red, right end navy): the theme's background stays
        val mixed = canvas(); disc(mixed, 60, 60, 50, red)
        for (yy in 0 until w) for (x in 85 until w) if (mixed[yy * w + x] != 0) mixed[yy * w + x] = navy
        val m = shape(mixed)
        val lost = LogoBack.lost(m.edge, dark)
        assertTrue(lost > 0 && lost * 2 < m.edge.size)
        assertEquals(dark, LogoBack.backing(m, dark))
    }

    @Test fun emptyLogoKeepsTheTheme() {
        val s = shape(canvas())
        assertNull(s.plate)
        assertEquals(0, s.edge.size)
        assertEquals(dark, LogoBack.backing(s, dark))
    }

    @Test fun contrastIsTheWcagRatio() {
        assertEquals(21.0, LogoBack.ratio(0xFFFFFFFF.toInt(), 0xFF000000.toInt()), 0.01)
        assertEquals(1.0, LogoBack.ratio(red, red), 1e-9)
        assertTrue(LogoBack.ratio(navy, dark) < LogoBack.LOST_RATIO)
        assertTrue(LogoBack.ratio(red, dark) > LogoBack.LOST_RATIO)
        assertEquals(LogoBack.ratio(red, white), LogoBack.ratio(white, red), 1e-12)
    }

    @Test fun alongCoversBothEndsOfASide() {
        val t = LogoBack.along(100, 2)
        assertEquals(2, t[0])
        assertEquals(97, t[t.size - 1])
        assertEquals(0, LogoBack.along(3, 2).size)
    }

    /** The same constants as Radio Dash's LogoBack.java, so both apps put the same background under a logo. */
    @Test fun sameConstantsAsRadioDash() {
        assertEquals(0xFF0B0E14.toInt(), LogoBack.BLACK)
        assertEquals(listOf(250, 128, 32, 24, 2), listOf(LogoBack.SOLID_ALPHA, LogoBack.EDGE_ALPHA, LogoBack.FAINT_ALPHA, LogoBack.TOLERANCE, LogoBack.OFF_SHARE))
        assertEquals(2.0, LogoBack.LOST_RATIO, 0.0)
    }
}
