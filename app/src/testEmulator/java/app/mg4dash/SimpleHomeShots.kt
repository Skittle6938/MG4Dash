package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.ViewGroup
import app.mg4dash.SimpleHomeBench.home
import app.mg4dash.ui.ProjectionTileCard
import app.mg4dash.ui.SimplePages.Page
import org.junit.Before
import org.junit.Test
import org.junit.experimental.categories.Category
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The Simple home: its pages, its middle, one to three pages, both sides, both styles, dark and light, the 8 languages (build/screenshots/simple). */
@Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class SimpleHomeShots {
    private val bench = SimpleHomeBench
    @Before fun fresh() = bench.reset()

    private val cover: Bitmap by lazy {
        val n = 720; val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, n.toFloat(), n.toFloat(), intArrayOf(0xFF1A0B3D.toInt(), 0xFFB0407A.toInt(), 0xFFFFC27A.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, n.toFloat(), n.toFloat(), p); p.shader = null; p.color = 0xFFFFE3A8.toInt(); c.drawCircle(n * .62f, n * .4f, n * .17f, p); b
    }
    /** A map drawn here in the place of MG4Link's picture. */
    private val map: Bitmap by lazy {
        val b = Bitmap.createBitmap(587, 587, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(0xFF1E2733.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        p.color = 0xFF3A4656.toInt(); p.strokeWidth = 16f
        for (i in 0..6) { c.drawLine(-20f, 60f + i * 90, 620f, 10f + i * 95, p); c.drawLine(40f + i * 120, -20f, 10f + i * 125, 607f, p) }
        p.color = 0xFF4C8DFF.toInt(); p.strokeWidth = 18f
        c.drawPath(Path().apply { moveTo(290f, 600f); lineTo(288f, 290f); lineTo(400f, 275f); lineTo(392f, 100f); lineTo(600f, 80f) }, p); b
    }

    private fun clip(root: View, bmp: Bitmap, ground: Bitmap) {
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE || v.width == 0 || v.alpha == 0f) return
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

    private fun save(a: MainActivity, name: String) {
        bench.idle(); bench.layout(a)
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }
        a.window.decorView.draw(Canvas(bmp))
        clip(a.window.decorView, bmp, Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(bmp.getPixel(1916, 1)) })
        File(File("build/screenshots/simple").apply { mkdirs() }, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shortcuts(e: android.content.SharedPreferences.Editor, n: Int = 3) {
        if (n > 0) e.putString("sc_100", "call|0102030405|Alex")
        if (n > 1) e.putString("sc_101", "ha|cover.garage|Garage")
        if (n > 2) e.putString("sc_102", "adb")
    }
    private fun open(style: Int = 2, light: Boolean = false, n: Int = 3, art: Boolean = true, edit: android.content.SharedPreferences.Editor.() -> Unit = {}) =
        bench.open(style, light) { shortcuts(this, n); putInt("heated_seats", 1); edit() }.also { bench.play(if (art) cover else null) }
    private fun page(a: MainActivity, p: Page) {
        home(a).pane.javaClass.getDeclaredMethod("show", Page::class.java, Int::class.java).apply { isAccessible = true }.invoke(home(a).pane, p, 0)
    }
    private fun aa(a: MainActivity) {
        bench.nav.value = bench.turn; bench.idle()   // the map only while a guidance runs
        bench.look(home(a), ProjectionTileCard.Look.PICTURE)
        home(a).slot.tile.foreground = BitmapDrawable(a.resources, map)
    }

    private fun states(style: Int, light: Boolean) {
        val end = (if (style == 2) "soft" else "classic") + if (light) "_light" else "_dark"
        val a = open(style, light)
        save(a, "1_climate_weather_$end")
        page(a, Page.DRIVING); aa(a); save(a, "2_driving_aa_$end")
        bench.look(home(a), ProjectionTileCard.Look.FACE); bench.nav.value = bench.turn; page(a, Page.ENERGY); save(a, "3_energy_guidance_$end")
        bench.nav.value = null; bench.charging(); page(a, Page.CLIMATE); save(a, "4_climate_charge_$end")
    }
    /** The Simple picture of the home chooser (ui/HomeChooser.kt). */
    @Test fun chooserSimple() { val a = open { putString("sc_102", "ha|light.porch|Porch") }; page(a, Page.CLIMATE); aa(a); save(a, "chooser_simple") }

    /** The gesture tour over the Simple home (build/screenshots/simple/tour_*). */
    @Test fun tour() { for (lang in listOf("fr", "de", "el", "tr")) {
        bench.reset(); RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
        val a = open { putString("sc_102", "menu|defrost") }
        for (i in 0 until app.mg4dash.ui.Tutorial.stepCount(a)) { app.mg4dash.ui.Tutorial.show(a, i); save(a, "tour_${lang}_$i") }
    } }

    /** The shortcuts menu's tiles in the three places (#243), read as the menu reads them, in every style and some languages. */
    private fun menuTiles(style: Int, light: Boolean) {
        val sets = listOf(listOf("defrost", "mode", "radar"), listOf("climate", "regen", "seat_heat_l"), listOf("wifi", "lane", "cruise"))
        for (lang in if (style == 2 && !light) listOf("en", "fr", "de", "el", "tr") else listOf("fr")) sets.forEachIndexed { i, ids ->
            bench.reset(); RuntimeEnvironment.setQualifiers("$lang-w1920dp-h720dp-land-mdpi")
            val a = open(style, light) { ids.forEachIndexed { n, id -> putString("sc_${100 + n}", "menu|$id") }; putBoolean("radar_on", true) }
            bench.car.value = bench.car.value.copy(defrostRear = true, driveMode = 4, regenLevel = 2, onePedal = 0, seatHeatL = 3, lasMode = 3, hvacOn = true, acOn = true)
            repeat(4) { bench.idle(); Thread.sleep(60) }
            save(a, "menu_tiles_${i}_${lang}_${if (style == 2) "soft" else "classic"}${if (light) "_light" else "_dark"}")
        }
    }
    @Test fun menuTilesSoft() = menuTiles(2, false)
    @Test fun menuTilesSoftLight() = menuTiles(2, true)
    @Test fun menuTilesClassic() { menuTiles(1, false); menuTiles(1, true) }

    @Test fun softDark() = states(2, false)
    @Test fun softLight() = states(2, true)
    @Test fun classicDark() = states(1, false)
    @Test fun classicLight() = states(1, true)

    /** The alerter's speed over the map (21/12), over the guidance and in every state. */
    @Test fun speedBubble() {
        @Suppress("UNCHECKED_CAST")
        val state = app.mg4dash.radar.RadarRepo::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(app.mg4dash.radar.RadarRepo) as kotlinx.coroutines.flow.MutableStateFlow<app.mg4dash.radar.RadarRepo.State>
        val road = app.mg4dash.radar.RadarRepo.State(app.mg4dash.radar.RadarRepo.Status.OK, 48f, 50)
        val zone = app.mg4dash.radar.RadarRepo.InZone(app.mg4dash.radar.CamKind.FIXED, 50, 400.0)
        val sets = listOf("road" to road, "zone" to road.copy(zone = zone), "light" to road.copy(speedKmh = 54f, level = app.mg4dash.radar.Level.LIGHT),
            "strong" to road.copy(speedKmh = 63f, level = app.mg4dash.radar.Level.STRONG), "estimated" to road.copy(estimated = true),
            "unknown" to road.copy(limit = null), "fast" to road.copy(speedKmh = 131f, limit = 130, zone = app.mg4dash.radar.RadarRepo.InZone(app.mg4dash.radar.CamKind.FIXED, 130, 400.0)))
        try {
            for (light in listOf(false, true)) for ((name, s) in if (light) sets.take(2) else sets) {
                bench.reset(); val a = open(light = light) { putBoolean("radar_on_map", true) }
                page(a, Page.CLIMATE); aa(a); home(a).slot.tile.foreground = null
                (home(a).slot.tile.getChildAt(0)).foreground = BitmapDrawable(a.resources, map)
                state.value = s; save(a, "12_bubble_${name}_${if (light) "light" else "dark"}")
            }
        } finally { state.value = app.mg4dash.radar.RadarRepo.State() }
    }

    /** None to three shortcuts, the others a quiet +. */
    @Test fun shortcutsChosen() {
        for (style in 1..2) for (light in listOf(false, true)) for (n in 0..3) {
            bench.reset(); val a = open(style, light, n); if (n % 2 == 1) aa(a)
            save(a, "11_shortcuts_${n}_" + (if (style == 2) "soft" else "classic") + if (light) "_light" else "_dark")
        }
    }

    @Test fun rightHandDrive() { for (style in 1..2) { bench.reset(); save(open(style) { putBoolean("force_rhd", true) }, "5_right_${if (style == 2) "soft" else "classic"}") } }

    @Test fun onePageAndTwo() {
        for ((mask, name) in listOf(1 to "climate", 2 to "driving", 4 to "energy", 5 to "two_pages")) {
            bench.reset(); save(open(n = if (mask == 5) 2 else mask / 2) { putInt("simple_pages", mask) }, "6_only_$name")
        }
    }

    @Test fun withoutHeatingV2lAndNoCover() {
        val a = open(n = 0, art = false) { putInt("heated_seats", 2) }
        bench.charging(v2l = true); save(a, "7_no_heating_v2l_no_cover")
    }

    /** The lyrics button, when the song's lyrics are known (placeholder lines, not real ones). */
    @Test fun lyricsButton() {
        for (style in 1..2) {
            bench.reset()
            val ctx = RuntimeEnvironment.getApplication()
            val name = java.security.MessageDigest.getInstance("SHA-256").digest(app.mg4dash.media.LyricsRepo.key("Velvet Avenue", "Midnight Boulevard").toByteArray()).joinToString("") { "%02x".format(it) }
            File(File(ctx.filesDir, "lyrics").apply { mkdirs() }, "$name.json").writeText(org.json.JSONObject().put("artistName", "Velvet Avenue").put("trackName", "Midnight Boulevard")
                .put("instrumental", false).put("syncedLyrics", (0 until 16).joinToString("\n") { String.format(java.util.Locale.ROOT, "[00:%02d.00]Placeholder line %d", it * 4, it + 1) }).put("plainLyrics", org.json.JSONObject.NULL).toString())
            val a = open(style) { putBoolean(app.mg4dash.cards.CardPrefs(ctx, app.mg4dash.ui.HomeSlots.Card.LYRICS).key("wifi_only"), true) }
            val end = System.currentTimeMillis() + 2000
            while (System.currentTimeMillis() < end && app.mg4dash.media.LyricsRepo.answer.value == null) { bench.idle(1); Thread.sleep(5) }
            save(a, "10_lyrics_button_${if (style == 2) "soft" else "classic"}")
        }
    }

    /** Every language, on the two pages with words. */
    @Test fun languages() {
        for (l in app.mg4dash.system.AppLanguage.CODES) {
            RuntimeEnvironment.setQualifiers("$l-w1920dp-h720dp-land-mdpi"); bench.reset()
            val a = open { putString("app_language", l) }
            page(a, Page.DRIVING); save(a, "8_${l}_driving"); bench.charging(); page(a, Page.ENERGY); save(a, "8_${l}_energy")
        }
    }

    /** The window of the pane's pages, over Settings. */
    @Test fun settingsWindow() {
        for (style in 1..2) {
            bench.prefs.raw.edit().clear().putInt("home_style", 1).putInt("theme_style", style).putInt("theme_mode", 1).commit()
            val a = org.robolectric.Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get(); bench.idle()
            fun draw(root: View, w: Int, h: Int, mode: Int, name: String) {
                root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, mode)); root.layout(0, 0, w, root.measuredHeight); bench.idle()
                val b = Bitmap.createBitmap(w, root.measuredHeight, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }; root.draw(Canvas(b))
                File(File("build/screenshots/simple").apply { mkdirs() }, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            val end = if (style == 2) "soft" else "classic"
            draw(a.window.decorView, 1920, 720, View.MeasureSpec.EXACTLY, "9_settings_$end")
            var v: View? = bench.all(a.window.decorView).first { it is android.widget.TextView && it.text.toString() == "Left pane" }
            while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
            v!!.performClick(); bench.idle()
            draw(org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView, 900, 720, View.MeasureSpec.AT_MOST, "9_window_$end")
        }
    }
}
