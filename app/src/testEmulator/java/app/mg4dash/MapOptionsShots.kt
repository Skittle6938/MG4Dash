package app.mg4dash

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.concurrent.TimeUnit

/** #200: the map's options with the zoom as a −/+ stepper (9 to 18) and the rain radar switch; renders for the owner. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class MapOptionsShots {
    private fun shot(a: Activity, prefs: (Prefs) -> Unit, name: String) {
        val p = Prefs(RuntimeEnvironment.getApplication())
        prefs(p)
        MainActivity::class.java.getDeclaredMethod("mapOptions").apply { isAccessible = true }.invoke(a)
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS) }
        val w = ShadowDialog.getLatestDialog().window!!
        val dv = w.decorView
        dv.measure(View.MeasureSpec.makeMeasureSpec(w.attributes.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(a.window.decorView.height, View.MeasureSpec.AT_MOST))
        dv.layout(0, 0, dv.measuredWidth, dv.measuredHeight)
        val bmp = Bitmap.createBitmap(dv.measuredWidth, dv.measuredHeight, Bitmap.Config.ARGB_8888)
        dv.draw(Canvas(bmp))
        File(File("build/screenshots").apply { mkdirs() }, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        ShadowDialog.getLatestDialog().dismiss()
    }

    private fun act(theme: Int): Activity {
        Prefs(RuntimeEnvironment.getApplication()).raw.edit().clear().putBoolean("vertical_dock", true)
            .putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme).commit()
        return Robolectric.buildActivity(MainActivity::class.java).setup().get()
    }

    @Test fun radarOff() { shot(act(1), {}, "map_options_radar_off.png") }

    @Test fun radarOn() {
        val a = act(1)
        shot(a, { it.switchRadar(true) }, "map_options_radar_on.png")
        assertEquals(11, Prefs(RuntimeEnvironment.getApplication()).mapZoom)
    }

    @Test fun radarOnLight() { shot(act(2), { it.switchRadar(true) }, "map_options_radar_on_light.png") }

    /** 10/12: the guidance panel switch, turned off. */
    @Test fun guidanceOff() { shot(act(1), { it.mapGuidance = false }, "map_options_guidance_off.png") }
}
