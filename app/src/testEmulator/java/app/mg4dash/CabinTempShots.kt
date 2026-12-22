package app.mg4dash

import android.app.Activity
import android.bluetooth.le.ScanRecord
import android.bluetooth.le.ScanResult
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.BleThermometer
import app.mg4dash.climate.CabinTemp
import app.mg4dash.climate.CabinTemp.Source
import app.mg4dash.climate.Ismart
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.settings.CabinTempWindow
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.Prefs
import app.mg4dash.system.SecretBox
import app.mg4dash.ui.Rows
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBluetoothDevice
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers
import java.io.File
import javax.crypto.spec.SecretKeySpec

/** The temperature inside wherever it is shown, and its settings (idea from #251; build/screenshots/cabin_temp). Everything in them is made up. */
@Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class CabinTempShots {
    private val bench = SimpleHomeBench
    private val prefs get() = bench.prefs
    private val key = SecretBox.key
    private val listen = BleThermometer.listen
    private lateinit var before: VehicleState
    private var open: ActivityController<out Activity>? = null

    @Before fun begin() {
        CarBridge.start(RuntimeEnvironment.getApplication()); before = CarBridge.state.value
        SecretBox.key = { SecretKeySpec(ByteArray(32), "AES") }
        CabinTemp.reset(); bench.reset()
    }

    @After fun end() {
        close()
        SecretBox.key = key; BleThermometer.listen = listen
        prefs.raw.edit().clear().commit(); bench.car.value = before; CabinTemp.reset()
    }

    private fun close() { ShadowDialog.getShownDialogs().filter { it.isShowing }.forEach { it.dismiss() }; ShadowDialog.reset(); open?.pause()?.stop()?.destroy(); open = null }

    /** Time for the reading, made on another thread, and for the pictures to be painted. */
    private fun settle(a: Activity) = repeat(12) {
        bench.car.value = bench.car.value.copy(connected = true, hvacOn = true, autoOn = false, acOn = true, fanSpeed = 4, driverTemp = 21f, outsideTemp = 2f)
        bench.idle(1); ClimatePageBench.layout(a.window.decorView); Thread.sleep(60)
    }

    private fun <T : Activity> start(type: Class<T>, intent: Intent = Intent(), edit: SharedPreferences.Editor.() -> Unit): T {
        close()
        prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1).putInt("theme_style", 2)
            .putInt("heated_seats", 2).putInt("cabin_temp_source", Source.ISMART.id).apply(edit).commit()
        CabinTemp.changed()
        val c = Robolectric.buildActivity(type, intent).setup().also { open = it }
        bench.play(); settle(c.get())
        return c.get()
    }

    /** What the screen shows: the page, then each open window in its middle, the rest darkened. */
    private fun save(name: String) {
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(-0x1000000) }; val canvas = Canvas(bmp)
        open!!.get().window.decorView.draw(canvas)
        for (d in ShadowDialog.getShownDialogs().filter { it.isShowing }) {
            canvas.drawColor(0x99000000.toInt())
            val w = d.window!!; val v = w.decorView
            v.measure(View.MeasureSpec.makeMeasureSpec(if (w.attributes.width > 0) w.attributes.width else 1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.AT_MOST))
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            canvas.save(); canvas.translate((1920 - v.width) / 2f, (720 - v.height) / 2f); v.draw(canvas); canvas.restore()
        }
        File(File("build/screenshots/cabin_temp").apply { mkdirs() }, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun home(name: String, edit: SharedPreferences.Editor.() -> Unit = {}) {
        start(MainActivity::class.java) { putString("home_layout", "full").putString("slots_full", "tl=climate;tc=hourly;tr=media;bl=energy;bc=daily;br=trip"); edit() }
        save(name)
    }

    @Test fun standardHome() {
        home("home_standard_none") { putInt("cabin_temp_source", 0) }
        home("home_standard")
        home("home_standard_light") { putInt("theme_mode", 2) }
        home("home_standard_classic") { putInt("theme_style", 1) }
        home("home_standard_heated_seats") { putInt("heated_seats", 1) }
        home("home_big") { putInt("home_style", Prefs.STYLE_BIG).putString("home_layout_big", "big_quad").putString("slots_big_quad", "tl=climate;bl=energy;tr=media;br=hourly") }
        CabinTemp.mock = false
        home("home_standard_no_value")
    }

    @Test fun simpleHome() {
        home("home_simple") { putInt("home_style", 1).putInt("heated_seats", 1) }
        home("home_simple_light") { putInt("home_style", 1).putInt("heated_seats", 1).putInt("theme_mode", 2) }
    }

    @Test fun climatePages() {
        for ((layout, name) in listOf(1 to "simple", 2 to "standard")) {
            start(ClimateActivity::class.java) { putInt("climate_layout", layout).putInt("heated_seats", 1) }
            // The Standard page's car is decoded and painted on another thread
            repeat(3) { settle(open!!.get()) }
            save("page_$name")
        }
    }

    private fun texts(v: View) = bench.all(v).filterIsInstance<TextView>()
    private fun tap(root: View, label: String) {
        var row: View = texts(root).first { it.text.toString() == label }
        while (row.tag != Rows.TAG_ROW) row = row.parent as View
        row.performClick(); bench.idle()
    }

    /** The settings' Car tab and the window opened from its row, as someone sees them. */
    private fun window(name: String, source: Source, edit: SharedPreferences.Editor.() -> Unit = {}, then: (Activity, View) -> Unit = { _, _ -> }) {
        val a = start(SettingsActivity::class.java, Intent().putExtra(SettingsActivity.EXTRA_TAB, SettingsActivity.TAB_CAR)) { putInt("cabin_temp_source", source.id); edit() }
        if (source == Source.ISMART) { Ismart.edit(a, user = "driver@example.com", password = "password"); Ismart.choose(a, Ismart.Car("LSJW00000000MG400", "MG4")) }
        tap(a.window.decorView, a.getString(R.string.cabin_title)); settle(a)
        then(a, ShadowDialog.getLatestDialog().window!!.decorView)
        save(name)
    }

    /** What a thermometer sends out around it: its name, then [data]. */
    private fun announce(address: String, name: String, data: String): ScanResult {
        val bytes = byteArrayOf((name.length + 1).toByte(), 9) + name.toByteArray() + data.split(' ').map { it.toInt(16).toByte() }
        return ScanResult(ShadowBluetoothDevice.newInstance(address),
            ReflectionHelpers.callStaticMethod<ScanRecord>(ScanRecord::class.java, "parseFromBytes", ReflectionHelpers.ClassParameter.from(ByteArray::class.java, bytes)), -60, 0)
    }

    @Test fun settings() {
        start(SettingsActivity::class.java, Intent().putExtra(SettingsActivity.EXTRA_TAB, SettingsActivity.TAB_CAR)) { putInt("cabin_temp_source", 0) }
        save("settings_car")
        window("window_off", Source.OFF)
        window("window_choice", Source.OFF) { a, w -> tap(w, a.getString(R.string.tsoc_col_source)) }
        window("window_ismart", Source.ISMART)
        window("window_home_assistant", Source.HA, { putString("ha_url", "http://homeassistant.local:8123").putString("ha_token", "x").putString("cabin_ha_entity", "sensor.mg4_interior_temperature").putString("cabin_ha_name", "MG4 intérieur") })
        window("window_bluetooth", Source.BLE, { putString("cabin_ble_mac", "A4:C1:38:11:22:33").putString("cabin_ble_name", "SBHT-003C") })
        BleThermometer.listen = { _, _, heard ->
            heard(announce("A4:C1:38:11:22:33", "SBHT-003C", "07 16 D2 FC 40 02 3E 08"))
            heard(announce("A4:C1:38:44:55:66", "GVH5075_4456", "09 FF 88 EC 00 03 49 CC 64 00"));
            {}
        }
        window("window_thermometers", Source.BLE) { a, w -> tap(w, CabinTempWindow.name(a, Source.BLE)) }
    }
}
