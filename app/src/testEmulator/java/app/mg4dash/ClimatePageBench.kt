package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.system.Prefs
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import java.util.concurrent.TimeUnit

/** The Climate page opened on a car's state, for its tests and renders (#242). */
internal object ClimatePageBench {
    val flow get() = (CarBridge::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(CarBridge) as app.mg4dash.car.StateCell).flow
    val warm = VehicleState(connected = true, hvacOn = true, acOn = true, autoOn = true, fanSpeed = 4, driverTemp = 21f, outsideTemp = 8f, recirc = 1, ecoOn = false,
        defrostLinked = true, ecoLinked = true, autoAirVolume = 1, seatHeatL = 2, seatHeatR = 0, wheelHeat = 1, fanDirection = 0)

    fun open(car: VehicleState = warm, mode: Int = 1, style: Int = 2, heated: Boolean = true, rhd: Boolean = false, picture: Boolean = false): ActivityController<ClimateActivity> {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", mode)
            .putInt("theme_style", style).putInt("heated_seats", if (heated) 1 else 2).commit()
        app.mg4dash.showroom.CarLook(ctx).rhd = rhd
        flow.value = car
        val c = Robolectric.buildActivity(ClimateActivity::class.java).setup()
        repeat(if (picture) 40 else 3) {
            flow.value = car
            shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS); layout(c.get().window.decorView)
            // The picture is decoded and painted on another thread
            if (picture) Thread.sleep(120)
        }
        return c
    }

    fun layout(root: View) {
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); root.layout(0, 0, 1920, 720)
        shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
    }

    fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
}
