package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import app.mg4dash.cards.CarCard
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.PaintShop
import app.mg4dash.showroom.PlugLayer
import app.mg4dash.showroom.PlugMode
import app.mg4dash.showroom.PlugTimeline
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
 * The car card (#171) rendered: at rest, charging and in V2L, both views, dark and light; and the plug film's frames
 * drawn over the car, to check the layers. In build/screenshots/car_card/.
 */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class CarCardShots {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val out = File("build/screenshots/car_card").apply { mkdirs() }

    private fun idle(ms: Long = 2_000) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS); Thread.sleep(20) }
    }

    /**
     * Frames on the clock (09/12): by default Robolectric moves the clock on and draws the next frame at once when one is
     * asked for, so the plug film's frame-by-frame ticker never let idleFor() end (the charge and V2L cards hung the run).
     */
    @org.junit.Before fun framesOnTheClock() { org.robolectric.shadows.ShadowChoreographer.setPaused(true) }
    @org.junit.After fun framesBack() { org.robolectric.shadows.ShadowChoreographer.setPaused(false) }

    @Test fun card() {
        val prefs = app.mg4dash.system.Prefs(ctx).raw
        val look = CarLook(ctx)
        try {
            for (theme in listOf(1, 2)) {
                prefs.edit().putInt("theme_mode", theme).commit()
                for (q in listOf(true, false)) {
                    look.threeQuarter = q
                    for (mode in listOf<PlugMode?>(null, PlugMode.CHARGE, PlugMode.V2L)) {
                        CarCard.debugMode = mode; CarCard.debugKw = if (mode == PlugMode.V2L) 1.8f else 11f
                        val act = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
                        val card = CarCard(act)
                        val frame = FrameLayout(act).apply { setBackgroundResource(R.drawable.bg_panel); addView(card, FrameLayout.LayoutParams(-1, -1)) }
                        act.setContentView(FrameLayout(act).apply { addView(frame, FrameLayout.LayoutParams(594, 410)) })
                        card.shown(true)
                        idle(4_000)
                        val bmp = Bitmap.createBitmap(594, 410, Bitmap.Config.ARGB_8888)
                        frame.draw(Canvas(bmp))
                        val name = "${if (theme == 1) "dark" else "light"}_${if (q) "q34" else "side"}_${mode?.file ?: "rest"}.png"
                        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        card.shown(false)
                    }
                }
            }
        } finally { CarCard.debugMode = null; CarCard.debugKw = null; prefs.edit().remove("theme_mode").commit(); look.threeQuarter = true }
    }

    /** The car picture of the home chooser (ui/HomeChooser.kt). */
    @Test fun chooser() {
        app.mg4dash.system.Prefs(ctx).raw.edit().putInt("theme_mode", 1).commit()
        val act = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val card = CarCard(act)
        val frame = FrameLayout(act).apply { setBackgroundResource(R.drawable.bg_panel); addView(card, FrameLayout.LayoutParams(-1, -1)) }
        act.setContentView(FrameLayout(act).apply { addView(frame, FrameLayout.LayoutParams(594, 331)) })
        card.shown(true); idle(3_000)
        val bmp = Bitmap.createBitmap(594, 331, Bitmap.Config.ARGB_8888); frame.draw(Canvas(bmp))
        File("build/screenshots/chooser_car.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        card.shown(false)
    }

    /** The film over the car, frames 0 to 44 and plugged in, one sheet per view and mode (full size, cropped on the plug). */
    @Test fun film() {
        val look = CarLook(ctx)
        for (view in listOf(PaintShop.View.Q34, PaintShop.View.SIDE)) for (mode in PlugMode.entries) {
            val car = kotlinx.coroutines.runBlocking { PaintShop.render(ctx, look.config(view), 1f) }
            val layer = PlugLayer(ctx)
            val artwork = layer.load(view, mode, film = true)
            check(artwork.hasFilm)
            val box = RectF(0f, 0f, car.width.toFloat(), car.height.toFloat())
            // The plug's corner of the picture
            val cx0 = (car.width * .7f).toInt(); val cy0 = (car.height * .15f).toInt(); val cw = car.width - cx0; val ch = (car.height * .8f).toInt()
            val phases = (0..44 step 4).map { PlugTimeline.Phase.Film(it) } + listOf(PlugTimeline.Phase.Docked(100), PlugTimeline.Phase.Docked(400), PlugTimeline.Phase.Docked(5_000))
            val strip = Bitmap.createBitmap(cw * 5, ch * ((phases.size + 4) / 5), Bitmap.Config.ARGB_8888)
            val sc = Canvas(strip); sc.drawColor(0xFF1A1F2B.toInt())
            phases.forEachIndexed { i, p ->
                val bmp = Bitmap.createBitmap(car.width, car.height, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                c.drawBitmap(car, null, box, null)
                layer.draw(c, box, car, view, look.paint, mode, artwork, p, (p as? PlugTimeline.Phase.Docked)?.sinceMs, 1f)
                sc.drawBitmap(bmp, android.graphics.Rect(cx0, cy0, cx0 + cw, cy0 + ch), android.graphics.Rect((i % 5) * cw, (i / 5) * ch, (i % 5 + 1) * cw, (i / 5 + 1) * ch), null)
            }
            File(out, "film_${view.key}_${mode.file}.png").outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
