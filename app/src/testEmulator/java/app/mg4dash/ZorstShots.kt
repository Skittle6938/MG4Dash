package app.mg4dash

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.system.Prefs
import app.mg4dash.system.Zorst
import app.mg4dash.ui.ShortcutsPanel
import org.junit.After
import org.junit.Before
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

/** MG4Zorst's engine sound (its issue #1): tile, window and Sound page as the real code draws them, build/screenshots/zorst/. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ZorstShots {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)
    private var now = 1_000_000L

    @Before fun setUp() {
        prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true)
            .putBoolean("fullscreen", false).commit()
        prefs.shortcutTiles = listOf("fog", "esp", "aids", "zorst", "defrost", "mode")
        ShortcutsPanel.init(ctx)
        Zorst.clock = { now }
        shadowOf(ctx.packageManager).installPackage(PackageInfo().apply {
            packageName = Zorst.PKG; longVersionCode = 128; applicationInfo = ApplicationInfo().apply { packageName = Zorst.PKG }
        })
    }

    @After fun tearDown() { Zorst.clock = { android.os.SystemClock.elapsedRealtime() } }

    private fun idle(n: Int = 5) = repeat(n) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
    private fun theme(light: Boolean) = prefs.raw.edit().putInt("theme_mode", if (light) 2 else 1).commit()

    private fun state(running: Boolean = true, stopping: Boolean = false, enabled: Boolean = true, engine: String = "v8", name: String = "V8 Cross") =
        Zorst.State(enabled, running, stopping, false, engine, name, 1, 2, 2, 40, true, 1)

    private fun bitmap(root: View, w: Int = 1920, h: Int = 720): Bitmap {
        root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, w, h)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
    }

    private fun write(bmp: Bitmap, name: String) =
        File(File("build/screenshots/zorst").apply { mkdirs() }, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun find(v: View, text: String): View? {
        if (v is TextView && v.text.toString() == text) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i), text)?.let { return it }
        return null
    }

    /** Home with the shortcuts menu pulled down; [answer] is MG4Zorst's STATE (null: none), [box] long-presses the tile. */
    private fun menu(name: String, answer: Zorst.State?, box: Boolean = false, timeout: Boolean = false) {
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get(); idle()
        val cb = a.window.callback
        fun touch(action: Int, y: Float, t: Long) = cb.dispatchTouchEvent(MotionEvent.obtain(0, t, action, 960f, y, 0))
        touch(MotionEvent.ACTION_DOWN, 10f, 0)
        var y = 10f
        for (i in 1..12) { y += 40f; touch(MotionEvent.ACTION_MOVE, y, i * 16L) }
        touch(MotionEvent.ACTION_UP, y, 300)
        repeat(12) { Thread.sleep(150); idle(1) }
        answer?.let { Zorst.received(it) }
        if (timeout) { now += 2_100; idle(12) }
        if (box) { (find(a.window.decorView, ctx.getString(R.string.sc_zorst))?.parent as View).performLongClick(); idle() }
        answer?.let { Zorst.received(it) }
        idle()
        write(bitmap(a.window.decorView), name)
        ShortcutsPanel.close(now = true); idle()
    }

    @Test fun tileAndWindow() {
        for (light in listOf(false, true)) {
            theme(light); val t = if (light) "light" else "dark"
            menu("menu_on_$t.png", state())
            menu("menu_off_$t.png", state(running = false))
            menu("menu_waiting_$t.png", null)
            menu("box_controls_$t.png", state(), box = true)
            menu("box_notallowed_$t.png", state(enabled = false), box = true)
            menu("box_unavailable_$t.png", null, box = true, timeout = true)
        }
        theme(false)
        menu("box_f1_dark.png", state(engine = "f1v10", name = "F1 V10"), box = true)
    }

    @Test fun soundPage() {
        for (light in listOf(false, true)) {
            theme(light)
            val ctl = Robolectric.buildActivity(app.mg4dash.pages.SoundActivity::class.java).setup(); val a = ctl.get(); idle()
            Zorst.received(state()); idle()
            write(bitmap(a.window.decorView), "sound_${if (light) "light" else "dark"}.png")
            ctl.pause()
        }
    }
}
