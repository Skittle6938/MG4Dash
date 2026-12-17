package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.energy.InstantCons
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Instant consumption instead of the live power (#224). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class InstantConsTest {
    @Test fun powerOverSpeed() {
        assertEquals(20f, InstantCons.per100(20f, 100f)!!, 0.001f)
        assertEquals(15f, InstantCons.per100(7.5f, 50f)!!, 0.001f)
        assertEquals("regenerating: negative", -12f, InstantCons.per100(-6f, 50f)!!, 0.001f)
    }

    @Test fun onlyAbove10Kmh() {
        assertNull(InstantCons.per100(5f, 9.9f))
        assertNull(InstantCons.per100(5f, 0f))
        assertEquals(50f, InstantCons.per100(5f, 10f)!!, 0.001f)
        val c = InstantCons()
        assertNull("stopped", c.add(0, 3f, 0f))
        assertNull("no speed", c.add(1000, 3f, null))
        assertNull("no power", c.add(2000, null, 50f))
    }

    @Test fun averagedOverThreeSeconds() {
        val c = InstantCons()
        assertEquals(20f, c.add(0, 10f, 50f)!!, 0.001f)
        // A burst: averaged with the second before, not shown alone
        assertEquals(40f, c.add(1000, 30f, 50f)!!, 0.001f)
        assertEquals(40f, c.add(2000, 20f, 50f)!!, 0.001f)
        assertEquals(35f, c.add(3000, 10f, 50f)!!, 0.001f)
        // The first reading is now more than 3 s old: out
        assertEquals(40f, c.add(4000, 20f, 50f)!!, 0.001f)
        assertEquals(25f, c.add(5000, 0f, 50f)!!, 0.001f)
        // Energy over distance, not a mean of ratios: 10 kW at 100 and 10 kW at 25 km/h → 20 kW over 125 km/h
        val d = InstantCons()
        d.add(0, 10f, 100f)
        assertEquals(16f, d.add(1000, 10f, 25f)!!, 0.001f)
        // Slowing under 10 km/h starts again
        assertNull(d.add(2000, 1f, 5f))
        assertEquals(10f, d.add(3000, 5f, 50f)!!, 0.001f)
    }

    @Test fun unitsAsTheAverages() {
        assertEquals("14.2 kWh/100", InstantCons.text(14.2f, false, Locale.US))
        assertEquals("-8.0 kWh/100", InstantCons.text(-8f, false, Locale.US))
        // mi/kWh = 62.14 / kWh per 100 km
        assertEquals("4.4 mi/kWh", InstantCons.text(14.2f, true, Locale.US))
        assertEquals("— mi/kWh", InstantCons.text(-8f, true, Locale.US))
        assertEquals("— mi/kWh", InstantCons.text(0.2f, true, Locale.US))
        assertEquals("124.3 mi/kWh", InstantCons.text(0.5f, true, Locale.US))
        // No decimal from 100
        assertEquals("99.9 kWh/100", InstantCons.text(99.9f, false, Locale.US))
        assertEquals("250 kWh/100", InstantCons.text(250f, false, Locale.US))
        assertEquals("-100 kWh/100", InstantCons.text(-100f, false, Locale.US))
    }

    /** In traffic around 10 km/h: shown from 10, kept down to 8, the window started again once left. */
    @Test fun noFlickerAround10Kmh() {
        val c = InstantCons()
        assertNull("9 km/h, not shown yet", c.add(0, 2f, 9f))
        assertEquals(20f, c.add(1000, 2f, 10f)!!, 0.001f)
        assertEquals("9 km/h, kept", 20f, c.add(2000, 1.8f, 9f)!!, 0.001f)
        assertEquals("8 km/h, kept", 20f, c.add(3000, 1.6f, 8f)!!, 0.001f)
        assertNull("7.9 km/h: the power", c.add(4000, 1.58f, 7.9f))
        assertNull("9 km/h after leaving: not yet", c.add(5000, 1.8f, 9f))
        // Window started again: only the new reading
        assertEquals(30f, c.add(6000, 3f, 10f)!!, 0.001f)
    }

    /**
     * The Power card in its narrowest place (the "small" one) and the energy card with the power, the option on, with
     * the longest values met (recovering near 20 km/h, accelerating from 10 km/h), in the longest languages.
     */
    @org.junit.experimental.categories.Category(Screenshot::class)
    @Test fun shots() {
        val app = RuntimeEnvironment.getApplication()
        for (lang in listOf("en", "es", "de")) for ((name, inEnergy) in listOf("power_card" to false, "energy_card" to true)) for (v in listOf(-100f, 250f)) {
            RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
            Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1)
                .putInt("home_style", 0).putString("home_layout", "full").putBoolean("instant_cons", true).putBoolean("energy_card_power", inEnergy)
                .putString("slots_full", if (inEnergy) "tl=climate;tc=map,consumption,shortcuts;tr=media;bl=energy;bc=hourly;br=trip,phone"
                    else "tl=climate;tc=map,consumption,shortcuts;tr=media;bl=energy;bc=power;br=trip,phone").commit()
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            val label = a.javaClass.getDeclaredField("powerLabel").apply { isAccessible = true }
            val value = a.javaClass.getDeclaredField("powerValue").apply { isAccessible = true }
            val put = a.javaClass.getDeclaredMethod("scaleUnit", CharSequence::class.java).apply { isAccessible = true }
            repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            val root = a.window.decorView
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 720)
            shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
            // After the last idle: the power loop would put its own reading back
            val t = InstantCons.text(v, false)
            (value.get(a) as android.widget.TextView?)?.text = if (inEnergy) t else put.invoke(a, t) as CharSequence
            (label.get(a) as android.widget.TextView?)?.text = a.getString(R.string.sw_instant)
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 720)
            val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
            File(File("build/screenshots").apply { mkdirs() }, "instant_cons_${name}_${lang}_${v.toInt()}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            a.finish()
        }
    }
}
