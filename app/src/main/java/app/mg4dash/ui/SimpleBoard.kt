package app.mg4dash.ui

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.showroom.MiniSwitch
import app.mg4dash.weather.WeatherRepo
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The same dimensions and driver side as SimpleHome. Only the two outside panes change pages. */
internal class SimpleBoard(private val host: PageHost) {
    constructor(a: PageActivity) : this(a as PageHost)

    private val a: AppCompatActivity = host.activity
    private val kit = Kit(a)
    private val right = Dock.rightSide(a)
    val driver = Pane()
    val other = Pane()
    val middle = kit.panel()
    private val header = SimpleHeader(a)

    inner class Pane {
        private val content = FrameLayout(a)
        private val tabs = kit.row().apply { isBaselineAligned = false }
        private val swipe = SwipeBox(a, vertical = false) { select(index + it) }.apply {
            addView(content, FrameLayout.LayoutParams(-1, -1))
        }
        private val lazyBuilders = mutableMapOf<Int, () -> View>()
        private var prebuildScheduled = false
        val view = kit.column()
        var index = 0
            private set
        var changed: (Int) -> Unit = {}

        private fun addTab(n: Int, icon: Int, title: Int) {
            val tab = kit.column().apply {
                gravity = Gravity.CENTER
                isFocusable = true
                contentDescription = a.getString(title)
                addView(ImageView(a).apply { setImageResource(icon) }, kit.lp(kit.dp(36), kit.dp(36)))
                addView(label(title, 28f).apply { gravity = Gravity.CENTER }, kit.lp(-1, kit.dp(36), l = 6, r = 6, t = 4))
                setOnClickListener { select(n) }
            }
            val card = FrameLayout(a).apply {
                setBackgroundResource(R.drawable.bg_panel)
                elevation = kit.dp(6).toFloat()
                addView(tab, FrameLayout.LayoutParams(-1, -1))
            }
            tabs.addView(card, kit.lp(0, -1, 1f, l = if (n == 0) 0 else SimpleHome.GAP))
            paint(n)
        }

        fun add(icon: Int, title: Int, child: View) {
            val n = content.childCount
            content.addView(child, FrameLayout.LayoutParams(-1, -1))
            child.visibility = if (n == 0) View.VISIBLE else View.GONE
            addTab(n, icon, title)
        }

        /** Adds a tab built immediately if it is the first, or lazily / staggered on idle when hidden. */
        fun addLazy(icon: Int, title: Int, build: () -> View) {
            val n = content.childCount
            if (n == 0) {
                add(icon, title, build())
                return
            }
            val placeholder = View(a).apply { visibility = View.GONE }
            content.addView(placeholder, FrameLayout.LayoutParams(-1, -1))
            lazyBuilders[n] = build
            addTab(n, icon, title)
        }

        private fun ensureBuilt(n: Int) {
            val builder = lazyBuilders.remove(n) ?: return
            val built = builder()
            built.visibility = if (n == index) View.VISIBLE else View.GONE
            content.removeViewAt(n)
            content.addView(built, n, FrameLayout.LayoutParams(-1, -1))
            host.textFloor?.let { MinText.apply(built, it) }
            FadeOutline.applyToSubtree(built)
        }

        internal fun schedulePrebuild() {
            if (prebuildScheduled || lazyBuilders.isEmpty()) return
            if (!host.pageLifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
            prebuildScheduled = true
            view.post {
                prebuildScheduled = false
                if (!host.pageLifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@post
                val next = lazyBuilders.keys.minOrNull() ?: return@post
                ensureBuilt(next)
                schedulePrebuild()
            }
        }

        private fun tab(n: Int) = (tabs.getChildAt(n) as FrameLayout).getChildAt(0) as LinearLayout

        /** Tab [n] under another name, for what it shows now. */
        fun name(n: Int, icon: Int, title: Int) {
            val tab = tab(n); val said = a.getString(title)
            if (tab.contentDescription == said) return
            tab.contentDescription = said
            (tab.getChildAt(0) as ImageView).setImageResource(icon)
            (tab.getChildAt(1) as TextView).text = said
            paint(n)
        }

        private fun paint(n: Int) {
            val tab = tab(n)
            simpleTab(tab, tab.getChildAt(0) as ImageView, tab.getChildAt(1) as TextView, n == index)
        }

        fun select(n: Int, animated: Boolean = true) {
            if (n !in 0 until content.childCount || n == index) return
            ensureBuilt(n)
            val previous = index
            index = n
            content.getChildAt(previous).apply { animate().cancel(); visibility = View.GONE }
            paint(previous); paint(n)
            content.getChildAt(n).apply {
                visibility = View.VISIBLE
                translationX = 0f; alpha = 1f
                if (animated) {
                    translationX = kit.dp(if (n > previous) 60 else -60).toFloat()
                    alpha = 0f
                    animate().translationX(0f).alpha(1f).setDuration(180).start()
                }
            }
            changed(n)
        }

        fun finish() {
            view.addView(swipe, kit.lp(-1, 0, 1f))
            if (tabs.childCount > 1) view.addView(tabs, kit.lp(-1, kit.dp(SimpleHome.BAR), t = SimpleHome.GAP))
            else swipe.active = { false }
        }
    }

    fun mount(body: LinearLayout) {
        driver.finish(); other.finish()
        val center = kit.column()
        center.addView(middle, kit.lp(-1, 0, 1f))
        center.addView(header.view, kit.lp(-1, kit.dp(SimpleHome.BAR), t = SimpleHome.GAP))
        val panes = listOf(driver.view, center, other.view)
        (if (right) panes.reversed() else panes).forEachIndexed { i, v ->
            body.addView(v, kit.lp(0, -1, 1f, l = if (i == 0) 0 else SimpleHome.GAP))
        }
        host.pageLifecycle.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_RESUME) {
                driver.schedulePrebuild()
                other.schedulePrebuild()
            }
        })
        driver.schedulePrebuild()
        other.schedulePrebuild()
        host.pageLifecycle.lifecycleScope.launch {
            host.pageLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                WeatherRepo.shown.combine(CarBridge.state.map { it.outsideTemp }.distinctUntilChanged()) { w, _ ->
                    header.render(w, CarBridge.state.value)
                }.collect {}
            }
        }
    }

    fun label(res: Int, size: Float = 30f, color: Int = R.color.text_value, lines: Int = 1) =
        kit.text(if (res == 0) "" else a.getString(res), size, color).apply {
            gravity = Gravity.CENTER_VERTICAL
            typeface = app.mg4dash.ui.Fonts.medium
            Soft.words(this)
            FitText.apply(this, size, 20f, lines)
        }

    fun icon(res: Int, color: Int = R.color.accent_action) = ImageView(a).apply {
        setImageResource(res); setColorFilter(kit.color(color))
    }

    fun heading(title: Int, icon: Int, end: View? = null, passenger: Boolean = false) = kit.row().apply {
        if (passenger && this@SimpleBoard.right && Dock.fogShown(a)) setPadding(kit.dp(Kit.fogSafeDp(a) - 16), 0, 0, 0)
        addView(icon(icon), kit.lp(kit.dp(39), kit.dp(39)))
        addView(label(title, 35f), kit.lp(0, -1, 1f, l = 14, r = 6))
        if (end != null) addView(end)
    }

    fun panel(title: Int, icon: Int, passenger: Boolean = false, end: View? = null) =
        kit.panel().apply { addView(heading(title, icon, end, passenger), kit.lp(-1, kit.dp(66), b = 10)) }

    fun button(res: Int, heat: Boolean = false, click: () -> Unit) =
        kit.toggleTile(if (res == 0) "" else a.getString(res), heat, click).apply {
            titleSpacing = 0f
            setPadding(kit.dp(10), 0, kit.dp(10), 0)
            FitText.apply(this, 30f, 20f, lines = 2, wrapBelow = 24f)
        }

    /** Equal-width choices with a common font size. The vehicle's state, never a click, selects a value. */
    fun options(parent: LinearLayout, names: List<String>, weight: Float = 1f, pick: (Int) -> Unit): (Int?) -> Unit {
        val row = kit.row().apply { isBaselineAligned = false }
        val keys = names.mapIndexed { i, name ->
            button(0) { pick(i) }.apply {
                text = name
                setPadding(kit.dp(5), 0, kit.dp(5), 0)
                row.addView(this, kit.lp(0, -1, 1f, l = if (i == 0) 0 else 9))
            }
        }
        FitText.together(keys)
        parent.addView(row, kit.lp(-1, 0, weight, t = 10))
        return { selected -> keys.forEachIndexed { i, key -> key.isSelected = i == selected } }
    }

    inner class Line(title: Int, image: Int = 0, toggle: Boolean = false, click: (() -> Unit)? = null) {
        val view = kit.row().apply {
            setBackgroundResource(R.drawable.bg_button)
            setPadding(kit.dp(18), 0, kit.dp(18), 0)
            if (click != null) { isFocusable = true; setOnClickListener { click() } }
        }
        val name = label(title, 30f, lines = 2)
        val value = label(0, 29f, R.color.text_value, 2).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        val switch = if (toggle) MiniSwitch(a, Soft.lit(a, Themes.select(a)), kit.color(R.color.text_title)) else null
        init {
            if (image != 0) view.addView(icon(image), kit.lp(kit.dp(38), kit.dp(38), r = 14))
            view.addView(name, kit.lp(0, -1, 1f))
            if (switch != null) view.addView(switch, kit.lp(kit.dp(78), kit.dp(44), l = 12))
            else {
                if (title == 0) name.visibility = View.GONE
                view.addView(value, kit.lp(0, -1, 1f, l = if (title == 0) 0 else 8))
                if (click != null) view.addView(icon(R.drawable.ic_chevron_down, R.color.text_sub), kit.lp(kit.dp(30), kit.dp(30), l = 8))
            }
        }
        fun enabled(on: Boolean) { view.isEnabled = on; view.alpha = if (on) 1f else .5f }
    }
}

/** The width and height (px) of an outside pane of a Simple page, its tabs left out. The bar there is always the wide one, 4 dp of it over the margin. */
internal fun simplePaneSize(a: android.app.Activity): Pair<Int, Int> {
    val kit = Kit(a); val screen = a.resources.displayMetrics
    return (screen.widthPixels - kit.dp(16 + 12 - 4) - kit.dp(Dock.WIDE_BAR_DP) - 3 * kit.dp(SimpleHome.GAP)) / 3 to screen.heightPixels - kit.dp(12 + 12) - kit.dp(SimpleHome.BAR) - kit.dp(SimpleHome.GAP)
}

/** The colour behind what is on a pane: the panels' own is a little see-through. */
internal fun simplePaneColour(c: android.content.Context): Int =
    ColorUtils.compositeColors(Themes.color(c, R.color.panel), Themes.color(c, R.color.bg_bottom) or (0xFF shl 24))

/** Tab selection shared with the home pane, over the panel outline chosen in Settings. */
internal fun simpleTab(view: View, icon: ImageView, text: TextView, on: Boolean) {
    val c = view.context
    val kit = Kit(c)
    view.isSelected = on
    view.background = if (!on) null else GradientDrawable().apply {
        cornerRadius = FadeOutline.radiusDp(c) * c.resources.displayMetrics.density
        setColor(kit.color(R.color.lit))
        edge(c, kit.dp(2), Themes.select(c))
    }
    val color = if (on) Soft.onLit(c, Themes.select(c)) else kit.color(R.color.text_value)
    icon.setColorFilter(color); text.setTextColor(color)
}
