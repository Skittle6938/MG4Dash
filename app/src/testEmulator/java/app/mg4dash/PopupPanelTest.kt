package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import app.mg4dash.system.AppLanguage
import app.mg4dash.car.VehicleState
import app.mg4dash.system.HvacPopupOverlay
import app.mg4dash.system.Prefs
import app.mg4dash.ui.PopupLeds
import app.mg4dash.ui.PopupLeds.Lamp
import app.mg4dash.ui.PopupPanel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The wheel's climate pop-up drawn whole by MG4Dash (18/12). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PopupPanelTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private val on = VehicleState(hvacOn = true, driverTemp = 22f, fanSpeed = 3, acOn = false, recirc = 1, defrostFront = false, defrostRear = false)
    private val offset = VehicleState.tempOffset

    @After fun back() { HvacPopupOverlay.modelForTest = null; VehicleState.tempOffset = offset; Prefs(c).raw.edit().clear().commit() }

    private fun look(light: Boolean, style: Int) { Prefs(c).raw.edit().putInt("theme_mode", if (light) 2 else 1).putInt("theme_style", style).commit() }
    private fun draw(s: VehicleState, under: PopupPanel.Key? = null): Bitmap =
        Bitmap.createBitmap(1257, 490, Bitmap.Config.ARGB_8888).also { PopupPanel(c).draw(Canvas(it), PopupPanel.shown(s), under) }

    /** What SystemUI writes in each case, with MG4Dash's calibrated number. */
    @Test fun values() {
        VehicleState.tempOffset = -1
        fun t(s: VehicleState) = PopupPanel.shown(s).let { it.temp to it.fan }
        assertEquals("21°" to "3", t(on))
        assertEquals("LO", t(on.copy(driverTemp = VehicleState.tempLo)).first)
        assertEquals("HI", t(on.copy(driverTemp = VehicleState.tempHi)).first)
        assertEquals("climate off", "- -" to "- -", t(on.copy(hvacOn = false)))
        assertEquals("unknown", "- -" to "- -", t(VehicleState()))
        assertEquals("fan off", "- -", t(on.copy(fanSpeed = 0)).second)
        assertEquals("AUTO", t(on.copy(fanSpeed = 15)).second)
        // Real car state: CarBridge/LegacyCar keep the last manual fan speed and report autoOn = true
        PopupPanel.shown(on.copy(autoOn = true, fanSpeed = 3)).let { assertEquals("AUTO", it.fan); assertTrue(it.fanOn) }
        PopupPanel.shown(on.copy(autoOn = true, fanSpeed = 0)).let { assertEquals("AUTO", it.fan); assertTrue(it.fanOn) }
        PopupPanel.shown(on.copy(autoOn = true, fanSpeed = null)).let { assertEquals("AUTO", it.fan); assertTrue(it.fanOn) }
        PopupPanel.shown(on.copy(hvacOn = false, autoOn = true, fanSpeed = 3)).let { assertEquals("- -", it.fan); assertEquals(false, it.fanOn) }
        assertEquals("11", t(on.copy(fanSpeed = 12)).second)
        val all = on.copy(defrostFront = true, defrostRear = true, recirc = 0, acOn = true)
        assertEquals(Lamp.values().toSet(), PopupPanel.shown(all).lit)
        // Switched off by MG4Dash: at once, before the car says so
        assertEquals("- -", PopupPanel.shown(all, on = false).temp); assertEquals(setOf(Lamp.DEFROST_REAR), PopupPanel.shown(all, on = false).lit)
    }

    /** The 2024 European car (132) and Taiwan's (177) keep the last set point with the climate off, the fan "OFF", as SystemUI. */
    @Test fun climateOffOnTheModelsThatKeepTheLast() {
        VehicleState.tempOffset = 0
        val off = on.copy(hvacOn = false)
        for (m in listOf(132, 177)) { HvacPopupOverlay.modelForTest = m
            PopupPanel.shown(off).let { assertEquals("22°" to "OFF", it.temp to it.fan); assertEquals(false to false, it.tempOn to it.fanOn) }
            PopupPanel.shown(on.copy(autoOn = true, fanSpeed = 0)).let { assertEquals("AUTO", it.fan); assertTrue(it.fanOn) }
            assertEquals("OFF", PopupPanel.shown(on.copy(fanSpeed = 0)).fan); assertEquals("3", PopupPanel.shown(on).fan)
            assertEquals("unknown", "- -" to "- -", PopupPanel.shown(VehicleState()).let { it.temp to it.fan }) }
        HvacPopupOverlay.modelForTest = 69
        assertEquals("- -" to "- -", PopupPanel.shown(off).let { it.temp to it.fan })
    }

    /** The model as SystemUI finds it: the car's name first. */
    @Test fun modelFromTheNameFirst() {
        assertEquals(69, HvacPopupOverlay.model("EH32_CR EUUK", 132)); assertEquals(132, HvacPopupOverlay.model("", 132))
        assertEquals(85, HvacPopupOverlay.model("EH32_CR TT", null)); assertEquals(86, HvacPopupOverlay.model("EH32 TT", 173))
    }

    /** A long "off" word stays inside the panel. */
    @Test fun longFanWordHolds() {
        look(false, 1)
        fun px(fan: String) = Bitmap.createBitmap(1257, 490, Bitmap.Config.ARGB_8888).also { PopupPanel(c).draw(Canvas(it), PopupPanel.Shown("- -", false, fan, false, emptySet())) }
        val none = px("")
        for (w in listOf("AUTO", "KAPALI", "ΑΝΕΝΕΡΓΟ")) { val b = px(w)
            for (y in 260..340) for (x in (990..1004) + (1236..1250)) assertEquals("$w at $x,$y", none.getPixel(x, y), b.getPixel(x, y)) }
    }

    /** Opaque over all of SystemUI's panel but its round corners, in every look: nothing of SystemUI's shows through. */
    @Test fun coversThePopup() {
        for (light in listOf(false, true)) for (style in 1..2) {
            look(light, style); val b = draw(on)
            assertEquals(0, b.getPixel(0, 0) ushr 24); assertEquals(0, b.getPixel(1256, 489) ushr 24)
            for (y in 40 until 450 step 5) for (x in 0 until 1257 step 4) assertEquals("$x,$y light $light style $style", 255, b.getPixel(x, y) ushr 24)
        }
        assertEquals(1257f, PopupPanel.W, 0f); assertEquals(490f, PopupPanel.H, 0f)
    }

    /** Each held key takes the lit colour with its function only. */
    @Test fun heldKeysLight() {
        // A point of each held key away from its symbol (the panel's coordinates)
        val at = mapOf(Lamp.DEFROST_FRONT to (802 to 110), Lamp.AC to (865 to 345), Lamp.DEFROST_REAR to (645 to 380), Lamp.RECIRC to (585 to 160))
        val states = mapOf(Lamp.DEFROST_FRONT to on.copy(defrostFront = true), Lamp.AC to on.copy(acOn = true), Lamp.DEFROST_REAR to on.copy(defrostRear = true), Lamp.RECIRC to on.copy(recirc = 0))
        for (light in listOf(false, true)) for (style in 1..2) {
            look(light, style); val none = draw(on)
            for ((l, s) in states) { val b = draw(s)
                for ((k, p) in at) if (k == l) assertNotEquals("$l light $light style $style", none.getPixel(p.first, p.second), b.getPixel(p.first, p.second))
                    else assertEquals("$l leaves $k", none.getPixel(p.first, p.second), b.getPixel(p.first, p.second)) }
        }
    }

    /** The button under the finger changes shade, alone, and is where it is drawn. */
    @Test fun theTouchedButtonShows() {
        // A point of each one away from its symbol (the panel's coordinates)
        val at = mapOf(PopupPanel.Key.AUTO to (723 to 290), PopupPanel.Key.WARMER to (680 to 110), PopupPanel.Key.DEFROST_FRONT to (802 to 110),
            PopupPanel.Key.FAN_UP to (916 to 295), PopupPanel.Key.AC to (865 to 345), PopupPanel.Key.COOLER to (680 to 380),
            PopupPanel.Key.DEFROST_REAR to (645 to 380), PopupPanel.Key.FAN_DOWN to (530 to 295), PopupPanel.Key.RECIRC to (585 to 160))
        assertEquals(PopupPanel.Key.values().toSet(), at.keys)
        for (light in listOf(false, true)) for (style in 1..2) for (s in listOf(on, on.copy(defrostFront = true, defrostRear = true, recirc = 0, acOn = true))) {
            look(light, style); val none = draw(s)
            for (k in at.keys) { val b = draw(s, k)
                for ((other, p) in at) if (other == k) assertNotEquals("$k light $light style $style", none.getPixel(p.first, p.second), b.getPixel(p.first, p.second))
                    else assertEquals("$k leaves $other", none.getPixel(p.first, p.second), b.getPixel(p.first, p.second))
                b.recycle() }
            none.recycle()
        }
        for ((k, p) in at) assertEquals(k, PopupPanel.keyAt(p.first.toFloat(), p.second.toFloat()))
        // Each side of a key's cut, a finger's edge around it, then nothing
        assertEquals(PopupPanel.Key.WARMER, PopupPanel.keyAt(790f, 80f)); assertEquals(PopupPanel.Key.DEFROST_FRONT, PopupPanel.keyAt(793f, 80f))
        assertEquals(PopupPanel.Key.RECIRC, PopupPanel.keyAt(530f, 180f)); assertEquals(PopupPanel.Key.FAN_DOWN, PopupPanel.keyAt(530f, 184f))
        assertEquals(PopupPanel.Key.WARMER, PopupPanel.keyAt(650f, 12f)); assertNull(PopupPanel.keyAt(640f, 80f))
        assertNull("the legend", PopupPanel.keyAt(200f, 245f)); assertNull("the values", PopupPanel.keyAt(1100f, 210f))
    }

    @Test fun legendHoldsInEveryLanguage() {
        for (l in listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs", "el")) {
            RuntimeEnvironment.setQualifiers("$l-w1920dp-h720dp-land-mdpi")
            val p = PopupPanel(c)
            assertTrue("$l at ${p.legendSize}", p.legendFits()); assertTrue("$l readable: ${p.legendSize}", p.legendSize >= 24f)
        }
        assertEquals(listOf("2" to false, "e" to true, " symbole" to false), PopupPanel.runs("2^e symbole"))
    }

    /** The look changed while parked or shown: drawn again in the new one. */
    @Test fun followsTheTheme() {
        look(false, 2); val v = PopupLeds.LampsView(c, 0f, 0f); v.layout(0, 0, 1257, 490); v.update(on)
        fun px() = Bitmap.createBitmap(1257, 490, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }.getPixel(300, 60)
        val dark = px(); look(true, 2); assertEquals(dark, px()); v.retheme(); assertNotEquals(dark, px())
    }

    /** MG4Dash's language changed in the Settings: the legend made ahead follows. */
    @Test fun followsTheLanguage() {
        look(false, 2)
        val app = RuntimeEnvironment.getApplication()
        val v = PopupLeds.LampsView(app, 0f, 0f); v.layout(0, 0, 1257, 490); v.update(on)
        fun bmp() = Bitmap.createBitmap(1257, 490, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        val before = bmp()
        val p = Prefs(app); val old = p.appLanguage
        try {
            p.appLanguage = "de"; AppLanguage.applyToApp(app); v.retheme()
            assertTrue(!before.sameAs(bmp()))
        } finally { p.appLanguage = old; AppLanguage.applyToApp(app) }
    }

    /** The whole panel draws its own synchronised scrim around the panel so backdrop and panel appear together. */
    @Test fun drawsSynchronisedScrimAroundPanel() {
        look(false, 2)
        val v = PopupLeds.LampsView(c, 331f, 115f); v.layout(0, 0, 1920, 720); v.update(on)
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        assertEquals(PopupLeds.PANEL_SCRIM, bmp.getPixel(20, 20))
        assertEquals(PopupLeds.PANEL_SCRIM, bmp.getPixel(1900, 700))
        assertEquals(255, bmp.getPixel(600, 200) ushr 24)
    }

    /** The overlay's images: transparent, SystemUI's sizes, including the dimmed backdrop (drawn by MG4Dash instead). */
    @Test fun overlayImages() {
        val dir = File("../overlay/hvacpopup/res")
        val want = mapOf("icon_bg_ac_dialog" to (1778 to 640), "icon_bg_eh32_dialog_not_tai" to (1257 to 490),
            "icon_middle_eh32_dialog_not_tai" to (504 to 398),
            "icon_btn_large_dialog" to (153 to 88), "icon_fan_large_dialog" to (41 to 41))
        val found = dir.walk().filter { it.extension == "png" }.toList()
        assertEquals(want.keys, found.map { it.nameWithoutExtension }.toSet()); assertEquals(want.size, found.size)
        for (f in found) { val b = android.graphics.BitmapFactory.decodeFile(f.path)
            assertEquals(f.name, want[f.nameWithoutExtension], b.width to b.height)
            for (y in 0 until b.height step 7) for (x in 0 until b.width step 7) assertEquals(0, b.getPixel(x, y) ushr 24) }
        assertTrue("no layout", dir.listFiles()!!.none { it.name.startsWith("layout") })
    }

    @Test fun pictures() {
        val dir = File("build/screenshots/popup").apply { mkdirs() }
        fun save(n: String, s: VehicleState) = File(dir, "$n.png").outputStream().use { draw(s).compress(Bitmap.CompressFormat.PNG, 100, it) }
        for (light in listOf(false, true)) for (style in 1..2) { look(light, style)
            save("${if (light) "light" else "dark"}_${if (style == 2) "soft" else "classic"}", on.copy(acOn = true, defrostRear = true)) }
        look(false, 2); save("all_on", on.copy(defrostFront = true, defrostRear = true, recirc = 0, acOn = true, fanSpeed = 15)); save("off", on.copy(hvacOn = false))
        save("lo", on.copy(driverTemp = VehicleState.tempLo, fanSpeed = 11))
        for (l in listOf("fr", "es", "de")) { RuntimeEnvironment.setQualifiers("$l-w1920dp-h720dp-land-mdpi"); save("lang_$l", on) }
    }
}
