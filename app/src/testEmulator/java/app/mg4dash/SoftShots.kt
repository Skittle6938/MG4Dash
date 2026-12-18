package app.mg4dash

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import app.mg4dash.system.Prefs
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** The Classic and the Soft style, dark and light: the three homes, the pages, Settings (build/screenshots/soft). */
@Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class SoftShots {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())
    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS) }

    private val cover: Bitmap by lazy {
        val n = 480; val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, n.toFloat(), n.toFloat(), intArrayOf(0xFF1A0B3D.toInt(), 0xFFB0407A.toInt(), 0xFFFFC27A.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, n.toFloat(), n.toFloat(), p); p.shader = null; p.color = 0xFFFFE3A8.toInt(); c.drawCircle(n * .62f, n * .4f, n * .17f, p); b
    }

    private fun play(art: Bitmap?) {
        val f = app.mg4dash.media.MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(app.mg4dash.media.MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<app.mg4dash.media.MediaHub.NowPlaying>).value =
            if (art == null) app.mg4dash.media.MediaHub.NowPlaying(true, "com.saicmotor.radio", "RADIO FM", "FIP", "FM 98.20", "", null, true)
            else app.mg4dash.media.MediaHub.NowPlaying(true, "com.android.bluetooth", "BLUETOOTH", "Midnight Boulevard", "Velvet Avenue", "Neon Skyline", art, true, durationMs = 214_000, positionMs = 83_000)
        idle()
    }

    /** The clips to rounded outlines, which a plain canvas ignores. */
    private fun clip(root: View, bmp: Bitmap, ground: Bitmap) {
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE || v.width == 0) return
            if (v.clipToOutline) {
                val o = android.graphics.Outline().also { v.outlineProvider?.getOutline(v, it) }
                val r = android.graphics.Rect(); if (o.getRect(r) && o.radius > 0) {
                    val at = IntArray(2).also { v.getLocationInWindow(it) }
                    val piece = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); val c = Canvas(piece); val p = Paint(Paint.ANTI_ALIAS_FLAG)
                    c.drawRoundRect(0f, 0f, v.width.toFloat(), v.height.toFloat(), o.radius, o.radius, p)
                    p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN); c.drawBitmap(bmp, -at[0].toFloat(), -at[1].toFloat(), p)
                    val out = Canvas(bmp); out.save(); out.clipRect(at[0], at[1], at[0] + v.width, at[1] + v.height); out.drawBitmap(ground, 0f, 0f, null); out.restore()
                    out.drawBitmap(piece, at[0].toFloat(), at[1].toFloat(), null)
                }
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
    }

    private fun save(a: Activity, name: String) {
        val root = a.window.decorView; val h = 720
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); root.layout(0, 0, 1920, h); idle()
        val bmp = Bitmap.createBitmap(1920, h, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        root.draw(Canvas(bmp))
        val ground = Bitmap.createBitmap(1920, h, Bitmap.Config.ARGB_8888).apply { eraseColor(bmp.getPixel(1916, 1)) }
        clip(root, bmp, ground)
        File(File("build/screenshots/soft").apply { mkdirs() }, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun each(screen: String, make: (String) -> Unit) {
        for ((style, word) in listOf(1 to "classic", 2 to "soft")) for ((mode, look) in listOf(1 to "dark", 2 to "light")) {
            prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", mode).putInt("theme_style", style).commit()
            make("${screen}_${word}_$look")
        }
    }
    private fun <T : Activity> open(c: Class<T>, extra: Pair<String, Int>? = null): T =
        Robolectric.buildActivity(c, android.content.Intent().apply { extra?.let { putExtra(it.first, it.second) } }).setup().get().also { idle() }

    @Test fun standard() = each("home") { save(open(MainActivity::class.java).also { play(cover) }, it) }
    @Test fun noCover() = each("home_fm") { prefs.raw.edit().putBoolean("vertical_dock", false).commit(); save(open(MainActivity::class.java).also { play(null) }, it) }
    @Test fun simple() = each("simple") { prefs.homeStyle = 1; save(open(MainActivity::class.java).also { play(cover) }, it) }
    @Test fun big() = each("big") { prefs.homeStyle = Prefs.STYLE_BIG; save(open(MainActivity::class.java).also { play(cover) }, it) }
    @Test fun climate() = each("climate") { save(open(app.mg4dash.pages.ClimateActivity::class.java), it) }
    @Test fun energy() = each("energy") { save(open(app.mg4dash.pages.EnergyActivity::class.java), it) }
    @Test fun vehicle() = each("vehicle") { save(open(app.mg4dash.pages.VehicleActivity::class.java), it) }
    @Test fun phone() = each("phone") { save(open(app.mg4dash.pages.PhoneActivity::class.java), it) }
    @Test fun settings() = each("settings") { for ((t, n) in listOf(1 to "look", 2 to "car")) save(open(app.mg4dash.settings.SettingsActivity::class.java, app.mg4dash.settings.SettingsActivity.EXTRA_TAB to t), "${it}_$n") }

    /** The shortcuts menu and a window, over the page. */
    @Test fun menuAndWindow() = each("window") {
        val a = open(app.mg4dash.settings.SettingsActivity::class.java, app.mg4dash.settings.SettingsActivity.EXTRA_TAB to 2)
        app.mg4dash.radar.RadarPage.show(a) {}; idle()
        val root = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1640, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(690, View.MeasureSpec.AT_MOST)); root.layout(0, 0, root.measuredWidth, root.measuredHeight)
        val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888); root.draw(Canvas(bmp))
        File("build/screenshots/soft", "$it.png").outputStream().use { o -> bmp.compress(Bitmap.CompressFormat.PNG, 100, o) }
    }
}
