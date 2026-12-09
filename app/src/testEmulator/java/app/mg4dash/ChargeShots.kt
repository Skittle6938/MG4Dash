package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargeSession
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The charge history's screens (01/12/2026, designs A1, A2, A3, D4 and C4 chosen by owner), with sample sessions:
 * build/screenshots/charge_*.png.
 */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ChargeShots {
    companion object {
        @Suppress("UNCHECKED_CAST")
        fun car(s: VehicleState) {
            ((CarBridge::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(CarBridge) as app.mg4dash.car.StateCell).flow).value = s
        }
    }

    /** The car as the tests before left it, given back after: the next tests in the process use it. */
    private lateinit var carBefore: VehicleState
    @org.junit.Before fun keepCar() { carBefore = CarBridge.state.value }

    /** Nothing left behind for the tests that follow in the same process. */
    @After fun reset() {
        ChargeLog.setForTest(null, emptyList())
        car(carBefore)
    }

    private fun save(root: View, name: String) {
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(File("build/screenshots").apply { mkdirs() }, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun settle() {
        repeat(6) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        repeat(10) { Thread.sleep(120); shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS) }
    }

    /** The sample history on disk (the screens load the curves from it), and [live] in progress. */
    private fun seed(live: ChargeSession?, theme: Int = 1) {
        val ctx = RuntimeEnvironment.getApplication()
        app.mg4dash.system.Prefs(ctx).raw.edit().clear().putInt("theme_mode", theme).putBoolean("vertical_dock", true)
            .putBoolean("tutorial_shortcuts_seen", true).putFloat("kwh_price", .2516f).commit()
        val st = ChargeLog.store(ctx)
        st.deleteAll()
        ChargeSamples.history().forEach { st.save(it) }
        ChargeLog.setForTest(live, st.list())
    }

    private val charging = VehicleState(connected = true, batteryPercent = 49, socPrecise = 49.2f, rangeKm = 194, chargeStatus = 10, chargeCtrl = 1,
        chargeRemainMin = 15, odometerKm = 12345, outsideTemp = 14f)

    @Test fun homeCard() {
        for ((name, live, state) in listOf(
            Triple("dc", ChargeSamples.liveDc(), charging),
            Triple("ac", ChargeSamples.liveAc(), charging.copy(batteryPercent = 65, socPrecise = 65.0f, chargeStatus = 1, chargeRemainMin = 210)),
            Triple("v2l", ChargeSamples.liveV2l(), charging.copy(batteryPercent = 78, socPrecise = 78.2f, chargeStatus = 13, chargeCtrl = 2, dischargeCtrl = 1)),
            // Plugged in waiting for its hours, and a charge stopped: the card itself, with its Charge button (owner, 01/12/2026)
            Triple("waiting", null, charging.copy(batteryPercent = 52, socPrecise = 52.0f, chargeStatus = 9, chargeCtrl = 2, chargeRemainMin = null)),
            Triple("paused", ChargeSamples.liveAcPaused(), charging.copy(batteryPercent = 65, socPrecise = 65.0f, chargeStatus = 8, chargeCtrl = 2, chargeRemainMin = null)),
        )) {
            seed(live)
            car(state)
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
            settle()
            save(a.window.decorView, "charge_home_$name.png")
            a.finish()
        }
    }

    @Test fun livePage() {
        for ((name, live, state) in listOf(
            Triple("dc", ChargeSamples.liveDc(), charging),
            Triple("ac", ChargeSamples.liveAc(), charging.copy(batteryPercent = 65, socPrecise = 65.0f, chargeStatus = 1, chargeRemainMin = 210)),
            Triple("v2l", ChargeSamples.liveV2l(), charging.copy(batteryPercent = 78, socPrecise = 78.2f, chargeStatus = 13, chargeCtrl = 2, dischargeCtrl = 1)),
            Triple("paused", ChargeSamples.liveAcPaused(), charging.copy(batteryPercent = 65, socPrecise = 65.0f, chargeStatus = 8, chargeCtrl = 2, chargeRemainMin = null)),
        )) {
            seed(live)
            car(state)
            val a = Robolectric.buildActivity(app.mg4dash.pages.ChargeActivity::class.java).setup().visible().get()
            settle()
            save(a.window.decorView, "charge_live_$name.png")
            a.finish()
        }
        // A finished session from the history
        seed(null)
        car(charging.copy(chargeStatus = 0, chargeCtrl = 2))
        val id = ChargeSamples.history()[5].id
        val i = android.content.Intent(RuntimeEnvironment.getApplication(), app.mg4dash.pages.ChargeActivity::class.java).putExtra(app.mg4dash.pages.ChargeActivity.EXTRA_ID, id)
        val a = Robolectric.buildActivity(app.mg4dash.pages.ChargeActivity::class.java, i).setup().visible().get()
        settle()
        save(a.window.decorView, "charge_session_dc.png")
    }

    @Test fun energyPage() {
        seed(ChargeSamples.liveDc())
        car(charging)
        val a = Robolectric.buildActivity(app.mg4dash.pages.EnergyActivity::class.java).setup().visible().get()
        settle()
        save(a.window.decorView, "charge_energy_live.png")
        a.finish()
        seed(null)
        car(charging.copy(chargeStatus = 0, chargeCtrl = 2))
        val b = Robolectric.buildActivity(app.mg4dash.pages.EnergyActivity::class.java).setup().visible().get()
        settle()
        // The Charges tab chosen
        fun find(v: View): android.widget.TextView? = when {
            v is android.widget.TextView && v.text?.toString() == "Recharges" -> v
            v is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
            else -> null
        }
        find(b.window.decorView)?.performClick()
        settle()
        save(b.window.decorView, "charge_energy_tab.png")
    }

    @Test fun history() {
        for (theme in listOf(1, 2)) {
            seed(null, theme)
            val a = Robolectric.buildActivity(app.mg4dash.pages.ChargeHistoryActivity::class.java).setup().visible().get()
            settle()
            val t = if (theme == 1) "" else "_light"
            save(a.window.decorView, "charge_history$t.png")
            // The month view
            fun find(v: View): View? = when {
                v.contentDescription?.toString() == "Calendrier" -> v
                v is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
                else -> null
            }
            find(a.window.decorView)?.performClick()
            settle()
            save(a.window.decorView, "charge_calendar$t.png")
            a.finish()
        }
    }
}
