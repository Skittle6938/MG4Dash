package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import app.mg4dash.system.Apps
import app.mg4dash.system.Prefs
import app.mg4dash.ui.CallBanner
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

/** #213: home during a call on an hmi.btcall firmware, dark and light. build/screenshots/call_banner/{dark,light}.png. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class CallBannerShots {
    private val present = CallBanner.present
    private val inCall = Fullscreen.inCall
    private val calling = CallBanner.calling
    private val number = CallBanner.number
    private val nameOf = CallBanner.nameOf
    @After fun restore() { CallBanner.present = present; Fullscreen.inCall = inCall; CallBanner.reset(); CallBanner.number = number; CallBanner.nameOf = nameOf; CallBanner.calling = calling }

    private fun shoot(name: String, light: Boolean) {
        Prefs(RuntimeEnvironment.getApplication()).raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true)
            .putInt("theme_mode", if (light) 2 else 1).putInt("home_style", 0).commit()
        CallBanner.present = { _, n -> n == Apps.BT_CALL }; CallBanner.reset()
        Fullscreen.inCall = { true }; CallBanner.calling = { true }
        CallBanner.number = { "+33612345678" }; CallBanner.nameOf = { _, _ -> "Claire Martin" }
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
        CallBanner.attach(ctl.get())
        repeat(8) { shadowOf(Looper.getMainLooper()).idleFor(400, TimeUnit.MILLISECONDS); Thread.sleep(50) }
        val root = ctl.get().window.decorView
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(File("build/screenshots/call_banner").apply { mkdirs() }, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        ctl.pause().stop().destroy()
    }

    @Test fun dark() = shoot("dark", light = false)
    @Test fun light() = shoot("light", light = true)
}
