package app.mg4dash

import android.provider.Settings
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.energy.TrueSoc
import app.mg4dash.map.NavRepo
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.ui.Rows
import app.mg4dash.ui.TrueSocDetails
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/** True SOC (17/12): bands, table, conversion, the key shared with MG4Link, the scale of MG4Link's figures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TrueSocTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val day = 24 * 3600_000L

    @After fun clean() { TrueSocStore.forTests(); Locale.setDefault(Locale.US) }

    /** Every band measured with the same kWh per %. */
    private fun equalBins(kwhPerPct: Float = 0.6f, drop: Float = 4f) = TrueSoc.Bins().apply {
        for (i in 0 until TrueSoc.BANDS) { kwh[i] = kwhPerPct * drop; this.drop[i] = drop; precise[i] = drop }
        at = 1L
    }

    @Test fun equalBandsGiveTheCarsPercent() {
        val t = TrueSoc.table(TrueSoc.bands(equalBins(), 61f, 64))
        assertArrayEquals(TrueSoc.IDENTITY, t, 0.051f)
        assertTrue(TrueSoc.bands(equalBins(), 61f, 64).all { it.source == TrueSoc.Source.MEASURED })
    }

    @Test fun priorAloneFor64() {
        val bands = TrueSoc.bands(TrueSoc.Bins(), 61f, 64)
        assertTrue(bands.all { it.source == TrueSoc.Source.VOLTAGE })
        // More energy per % at the top (higher voltage): the true SOC lags at mid range
        assertTrue(bands[19].kwhPerPct > bands[3].kwhPerPct * 1.1f)
        assertEquals("mean kWh per % = capacity / 100", 0.61f, bands.map { it.kwhPerPct }.average().toFloat(), 0.001f)
        val t = TrueSoc.table(bands)
        assertEquals(0f, t[0], 0f); assertEquals(100f, t[20], 0f)
        assertTrue("half the car's % is less than half the energy: ${t[10]}", t[10] < 50f && t[10] > 44f)
        // The 77: the same shape, slightly flatter (17 V higher); the 51: almost the car's own
        val t51 = TrueSoc.table(TrueSoc.bands(TrueSoc.Bins(), 49f, 51))
        assertTrue(Math.abs(t51[10] - 50f) < 2f)
    }

    @Test fun bandMeasuredFrom3Percent() {
        val b = TrueSoc.Bins().apply { at = 1L }
        // 2.9 % seen to the tenth: mixed; 3 %: measured
        b.kwh[10] = 2.9f * 0.8f; b.drop[10] = 2.9f; b.precise[10] = 2.9f
        assertEquals(TrueSoc.Source.MIX, TrueSoc.bands(b, 61f, 64)[10].source)
        b.kwh[10] = 3f * 0.8f; b.drop[10] = 3f; b.precise[10] = 3f
        val band = TrueSoc.bands(b, 61f, 64)[10]
        assertEquals(TrueSoc.Source.MEASURED, band.source); assertEquals(0.8f, band.kwhPerPct, 0.0001f)
        // Whole % only: 6 % needed
        b.precise[10] = 0f
        assertEquals(TrueSoc.Source.MIX, TrueSoc.bands(b, 61f, 64)[10].source)
        b.kwh[10] = 6f * 0.8f; b.drop[10] = 6f
        assertEquals(TrueSoc.Source.MEASURED, TrueSoc.bands(b, 61f, 64)[10].source)
        // Mixed by the share of the drop: half way at 1.5 %
        val c = TrueSoc.Bins().apply { at = 1L; kwh[4] = 1.5f * 0.9f; drop[4] = 1.5f; precise[4] = 1.5f }
        val prior = TrueSoc.bands(TrueSoc.Bins(), 61f, 64)[4].kwhPerPct
        assertEquals((0.9f + prior) / 2f, TrueSoc.bands(c, 61f, 64)[4].kwhPerPct, 0.0001f)
    }

    @Test fun forgetting() {
        val b = TrueSoc.Bins()
        b.add(52.3f, 0.01f, 0.02f, true, 1000L)
        assertEquals(10, TrueSoc.band(52.3f))
        assertEquals(0.01f, b.kwh[10], 1e-6f)
        b.add(52.3f, 0f, 0f, true, 1000L + 30 * day)
        assertEquals("halved after 30 days", 0.005f, b.kwh[10], 1e-5f)
        assertEquals(0.01f, b.drop[10], 1e-5f)
        b.volt(52f, 380f, 5f, 1000L + 30 * day); b.volt(52f, 390f, 40f, 1000L + 30 * day)
        assertEquals("only under 10 A", 1f, b.readings[10], 0f)
        // Kept as text and read back
        val back = TrueSoc.Bins.decode(b.encode())
        assertEquals(b.kwh[10], back.kwh[10], 0f); assertEquals(b.at, back.at)
    }

    @Test fun tableAlwaysRises() {
        val r = java.util.Random(7)
        repeat(200) {
            val b = TrueSoc.Bins().apply { at = 1L }
            for (i in 0 until TrueSoc.BANDS) {
                b.drop[i] = r.nextFloat() * 8f - 1f; b.kwh[i] = b.drop[i] * (r.nextFloat() * 3f - 0.5f); b.precise[i] = if (r.nextBoolean()) b.drop[i] else 0f
                if (r.nextInt(4) == 0) { b.volts[i] = (300f + r.nextFloat() * 150f) * 40f; b.readings[i] = 40f }
            }
            val t = TrueSoc.table(TrueSoc.bands(b, 30f + r.nextFloat() * 60f, listOf(51, 64, 77)[r.nextInt(3)]))
            assertEquals(0f, t[0], 0f); assertEquals(100f, t[20], 0f)
            for (k in 1 until TrueSoc.POINTS) assertTrue("rising at $k: ${t.toList()}", t[k] > t[k - 1])
            assertNotNull(TrueSoc.parseKey(TrueSoc.keyText(true, t)))
        }
    }

    @Test fun conversionAtTheEnds() {
        val t = TrueSoc.table(TrueSoc.bands(TrueSoc.Bins(), 61f, 64))
        assertEquals(0f, TrueSoc.toTrue(0f, t), 0f)
        assertEquals(100f, TrueSoc.toTrue(100f, t), 0f)
        assertEquals(t[1] / 50f, TrueSoc.toTrue(0.1f, t), 0.0001f)
        assertEquals(100f - (100f - t[19]) / 50f, TrueSoc.toTrue(99.9f, t), 0.0001f)
        assertEquals(0f, TrueSoc.toTrue(-3f, t), 0f); assertEquals(100f, TrueSoc.toTrue(104f, t), 0f)
        // The table read back the other way
        for (v in listOf(0f, 0.1f, 13.7f, 50f, 87.2f, 99.9f, 100f)) assertEquals(v, TrueSoc.toCar(TrueSoc.toTrue(v, t), t), 0.001f)
    }

    @Test fun keyFormat() {
        // A decimal point whatever the language (French writes a comma)
        Locale.setDefault(Locale.FRANCE)
        val text = TrueSoc.keyText(true, TrueSoc.IDENTITY)
        assertEquals("1;on;" + (0..20).joinToString(",") { "${it * 5}.0" }, text)
        assertEquals("1;off;", TrueSoc.keyText(false, TrueSoc.IDENTITY).take(6))
        val k = TrueSoc.parseKey(text)!!
        assertTrue(k.on); assertArrayEquals(TrueSoc.IDENTITY, k.table, 0f)
        // Not valid: another version, a point not rising, ends not 0 and 100, a count off, a comma
        assertNull(TrueSoc.parseKey(text.replaceFirst("1;", "2;")))
        assertNull(TrueSoc.parseKey(text.replace(",10.0,", ",5.0,")))
        assertNull(TrueSoc.parseKey(text.replace("100.0", "99.0")))
        assertNull(TrueSoc.parseKey(text.substringBeforeLast(",")))
        assertNull(TrueSoc.parseKey("1;on;0,0;5,0"))
        assertNull(TrueSoc.parseKey("1;maybe;" + text.substringAfterLast(';')))
        assertNull(TrueSoc.parseKey(null))
    }

    @Test fun rewriteThreshold() {
        val old = TrueSoc.Key(true, TrueSoc.IDENTITY)
        val t = TrueSoc.IDENTITY.copyOf().also { it[10] = 50.4f }
        val u = TrueSoc.IDENTITY.copyOf().also { it[10] = 50.5f }
        val now = 10 * day
        assertFalse("0.4 moved: no", TrueSoc.rewrite(old, true, t, now - 2 * 3600_000L, now))
        assertTrue("0.5 moved, an hour since: yes", TrueSoc.rewrite(old, true, u, now - 3600_000L, now))
        assertFalse("0.5 moved, under an hour: no", TrueSoc.rewrite(old, true, u, now - 3500_000L, now))
        assertTrue("first write of this run", TrueSoc.rewrite(old, true, u, 0L, now))
        assertTrue("option changed: at once", TrueSoc.rewrite(old, false, TrueSoc.IDENTITY, now - 1000L, now))
        assertTrue("no key", TrueSoc.rewrite(null, false, TrueSoc.IDENTITY, now, now))
    }

    @Test fun keyWrittenByTheStore() {
        TrueSocStore.forTests()
        TrueSocStore.setOn(app, true)
        val k = TrueSocStore.read(app)!!
        assertTrue(k.on); assertArrayEquals(TrueSocStore.table, k.table, 0f)
        assertTrue(Prefs(app).raw.getBoolean(TrueSocStore.PREF, false))
        TrueSocStore.setOn(app, false)
        assertFalse(TrueSocStore.read(app)!!.on)
    }

    @Test fun nothingInMaintenance() {
        TrueSocStore.forTests()
        Settings.Global.putString(app.contentResolver, TrueSoc.KEY, null)
        Prefs(app).valetMode = true
        try {
            TrueSocStore.drove(app, 52f, 0.5f, 1f, true)
            TrueSocStore.voltage(app, 52f, 390f, 2f)
            assertEquals(0f, TrueSocStore.bins(app).kwh[10], 0f)
            assertEquals(0f, TrueSocStore.bins(app).readings[10], 0f)
            TrueSocStore.setOn(app, true)
            assertNull("no key written", Settings.Global.getString(app.contentResolver, TrueSoc.KEY))
        } finally { Prefs(app).valetMode = false }
        TrueSocStore.drove(app, 52f, 0.5f, 1f, true)
        assertEquals(0.5f, TrueSocStore.bins(app).kwh[10], 0f)
    }

    @Test fun shownScale() {
        val t = TrueSoc.table(TrueSoc.bands(TrueSoc.Bins(), 61f, 64))
        val s = VehicleState(batteryPercent = 50, socPrecise = 50.4f)
        TrueSocStore.forTests(false, t)
        assertEquals(50.4f, TrueSocStore.shown(s)!!, 0f)
        assertEquals(50, TrueSocStore.shownPercent(s))
        assertEquals(String.format(Locale.getDefault(), "%.1f %%", 50.4f), VehicleState.socLabel(s))
        TrueSocStore.forTests(true, t)
        assertEquals(TrueSoc.toTrue(50.4f, t), TrueSocStore.shown(s)!!, 0f)
        assertEquals(Math.round(TrueSoc.toTrue(50.4f, t)), TrueSocStore.shownPercent(s))
        assertEquals(String.format(Locale.getDefault(), "%.1f %%", TrueSoc.toTrue(50.4f, t)), VehicleState.socLabel(s))
        // Whole % only: rounded
        assertEquals("${Math.round(TrueSoc.toTrue(50f, t))} %", VehicleState.socLabel(VehicleState(batteryPercent = 50)))
        // The car's % kept for what goes to the car and the records
        assertEquals(50.4f, TrueSocStore.car(s)!!, 0f)
    }

    @Test fun mg4LinkFiguresInTheScaleShown() {
        val t = TrueSoc.table(TrueSoc.bands(TrueSoc.Bins(), 61f, 64))
        val car = 40; val asTrue = Math.round(TrueSoc.toTrue(40f, t))
        assertTrue(asTrue != car)
        // Option on: a car value converted, a true one as is; option off: a true one back to the car's, a car one as is
        assertEquals(asTrue, TrueSoc.fromLink(car, linkTrue = false, on = true, t = t))
        assertEquals(asTrue, TrueSoc.fromLink(asTrue, linkTrue = true, on = true, t = t))
        assertEquals(car, TrueSoc.fromLink(car, linkTrue = false, on = false, t = t))
        assertEquals(Math.round(TrueSoc.toCar(asTrue.toFloat(), t)), TrueSoc.fromLink(asTrue, linkTrue = true, on = false, t = t))
        // Through MG4Link's extras: "battery_scale" absent (older MG4Link) = the car's
        TrueSocStore.forTests(true, t)
        fun extras(scale: String?) = android.os.Bundle().apply {
            putInt("arrival_battery_percent", 40)
            putString("route_stops", """{"v":1,"stops":[{"arrival_percent":40,"destination":true,"charge":{"departure_percent":40}}]}""")
            scale?.let { putString("battery_scale", it) }
        }
        val old = NavRepo.fromExtras(extras(null))
        assertEquals(asTrue, old.arrivalBattery)
        assertEquals(asTrue, old.stops.single().arrivalPercent)
        assertEquals(asTrue, old.stops.single().charge!!.departurePercent)
        assertEquals(40, NavRepo.fromExtras(extras("true")).arrivalBattery)
        assertEquals(asTrue, NavRepo.fromExtras(extras("car")).arrivalBattery)
        TrueSocStore.forTests(false, t)
        assertEquals(40, NavRepo.fromExtras(extras(null)).arrivalBattery)
        assertEquals(Math.round(TrueSoc.toCar(40f, t)), NavRepo.fromExtras(extras("true")).arrivalBattery)
    }

    /** The % shown follows the key's table (what MG4Link reads) until the key is written again, not each 30 s recompute. */
    @Test fun shownFollowsTheSharedTable() {
        Settings.Global.putString(app.contentResolver, TrueSoc.KEY, null)
        TrueSocStore.forTests(true, TrueSoc.IDENTITY)
        TrueSocStore.setOn(app, true)
        assertArrayEquals(TrueSoc.IDENTITY, TrueSocStore.read(app)!!.table, 0f)
        // The learnt table moved by more than 0.5, but the key was written under an hour ago: shown stays on the key's
        val moved = TrueSoc.table(TrueSoc.bands(TrueSoc.Bins(), 61f, 64))
        assertTrue(Math.abs(moved[10] - 50f) >= 1f)
        TrueSocStore.learntForTests(moved)
        TrueSocStore.sync(app)
        assertArrayEquals(TrueSoc.IDENTITY, TrueSocStore.shared, 0f)
        assertEquals(50f, TrueSocStore.shown(50f), 0f)
        assertEquals(50, TrueSocStore.fromLink(50, linkTrue = false))
        // A forced write (option set, reset): the new table at once, in the key and in what's shown
        TrueSocStore.setOn(app, true)
        assertArrayEquals(moved, TrueSocStore.read(app)!!.table, 0f)
        assertArrayEquals(moved, TrueSocStore.shared, 0f)
        assertEquals(TrueSoc.toTrue(50f, moved), TrueSocStore.shown(50f), 0f)
    }

    @Test fun startTakesTheKeysTableElseTheLearntOne() {
        // No valid key: the learnt (computed) table
        Settings.Global.putString(app.contentResolver, TrueSoc.KEY, "garbage")
        TrueSocStore.forTests()
        TrueSocStore.start(app)
        assertArrayEquals(TrueSocStore.table, TrueSocStore.shared, 0f)
        // A valid key, in maintenance mode (nothing written): its table is the one in use
        val key = TrueSoc.IDENTITY.copyOf().also { it[10] = 47f }
        Settings.Global.putString(app.contentResolver, TrueSoc.KEY, TrueSoc.keyText(true, key))
        Prefs(app).valetMode = true
        try {
            TrueSocStore.forTests()
            TrueSocStore.start(app)
            assertArrayEquals(key, TrueSocStore.shared, 0f)
            assertEquals("key left alone", TrueSoc.keyText(true, key), Settings.Global.getString(app.contentResolver, TrueSoc.KEY))
        } finally { Prefs(app).valetMode = false }
    }

    @Test fun tripStartInTheScaleShown() {
        val t = TrueSoc.table(TrueSoc.bands(TrueSoc.Bins(), 61f, 64))
        val f = EnergyMonitor::class.java.getDeclaredField("_tripStartSoc").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = f.get(EnergyMonitor) as kotlinx.coroutines.flow.MutableStateFlow<Int?>
        val before = flow.value
        try {
            flow.value = 40
            TrueSocStore.forTests(false, t)
            assertEquals(40f, TrueSocStore.tripStart()!!, 0f)
            TrueSocStore.forTests(true, t)
            assertEquals(TrueSoc.toTrue(40f, t), TrueSocStore.tripStart()!!, 0f)
            flow.value = null
            assertNull(TrueSocStore.tripStart())
        } finally { flow.value = before }
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
    fun detailsWindowFitsStandardAndBigDisplay() {
        fun check(homeStyle: Int, requireNoScroll: Boolean) {
            Prefs(app).raw.edit().putBoolean("tutorial_shortcuts_seen", true).putInt("home_style", homeStyle)
                .putInt("battery_model", 64).putFloat("battery_kwh", 58.4f).commit()
            TrueSocStore.forTests(true)
            val a = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get()
            try {
                TrueSocDetails.show(a)
                val dlg = org.robolectric.shadows.ShadowDialog.getLatestDialog()
                val root = dlg.window!!.decorView
                val w = Rows.windowWidth(a, 1500)
                root.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY),
                    android.view.View.MeasureSpec.makeMeasureSpec(720, android.view.View.MeasureSpec.AT_MOST))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)

                fun findAll(v: android.view.View, pred: (android.view.View) -> Boolean): List<android.view.View> {
                    val out = mutableListOf<android.view.View>()
                    if (pred(v)) out += v
                    if (v is android.view.ViewGroup) for (i in 0 until v.childCount) out += findAll(v.getChildAt(i), pred)
                    return out
                }
                val curve = findAll(root) { it is TrueSocDetails.Curve }.single()
                val leftCol = curve.parent as android.widget.LinearLayout
                val body = leftCol.parent as android.widget.LinearLayout
                val rightCol = body.getChildAt(1) as android.widget.LinearLayout
                val tableScroll = rightCol.getChildAt(1) as android.widget.ScrollView
                val table = tableScroll.getChildAt(0) as android.widget.LinearLayout
                val outerScroll = body.parent as android.widget.ScrollView

                assertEquals("all 20 bands", TrueSoc.BANDS, table.childCount)
                assertTrue("curve and footer fit without outer scroll (left=${leftCol.measuredHeight}, outer=${outerScroll.measuredHeight})",
                    leftCol.measuredHeight <= outerScroll.measuredHeight)
                assertTrue("sticky header + scroll fit inside outer area (right=${rightCol.measuredHeight}, outer=${outerScroll.measuredHeight})",
                    rightCol.measuredHeight <= outerScroll.measuredHeight)
                if (requireNoScroll) {
                    assertTrue("all 20 bands fit without scrolling at 160 dpi (table=${table.measuredHeight}, scroll=${tableScroll.measuredHeight})",
                        table.measuredHeight <= tableScroll.measuredHeight)
                }
                dlg.dismiss()
            } finally {
                a.finish()
                TrueSocStore.forTests()
            }
        }
        check(homeStyle = 0, requireNoScroll = true)
        check(homeStyle = Prefs.STYLE_BIG, requireNoScroll = false)
    }

    @Test fun formatPassesShowsBandPassesWithoutZero() {
        assertEquals("—", TrueSocDetails.formatPasses(0f, java.util.Locale.US))
        assertEquals("—", TrueSocDetails.formatPasses(-1f, java.util.Locale.US))
        assertEquals("—", TrueSocDetails.formatPasses(Float.NaN, java.util.Locale.US))
        assertEquals("—", TrueSocDetails.formatPasses(0.1f, java.util.Locale.US))
        assertEquals("0.1×", TrueSocDetails.formatPasses(0.25f, java.util.Locale.US))
        assertEquals("0.5×", TrueSocDetails.formatPasses(2.7f, java.util.Locale.US))
        assertEquals("1.0×", TrueSocDetails.formatPasses(5.0f, java.util.Locale.US))
        assertEquals("2.3×", TrueSocDetails.formatPasses(11.4f, java.util.Locale.US))
        assertEquals("2,3×", TrueSocDetails.formatPasses(11.4f, java.util.Locale.FRANCE))
    }
}
