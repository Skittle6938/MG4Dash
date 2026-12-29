package app.mg4dash.ui

import android.app.Activity
import android.content.Context
import android.provider.Settings
import android.util.TypedValue
import androidx.core.content.ContextCompat
import app.mg4dash.R
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs

/**
 * Themes: background and button colour, chosen separately (5 × 5).
 * Resources use attributes (?attr/mgPanel…); the chosen styles are overlaid here on
 * each screen's theme, before it shows. Colours "with a meaning" (battery,
 * hot, cold, alert) do not change.
 *
 * The choice is also published in Settings.Global ("mg4dash_theme" = "background,buttons") so that
 * Radio Dash, running in the SAIC radio app, follows the same theme.
 */
object Themes {
    // The first five of each list are the ones offered first; the others (24/11) in the "More colours" grid (themes_palette.xml)
    val BACKGROUNDS = listOf(R.style.MgBg_Night, R.style.MgBg_Black, R.style.MgBg_Charcoal, R.style.MgBg_Forest, R.style.MgBg_Burgundy,
        R.style.MgBg_Slate, R.style.MgBg_Petrol, R.style.MgBg_Teal, R.style.MgBg_Emerald, R.style.MgBg_Moss, R.style.MgBg_Olive, R.style.MgBg_Sand, R.style.MgBg_Bronze, R.style.MgBg_Brown, R.style.MgBg_Rust, R.style.MgBg_DeepRed, R.style.MgBg_Wine, R.style.MgBg_Plum, R.style.MgBg_Purple, R.style.MgBg_Indigo, R.style.MgBg_Midnight, R.style.MgBg_Steel, R.style.MgBg_Graphite, R.style.MgBg_WarmGrey)
    val ACCENTS = listOf(R.style.MgAccent_Blue, R.style.MgAccent_Grey, R.style.MgAccent_Red, R.style.MgAccent_Green, R.style.MgAccent_Orange,
        R.style.MgAccent_Cyan, R.style.MgAccent_Teal, R.style.MgAccent_Turquoise, R.style.MgAccent_LightGreen, R.style.MgAccent_Lime, R.style.MgAccent_Yellow, R.style.MgAccent_Gold, R.style.MgAccent_Amber, R.style.MgAccent_DeepOrange, R.style.MgAccent_Coral, R.style.MgAccent_Rose, R.style.MgAccent_Pink, R.style.MgAccent_Magenta, R.style.MgAccent_Purple, R.style.MgAccent_DeepPurple, R.style.MgAccent_Lavender, R.style.MgAccent_Indigo, R.style.MgAccent_LightBlue, R.style.MgAccent_Sky)
    val BACKGROUNDS_LIGHT = listOf(R.style.MgBgLight_Night, R.style.MgBgLight_Black, R.style.MgBgLight_Charcoal, R.style.MgBgLight_Forest, R.style.MgBgLight_Burgundy,
        R.style.MgBgLight_Slate, R.style.MgBgLight_Petrol, R.style.MgBgLight_Teal, R.style.MgBgLight_Emerald, R.style.MgBgLight_Moss, R.style.MgBgLight_Olive, R.style.MgBgLight_Sand, R.style.MgBgLight_Bronze, R.style.MgBgLight_Brown, R.style.MgBgLight_Rust, R.style.MgBgLight_DeepRed, R.style.MgBgLight_Wine, R.style.MgBgLight_Plum, R.style.MgBgLight_Purple, R.style.MgBgLight_Indigo, R.style.MgBgLight_Midnight, R.style.MgBgLight_Steel, R.style.MgBgLight_Graphite, R.style.MgBgLight_WarmGrey)
    val ACCENTS_LIGHT = listOf(R.style.MgAccentLight_Blue, R.style.MgAccentLight_Grey, R.style.MgAccentLight_Red, R.style.MgAccentLight_Green, R.style.MgAccentLight_Orange,
        R.style.MgAccentLight_Cyan, R.style.MgAccentLight_Teal, R.style.MgAccentLight_Turquoise, R.style.MgAccentLight_LightGreen, R.style.MgAccentLight_Lime, R.style.MgAccentLight_Yellow, R.style.MgAccentLight_Gold, R.style.MgAccentLight_Amber, R.style.MgAccentLight_DeepOrange, R.style.MgAccentLight_Coral, R.style.MgAccentLight_Rose, R.style.MgAccentLight_Pink, R.style.MgAccentLight_Magenta, R.style.MgAccentLight_Purple, R.style.MgAccentLight_DeepPurple, R.style.MgAccentLight_Lavender, R.style.MgAccentLight_Indigo, R.style.MgAccentLight_LightBlue, R.style.MgAccentLight_Sky)

    // The Soft style's colours (themes_soft.xml), in the same orders
    private val SOFT = intArrayOf(
        R.style.MgSoft_Night, R.style.MgSoft_Black, R.style.MgSoft_Charcoal, R.style.MgSoft_Forest,
        R.style.MgSoft_Burgundy, R.style.MgSoft_Slate, R.style.MgSoft_Petrol, R.style.MgSoft_Teal,
        R.style.MgSoft_Emerald, R.style.MgSoft_Moss, R.style.MgSoft_Olive, R.style.MgSoft_Sand, R.style.MgSoft_Bronze,
        R.style.MgSoft_Brown, R.style.MgSoft_Rust, R.style.MgSoft_DeepRed, R.style.MgSoft_Wine, R.style.MgSoft_Plum,
        R.style.MgSoft_Purple, R.style.MgSoft_Indigo, R.style.MgSoft_Midnight, R.style.MgSoft_Steel,
        R.style.MgSoft_Graphite, R.style.MgSoft_WarmGrey)
    private val SOFT_LIGHT = intArrayOf(
        R.style.MgSoftLight_Night, R.style.MgSoftLight_Black, R.style.MgSoftLight_Charcoal, R.style.MgSoftLight_Forest,
        R.style.MgSoftLight_Burgundy, R.style.MgSoftLight_Slate, R.style.MgSoftLight_Petrol, R.style.MgSoftLight_Teal,
        R.style.MgSoftLight_Emerald, R.style.MgSoftLight_Moss, R.style.MgSoftLight_Olive, R.style.MgSoftLight_Sand,
        R.style.MgSoftLight_Bronze, R.style.MgSoftLight_Brown, R.style.MgSoftLight_Rust, R.style.MgSoftLight_DeepRed,
        R.style.MgSoftLight_Wine, R.style.MgSoftLight_Plum, R.style.MgSoftLight_Purple, R.style.MgSoftLight_Indigo,
        R.style.MgSoftLight_Midnight, R.style.MgSoftLight_Steel, R.style.MgSoftLight_Graphite,
        R.style.MgSoftLight_WarmGrey)
    private val SOFT_LIT = intArrayOf(
        R.style.MgSoftLit_Blue, R.style.MgSoftLit_Grey, R.style.MgSoftLit_Red, R.style.MgSoftLit_Green,
        R.style.MgSoftLit_Orange, R.style.MgSoftLit_Cyan, R.style.MgSoftLit_Teal, R.style.MgSoftLit_Turquoise,
        R.style.MgSoftLit_LightGreen, R.style.MgSoftLit_Lime, R.style.MgSoftLit_Yellow, R.style.MgSoftLit_Gold,
        R.style.MgSoftLit_Amber, R.style.MgSoftLit_DeepOrange, R.style.MgSoftLit_Coral, R.style.MgSoftLit_Rose,
        R.style.MgSoftLit_Pink, R.style.MgSoftLit_Magenta, R.style.MgSoftLit_Purple, R.style.MgSoftLit_DeepPurple,
        R.style.MgSoftLit_Lavender, R.style.MgSoftLit_Indigo, R.style.MgSoftLit_LightBlue, R.style.MgSoftLit_Sky)
    private val SOFT_LIT_LIGHT = intArrayOf(
        R.style.MgSoftLitLight_Blue, R.style.MgSoftLitLight_Grey, R.style.MgSoftLitLight_Red,
        R.style.MgSoftLitLight_Green, R.style.MgSoftLitLight_Orange, R.style.MgSoftLitLight_Cyan,
        R.style.MgSoftLitLight_Teal, R.style.MgSoftLitLight_Turquoise, R.style.MgSoftLitLight_LightGreen,
        R.style.MgSoftLitLight_Lime, R.style.MgSoftLitLight_Yellow, R.style.MgSoftLitLight_Gold,
        R.style.MgSoftLitLight_Amber, R.style.MgSoftLitLight_DeepOrange, R.style.MgSoftLitLight_Coral,
        R.style.MgSoftLitLight_Rose, R.style.MgSoftLitLight_Pink, R.style.MgSoftLitLight_Magenta,
        R.style.MgSoftLitLight_Purple, R.style.MgSoftLitLight_DeepPurple, R.style.MgSoftLitLight_Lavender,
        R.style.MgSoftLitLight_Indigo, R.style.MgSoftLitLight_LightBlue, R.style.MgSoftLitLight_Sky)

    /** The background, the button colour and the style chosen, laid over [theme], in the dark or the [light] look. */
    fun lay(theme: android.content.res.Resources.Theme, context: Context, light: Boolean, soft: Boolean = Prefs(context).softStyle) {
        val p = Prefs(context)
        val bg = p.themeBackground.takeIf { it in SOFT.indices } ?: 0
        val accent = p.themeAccent.takeIf { it in SOFT_LIT.indices } ?: DEFAULT_ACCENT
        theme.applyStyle((if (light) BACKGROUNDS_LIGHT else BACKGROUNDS)[bg], true)
        theme.applyStyle((if (light) ACCENTS_LIGHT else ACCENTS)[accent], true)
        if (!soft) return
        theme.applyStyle(R.style.MgSoftShape, true)
        theme.applyStyle((if (light) SOFT_LIGHT else SOFT)[bg], true)
        theme.applyStyle((if (light) SOFT_LIT_LIGHT else SOFT_LIT)[accent], true)
    }

    /**
     * Light mode? Setting: 0 = auto, 1 = dark, 2 = light. In auto, follow the car's day/night
     * mode: Android's night mode (driven by the car) or PMS_SYSTEM_DAY_NIGHT_MODE (3 = night,
     * found on the car: goes to 3 when the lights come on).
     */
    fun isLight(context: Context): Boolean = when (Prefs(context).themeMode) {
        1 -> false
        2 -> true
        else -> !isNight(context)
    }

    /**
     * Stabilised day / night: the change is only kept if the lights stay in the new state
     * for at least [HOLD_MS] (a bridge or a short tunnel no longer switches the screen).
     */
    fun isNight(context: Context): Boolean {
        // At startup, as long as the car does not answer yet, keep the last known state:
        // otherwise home was built light then switched to dark a few seconds
        // later (and the map widget's app, chased off by the rebuild, went full screen)
        val sp = context.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE)
        if (!carReady()) {
            // Android's night mode already given by the car: readable at once, without waiting (#64)
            val ui = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
            if (ui == android.content.res.Configuration.UI_MODE_NIGHT_YES) return true
            // Always dark until the lights are read (#64, idea from mquiambao00): a night
            // start no longer dazzles; by day, go light from the first read
            return stableNight ?: true
        }
        // #193 review: the car service not answering in time: unknown, the current look kept (never a switch on it)
        val raw = rawNight(context) ?: return stableNight ?: sp.getBoolean("last_night", true)
        // First read of the lights since startup: applied at once, without the anti-tunnel delay.
        // Otherwise a night start after a day stop stayed light for several seconds (#64).
        if (stableNight == null) {
            stableNight = raw; pendingSince = 0L
            if (sp.getBoolean("last_night", !raw) != raw) sp.edit().putBoolean("last_night", raw).apply()
            return raw
        }
        // The lights must be stable a few seconds first: always (24/11, the "smooth transition" setting is gone)
        val now = android.os.SystemClock.elapsedRealtime()
        val stable = stableNight ?: sp.getBoolean("last_night", raw).also { stableNight = it }
        if (raw == stable) { pendingSince = 0L; return stable }
        if (pendingSince == 0L) { pendingSince = now; return stable }
        if (now - pendingSince < HOLD_MS) return stable
        stableNight = raw; pendingSince = 0L
        if (!sp.contains("last_night") || sp.getBoolean("last_night", !raw) != raw) sp.edit().putBoolean("last_night", raw).apply()
        return raw
    }

    private const val HOLD_MS = 5_000L
    internal const val SIDE_LIGHTS = 557880099
    internal const val DAY_NIGHT = 289442317

    /** The car answers (always in the emulator build, unless a test says otherwise). */
    private fun carReady() = readyForTest ?: (app.mg4dash.car.CarProps.ready || app.mg4dash.BuildConfig.MOCK)
    /** Tests: the car ready or not; null = the real state. */
    @Volatile internal var readyForTest: Boolean? = null

    /** Tests: the stabilised state forgotten (a new start), and the menus another test left open: they held the theme change back. */
    internal fun resetNight() { stableNight = null; pendingSince = 0L; rawNightCacheAt = 0L; rawNightCache = null; popups.clear() }
    @Volatile private var stableNight: Boolean? = null
    @Volatile private var pendingSince = 0L
    @Volatile private var rawNightCacheAt = 0L
    @Volatile private var rawNightCache: Boolean? = null

    /**
     * Night from the lights; null when the car service did not answer in time (unknown). Android's night mode is not
     * read here (#212, 12/12): the car's own display setting can hold it on night all day; it is only a hint
     * at startup, before the car answers ([isNight]).
     */
    internal fun rawNight(context: Context): Boolean? {
        val useCache = readyForTest == null && !app.mg4dash.BuildConfig.MOCK
        if (useCache) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (rawNightCacheAt != 0L && now - rawNightCacheAt in 0L until 1_000L) return rawNightCache
        }
        // Option: night after sunset, even with side lights off (#64)
        val result = if (Prefs(context).nightBySun && app.mg4dash.system.SunTimes.isNight(context)) true
        else try {
            // Found on the car: lights on → VEH_SIDE_LGHT = 3 and PMS_SYSTEM_DAY_NIGHT_MODE = 3 (area 0x1000000)
            val side = app.mg4dash.car.CarProps.readAnyOrNull(SIDE_LIGHTS) ?: return null
            if (side.isNotEmpty() && side != "0" && side != "false") true
            else {
                val mode = app.mg4dash.car.CarProps.readIntArea(DAY_NIGHT, 0x1000000)
                if (mode == null && app.mg4dash.car.CarProps.unanswered(DAY_NIGHT)) return null
                // Neither the side lights nor the day/night mode on this firmware: Android's night mode, as before #212
                if (side.isEmpty() && mode == null) androidNight(context) else mode == 3
            }
        } catch (_: Exception) { false }
        if (useCache) {
            rawNightCache = result
            rawNightCacheAt = android.os.SystemClock.elapsedRealtime()
        }
        return result
    }

    private fun androidNight(context: Context) =
        context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES

    /** The compatibility report's line: each input of the automatic theme and the result (#212). */
    fun nightReport(context: Context): String {
        val ui = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        val side = try { app.mg4dash.car.CarProps.readAnyOrNull(SIDE_LIGHTS) } catch (_: Exception) { null }
        val mode = try { app.mg4dash.car.CarProps.readIntArea(DAY_NIGHT, 0x1000000) } catch (_: Exception) { null }
        val sun = if (!Prefs(context).nightBySun) "off" else if (app.mg4dash.system.SunTimes.isNight(context)) "night" else "day"
        val result = when (Prefs(context).themeMode) { 1 -> "dark (forced)"; 2 -> "light (forced)"; else -> if (isNight(context)) "dark" else "light" }
        return "android ${if (ui == android.content.res.Configuration.UI_MODE_NIGHT_YES) "night" else "day"}, side lights ${side ?: "—"}, " +
            "day/night mode ${mode ?: "—"}, sun $sun → $result"
    }

    /** Colours of the selector's dots (same order as the lists). */
    val BACKGROUND_SWATCHES = intArrayOf(
        0xFF0E1939.toInt(), 0xFF0E0E10.toInt(), 0xFF1B222D.toInt(), 0xFF11372A.toInt(), 0xFF3A0D18.toInt(), 0xFF152632.toInt(), 0xFF09313F.toInt(), 0xFF0B3C38.toInt(), 0xFF0A3E1B.toInt(), 0xFF1E3314.toInt(), 0xFF303611.toInt(), 0xFF312817.toInt(), 0xFF3C280B.toInt(), 0xFF39200E.toInt(), 0xFF3F1609.toInt(), 0xFF3F0909.toInt(), 0xFF390E29.toInt(), 0xFF361136.toInt(), 0xFF270E39.toInt(), 0xFF0F0B3C.toInt(), 0xFF061042.toInt(), 0xFF132935.toInt(), 0xFF242424.toInt(), 0xFF2D241B.toInt())
    val ACCENT_SWATCHES = intArrayOf(0xFF2979FF.toInt(), 0xFF8E99A8.toInt(), 0xFFE53935.toInt(), 0xFF00C853.toInt(), 0xFFFF8F00.toInt(),
        0xFF00B8D4.toInt(), 0xFF00BFA5.toInt(), 0xFF1DE9B6.toInt(), 0xFF64DD17.toInt(), 0xFFAEEA00.toInt(), 0xFFFFD600.toInt(), 0xFFFFC400.toInt(), 0xFFFFAB00.toInt(), 0xFFFF6D00.toInt(), 0xFFFF6E40.toInt(), 0xFFFF4081.toInt(), 0xFFF50057.toInt(), 0xFFD500F9.toInt(), 0xFFAA00FF.toInt(), 0xFF7C4DFF.toInt(), 0xFFB388FF.toInt(), 0xFF536DFE.toInt(), 0xFF00B0FF.toInt(), 0xFF40C4FF.toInt())
    @Volatile private var bgDotsDark: IntArray? = null
    @Volatile private var bgDotsLight: IntArray? = null
    @Volatile private var accentDotsDark: IntArray? = null
    @Volatile private var accentDotsLight: IntArray? = null

    /**
     * The dots of the background choice as they look in the current mode (24/11: in light mode the dark colours
     * hid the differences): each background's button colour, dark or light.
     */
    fun backgroundDots(context: Context): IntArray {
        val light = isLight(context)
        (if (light) bgDotsLight else bgDotsDark)?.let { return it.copyOf() }
        val styles = if (light) BACKGROUNDS_LIGHT else BACKGROUNDS
        val out = IntArray(styles.size) { i ->
            val t = context.resources.newTheme().apply { applyStyle(styles[i], true) }
            val a = t.obtainStyledAttributes(intArrayOf(R.attr.mgButtonIdle))
            try { a.getColor(0, BACKGROUND_SWATCHES[i]) } finally { a.recycle() }
        }
        if (light) bgDotsLight = out else bgDotsDark = out
        return out.copyOf()
    }

    /**
     * The dots of the buttons' colour as they look in the current mode (05/12: the dot looked lighter than the
     * switches and buttons in the light look): each accent's own button colour, dark or light.
     */
    fun accentDots(context: Context, light: Boolean = isLight(context)): IntArray {
        (if (light) accentDotsLight else accentDotsDark)?.let { return it.copyOf() }
        val styles = if (light) ACCENTS_LIGHT else ACCENTS
        val out = IntArray(styles.size) { i ->
            val t = context.resources.newTheme().apply { applyStyle(styles[i], true) }
            val a = t.obtainStyledAttributes(intArrayOf(R.attr.mgAction))
            try { a.getColor(0, ACCENT_SWATCHES[i]) } finally { a.recycle() }
        }
        if (light) accentDotsLight = out else accentDotsDark = out
        return out.copyOf()
    }

    /** The buttons' colour of a new install or a profile that never chose one: Sky (5/12, in place of royal blue, which stays offered first). */
    const val DEFAULT_ACCENT = 23

    /** How many of each are offered first (the rest in the grid). */
    const val FIRST_SWATCHES = 5

    private const val GLOBAL_KEY = "mg4dash_theme"

    /** Signature of the current theme: used to know if a screen must redraw. */
    fun signature(context: Context): Int = Prefs(context).let {
        // Every part distinct (24 colours each since 24/11: no sum that two choices could share)
        listOf(it.themeBackground, it.themeAccent, it.softStyle, isLight(context), it.verticalDock, it.panelFade, it.panelNone, it.wideBar, it.homeStyle == 1, it.homeStyle == Prefs.STYLE_BIG,
            // The home pictures and the cards' opacity over them (images-fond)
            it.raw.getString("bg_home_dark", ""), it.raw.getString("bg_home_light", ""), it.raw.getInt("bg_opacity", 50),
            // A profile switch rebuilds the open screens even when both profiles have the same theme
            app.mg4dash.system.Profiles.generation(context)).hashCode() }

    /**
     * A context with MG4Dash's theme (background and buttons chosen), for windows outside the screens; enlarged in
     * Grand affichage unless [big] is false (what sits under MG's own buttons keeps its pixels).
     */
    fun themed(context: Context, big: Boolean = BigDisplay.on(context), fontScale: Float? = null): Context {
        val light = isLight(context)
        val base = BigDisplay.wrap(context.applicationContext, big)
        val display = fontScale?.let {
            base.createConfigurationContext(android.content.res.Configuration(base.resources.configuration).apply { this.fontScale = it })
        } ?: base
        return android.view.ContextThemeWrapper(display, R.style.Theme_MG4Launcher).apply {
            lay(theme, context, light)
            if (big) theme.applyStyle(if (light) R.style.MgBigLight else R.style.MgBigDark, true)
        }
    }

    /** [context] in the dark Soft style, or the dark Classic one, whatever the choices (the home chooser, a new install's). */
    fun soft(context: Context): Context = dark(context, soft = true)
    fun classic(context: Context): Context = dark(context, soft = false)
    private fun dark(context: Context, soft: Boolean) =
        android.view.ContextThemeWrapper(context, R.style.Theme_MG4Launcher).apply { lay(theme, context, light = false, soft = soft) }

    /** The big numbers' font: light, regular in Grand affichage (its theme overlay). */
    fun valueFont(context: Context): android.graphics.Typeface {
        val tv = TypedValue()
        val name = if (context.theme.resolveAttribute(R.attr.mgValueFont, tv, true) && tv.string != null) tv.string.toString() else "sans-serif-light"
        return Fonts.of(name)
    }

    /** To call in onCreate, before setContentView; [dark] forces the dark theme. */
    fun apply(activity: Activity, dark: Boolean = false) {
        val light = !dark && isLight(activity)
        lay(activity.theme, activity, light)
        // Grand affichage: stronger contrast and regular big numbers, on the enlarged screens
        if (BigDisplay.factor(activity) > 1f) activity.theme.applyStyle(if (light) R.style.MgBigLight else R.style.MgBigDark, true)
        fitHeight(activity)
        fadeFromPrevious(activity)
    }

    private const val FADE_MS = 2_000L
    /** Window placed above everything during recreation (keeps the old image, with no black). */
    private var fadeWindow: android.widget.ImageView? = null

    /**
     * Changes theme (day / night…) with a fade. The image of the current screen is placed in a small
     * system window above everything, which survives the activity's recreation: while
     * the screen rebuilds (Android's short black moment), the old image is still seen,
     * then it fades out onto the new screen.
     */
    /** Menus and confirmations placed by the app (floating windows), followed without retaining them. */
    private val popups = java.util.WeakHashMap<android.widget.PopupWindow, Boolean>()
    fun track(p: android.widget.PopupWindow) { popups[p] = true }

    /** Closes every menu or panel the app placed (the car's Home key, 24/11). */
    fun closePopups() = popups.keys.toList().forEach { if (it.isShowing) runCatching { it.dismiss() } }
    private var lastOpen = false

    /**
     * A window is open over the screen (dialog, which takes focus, or the app's menu /
     * confirmation): the automatic theme change waits for it to close,
     * otherwise the screen's recreation made it disappear.
     */
    fun popupOpen(activity: Activity): Boolean {
        if (popups.keys.any { it.isShowing }) return true
        // The app's dialogs (APPLICATION type) and attached windows (sub-windows 1000-1999)
        return try {
            val g = Class.forName("android.view.WindowManagerGlobal")
            val inst = g.getMethod("getInstance").invoke(null)
            @Suppress("UNCHECKED_CAST")
            val views = g.getDeclaredField("mViews").apply { isAccessible = true }.get(inst) as List<android.view.View>
            @Suppress("UNCHECKED_CAST")
            val params = g.getDeclaredField("mParams").apply { isAccessible = true }.get(inst) as List<android.view.WindowManager.LayoutParams>
            val open = views.indices.any { i ->
                val t = params.getOrNull(i)?.type ?: return@any false
                views[i].isShown && (t == android.view.WindowManager.LayoutParams.TYPE_APPLICATION || t in 1000..1999)
            }
            if (open != lastOpen) { lastOpen = open; app.mg4dash.system.Log.i("Theme", if (open) "theme change on hold: popup open" else "popup closed (${views.size} windows)") }
            open
        } catch (e: Throwable) { app.mg4dash.system.Log.w("Theme", "window list: ${e.message}"); !activity.hasWindowFocus() }
    }

    fun recreateSmooth(activity: Activity) {
        // Always the smooth transition (24/11: its setting is gone)
        recreateForTest?.let { it(activity); return }
        if (recreating) return
        recreating = true
        val v = activity.window.decorView
        if (v.width <= 0 || v.height <= 0) { recreating = false; activity.recreate(); return }
        // Copy of the pixels really shown (PixelCopy): a software draw of the screen came out
        // black on the car (hardware rendering), hence the second of black before the fade
        val shot = android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            android.view.PixelCopy.request(activity.window, shot, { result ->
                if (result == android.view.PixelCopy.SUCCESS) overlayThenRecreate(activity, shot)
                else { app.mg4dash.system.Log.w("Theme", "capture: $result"); recreating = false; activity.recreate() }
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        } catch (e: Throwable) { app.mg4dash.system.Log.w("Theme", "capture: ${e.message}"); recreating = false; activity.recreate() }
    }

    @Volatile private var recreating = false
    /** A screen is already being built again. */
    internal val changing: Boolean get() = recreating
    /** Tests: called instead of building the screen again (no copy of the pixels there). */
    @Volatile internal var recreateForTest: ((Activity) -> Unit)? = null

    /** Old image window placed, then recreation once it is drawn. */
    private fun overlayThenRecreate(activity: Activity, shot: android.graphics.Bitmap) {
        if (activity.isFinishing || activity.isDestroyed) { recreating = false; return }
        try {
            val app = activity.applicationContext
            val wm = app.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager
            fadeWindow?.let { old -> try { wm.removeView(old) } catch (_: Throwable) {} }
            val img = android.widget.ImageView(app).apply { setImageBitmap(shot); scaleType = android.widget.ImageView.ScaleType.FIT_XY }
            val lp = android.view.WindowManager.LayoutParams(
                android.view.WindowManager.LayoutParams.MATCH_PARENT, android.view.WindowManager.LayoutParams.MATCH_PARENT,
                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN,
                android.graphics.PixelFormat.TRANSLUCENT,
            ).apply { gravity = android.view.Gravity.TOP or android.view.Gravity.START; x = 0; y = 0; windowAnimations = 0 }
            wm.addView(img, lp)
            fadeWindow = img
            // Frame by frame fade (no animator: the animation scale can be 0 on the car),
            // after a short delay to let the new screen draw underneath
            val t0 = android.os.SystemClock.uptimeMillis() + 700
            img.post(object : Runnable {
                override fun run() {
                    val k = (android.os.SystemClock.uptimeMillis() - t0).toFloat() / FADE_MS
                    if (k >= 1f) { try { wm.removeView(img) } catch (_: Throwable) {}; if (fadeWindow === img) fadeWindow = null; shot.recycle(); return }
                    img.alpha = 1f - k.coerceAtLeast(0f).let { it * it * (3 - 2 * it) }
                    img.postDelayed(this, 16)
                }
            })
            // Recreation only when the old image is on screen, above everything; safety timeout ensures
            // `recreating` can never remain stuck true if the window is paused/hidden before pre-draw.
            val done = java.util.concurrent.atomic.AtomicBoolean(false)
            fun triggerRecreate() {
                if (!done.compareAndSet(false, true)) return
                recreating = false
                if (!activity.isFinishing && !activity.isDestroyed) activity.recreate()
            }
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ triggerRecreate() }, 1_500L)
            img.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    img.viewTreeObserver.removeOnPreDrawListener(this)
                    img.postDelayed({ triggerRecreate() }, 50)
                    return true
                }
            })
            return
        } catch (e: Throwable) { app.mg4dash.system.Log.w("Theme", "fade: ${e.message}") }
        recreating = false
        activity.recreate()
    }

    @Suppress("UNUSED_PARAMETER")
    private fun fadeFromPrevious(activity: Activity) {}

    /**
     * Screen shorter than the panel (SAIC bars shown outside full screen, #43): everything is
     * reduced accordingly, so pages drawn for 720 dp of height fit without being cut.
     *
     * Grand affichage: the screen's own factor (BigDisplay) is kept, the reduction multiplies it. The metrics are shared
     * by the screens of the same configuration, so they are set from the panel's, never reduced in place; and the height
     * is the panel's real one (an enlarged screen reports 540 dp for the 720 of the panel), or it was reduced twice.
     */
    private fun fitHeight(activity: Activity) {
        val h = activity.applicationContext.resources.configuration.screenHeightDp
        val sys = android.content.res.Resources.getSystem().displayMetrics
        val big = BigDisplay.factor(activity)
        // Full screen (default setting): the whole panel is ours, even if the configuration
        // announces a height reduced by the hidden SAIC bars; reducing shifted everything,
        // including the vertical bar under the fog light button (#38)
        val full = Prefs(activity).fullscreen
        val scale = if (!full && h in 400 until FULL_HEIGHT_DP - 8) h / FULL_HEIGHT_DP.toFloat() else 1f
        val m = activity.resources.displayMetrics
        m.density = sys.density * big * scale
        m.scaledDensity = sys.scaledDensity * big * scale
        m.densityDpi = (sys.densityDpi * big * scale).toInt()
    }

    private const val FULL_HEIGHT_DP = 720

    /**
     * What Radio Dash reads: background, accent, light, vertical bar, 0, wide bar, bar on the right
     * (the last two for its own bar, Radio Dash #2), AM band allowed (Radio Dash #2, off by default), fog light button hidden by the shortcuts menu, the Android Auto
     * button's choice and app (MG4Radio #5), Grand affichage (12th, 1 or 0), Soft style (13th, 1 or 0), Simple home (14th, 1 or 0),
     * Radio layout (15th, 0 follow home, 1 simple, 2 full).
     */
    fun published(context: Context): String {
        val p = Prefs(context)
        return "${p.themeBackground},${p.themeAccent},${if (publishedLight(context)) 1 else 0},${if (Dock.vertical(context)) 1 else 0},0," +
            "${if (Dock.wide(context)) 1 else 0},${if (Dock.rightSide(context)) 1 else 0},${if (p.radioDashAm) 1 else 0}," +
            // 9th: MG's fog light button hidden by the shortcuts menu (Radio Dash's left bar then takes the full height)
            "${if (app.mg4dash.system.FogOverlay.hides(context)) 1 else 0}," +
            // 10th, 11th: the Android Auto button's choice (0 Android Auto, 1 CarPlay, 2 another app) and that app's
            // component (empty otherwise), so Radio Dash names it and opens it through MG4Dash (MG4Radio #5)
            "${Dock.aaChoice(p.dockAaTarget)},${p.dockAaTarget?.takeIf { Dock.aaChoice(it) == 2 } ?: ""}," +
            // 12th: Grand affichage (study v4, step 13), for MG4Radio to follow; published again at each profile switch
            "${if (p.homeStyle == Prefs.STYLE_BIG) 1 else 0}," +
            // 13th, 14th: Soft style and Simple home, so MG4Radio matches the Soft vs Classic sidebar style
            "${if (p.softStyle) 1 else 0},${if (p.homeStyle == Prefs.STYLE_SIMPLE) 1 else 0}," +
            // 15th: Radio layout (MG4Radio #36: 0 follow home, 1 simple, 2 full)
            "${p.radioLayout.coerceIn(0, 2)}"
    }

    /**
     * The look given to the other apps (Radio Dash, MG4Link): the one shown, except in auto until the car's lights are read:
     * our own screen waits in the dark then (#64), the others keep the look published before instead of blinking (20/12).
     */
    private fun publishedLight(context: Context): Boolean {
        val shown = isLight(context)   // reads the lights: first, so that stableNight is up to date
        if (Prefs(context).themeMode in 1..2 || (carReady() && stableNight != null)) return shown
        val before = try { Settings.Global.getString(context.contentResolver, GLOBAL_KEY) } catch (_: Exception) { null }
        return when (before?.split(',')?.getOrNull(2)) { "1" -> true; "0" -> false; else -> shown }
    }

    /** Publishes the theme for Radio Dash (system uid required; no effect otherwise). */
    fun publish(context: Context) {
        try {
            val cr = context.contentResolver
            val next = published(context)
            if (Settings.Global.getString(cr, GLOBAL_KEY) != next) Settings.Global.putString(cr, GLOBAL_KEY, next)
            val rescue = rescueColors(context)
            if (Settings.Global.getString(cr, RESCUE_COLORS_KEY) != rescue) Settings.Global.putString(cr, RESCUE_COLORS_KEY, rescue)
        } catch (e: Exception) {
            Log.w("Theme", "publishing for Radio Dash failed: ${e.message}")
        }
        // Every change of look comes here: the climate pop-up's panel, made ahead, follows at once
        PopupLeds.themeChanged()
        VolumeBar.themeChanged()
        GlobalCallBanner.themeChanged()
        LyricsOverlay.themeChanged()
    }

    /** The theme's colours for MG4Dash Rescue's update screen (#132), which cannot read MG4Dash's resources meanwhile. */
    const val RESCUE_COLORS_KEY = "mg4dash_rescue_colors"

    /** "bgTop,bgBottom,text,sub,accent" as #AARRGGBB, from the current theme. */
    fun rescueColors(context: Context): String {
        val t = themed(context, big = false)
        fun hex(c: Int) = String.format("#%08X", c)
        return listOf(color(t, R.color.bg_top), color(t, R.color.bg_bottom), color(t, R.color.text_value), color(t, R.color.text_sub), select(t))
            .joinToString(",") { hex(it) }
    }

    private val ATTRS = mapOf(
        R.color.bg_top to R.attr.mgBgTop, R.color.bg_bottom to R.attr.mgBgBottom,
        R.color.panel to R.attr.mgPanel, R.color.panel_raised to R.attr.mgPanel, R.color.panel_border to R.attr.mgPanelBorder,
        R.color.button_idle to R.attr.mgButtonIdle, R.color.button_pressed to R.attr.mgButtonPressed,
        R.color.gauge_off to R.attr.mgGaugeOff, R.color.accent_action to R.attr.mgAction,
        R.color.text_value to R.attr.mgTextValue, R.color.text_title to R.attr.mgTextTitle,
        R.color.text_sub to R.attr.mgTextSub, R.color.text_disabled to R.attr.mgTextDisabled,
        // What the style changes (Classic or Soft); the colours with a meaning are paler in Soft
        R.color.accent_cold to R.attr.mgCold, R.color.accent_heat to R.attr.mgHeat, R.color.accent_energy to R.attr.mgEnergy,
        R.color.outline to R.attr.mgOutline, R.color.lit to R.attr.mgLit, R.color.on_lit to R.attr.mgOnLit, R.color.lit_icon to R.attr.mgLitIcon,
        R.color.icon to R.attr.mgIcon, R.color.idle_icon to R.attr.mgOff, R.color.bar_icon to R.attr.mgBarIcon, R.color.bar_idle to R.attr.mgBarIdle,
        R.color.fan to R.attr.mgFan, R.color.fan_icon to R.attr.mgFanIcon, R.color.panel_warm to R.attr.mgPanelWarm,
    )

    /** Colour of a resource, following the theme for adjustable tints. */
    fun color(context: Context, res: Int): Int {
        val attr = ATTRS[res] ?: return ContextCompat.getColor(context, res)
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attr, tv, true) && tv.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT)
            tv.data else ContextCompat.getColor(context, res)
    }

    /** Energy green for a text or curve: darker in light mode, to stay readable on white. */
    fun energy(context: Context): Int =
        if (isLight(context) && !Soft.on(context)) ContextCompat.getColor(context, R.color.accent_energy_light) else color(context, R.color.accent_energy)

    /** Text over [bg]: black on a light colour, white on a dark one. */
    fun on(bg: Int): Int = if (androidx.core.graphics.ColorUtils.calculateLuminance(bg) > 0.45) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()

    /** A colour attribute of the current theme ([fallback] if the theme does not set it). */
    fun attr(context: Context, attr: Int, fallback: Int): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attr, tv, true) && tv.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT) tv.data else fallback
    }

    /** A size attribute of the current theme in pixels ([fallback] if the theme does not set it). */
    fun dimen(context: Context, attr: Int, fallback: Float): Float {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(attr, tv, true) && tv.type == TypedValue.TYPE_DIMENSION) tv.getDimension(context.resources.displayMetrics) else fallback
    }

    /** Selection colour (active chips) of the current theme. */
    fun select(context: Context): Int {
        val tv = TypedValue()
        return if (context.theme.resolveAttribute(R.attr.mgSelect, tv, true)) tv.data else ContextCompat.getColor(context, R.color.accent_cold)
    }
}
