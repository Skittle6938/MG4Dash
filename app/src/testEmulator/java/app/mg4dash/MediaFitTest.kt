package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Layout
import app.mg4dash.ui.MediaStyle
import app.mg4dash.ui.SimpleHome
import org.junit.Assert.assertTrue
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
 * The media card with the real font sizes (native graphics), in every place of every home that can hold it: no button nor
 * text cut, with and without a cover, on the radio, with nothing playing, with the lyrics button.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class MediaFitTest {
    private val long = "A song title long enough to reach the other side of the card and wrap"
    private val cover = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).also { Canvas(it).drawColor(0xFF4A6B8A.toInt()) }
    private fun song(title: String, art: Bitmap?) = MediaHub.NowPlaying(available = true, packageName = "test.player", source = "Spotify",
        title = title, artist = "Study Artist", playing = true, durationMs = 180_000, positionMs = 21_000, art = art)
    /** In this order on the same screen: what one state leaves must not harm the next. */
    private val states = listOf(
        "bare" to song(long, null), "cover" to song(long, cover), "short" to song("Song", null),
        "fm" to MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "FM", title = "RADIO NOVA", artist = "FM 101.50",
            playing = true, analog = true, radioText = "Nova Classics : Massive Attack, Unfinished Sympathy, le grand mix du dimanche"),
        "dab" to MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "DAB", title = "France Inter", artist = "Le grand entretien de la matinale",
            playing = true, radioText = "Le grand entretien de la matinale, avec les invités du jour et les auditeurs"),
        "none" to MediaHub.NowPlaying(),
    )

    private fun idle() = repeat(2) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
    private fun shown(v: View): List<View> = if (!v.isShown || v.width == 0 || v.height == 0) emptyList()
        else listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { shown(v.getChildAt(it)) } else emptyList()

    private fun check(name: String, style: Int, layout: Layout, slot: String?, theme: Int = 1): List<String> {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        prefs.raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme).putInt("home_style", style)
            .putString(if (layout.big) "home_layout_big" else "home_layout", layout.key).commit()
        if (slot != null) HomeSlots.save(prefs, HomeSlots.setKind(HomeSlots.defaults(layout), slot, HomeSlots.Kind.MEDIA).config)
        val ctl = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = ctl.get()
        idle()
        fun field(o: Any, n: String) = o.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(o)
        val owner: Any = if (style == 1) field(a, "simple") as SimpleHome else a
        val ms = field(owner, "mediaStyle") as MediaStyle
        val frame = field(ms, "frame") as ViewGroup
        val bad = mutableListOf<String>()
        if (!frame.isShown) bad += "$name: no media card"
        for (corner in listOf(false, true)) for ((state, m) in states) {
            if (corner && state !in listOf("bare", "cover", "short")) continue
            @Suppress("UNCHECKED_CAST")
            (MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = m
            ms.showCorner(corner)
            idle()
            for (v in shown(frame)) if (v is TextView || v is ImageView && v.isClickable) {
                val r = Rect()
                val seen = v.getGlobalVisibleRect(r)
                if (!seen || r.height() < v.height || (v is TextView && v.layout != null && v.layout.height > v.height - v.paddingTop - v.paddingBottom + 1))
                    bad += "$name $state${if (corner) " +lyrics" else ""}: ${(v as? TextView)?.text?.take(20) ?: v.contentDescription ?: "button"} cut (${r.height()} of ${v.height})"
            }
            if (!Pictures.wanted || state !in listOf("bare", "cover", "dab")) continue
            val b = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888); a.window.decorView.draw(Canvas(b))
            File(File("build/screenshots").apply { mkdirs() }, "media_fit_${name}_$state${if (corner) "_lyrics" else ""}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        ctl.pause().stop().destroy()
        return bad
    }

    private fun everyPlace(big: Boolean) {
        val bad = Layout.entries.filter { it.big == big }.flatMap { l ->
            l.slots.filter { HomeSlots.mediaFits(it.size) }.flatMap { s -> check("${l.key}-${s.id}", if (big) Prefs.STYLE_BIG else 0, l, s.id) }
        }
        assertTrue(bad.joinToString("\n", "\n"), bad.isEmpty())
    }

    @Test fun nothingCutOnTheStandardHome() = everyPlace(false)
    @Test fun nothingCutOnGrandAffichage() = everyPlace(true)
    @Test fun nothingCutOnTheSimpleHomeNorInTheLightTheme() {
        val bad = listOf(1, 2).flatMap { check("simple-$it", 1, Layout.FULL, null, it) } +
            check("light-band", Prefs.STYLE_BIG, Layout.BIG_TWO_BANDS, "b", 2) + check("light-full", 0, Layout.FULL, "tr", 2)
        assertTrue(bad.joinToString("\n", "\n"), bad.isEmpty())
    }
}
