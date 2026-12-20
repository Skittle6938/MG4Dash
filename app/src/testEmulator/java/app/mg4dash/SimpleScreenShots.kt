package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.PhoneActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.shortcuts.PhoneFavorites
import app.mg4dash.system.Prefs
import app.mg4dash.ui.PageActivity
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** All tabs and a second pass in Classic, with the controls on the right. */
@Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class SimpleScreenShots {
    private val dir = File("build/screenshots/simple-pages").apply { mkdirs() }
    private val state = ClimatePageBench.warm.copy(batteryPercent = 76, rangeKm = 284, chargeStatus = 7, chargeCtrl = 2,
        driveMode = 7, steeringMode = 1, brakePedalMode = 2, enduranceMode = 1, lasMode = 3, fcwState = 2,
        fcwBrakeMode = 2, regenLevel = 1, onePedal = 0, tsr = 1, udw = 0, fanDirection = 5)

    private fun shots(page: Class<out PageActivity>, name: String, vararg pairs: Pair<Int, Int>, sides: List<Boolean> = listOf(false, true)) {
        val ctx = RuntimeEnvironment.getApplication()
        for (right in sides) {
            val prefs = Prefs(ctx)
            prefs.raw.edit().clear().putInt("heated_seats", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
            prefs.homeStyle = 1
            prefs.climateHoldEnabled = true
            prefs.themeMode = if (right) 2 else 1
            prefs.themeStyle = if (right) 1 else 2
            prefs.barSide = if (right) 2 else 1
            app.mg4dash.showroom.CarLook(ctx).rhd = right
            PhoneActivity.contacts(ctx).take(3).forEachIndexed { i, e ->
                PhoneFavorites.set(prefs, i, PhoneFavorites.Fav(e.name, e.number))
            }
            val previous = ClimatePageBench.flow.value
            ClimatePageBench.flow.value = state
            val c = Robolectric.buildActivity(page).setup().visible()
            val a = c.get()
            val root = a.window.decorView
            try {
                repeat(25) {
                    ClimatePageBench.flow.value = state
                    ClimatePageBench.layout(root)
                    Thread.sleep(90)
                }
                fun save(tag: String) {
                    shadowOf(Looper.getMainLooper()).idleFor(350, TimeUnit.MILLISECONDS)
                    repeat(3) { ClimatePageBench.layout(root) }
                    val bitmap = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
                    root.draw(Canvas(bitmap))
                    File(dir, "$name$tag.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                }
                save(if (right) "-right" else "")
                if (!right) pairs.forEachIndexed { i, (left, other) ->
                    for (id in listOf(left, other)) if (id != 0) {
                        ClimatePageBench.all(root).first { it.contentDescription == a.getString(id) && it.isClickable }.performClick()
                    }
                    save("-${i + 1}")
                }
            } finally {
                c.pause().stop().destroy()
                ClimatePageBench.flow.value = previous
            }
        }
    }

    /** The README's, in English (docs/screenshots/simple_*.png). */
    @Config(qualifiers = "en-w1920dp-h720dp-land-mdpi")
    @Test fun readme() {
        for ((page, name) in listOf(ClimateActivity::class.java to "climate", PhoneActivity::class.java to "phone", VehicleActivity::class.java to "vehicle", EnergyActivity::class.java to "energy"))
            shots(page, "readme_$name", sides = listOf(false))
    }
    /** The streams over the cabin, dark and light, cooling and heating, every outlet open. */
    @Test fun airflow() {
        val ctx = RuntimeEnvironment.getApplication()
        for (light in listOf(false, true)) for (heat in listOf(false, true)) {
            val prefs = Prefs(ctx)
            prefs.raw.edit().clear().putInt("heated_seats", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
            prefs.homeStyle = 1; prefs.themeMode = if (light) 2 else 1; prefs.themeStyle = 1; prefs.barSide = 1
            app.mg4dash.showroom.CarLook(ctx).rhd = false
            val previous = ClimatePageBench.flow.value
            val now = state.copy(hvacOn = true, fanSpeed = 4, fanDirection = 5, driverTemp = if (heat) 24f else 18f, outsideTemp = if (heat) 5f else 31f)
            ClimatePageBench.flow.value = now
            val c = Robolectric.buildActivity(ClimateActivity::class.java).setup().visible()
            val root = c.get().window.decorView
            try {
                repeat(25) { ClimatePageBench.flow.value = now; ClimatePageBench.layout(root); Thread.sleep(90) }
                shadowOf(Looper.getMainLooper()).idleFor(350, TimeUnit.MILLISECONDS)
                repeat(3) { ClimatePageBench.layout(root) }
                val bitmap = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(bitmap))
                File(dir, "airflow-${if (light) "light" else "dark"}-${if (heat) "heat" else "cool"}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            } finally { c.pause().stop().destroy(); ClimatePageBench.flow.value = previous }
        }
    }
    @Test fun climate() = shots(ClimateActivity::class.java, "climate", R.string.simple_hold to R.string.simple_options)
    @Test fun phone() = shots(PhoneActivity::class.java, "phone", R.string.ph_contacts to R.string.conn_bt, R.string.ph_keypad to R.string.simple_fav)
    @Test fun vehicle() = shots(VehicleActivity::class.java, "vehicle", R.string.simple_aids to R.string.tr_filter_trips, R.string.simple_access to R.string.st_tab_system)
    @Test fun energy() = shots(EnergyActivity::class.java, "energy", R.string.simple_schedule to R.string.chg_tab, R.string.chg_v2l to R.string.tr_col_cons)
}
