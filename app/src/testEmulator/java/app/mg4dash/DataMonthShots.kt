package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.DataUsage
import org.junit.After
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
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** The 4G data window by calendar month (02/12): build/screenshots/data_month/data_month_<theme>.png, on the 20th. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class DataMonthShots {
    @After fun realClock() { DataUsage.now = { Calendar.getInstance() } }

    private fun find(v: View, t: String): View? = when {
        v is TextView && v.text.toString() == t -> v
        v is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it), t) }
        else -> null
    }

    private fun shoot(theme: Int, name: String) {
        DataUsage.now = { Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, 20) } }
        RuntimeEnvironment.getApplication().getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE).edit().putInt("theme_mode", theme).commit()
        val act = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS) }
        var row = find(act.window.decorView, act.getString(R.string.du_detail_open))!!
        while (!row.hasOnClickListeners()) row = row.parent as View
        row.performClick()
        repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS) }
        val root = ShadowDialog.getLatestDialog().window!!.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(File("build/screenshots/data_month").apply { mkdirs() }, "data_month_$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun dark() = shoot(1, "dark")
}
