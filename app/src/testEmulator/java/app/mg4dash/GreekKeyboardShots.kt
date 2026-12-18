package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.system.Prefs
import app.mg4dash.ui.CarKeyboard
import app.mg4dash.ui.Themes
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The Greek keyboard (#237): no key's text cut, dark and light; pictures in build/screenshots/keyboard. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "el-w1920dp-h720dp-land-mdpi")
class GreekKeyboardShots {
    private fun keys(v: View): List<TextView> = when (v) { is TextView -> listOf(v); is ViewGroup -> (0 until v.childCount).flatMap { keys(v.getChildAt(it)) }; else -> emptyList() }

    @Test fun everyKeyHoldsItsText() {
        val app = RuntimeEnvironment.getApplication(); val dir = File("build/screenshots/keyboard").apply { mkdirs() }
        for (light in listOf(false, true)) {
            Prefs(app).raw.edit().putInt("theme_mode", if (light) 2 else 1).commit()
            val k = CarKeyboard(Themes.themed(app, big = false), "el")
            fun shot(name: String) {
                k.measure(View.MeasureSpec.makeMeasureSpec(1184, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED); k.layout(0, 0, 1184, k.measuredHeight)
                val b = Bitmap.createBitmap(1184, k.height, Bitmap.Config.ARGB_8888); k.draw(Canvas(b))
                File(dir, "${if (light) "light" else "dark"}_$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                for (t in keys(k)) assertTrue("$name « ${t.text} »", t.lineCount <= 1 && t.paint.measureText(t.text.toString()) <= t.width - t.paddingLeft - t.paddingRight && t.layout.height <= t.height)
            }
            fun press(l: String) = keys(k).first { it.text.toString() == l }.performClick()
            shot("letters"); press("΄"); shot("tonos"); press("⇧"); shot("tonos_capitals"); press("ABC"); shot("latin"); press("123"); shot("symbols")
        }
    }
}
