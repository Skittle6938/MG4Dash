package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.widget.FrameLayout
import app.mg4dash.cards.CarCard
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarPaint
import app.mg4dash.showroom.CarStage
import app.mg4dash.ui.Kit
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

/** The floor under the car (05/12): the Vehicle page and the home card, dark and light, both views, a few paints. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class CarFloorShots {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val out = File("build/screenshots/car_floor").apply { mkdirs() }

    private fun idle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS); Thread.sleep(20) }
    }

    private fun save(v: android.view.View, w: Int, h: Int, name: String) {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(bmp))
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun floor() {
        val prefs = app.mg4dash.system.Prefs(ctx).raw
        val look = CarLook(ctx)
        val before = look.paint
        try {
            for (theme in listOf(1, 2)) {
                prefs.edit().putInt("theme_mode", theme).commit()
                val th = if (theme == 1) "sombre" else "clair"
                for (id in listOf("galaxy", "white", "black", "red")) {
                    look.paint = CarPaint.byId(id)
                    for (q in listOf(true, false)) {
                        look.threeQuarter = q
                        val view = if (q) "q34" else "profil"
                        val act = Robolectric.buildActivity(android.app.Activity::class.java).setup().get().also { app.mg4dash.ui.Themes.apply(it) }
                        val stage = CarStage(act, Kit(act), CarLook(act)) {}
                        val page = FrameLayout(act).apply { setBackgroundResource(R.drawable.bg_panel); addView(stage, FrameLayout.LayoutParams(-1, -1)) }
                        act.setContentView(FrameLayout(act).apply { addView(page, FrameLayout.LayoutParams(1180, 690)) })
                        stage.refresh(); idle(3_000)
                        save(page, 1180, 690, "page_${th}_${id}_${view}.png")
                        if (!q) {
                            stage.car.reflection = false; stage.car.invalidate()
                            save(page, 1180, 690, "page_${th}_${id}_${view}_sans_reflet.png")
                        }
                        val card = CarCard(act)
                        val frame = FrameLayout(act).apply { setBackgroundResource(R.drawable.bg_panel); addView(card, FrameLayout.LayoutParams(-1, -1)) }
                        act.setContentView(FrameLayout(act).apply { addView(frame, FrameLayout.LayoutParams(594, 410)) })
                        card.shown(true); idle(3_000)
                        save(frame, 594, 410, "carte_${th}_${id}_${view}.png")
                        card.shown(false)
                    }
                }
            }
        } finally { look.paint = before; look.threeQuarter = true; prefs.edit().remove("theme_mode").commit() }
    }
}
