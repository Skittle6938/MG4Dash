package app.mg4dash.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.Prefs
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftGaugeThemes.ResolvedTheme

/**
 * The gauges' settings, in one window over the Settings: a gauge in a made-up drive on its left, as large as on the Vehicle page, and
 * beside it which ones to have, and a theme for them all. A gauge held gets a theme of its own.
 * Held on the Vehicle page itself, it is chosen in a small one over the page's middle, the page being the preview.
 * Part of the screen's own window, so that it is still there when the screen is built again.
 */
@SuppressLint("ViewConstructor")
internal class GaugePopup private constructor(private val a: Activity) : FrameLayout(a) {
    /** What outlives the page, built again for another colour or another side. */
    private class Kept {
        val undo = ArrayDeque<GaugeSet.Saved>()
        /** The gauge whose own theme is being chosen, if one is, and whether it was opened for that alone, on the page. */
        var one: Gauge? = null
        var alone = false
    }

    private val prefs = Prefs(a)
    private val set = GaugeSet(prefs)
    private val k = Kit(a)
    /** The page under the small one; null in the settings. */
    private val page = simpleVehicle(a)
    private val roomy = a is SettingsActivity
    /** Whether the Vehicle page has its layout with the Tyres tab, where they are. */
    private val sided = page != null || prefs.simpleLayout(prefs.vehicleLayout)
    private val pictures = GaugePictures(a)
    private val narrow = Typeface.create("sans-serif-condensed", Typeface.NORMAL)
    private val stage = FrameLayout(a)
    private val box = k.column().apply {
        background = Rows.windowBackground(a); elevation = k.dp(24).toFloat()
        setPadding(k.dp(14), k.dp(10), k.dp(14), k.dp(10))
    }
    /** What is seen: the choices, with the gauge beside them in the settings. */
    private val window: View = if (!roomy) box else k.row().apply {
        background = box.background; elevation = box.elevation; box.background = null; box.elevation = 0f
        isBaselineAligned = false
        addView(stage, k.lp(simplePaneSize(a).first, -1, l = 20, t = 14, b = 14))
        addView(box, k.lp(0, -1, 1f))
    }
    private var live: SimpleDrivingPage? = null
    private val hostLifecycle = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_STOP -> live?.shown(false)
            Lifecycle.Event.ON_START -> if (parent != null) live?.shown(true)
            else -> Unit
        }
    }
    private val back = object : OnBackPressedCallback(true) { override fun handleOnBackPressed() = if (kept.one == null || kept.alone) close() else all() }

    private fun s(res: Int) = a.getString(res)
    private fun col(res: Int) = Themes.color(a, res)

    private fun open() {
        window.isClickable = true
        if (roomy) { setBackgroundColor(SCRIM); setOnClickListener { close() } }
        addView(window, LayoutParams(if (roomy) Rows.windowWidth(a, ROOMY_WIDTH) else k.dp(WIDTH), -1, Gravity.CENTER_HORIZONTAL).apply { topMargin = k.dp(8); bottomMargin = k.dp(8) })
        a.findViewById<ViewGroup>(android.R.id.content).addView(this, LayoutParams(-1, -1))
        (a as ComponentActivity).onBackPressedDispatcher.addCallback(a, back)
        (a as ComponentActivity).lifecycle.addObserver(hostLifecycle)
        page?.preview(true) { render() }
        refresh()
    }

    fun close() {
        if (parent == null) return
        kept = Kept()
        (a as ComponentActivity).lifecycle.removeObserver(hostLifecycle)
        live?.shown(false)
        back.remove()
        a.intent.removeExtra(EXTRA)
        page?.preview(false)
        (parent as ViewGroup).removeView(this)
        (a as? SettingsActivity)?.refreshSummaries()
    }

    override fun onDetachedFromWindow() {
        (a as ComponentActivity).lifecycle.removeObserver(hostLifecycle)
        live?.shown(false)
        super.onDetachedFromWindow()
    }

    /** The gauge beside the choices: the one just chosen, or the one whose colours are being chosen. */
    private fun live() {
        if (!roomy) return
        val shown = live ?: SimpleDrivingPage(a).also {
            live = it; it.demo = true; it.flicked = { render() }
            // On this window, which is a card itself, its card has the outline of the ones beside it
            it.card.background = outline(false, R.color.panel); it.card.elevation = 0f
            stage.addView(it, LayoutParams(-1, -1))
            if ((a as ComponentActivity).lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) it.shown(true)
        }
        shown.only = kept.one; shown.refreshOptions()
    }

    /** The small one is over the page's middle, whichever side the bar is on. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val middle = page?.middle ?: return
        val at = IntArray(2).also { middle.getLocationInWindow(it) }; val here = IntArray(2).also { getLocationInWindow(it) }
        val x = (at[0] - here[0] + (middle.width - box.measuredWidth) / 2).coerceIn(0, maxOf(0, width - box.measuredWidth))
        box.layout(x, box.top, x + box.measuredWidth, box.bottom)
    }

    // ── What each touch does ──

    /** [edit] seen at once and kept, with the way back. */
    private fun change(edit: GaugeSet.() -> Unit) {
        val was = set.all
        set.edit()
        if (set.all == was) return
        kept.undo.addLast(was)
        refresh()
    }

    private fun undo() {
        set.all = kept.undo.removeLastOrNull() ?: return
        refresh()
    }

    /** One more gauge is seen at once; the last one stays. */
    private fun tick(g: Gauge) = change {
        if (!on) on = true
        if (g !in gauges) { gauges += g; now = g } else if (gauges.size > 1) gauges -= g
    }

    /** Another theme than the one it is in for [g], and for it alone. */
    private fun random(g: Gauge) = change { look { with(g, (ColourTheme.entries - themeOf(g)).random()) } }

    /** The colours of [g] alone. */
    private fun one(g: Gauge) {
        kept.one = g
        // Seen on the page as well while they change, when it is one of those chosen
        if (set.on && g in set.gauges) set.now = g
        refresh()
    }

    /** The gauges are back. */
    private fun all() { kept.one = null; refresh() }

    /** The page and the popup as chosen. */
    private fun refresh() {
        page?.refreshGauges()
        render()
    }

    // ── What is on it ──

    private fun render() {
        live()
        box.removeAllViews()
        kept.one?.let { return themes(it) }
        head()
        val middle = k.column()
        // How to see them
        box.addView(k.text(s(if (sided) R.string.sg_where_tyres else R.string.sg_where_desc), 20f, R.color.text_sub).apply { typeface = narrow; maxLines = 1; gravity = Gravity.CENTER_VERTICAL; includeFontPadding = false }, k.lp(-1, k.dp(26), l = 6, t = 2))
        box.addView(middle, k.lp(-1, 0, 1f, t = 6))
        gauges(middle)
        line(54, 6, ColourTheme.entries.map { theme(it) })
    }

    private fun undoChip() = chip(s(R.string.sg_undo), false, enabled = kept.undo.isNotEmpty()) { undo() }

    private fun head() = box.addView(k.row().apply {
        addView(k.text(s(R.string.sg_gauges), 28f).apply { FitText.apply(this, 28f, 20f) }, k.lp(0, -2, 1f, l = 6, r = 8))
        addView(undoChip(), k.lp(k.dp(136), -1, r = 6))
        addView(switch(), k.lp(-2, -1))
        addView(Rows.closeButton(a) { close() }, k.lp(k.dp(58), k.dp(58), l = 6))
    }, k.lp(-1, k.dp(58)))

    /** On the Vehicle page or not: the same as on their line in the settings. */
    private fun switch() = FrameLayout(a).apply {
        val sw = SwitchView(a).apply { on = set.on }
        setPadding(k.dp(16), 0, k.dp(16), 0); Rows.touchable(this); contentDescription = s(R.string.sg_gauges)
        addView(sw, LayoutParams(sw.layoutParams.width, sw.layoutParams.height, Gravity.CENTER))
        setOnClickListener { change { on = !on } }
    }

    private fun gauges(into: LinearLayout) {
        val ticked = set.gauges
        // A row for each group, under its name
        val groups = Gauge.entries.groupBy { it.group }; val columns = groups.values.maxOf { it.size }
        for ((group, some) in groups) {
            into.addView(k.text(s(group.nameRes), 20f).apply { typeface = narrow; maxLines = 1; gravity = Gravity.CENTER_VERTICAL; includeFontPadding = false }, k.lp(-1, k.dp(26), l = 6, t = 2))
            into.addView(row(6, some.map { g -> card(g, g in ticked) }, columns), k.lp(-1, 0, 1f, t = 2))
        }
        into.addView(name(s(R.string.sg_hold)).apply { setTextColor(col(R.color.text_sub)) }, k.lp(-1, k.dp(26), t = 6))
    }

    private fun card(g: Gauge, on: Boolean): View = FrameLayout(a).apply {
        background = outline(on); isSelected = on; contentDescription = s(g.nameRes)
        addView(k.column().apply {
            setPadding(k.dp(3), k.dp(4), k.dp(3), k.dp(2))
            addView(picture(g, set.look, false), k.lp(-1, 0, 1f))
            addView(name(s(g.nameRes)), k.lp(-1, k.dp(26)))
        }, LayoutParams(-1, -1))
        if (on) addView(TextView(a).apply {
            text = "✓"; textSize = 20f; gravity = Gravity.CENTER; includeFontPadding = false; setTextColor(if (ColorUtils.calculateLuminance(Themes.select(a)) > 0.35) Color.BLACK else Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Themes.select(a)) }
        }, LayoutParams(k.dp(28), k.dp(28), Gravity.TOP or Gravity.END).apply { setMargins(0, k.dp(5), k.dp(5), 0) })
        touchable(this, hold = { one(g) }) { tick(g) }
    }

    private fun picture(g: Gauge, look: GaugeLook, large: Boolean) = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER; pictures.put(this, g, look, large) }

    /** A theme, shaded from the lit power's colour to the first accent; the first one, whose accent is white, to the regeneration's. */
    private fun theme(t: ColourTheme): View {
        val look = GaugeLook().with(t)
        return pill(s(t.nameRes), listOf(look.colourOf(GaugePart.NORMAL, Gauge.ARC), look.colourOf(if (t == ColourTheme.ORIGINAL) GaugePart.REGEN else GaugePart.NEEDLE_COLOUR, Gauge.ARC)), set.look.theme == t) { change { look { with(t) } } }
    }

    private fun GaugeSet.look(edit: GaugeLook.() -> GaugeLook) { look = look.edit() }

    /** [g] alone, as it is in each theme: the same as the others first, then one of its own; and the small graph under it, with the drive's peak or not. */
    private fun themes(g: Gauge) {
        box.addView(title(s(g.nameRes), chip(s(R.string.sr_random), false) { random(g) }, undoChip()) { if (kept.alone) close() else all() }, k.lp(-1, k.dp(58)))
        val its = set.look.of(g, GaugePart.THEME)
        (listOf<ColourTheme?>(null) + ColourTheme.entries).map { t -> look(g, t, its == t?.id) }.chunked(3)
            .forEachIndexed { i, some -> box.addView(row(10, some), k.lp(-1, 0, 1f, t = 10)) }
        val peak = set.look.peakOf(g)
        box.addView(k.row().apply {
            addView(k.text(s(R.string.sg_strip), 20f, R.color.text_sub).apply { typeface = narrow; maxLines = 1; gravity = Gravity.CENTER_VERTICAL; includeFontPadding = false }, k.lp(0, -1, 1f, l = 6))
            addView(chip(s(R.string.sg_peak_pin), peak) { change { look { withPeak(g, !peak) } } }.apply { typeface = narrow }, k.lp(k.dp(300), -1))
        }, k.lp(-1, k.dp(54), t = 10))
        val strip = set.look.stripOf(g)
        line(54, 6, g.strips.map { p -> chip(s(p.nameRes), p == strip) { change { look { with(g, p) } } }.apply { typeface = narrow } })
    }

    private fun look(g: Gauge, t: ColourTheme?, on: Boolean): View = k.column().apply {
        val name = s(t?.nameRes ?: R.string.sg_same)
        background = outline(on); isSelected = on; contentDescription = name
        setPadding(k.dp(8), k.dp(10), k.dp(8), k.dp(8))
        addView(picture(g, set.look.with(g, t), true), k.lp(-1, 0, 1f))
        addView(name(name), k.lp(-1, k.dp(30), t = 4))
        touchable(this) { change { look { with(g, t) } } }
    }

    private fun title(said: String, vararg beside: View, done: () -> Unit) = k.row().apply {
        addView(k.text(said, 24f).apply { FitText.apply(this, 24f, 20f) }, k.lp(0, -2, 1f, l = 6, r = 8))
        for (v in beside) addView(v, k.lp(k.dp(136), -1, r = 8))
        addView(chip(s(R.string.tu_done), false, click = done), k.lp(k.dp(136), -1))
    }

    // ── What they are made of ──

    private fun line(height: Int, gap: Int, cells: List<View>) = box.addView(row(gap, cells), k.lp(-1, k.dp(height), t = 6))

    private fun row(gap: Int, cells: List<View>, columns: Int = cells.size) = k.row().apply {
        isBaselineAligned = false
        repeat(columns) { x -> addView(cells.getOrNull(x) ?: android.widget.Space(a), k.lp(0, -1, 1f, l = if (x > 0) gap else 0)) }
    }

    private fun name(said: String) = k.text(said, 20f).apply { typeface = narrow; gravity = Gravity.CENTER; includeFontPadding = false; FitText.apply(this, 20f, 20f) }

    /** [colours] from one side to the other of it, and [label] on them. */
    private fun pill(label: String, colours: List<Int>, on: Boolean, click: () -> Unit): TextView = chip(label, on, click = click).apply {
        val (shades, ink) = inked(colours)
        typeface = narrow; FitText.apply(this, 22f, 20f); setTextColor(ink)
        background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, shades).apply {
            corners(a, k.dp(14).toFloat()); setStroke(k.dp(if (on) 5 else 1), col(if (on) R.color.text_value else R.color.panel_border))
        }
    }

    private fun outline(on: Boolean, fill: Int = if (on) R.color.panel_raised else R.color.button_idle) = GradientDrawable().apply {
        setColor(col(fill)); corners(a, k.dp(14).toFloat())
        // The outline says what is chosen, in every theme
        setStroke(k.dp(if (on) 3 else 1), if (on) Themes.select(a) else col(R.color.panel_border))
    }

    private fun touchable(v: View, hold: (() -> Unit)? = null, click: () -> Unit) {
        v.foreground = android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(col(R.color.button_pressed)), null, GradientDrawable().apply { corners(a, k.dp(14).toFloat()); setColor(Color.BLACK) })
        v.isClickable = true; v.isFocusable = true; v.setOnClickListener { click() }
        if (hold != null) v.setOnLongClickListener { hold(); true }
    }

    private fun chip(label: String, on: Boolean, enabled: Boolean = true, click: () -> Unit): TextView = TextView(a).apply {
        text = label; textSize = 22f; gravity = Gravity.CENTER; includeFontPadding = false
        setPadding(k.dp(8), 0, k.dp(8), 0)
        setTextColor(col(if (enabled) R.color.text_value else R.color.text_disabled))
        background = outline(on)
        FitText.apply(this, 22f, 20f)
        isSelected = on; isEnabled = enabled
        if (enabled) touchable(this, click = click)
    }

    companion object {
        private const val WIDTH = 700
        private const val ROOMY_WIDTH = 1760
        private const val SCRIM = 0x99000000.toInt()
        private const val EXTRA = "gauges"

        private var kept = Kept()

        /** The popup on [a], if it is open. */
        fun on(a: Activity): GaugePopup? = a.findViewById<ViewGroup>(android.R.id.content)?.let { c -> (0 until c.childCount).firstNotNullOfOrNull { c.getChildAt(it) as? GaugePopup } }

        /** Opened over the settings. */
        fun open(a: SettingsActivity) { if (on(a) == null) { kept = Kept(); show(a) } }

        private fun show(a: Activity) { a.intent.putExtra(EXTRA, true); attach(a) }

        private fun simpleVehicle(a: Activity): app.mg4dash.pages.SimpleVehicle? = when (a) {
            is VehicleActivity -> a.simpleView
            is app.mg4dash.MainActivity -> a.simpleVehicle
            else -> null
        }

        /** The colours of [gauge], held: alone when it is on the page. */
        fun colours(a: Activity, gauge: Gauge) {
            if (on(a) == null) { if (simpleVehicle(a) == null) return; kept = Kept().apply { alone = true; one = gauge }; show(a) }
            on(a)?.one(gauge)
        }

        /**
         * [colours] as a shade from one side to the other, each lighter or darker as reading a word on them needs, and the black or
         * white it is written in.
         */
        internal fun inked(colours: List<Int>): Pair<IntArray, Int> {
            val all = if (colours.size < 2) listOf(colours[0], colours[0]) else (0..STEPS).map { i ->
                val at = i * (colours.size - 1f) / STEPS; val from = at.toInt().coerceAtMost(colours.size - 2)
                ColorUtils.blendARGB(colours[from], colours[from + 1], at - from)
            }
            fun read(ink: Int, on: Int) = ColorUtils.calculateContrast(ink, on or Color.BLACK)
            val ink = if (all.minOf { read(Color.BLACK, it) } >= all.minOf { read(Color.WHITE, it) }) Color.BLACK else Color.WHITE
            return all.map { c ->
                var shade = c
                while (read(ink, shade) < 4.5) shade = ColorUtils.blendARGB(shade, if (ink == Color.BLACK) Color.WHITE else Color.BLACK, 0.06f)
                shade
            }.toIntArray() to ink
        }
        private const val STEPS = 8

        /** The screen is built, or built again: the popup asked for, or that was there. */
        fun attach(a: Activity) { if (a.intent.hasExtra(EXTRA) && on(a) == null) GaugePopup(a).open() }

        /** For their line in the settings: which ones, or that they are off. */
        fun summary(a: Activity): String = GaugeSet(Prefs(a)).let { set -> if (set.on) set.gauges.joinToString(", ") { a.getString(it.nameRes) } else a.getString(R.string.st_off) }
    }
}

/** Small pictures of the gauges, drawn once each by the gauges themselves, one after the other so that the screen stays quick. */
internal class GaugePictures(private val a: Activity) {
    private data class Key(val gauge: Gauge, val theme: ResolvedTheme, val large: Boolean)

    /** The last ones; those of colours tried and left go first. */
    private val made = object : LinkedHashMap<Key, Bitmap>(32, 0.75f, true) { override fun removeEldestEntry(eldest: Map.Entry<Key, Bitmap>) = size > MOST }
    internal val cachedCount: Int get() = made.size
    private val pane = simplePaneSize(a)
    private val dial = DriftPowerGaugeView(a)
    private val simple = SimpleGaugeView(a)

    fun put(into: ImageView, gauge: Gauge, look: GaugeLook, large: Boolean) {
        val key = Key(gauge, look.theme(gauge, CarBridge.state.value.driveMode), large)
        into.tag = key
        made[key]?.let { into.setImageBitmap(it); return }
        a.window.decorView.post { if (into.tag == key) into.setImageBitmap(made.getOrPut(key) { draw(key) }) }
    }

    private fun draw(key: Key): Bitmap {
        val snap = GaugeSnapshot.demo(a, SAMPLE_MS).let { it.copy(powerKw = KW, consPer100 = PER_100, energy = it.energy.copy(nowPer100 = PER_100)) }
        val v: View = if (key.gauge.dial) dial else simple
        val (w, h) = pane
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)); v.layout(0, 0, w, h)
        if (key.gauge.dial) {
            dial.powerScale = snap.scale
            dial.stillTheme(key.theme); dial.energy = snap.energy
            dial.stillAt(DriftGaugeTelemetry(kw = KW, amps = AMPS, consPer100 = PER_100))
        } else { simple.kind = key.gauge.kind; simple.theme = key.theme; simple.snapshot = snap }
        val scale = (if (key.large) LARGE_PX else PX) * a.resources.displayMetrics.density / maxOf(w, h)
        return Bitmap.createBitmap((w * scale).toInt(), (h * scale).toInt(), Bitmap.Config.ARGB_8888).also { b -> v.draw(Canvas(b).apply { scale(scale, scale) }) }
    }

    companion object {
        private const val PX = 180f
        private const val LARGE_PX = 300f
        internal const val MOST = 24
        private const val KW = 64f
        private const val AMPS = 165f
        private const val PER_100 = 16.2f
        private const val SAMPLE_MS = 4_000L
    }
}
