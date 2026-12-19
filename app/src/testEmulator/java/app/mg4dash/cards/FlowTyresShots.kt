package app.mg4dash.cards

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.core.view.descendants
import app.mg4dash.R
import app.mg4dash.Screenshot
import app.mg4dash.showroom.CarLook
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Size
import app.mg4dash.ui.Themes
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

/** The Energy flow card with its tyres (#241), in every place, dark and light, both drivetrains (build/screenshots/flow_tyres). */
@Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class FlowTyresShots {
    private val places = mapOf(
        Size.SMALL to (594 to 274), Size.MEDIUM to (594 to 410), Size.TALL to (595 to 696), Size.WIDE to (1197 to 410), Size.LARGE to (1189 to 696),
        Size.QUARTER to (659 to 252), Size.HALF to (659 to 516), Size.BAND to (1330 to 252),
    )

    @Test fun shots() {
        val app = RuntimeEnvironment.getApplication(); val out = File("build/screenshots/flow_tyres").apply { mkdirs() }
        for ((theme, look) in listOf(1 to "dark", 2 to "light")) for ((size, wh) in places) for (dual in listOf(false, true)) {
            Prefs(app).raw.edit().clear().putInt("theme_mode", theme).putBoolean("card_energy_flow_tyres", true).commit()
            val act = Robolectric.buildActivity(Activity::class.java).setup().get()
            val ctx = Themes.themed(act, big = size.big)
            CarLook(ctx).choose(if (dual) CarLook.Version.XPOWER else CarLook.Version.LUXURY)
            val card = HomeCards.create(HomeSlots.Card.ENERGY_FLOW, ctx) as EnergyFlowCard
            val d = ctx.resources.displayMetrics.density; val w = (wh.first * d).toInt(); val h = (wh.second * d).toInt()
            val frame = android.view.LayoutInflater.from(ctx).inflate(R.layout.card_frame, null, false) as FrameLayout
            frame.addView(card, FrameLayout.LayoutParams(-1, -1)); card.place(CardPlace(size)); card.shown(true)
            val flow = FlowFrame(if (dual) EnergyFlow.AWD else EnergyFlow.REGEN, dual, 68f, if (dual) 84f else -16f)
            card.render(flow)
            frame.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); frame.layout(0, 0, w, h)
            val diagram = card.descendants.filterIsInstance<EnergyFlowDiagram>().single()
            val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            while (diagram.body == null && System.nanoTime() < until) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
            card.render(flow)
            // One normal, one to watch, one low, one whose temperature is unknown
            card.showTyres(listOf(Triple(250, 0, 28), Triple(235, 0, 27), Triple(215, 0, 31), Triple(252, 0, if (dual) null else 30)))
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); Canvas(bmp).apply { drawColor(Themes.color(ctx, R.color.bg_top)) }.also { frame.draw(it) }
            card.shown(false)
            File(out, "${size.name.lowercase()}_${if (dual) "awd" else "rwd"}_$look.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            act.finish()
        }
    }
}
