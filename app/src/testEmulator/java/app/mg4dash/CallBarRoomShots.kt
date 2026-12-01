package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import app.mg4dash.system.Prefs
import app.mg4dash.ui.CallBarRoom
import app.mg4dash.ui.Fullscreen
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
 * #161: home with the bar on the right during a call, a stand-in for the car's call bar drawn over it where the car
 * puts it ([1559,108][1920,288], measured 01/12), before (Android Auto under it) and after (the bar's gap).
 * build/screenshots/call_bar/{before,after}.png.
 */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class CallBarRoomShots {
    private val CALL = intArrayOf(1559, 108, 1920, 288)
    private val inCall = Fullscreen.inCall
    private val read = CallBarRoom.read
    @After fun restore() { Fullscreen.inCall = inCall; CallBarRoom.read = read }

    private fun shoot(name: String, call: Boolean) {
        Prefs(RuntimeEnvironment.getApplication()).raw.edit().clear().putBoolean("vertical_dock", true).putInt("bar_side", 2)
            .putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1).putInt("home_style", 0).commit()
        Fullscreen.inCall = { call }
        CallBarRoom.read = { listOf(CALL) }
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
        repeat(8) { shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS); Thread.sleep(50) }
        val root = ctl.get().window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp); root.draw(c)
        // The car's call bar, drawn over everything as the car does: its time and the hang-up button
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val (l, t, r, b) = CALL.toList()
        p.color = Color.rgb(36, 36, 38); c.drawRoundRect(l.toFloat(), t.toFloat(), r.toFloat() + 20f, b.toFloat(), 14f, 14f, p)
        p.color = Color.rgb(218, 44, 64); c.drawCircle(r - 82f, (t + b) / 2f, 56f, p)
        p.color = Color.WHITE; p.textSize = 40f; c.drawText("00:11", l + 24f, (t + b) / 2f + 14f, p)
        File(File("build/screenshots/call_bar").apply { mkdirs() }, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        ctl.pause().stop().destroy()
    }

    @Test fun before() = shoot("before", call = false)
    @Test fun after() = shoot("after", call = true)
}
