package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.map.NavRepo
import app.mg4dash.ui.NavCard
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

/** The guidance card with Maps' stops (13/12): tall, medium and small places and the route window, dark and light. build/screenshots/guidage_etapes/. */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class NavStopsShots {
    private val nav = NavRepo.Nav(450, 40, "Avenue de la République", NavRepo.Turn.ROUNDABOUT, "", 2, 2, 180, 312000, 13500L, "17:42")
    private val stops = listOf(
        NavRepo.Stop(120000, 4200, 18, false, "Aire de service Nord", null, NavRepo.Charge(70, 1500, 150)),
        NavRepo.Stop(105000, 3600, 22, false, "Aire de la Vallée", null, NavRepo.Charge(60, 1200, 120)),
        NavRepo.Stop(87000, 3000, 31, true, "Destination", null, null))

    /** Four stops: in the medium place, two are left out. */
    private val four = listOf(stops[0], NavRepo.Stop(98000, 3300, 24, false, "Aire du Plateau", null, NavRepo.Charge(65, 1320, 150)), stops[1],
        NavRepo.Stop(87000, 3000, 31, true, "Destination", null, null))

    private fun shoot(name: String, light: Boolean, form: NavCard.Form = NavCard.Form.TALL, w: Int = 595, h: Int = 696, list: List<NavRepo.Stop> = stops, n: NavRepo.Nav = nav) {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE).edit().clear().putInt("theme_mode", if (light) 2 else 1).commit()
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
        // Now 13:57: the destination at 17:42, as Android Auto says
        NavCard.clock = { java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 13); set(java.util.Calendar.MINUTE, 57) }.timeInMillis }
        val card = NavCard(act).apply { this.form = form; show(n, 31, list) }
        card.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        card.layout(0, 0, w, h)
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { drawColor(app.mg4dash.ui.Themes.color(act, R.color.panel)); card.draw(this) }
        File(File("build/screenshots/guidage_etapes").apply { mkdirs() }, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun dark() = shoot("dark", light = false)
    @Test fun light() = shoot("light", light = true)
    @Test fun medium() { for (l in listOf(false, true)) shoot("moyenne_${if (l) "light" else "dark"}", l, NavCard.Form.MEDIUM, 594, 410, four) }
    /** The README's picture: the medium place in English (docs/screenshots/card_nav.png). */
    @Test @Config(qualifiers = "en-w1920dp-h720dp-land-mdpi") fun readme() {
        val en = listOf(NavRepo.Stop(120000, 4200, 18, false, "North Services", null, NavRepo.Charge(70, 1500, 150)), four[1].copy(name = "Plateau Services"),
            stops[1].copy(name = "Valley Services"), NavRepo.Stop(87000, 3000, 31, true, "Destination", null, null))
        shoot("card_nav_en", false, NavCard.Form.MEDIUM, 594, 410, en, nav.copy(road = "Park Avenue"))
    }
    @Test fun small() { for (l in listOf(false, true)) shoot("petite_${if (l) "light" else "dark"}", l, NavCard.Form.SMALL, 594, 274) }

    /** The popup a touch on the small card opens: the options window's frame, 900 dp wide. */
    @Test fun popup() { for (light in listOf(false, true)) {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE).edit().clear().putInt("theme_mode", if (light) 2 else 1).commit()
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS)
        NavCard.clock = { java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 13); set(java.util.Calendar.MINUTE, 57) }.timeInMillis }
        val card = NavCard(act).apply { form = NavCard.Form.SMALL; show(nav, 31, stops) }
        val dp = act.resources.displayMetrics.density
        val body = card.routeWindow(act, "3 h 45 · 312 km · arrivée 17:42") {}
        val w = (900 * dp).toInt()
        body.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        body.layout(0, 0, w, body.measuredHeight)
        val b = Bitmap.createBitmap(w, body.measuredHeight, Bitmap.Config.ARGB_8888)
        Canvas(b).apply { body.draw(this) }
        File(File("build/screenshots/guidage_etapes").apply { mkdirs() }, "popup_${if (light) "light" else "dark"}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    } }
}
