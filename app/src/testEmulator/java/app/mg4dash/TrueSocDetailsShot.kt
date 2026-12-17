package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.energy.TrueSoc
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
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

/** True SOC's details window, rendered (dark and light), with some bands measured, one mixed, the rest from the voltage. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
@org.junit.experimental.categories.Category(Screenshot::class)
class TrueSocDetailsShot {
    @Test fun details() {
        val ctx = RuntimeEnvironment.getApplication()
        for ((theme, look) in listOf(1 to "dark", 2 to "light")) {
            Prefs(ctx).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme)
                .putInt("battery_model", 64).putFloat("battery_kwh", 58.4f).commit()
            // Measured from 35 to 80 % (a 64 kWh driven in the middle), a little at 30 %: more kWh per % at the top
            val b = TrueSoc.Bins().apply {
                at = System.currentTimeMillis(); updated = at
                for (i in 7..15) { drop[i] = 3f + i % 3; precise[i] = drop[i]; kwh[i] = drop[i] * (0.55f + 0.009f * (i - 7)) }
                drop[6] = 1.2f; precise[6] = 1.2f; kwh[6] = 1.2f * 0.53f
                for (i in 8..14) { volts[i] = (372f + 5f * (i - 8)) * 60f; readings[i] = 60f }
            }
            app.mg4dash.system.DataFiles.live(ctx).edit().putString("tsoc_bins", b.encode()).commit()
            TrueSocStore.forTests(true)
            TrueSocStore.start(ctx)
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
            app.mg4dash.ui.TrueSocDetails.show(a)
            shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
            val root = ShadowDialog.getLatestDialog().window!!.decorView
            // The window's own width (1500 dp, within the screen's 1920 less its margins)
            root.measure(View.MeasureSpec.makeMeasureSpec(1500, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.AT_MOST))
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            Canvas(bmp).apply { drawColor(if (theme == 2) 0xFFE9EDF2.toInt() else 0xFF06090F.toInt()); root.draw(this) }
            File(File("build/screenshots").apply { mkdirs() }, "true_soc_details_$look.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            ShadowDialog.getLatestDialog().dismiss()
            a.finish()
            TrueSocStore.forTests()
        }
    }
}
