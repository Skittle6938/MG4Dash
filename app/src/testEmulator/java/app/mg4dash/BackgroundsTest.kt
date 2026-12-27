package app.mg4dash

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import app.mg4dash.system.Backgrounds
import app.mg4dash.system.Backgrounds.Kind
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import app.mg4dash.ui.HomeSlots.Card
import android.view.View

/** The driver's own pictures (images-fond): cropped never stretched, per profile, unused ones deleted, the startup's. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class BackgroundsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val raw get() = Prefs(ctx).raw

    @After fun clean() { Backgrounds.dir(ctx).deleteRecursively(); Kind.entries.forEach { raw.edit().remove(it.key).commit() } }

    private fun picture(name: String, w: Int, h: Int): File = File(tmp.root, name).apply {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // Left half red, right half blue: tells what was kept
        for (x in 0 until w) for (y in 0 until h) b.setPixel(x, y, if (x < w / 2) Color.RED else Color.BLUE)
        outputStream().use { b.compress(if (name.endsWith(".png")) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 95, it) }
    }

    /** A picture wider or taller than the screen: the screen's shape, centred. */
    @Test fun cropCentred() {
        assertEquals(Rect(0, 1000, 4000, 2500), Backgrounds.crop(4000, 3500, 1920, 720))   // taller: top and bottom cut
        assertEquals(Rect(500, 0, 3500, 1125), Backgrounds.crop(4000, 1125, 1920, 720))   // wider: the sides cut
        assertEquals(Rect(0, 0, 1920, 720), Backgrounds.crop(1920, 720, 1920, 720))
    }

    @Test fun coverFillsTheScreenNeverStretched() {
        val src = picture("a.png", 800, 600)
        val out = Backgrounds.cover(src, 400, 150)!!
        assertEquals(400 to 150, out.width to out.height)
        // Centred: both halves still there, the middle at the middle
        assertEquals(Color.RED, out.getPixel(100, 75)); assertEquals(Color.BLUE, out.getPixel(300, 75))
        assertNull("not a picture", Backgrounds.cover(File(tmp.root, "x.jpg").apply { writeText("nope") }, 400, 150))
    }

    /** Chosen: copied at the screen's size, named in the profile; another one: the old deleted; back to plain: deleted. */
    @Test fun chooseReplaceClear() {
        val (w, h) = Backgrounds.screen(ctx)
        assertTrue(Backgrounds.choose(ctx, Kind.HOME_DARK, picture("big.jpg", 4032, 3024)))
        val first = Backgrounds.file(ctx, Kind.HOME_DARK)!!
        BitmapFactory.decodeFile(first.absolutePath).let { assertEquals(w to h, it.width to it.height) }
        assertEquals(first, Backgrounds.home(ctx, light = false)); assertNull(Backgrounds.home(ctx, light = true))
        Thread.sleep(5)
        assertTrue(Backgrounds.choose(ctx, Kind.HOME_DARK, picture("other.png", 3840, 2160)))
        val second = Backgrounds.file(ctx, Kind.HOME_DARK)!!
        assertFalse("the old one deleted", first.exists()); assertTrue(second.exists())
        Backgrounds.clear(ctx, Kind.HOME_DARK)
        assertNull(Backgrounds.file(ctx, Kind.HOME_DARK)); assertFalse(second.exists())
    }

    /** A picture another profile still uses stays; the startup screen's is named for the boot. */
    @Test fun keptWhileAProfileUsesIt() {
        assertTrue(Backgrounds.choose(ctx, Kind.SPLASH, picture("s.jpg", 2000, 1000)))
        val mine = Backgrounds.file(ctx, Kind.SPLASH)!!
        assertEquals(mine, Backgrounds.splash(ctx))
        // Another profile's copy of its settings names it: switching here to plain does not delete it
        val store = ctx.getSharedPreferences(Profiles.FILE, android.content.Context.MODE_PRIVATE)
        store.edit().putString("data_p9", JSONObject().put("bg_splash", JSONArray().put("s").put(mine.name)).toString()).commit()
        try {
            Backgrounds.clear(ctx, Kind.SPLASH)
            assertTrue(mine.exists())
            assertNull("this profile: the logo at the next boot", Backgrounds.splash(ctx))
        } finally { store.edit().remove("data_p9").commit() }
        Backgrounds.tidy(ctx)
        assertFalse("no profile uses it any more", mine.exists())
    }

    /** The profile shown: its own copy still naming the old picture does not keep it; another profile's does. */
    @Test fun replacedAtOnceInTheProfileShown() {
        val store = ctx.getSharedPreferences(Profiles.FILE, android.content.Context.MODE_PRIVATE)
        assertTrue(Backgrounds.choose(ctx, Kind.HOME_DARK, picture("a.jpg", 1920, 720)))
        val a = Backgrounds.file(ctx, Kind.HOME_DARK)!!
        fun copy(name: String) = JSONObject().put("bg_home_dark", JSONArray().put("s").put(name)).toString()
        store.edit().putString("dashboard_owner", "p1").putBoolean("dashboard_pending_p1", false).putString("data_p1", copy(a.name)).commit()
        try {
            Thread.sleep(5)
            assertTrue(Backgrounds.choose(ctx, Kind.HOME_DARK, picture("b.jpg", 1920, 720)))
            assertFalse("P1's old copy does not keep it", a.exists())
            // Another profile using B: kept when P1 changes again
            val b = Backgrounds.file(ctx, Kind.HOME_DARK)!!
            store.edit().putString("data_p2", copy(b.name)).commit()
            Thread.sleep(5)
            assertTrue(Backgrounds.choose(ctx, Kind.HOME_DARK, picture("c.jpg", 1920, 720)))
            assertTrue("P2 still uses it", b.exists())
        } finally { store.edit().remove("dashboard_owner").remove("dashboard_pending_p1").remove("data_p1").remove("data_p2").commit() }
    }

    @Test fun personalKeys() {
        Kind.entries.forEach { assertTrue(it.key, Profiles.isPersonal(it.key)) }
        assertTrue(Profiles.isPersonal(Backgrounds.KEY_OPACITY))
        assertEquals(50, Backgrounds.opacity(ctx))
    }

    /**
     * The cards' background: none with the plain colours (as before); over a picture, black in the dark look and white
     * in the light one, at the opacity chosen (50 % at first).
     */
    @Test fun cardsFillOnlyOverAPicture() {
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        assertEquals(0, app.mg4dash.ui.FadeOutline.cardFill(a))
        val light = app.mg4dash.ui.Themes.isLight(a)
        assertTrue(Backgrounds.choose(ctx, if (light) Kind.HOME_LIGHT else Kind.HOME_DARK, picture("h.jpg", 1920, 720)))
        val f = app.mg4dash.ui.FadeOutline.cardFill(a)
        assertEquals(Math.round(50 * 2.55f), f ushr 24)
        assertEquals(if (light) 0xFFFFFF else 0x000000, f and 0xFFFFFF)
        Backgrounds.setOpacity(ctx, 75)
        assertEquals(Math.round(75 * 2.55f), app.mg4dash.ui.FadeOutline.cardFill(a) ushr 24)
        raw.edit().remove(Backgrounds.KEY_OPACITY).commit()
    }

    /** The media card without a cover (#36): the other cards' see-through fill at the opacity chosen, none without a picture. */
    @Test fun mediaCardWithoutCoverSeeThrough() {
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        raw.edit().putInt("theme_mode", 1).commit()
        try {
            val noPicture = app.mg4dash.ui.noCoverBackground(a)
            assertEquals("plain colours: no fill, as before", 0, noPicture.javaClass.getDeclaredField("fill").apply { isAccessible = true }.getInt(noPicture))
            assertTrue(Backgrounds.choose(ctx, Kind.HOME_DARK, picture("d.jpg", 1920, 720)))
            Backgrounds.setOpacity(ctx, 40)
            val bg = app.mg4dash.ui.noCoverBackground(a)
            val fill = bg.javaClass.getDeclaredField("fill").apply { isAccessible = true }.getInt(bg)
            assertEquals(app.mg4dash.ui.FadeOutline.cardFill(a), fill)
            assertEquals(Math.round(40 * 2.55f), fill ushr 24)
        } finally { raw.edit().remove("theme_mode").remove(Backgrounds.KEY_OPACITY).commit() }
    }

    /** Both looks: the light one's cards white, the dark one's black. */
    @Test fun whiteInLightBlackInDark() {
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        assertTrue(Backgrounds.choose(ctx, Kind.HOME_LIGHT, picture("l.jpg", 1920, 720)))
        assertTrue(Backgrounds.choose(ctx, Kind.HOME_DARK, picture("d.jpg", 1920, 720)))
        try {
            raw.edit().putInt("theme_mode", 2).commit()
            assertEquals(0xFFFFFF, app.mg4dash.ui.FadeOutline.cardFill(a) and 0xFFFFFF)
            raw.edit().putInt("theme_mode", 1).commit()
            assertEquals(0x000000, app.mg4dash.ui.FadeOutline.cardFill(a) and 0xFFFFFF)
        } finally { raw.edit().remove("theme_mode").commit() }
    }

    /**
     * Every kind of home card, one by one: those showing another app or a picture stay opaque, all the others get the
     * opacity chosen; only the background, the content drawn over it untouched.
     */
    @Test fun eachCardOpaqueOrSeeThrough() {
        val expectedOpaque = setOf(Card.MAP, Card.WEB, Card.AA, Card.NAV)
        assertEquals(expectedOpaque, app.mg4dash.ui.FadeOutline.OPAQUE)
        val seeThrough = Card.entries.filter { it !in expectedOpaque }
        assertEquals(listOf(Card.CLIMATE, Card.CONSUMPTION, Card.SHORTCUTS, Card.ENERGY, Card.TRIP, Card.POWER, Card.PHONE, Card.HOURLY,
            Card.DAILY, Card.TRIPS, Card.DRIVING, Card.RADAR, Card.CHRONO, Card.LYRICS, Card.MEMO, Card.CAR, Card.ENERGY_FLOW, Card.EMPTY), seeThrough)
        // Applied: a see-through card and an opaque one, framed (drawn over its content) or not
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        raw.edit().putInt("theme_mode", 1).commit()
        try {
            assertTrue(Backgrounds.choose(ctx, Kind.HOME_DARK, picture("d.jpg", 1920, 720)))
            val d = a.resources.displayMetrics.density
            fun card(framed: Boolean, opaque: Boolean) = android.widget.FrameLayout(a).apply {
                setBackgroundResource(R.drawable.bg_panel); elevation = 6 * d
                if (framed) tag = app.mg4dash.ui.FadeOutline.FRONT
                if (opaque) app.mg4dash.ui.FadeOutline.opaque(this)
                addView(android.widget.TextView(a).apply { text = "content" })
            }
            val cards = listOf(card(false, false), card(true, false), card(false, true), card(true, true))
            val root = android.widget.LinearLayout(a).apply { cards.forEach { addView(it, android.widget.LinearLayout.LayoutParams((300 * d).toInt(), (200 * d).toInt())) } }
            a.setContentView(root)
            root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1920, 720)
            app.mg4dash.ui.FadeOutline.applyTo(root)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            fun alphaAt(v: View): Int {
                val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
                v.background?.let { bg -> bg.setBounds(0, 0, v.width, v.height); bg.draw(android.graphics.Canvas(b)) }
                return Color.alpha(b.getPixel(v.width / 2, v.height / 2))
            }
            assertEquals(listOf(128, 128, 255, 255), cards.map { alphaAt(it) })
            // The content is the card's child, drawn over the background as it is
            cards.forEach { assertEquals(1f, it.getChildAt(0).alpha) }
        } finally { raw.edit().remove("theme_mode").commit() }
    }

    /** The backup carries the pictures and puts them back, a strange name refused. */
    @Test fun inTheBackup() {
        assertTrue(Backgrounds.choose(ctx, Kind.HOME_LIGHT, picture("l.jpg", 1920, 1080)))
        val f = Backgrounds.file(ctx, Kind.HOME_LIGHT)!!
        val saved = Backgrounds.forBackup(ctx)
        assertEquals(setOf(f.name), saved.keys)
        f.delete()
        Backgrounds.restore(ctx, saved + ("../evil.jpg" to byteArrayOf(1)))
        assertTrue(f.exists()); assertNotNull(Backgrounds.home(ctx, light = true))
        assertFalse(File(Backgrounds.dir(ctx).parentFile, "evil.jpg").exists())
        val json = JSONObject(app.mg4dash.system.SettingsBackup.build(ctx, app.mg4dash.system.SettingsBackup.Options(), "test"))
        assertTrue(json.getJSONObject("picture_files").has(f.name))
    }

    /** The stick's pictures, not its other files. */
    @Test fun picturesOnTheStick() {
        val usb = tmp.newFolder("stick")
        picture("b.JPG", 10, 10).copyTo(File(usb, "b.JPG")); picture("a.png", 10, 10).copyTo(File(usb, "MG4Dash/a.png"))
        File(usb, "notes.txt").writeText("x"); File(usb, "c.webp").writeBytes(byteArrayOf(1, 2))
        app.mg4dash.system.UsbExport.simulated = usb
        try { assertEquals(listOf("a.png", "b.JPG", "c.webp"), Backgrounds.onStick(ctx).map { it.name }) }
        finally { app.mg4dash.system.UsbExport.simulated = null }
    }
}
