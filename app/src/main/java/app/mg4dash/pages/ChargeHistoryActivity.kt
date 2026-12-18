package app.mg4dash.pages

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargeSession
import app.mg4dash.ui.Ask
import app.mg4dash.ui.ChargeCard
import app.mg4dash.ui.ChargeChart
import app.mg4dash.ui.ChargeText
import app.mg4dash.ui.PageActivity
import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.Windows
import app.mg4dash.ui.caps
import app.mg4dash.ui.titleSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

/**
 * The charge history (design D4 chosen by the owner, 01/12/2026): the sessions as large cards side by side, the newest in
 * front, moved with the arrows or by sliding them with a finger; rename, delete one, delete all; filtered by kind. The
 * calendar button switches to the month view (design C4): the days with their charges, and the list of the day or month.
 * A touch on a session opens it on the live charge page, with its whole curve and figures.
 */
class ChargeHistoryActivity : PageActivity() {
    override val enlargedWhenBig: Boolean get() = false
    override val scrollsWhenBig = false
    override val pageTitle get() = getString(R.string.chg_history_title)
    override val page = app.mg4dash.ui.Dock.Page.ENERGY

    private enum class Filter(val label: Int, val kind: ChargeKind?) {
        ALL(R.string.chg_f_all, null), FAST(R.string.chg_f_fast, ChargeKind.DC), SLOW(R.string.chg_f_slow, ChargeKind.AC), V2L(R.string.chg_f_v2l, ChargeKind.V2L)
    }

    private var filter = Filter.ALL
    private var calendar = false
    private var all: List<ChargeSession> = emptyList()
    private val list: List<ChargeSession> get() = all.filter { filter.kind == null || it.kind == filter.kind }
    private lateinit var monthLine: TextView
    private lateinit var setFilter: (Int?) -> Unit
    private lateinit var calButton: ImageView
    private lateinit var deck: Deck
    private lateinit var deckBox: LinearLayout
    private lateinit var counter: TextView
    private lateinit var calBox: LinearLayout
    private lateinit var grid: LinearLayout
    private lateinit var monthTitle: TextView
    private lateinit var monthSum: TextView
    private lateinit var dayList: LinearLayout
    private lateinit var empty: TextView
    /** The month shown in the calendar (its first day), and the day picked in it (or none: the whole month). */
    private var month = monthStart(System.currentTimeMillis())
    private var day: Long? = null
    /** Curves loaded for the cards, by session. */
    private val curves = HashMap<Long, ChargeSession>()

    private fun monthStart(at: Long): Long = Calendar.getInstance().apply {
        timeInMillis = at; set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun dayStart(at: Long): Long = Calendar.getInstance().apply {
        timeInMillis = at; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun button(label: String?, icon: Int?, color: Int = R.color.text_value, onClick: () -> Unit): View {
        val v = kit.row().apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { setColor(Soft.idleOnPage(this@ChargeHistoryActivity)); corners(this@ChargeHistoryActivity, kit.dp(14).toFloat()); edge(this@ChargeHistoryActivity, 1, kit.color(R.color.panel_border)) }
            setPadding(kit.dp(18), 0, kit.dp(18), 0)
            setOnClickListener { onClick() }
        }
        icon?.let { v.addView(ImageView(this).apply { setImageResource(it); setColorFilter(kit.color(color)) }, kit.lp(kit.dp(24), kit.dp(24))) }
        label?.let { v.addView(kit.text(it, 17f, color).apply { titleSpacing = .06f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }, kit.lp(-2, -2, l = if (icon != null) 10 else 0)) }
        return v
    }

    override fun buildBody() {
        monthLine = kit.text("", 17f, R.color.text_sub).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
        header.addView(monthLine, 2, kit.lp(0, -2, 1.4f, l = 12))
        val (fRow, fSet) = kit.segmented(Filter.entries.map { getString(it.label) }) { i -> filter = Filter.entries[i]; setFilter(i); refresh(keep = false) }
        setFilter = fSet
        fSet(0)
        // As wide as their words, on one line (the row is not shared out in the header)
        for (i in 0 until fRow.childCount) (fRow.getChildAt(i) as TextView).apply {
            isSingleLine = true; textSize = 16f; setPadding(kit.dp(18), 0, kit.dp(18), 0); Soft.onPage(this)
            layoutParams = (layoutParams as LinearLayout.LayoutParams).apply { width = -2; weight = 0f }
        }
        header.addView(fRow, kit.lp(-2, kit.dp(52), l = 10))
        calButton = ImageView(this).apply {
            setImageResource(R.drawable.ic_calendar); setColorFilter(kit.color(R.color.text_value)); scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply { setColor(Soft.idleOnPage(this@ChargeHistoryActivity)); corners(this@ChargeHistoryActivity, kit.dp(14).toFloat()); edge(this@ChargeHistoryActivity, 1, kit.color(R.color.panel_border)) }
            setOnClickListener { calendar = !calendar; refresh(keep = true) }
            contentDescription = getString(R.string.chg_calendar)
        }
        header.addView(calButton, kit.lp(kit.dp(64), kit.dp(52), l = 10))
        header.addView(button(getString(R.string.chg_delete_all), R.drawable.ic_trash, R.color.accent_danger) { deleteAll() }, kit.lp(-2, kit.dp(52), l = 10))

        val stack = FrameLayout(this)
        // ── The cards (D4) ──
        deckBox = kit.column()
        deck = Deck()
        deckBox.addView(deck, kit.lp(-1, 0, 1f))
        val bar = kit.row().apply { gravity = Gravity.CENTER }
        bar.addView(button("‹", null) { deck.go(-1) }, kit.lp(kit.dp(64), kit.dp(56)))
        bar.addView(button(getString(R.string.chg_rename), R.drawable.ic_edit) { deck.current()?.let { rename(it) } }, kit.lp(kit.dp(200), kit.dp(56), l = 14))
        bar.addView(button(getString(R.string.chg_delete), R.drawable.ic_trash, R.color.accent_danger) { deck.current()?.let { delete(it) } }, kit.lp(kit.dp(200), kit.dp(56), l = 14))
        bar.addView(button("›", null) { deck.go(1) }, kit.lp(kit.dp(64), kit.dp(56), l = 14))
        counter = kit.text("", 16f, R.color.text_sub)
        bar.addView(counter, kit.lp(kit.dp(90), -2, l = 16))
        deckBox.addView(bar, kit.lp(-1, -2, t = 10))
        stack.addView(deckBox, FrameLayout.LayoutParams(-1, -1))

        // ── The month (C4) ──
        calBox = kit.row().apply { isBaselineAligned = false; visibility = View.GONE }
        val left = kit.panel()
        val mHead = kit.row()
        mHead.addView(kit.text("‹", 30f).apply { setPadding(kit.dp(10), 0, kit.dp(14), 0); setOnClickListener { shiftMonth(-1) } })
        monthTitle = kit.text("", 26f)
        mHead.addView(monthTitle)
        mHead.addView(kit.text("›", 30f).apply { setPadding(kit.dp(14), 0, kit.dp(10), 0); setOnClickListener { shiftMonth(1) } })
        left.addView(mHead)
        monthSum = kit.text("", 15f, R.color.text_sub).apply { maxLines = 2 }
        left.addView(monthSum, kit.lp(-1, -2, t = 2))
        grid = kit.column()
        left.addView(grid, kit.lp(-1, 0, 1f, t = 8))
        left.addView(kit.text(getString(R.string.chg_cal_legend), 13f, R.color.text_title), kit.lp(-1, -2, t = 6))
        calBox.addView(left, kit.lp(kit.dp(520), -1))
        dayList = kit.column()
        val scroll = android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = true; addView(dayList) }
        calBox.addView(scroll, kit.lp(0, -1, 1f, l = 14))
        stack.addView(calBox, FrameLayout.LayoutParams(-1, -1))

        empty = kit.text(getString(R.string.chg_none_yet), 22f, R.color.text_sub).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        stack.addView(empty, FrameLayout.LayoutParams(-1, -1))
        body.addView(stack, kit.lp(-1, -1))

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ChargeLog.history.collect { h -> all = h; refresh(keep = true) }
            }
        }
    }

    override fun render(s: VehicleState) {}

    private fun refresh(keep: Boolean) {
        val l = list
        empty.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
        deckBox.visibility = if (!calendar && all.isNotEmpty()) View.VISIBLE else View.GONE
        calBox.visibility = if (calendar && all.isNotEmpty()) View.VISIBLE else View.GONE
        calButton.setImageResource(if (calendar) R.drawable.ic_cards_view else R.drawable.ic_calendar)
        // The month of the session in front (or of the newest)
        val ref = deck.current()?.start ?: l.firstOrNull()?.start ?: System.currentTimeMillis()
        val ms = monthStart(ref)
        // The calendar opens on the month of the card in front
        if (!calendar) month = ms
        val inMonth = all.filter { monthStart(it.start) == ms }
        monthLine.text = if (inMonth.isEmpty()) "" else ChargeText.monthLine(this, ChargeText.monthName(ms), inMonth)
        deck.set(l, keep)
        if (calendar) paintMonth()
    }

    // ── Actions ──

    private fun rename(s: ChargeSession) {
        Ask.show(this, getString(R.string.chg_rename_title), ChargeLog.placeTitle(s) ?: "", secret = false) { v -> ChargeLog.rename(this, s.id, v) }
    }

    private fun delete(s: ChargeSession) {
        Windows.confirm(this, getString(R.string.chg_delete_title), ChargeText.title(this, s) + "\n" + ChargeText.dateLine(this, s), getString(R.string.chg_delete)) {
            ChargeLog.delete(this, s.id)
        }
    }

    /** Everything, after two confirmations. */
    private fun deleteAll() {
        if (all.isEmpty()) return
        Windows.confirm(this, getString(R.string.chg_delete_all_title), getString(R.string.chg_delete_all_msg, all.size), getString(R.string.chg_delete_all)) {
            Windows.confirm(this, getString(R.string.chg_delete_all_sure), null, getString(R.string.chg_delete_all)) { ChargeLog.deleteAll(this) }
        }
    }

    private fun open(s: ChargeSession) = ChargeCard.open(this, s.id)

    // ── The calendar (C4) ──

    private fun shiftMonth(d: Int) {
        month = Calendar.getInstance().apply { timeInMillis = month; add(Calendar.MONTH, d) }.timeInMillis
        day = null
        paintMonth()
    }

    private fun paintMonth() {
        monthTitle.text = ChargeText.monthName(month)
        val next = Calendar.getInstance().apply { timeInMillis = month; add(Calendar.MONTH, 1) }.timeInMillis
        val inMonth = list.filter { it.start in month until next }
        monthSum.text = if (inMonth.isEmpty()) getString(R.string.chg_none_month) else ChargeText.monthLine(this, ChargeText.monthName(month), inMonth).substringAfter(": ").substringAfter(" : ")
        grid.removeAllViews()
        val cal = Calendar.getInstance().apply { timeInMillis = month }
        // Monday first (Europe), unless the language names a country that starts the week on another day
        val first = if (java.util.Locale.getDefault().country.isEmpty()) Calendar.MONDAY else cal.firstDayOfWeek
        val heads = kit.row()
        val names = java.text.DateFormatSymbols.getInstance().shortWeekdays
        for (k in 0 until 7) heads.addView(kit.text(names[(first - 1 + k) % 7 + 1].trimEnd('.'), 13f, R.color.text_title).apply { gravity = Gravity.CENTER }, kit.lp(0, -2, 1f))
        grid.addView(heads, kit.lp(-1, -2))
        val offset = (cal.get(Calendar.DAY_OF_WEEK) - first + 7) % 7
        val days = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
        val maxKwh = inMonth.maxOfOrNull { it.kwh }?.coerceAtLeast(1f) ?: 1f
        var n = 1 - offset
        while (n <= days) {
            val row = kit.row()
            for (k in 0 until 7) {
                val dayN = n
                val cell = FrameLayout(this)
                if (dayN in 1..days) {
                    val at = Calendar.getInstance().apply { timeInMillis = month; set(Calendar.DAY_OF_MONTH, dayN) }.timeInMillis
                    val ses = inMonth.filter { dayStart(it.start) == at }
                    val picked = day == at
                    cell.background = GradientDrawable().apply {
                        corners(this@ChargeHistoryActivity, kit.dp(8).toFloat(), 16); setColor(kit.color(R.color.button_idle).let { if (picked) Soft.lit(this@ChargeHistoryActivity, it) else it })
                        if (picked) edge(this@ChargeHistoryActivity, kit.dp(2), app.mg4dash.ui.Themes.select(this@ChargeHistoryActivity))
                    }
                    cell.addView(kit.text("$dayN", 14f, R.color.text_sub), FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { leftMargin = kit.dp(6); topMargin = kit.dp(3) })
                    val dots = kit.row().apply { gravity = Gravity.CENTER }
                    ses.take(3).forEach { s ->
                        val sz = kit.dp((8 + 12 * (s.kwh / maxKwh)).toInt())
                        dots.addView(View(this).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ChargeChart.color(this@ChargeHistoryActivity, s.kind)) } },
                            kit.lp(sz, sz, l = 2, r = 2))
                    }
                    cell.addView(dots, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = kit.dp(6) })
                    if (picked) Soft.ink(cell)
                    cell.setOnClickListener { day = if (picked) null else at; paintMonth() }
                }
                row.addView(cell, kit.lp(0, -1, 1f, l = 3, r = 3))
                n++
            }
            grid.addView(row, kit.lp(-1, 0, 1f, t = 6))
        }
        // The list: the day picked, or the whole month
        dayList.removeAllViews()
        val shown = day?.let { d -> inMonth.filter { dayStart(it.start) == d } } ?: inMonth
        if (shown.isEmpty()) dayList.addView(kit.text(getString(R.string.chg_none_month), 18f, R.color.text_sub), kit.lp(-1, -2, t = 20))
        shown.forEach { s -> dayList.addView(row(s), kit.lp(-1, kit.dp(108), b = 10)) }
    }

    /** A session's line in the month's list: date, kind and name, its figures, its curve, rename and delete. */
    private fun row(s: ChargeSession): View {
        val r = kit.row().apply {
            background = GradientDrawable().apply { setColor(kit.color(R.color.panel)); corners(this@ChargeHistoryActivity, kit.dp(16).toFloat()); edge(this@ChargeHistoryActivity, 1, kit.color(R.color.panel_border)) }
            setPadding(kit.dp(16), kit.dp(10), kit.dp(12), kit.dp(10))
            setOnClickListener { open(s) }
        }
        val text = kit.column()
        text.addView(kit.text(ChargeText.dateLine(this, s), 14f, R.color.text_title))
        val t = kit.row()
        t.addView(badge(s.kind))
        t.addView(kit.text(ChargeText.kind(this, s.kind) + " · " + ChargeText.title(this, s), 19f).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }, kit.lp(0, -2, 1f, l = 8))
        text.addView(t, kit.lp(-1, -2, t = 4))
        text.addView(kit.text(figures(s), 17f, R.color.text_sub).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }, kit.lp(-1, -2, t = 4))
        r.addView(text, kit.lp(0, -2, 1f))
        val ch = ChargeChart(this, mini = true).apply { whole = true }
        curve(s) { ch.session = it }
        r.addView(ch, kit.lp(kit.dp(200), -1, l = 12))
        val acts = kit.column()
        acts.addView(icon(R.drawable.ic_edit, R.color.text_sub) { rename(s) }, kit.lp(kit.dp(44), kit.dp(40)))
        acts.addView(icon(R.drawable.ic_trash, R.color.accent_danger) { delete(s) }, kit.lp(kit.dp(44), kit.dp(40), t = 4))
        r.addView(acts, kit.lp(-2, -2, l = 10))
        return r
    }

    private fun icon(res: Int, color: Int, onClick: () -> Unit) = ImageView(this).apply {
        setImageResource(res); setColorFilter(kit.color(color)); scaleType = ImageView.ScaleType.CENTER; setOnClickListener { onClick() }
    }

    private fun badge(k: ChargeKind) = kit.text(ChargeText.badge(k), 13f).apply {
        val c = ChargeChart.color(this@ChargeHistoryActivity, k)
        setTextColor(c); typeface = android.graphics.Typeface.DEFAULT_BOLD; titleSpacing = .08f
        setPadding(kit.dp(7), kit.dp(2), kit.dp(7), kit.dp(2))
        background = GradientDrawable().apply { cornerRadius = kit.dp(8).toFloat(); setColor((c and 0x00FFFFFF) or (0x22 shl 24)); edge(this@ChargeHistoryActivity, 1, (c and 0x00FFFFFF) or (0x66 shl 24)) }
    }

    /** "9 → 80 % · 43.8 kWh · 10 → 80 % in 26 min · 17.08 €". */
    private fun figures(s: ChargeSession) = listOfNotNull(
        ChargeText.socRange(s),
        ChargeText.kwhSigned(s),
        s.tenToEighty?.let { getString(R.string.chg_10_80_in, ChargeText.minutes(this, Math.round(it).toLong())) },
        ChargeText.cost(this, s).takeIf { s.kind != ChargeKind.V2L },
    ).joinToString(" · ")

    /** [s]'s curve, loaded once off the main thread. */
    private fun curve(s: ChargeSession, done: (ChargeSession) -> Unit) {
        curves[s.id]?.let { done(it); return }
        lifecycleScope.launch {
            val full = withContext(Dispatchers.IO) { ChargeLog.load(this@ChargeHistoryActivity, s.id) } ?: return@launch
            if (curves.size > 60) curves.clear()
            curves[s.id] = full
            done(full)
        }
    }

    // ── The cards (D4) ──

    /**
     * The sessions as cards in a row, the one in front large and lit, the others smaller and dimmer on both sides; the
     * row follows a finger and settles on the nearest card. Only the cards near the front are built.
     */
    @SuppressLint("ViewConstructor")
    private inner class Deck : FrameLayout(this@ChargeHistoryActivity) {
        private var items: List<ChargeSession> = emptyList()
        /** Index in front, fractional while sliding. */
        private var pos = 0f
        private val views = HashMap<Long, View>()
        private var downX = 0f
        private var downPos = 0f
        private var dragging = false
        private var anim: android.animation.ValueAnimator? = null

        init { clipChildren = false }

        fun current(): ChargeSession? = items.getOrNull(Math.round(pos).coerceIn(0, (items.size - 1).coerceAtLeast(0)))

        fun set(l: List<ChargeSession>, keep: Boolean) {
            val id = if (keep) current()?.id else null
            items = l
            pos = (id?.let { i -> l.indexOfFirst { it.id == i } }?.takeIf { it >= 0 } ?: if (keep) Math.round(pos).coerceAtMost((l.size - 1).coerceAtLeast(0)) else 0).toFloat()
            views.values.forEach { removeView(it) }
            views.clear()
            place()
        }

        fun go(d: Int) = slideTo((Math.round(pos) + d).coerceIn(0, (items.size - 1).coerceAtLeast(0)).toFloat())

        private fun slideTo(target: Float) {
            anim?.cancel()
            anim = android.animation.ValueAnimator.ofFloat(pos, target).apply {
                duration = 260; interpolator = android.view.animation.DecelerateInterpolator()
                addUpdateListener { pos = it.animatedValue as Float; place() }
                addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { refreshMonthLine() } })
                start()
            }
        }

        private fun refreshMonthLine() {
            val s = current() ?: return
            val ms = monthStart(s.start)
            month = ms
            val inMonth = all.filter { monthStart(it.start) == ms }
            monthLine.text = ChargeText.monthLine(this@ChargeHistoryActivity, ChargeText.monthName(ms), inMonth)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); if (changed) post { place() } }

        /** The cards near the front, placed, sized and dimmed by their distance to it. */
        private fun place() {
            counter.text = if (items.isEmpty()) "" else "${Math.round(pos) + 1} / ${items.size}"
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f || items.isEmpty()) return
            val cw = minOf(w * .38f, h * 1.45f)
            val near = items.indices.filter { kotlin.math.abs(it - pos) <= 3.2f }.map { items[it].id }.toSet()
            views.keys.filter { it !in near }.forEach { k -> views.remove(k)?.let { v -> removeView(v) } }
            items.forEachIndexed { i, s ->
                val d = i - pos
                if (kotlin.math.abs(d) > 3.2f) return@forEachIndexed
                val v = views.getOrPut(s.id) { card(s).also { addView(it, LayoutParams(cw.toInt(), (h * .96f).toInt(), Gravity.CENTER)) } }
                val ad = kotlin.math.abs(d)
                val scale = (1f - .16f * ad).coerceAtLeast(.55f)
                v.scaleX = scale; v.scaleY = scale
                // Side cards: overlapping, closer together as they go back, the front one on top of them
                val shift = Math.signum(d) * (ad.coerceAtMost(1f) * cw * .9f + (ad - 1f).coerceAtLeast(0f) * cw * .42f)
                v.translationX = shift
                v.translationZ = (8f - ad * 3f) * resources.displayMetrics.density
                // Dimmed by a veil of the page's colour, not made see-through (the card behind would show)
                (v as FrameLayout).foreground?.alpha = (ad * 70f).toInt().coerceIn(0, 160)
            }
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            if (items.isEmpty()) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downPos = pos; dragging = false; anim?.cancel() }
                MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(e.x - downX) > kit.dp(12)) dragging = true
            }
            return dragging
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (items.isEmpty()) return true
            val cw = (width * .38f).coerceAtLeast(1f) * .9f
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downPos = pos; anim?.cancel(); return true }
                MotionEvent.ACTION_MOVE -> { pos = (downPos - (e.x - downX) / cw).coerceIn(-.3f, items.size - .7f); place() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    // A flick moves at least one card
                    val moved = downPos - pos
                    val target = if (kotlin.math.abs(moved) in .15f..0.5f) Math.round(downPos) - Math.signum(moved).toInt() else Math.round(pos)
                    slideTo(target.coerceIn(0, (items.size - 1).coerceAtLeast(0)).toFloat())
                }
            }
            return true
        }

        /** One session's card: kind, name, date, five figures and its curve along the bottom. */
        private fun card(s: ChargeSession): View {
            val c = ChargeChart.color(this@ChargeHistoryActivity, s.kind)
            val page = kit.color(R.color.bg_bottom)
            val f = FrameLayout(this@ChargeHistoryActivity).apply {
                background = GradientDrawable().apply {
                    corners(this@ChargeHistoryActivity, kit.dp(22).toFloat(), Soft.BUTTON)
                    // The panel colour laid on the page's: solid
                    setColor(androidx.core.graphics.ColorUtils.compositeColors(kit.color(R.color.panel_raised), page or (0xFF shl 24)))
                    edge(this@ChargeHistoryActivity, kit.dp(1), (c and 0x00FFFFFF) or (0x70 shl 24))
                }
                foreground = android.graphics.drawable.ColorDrawable(page or (0xFF shl 24)).apply { alpha = 0 }
                clipToOutline = true
                outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            }
            val ch = ChargeChart(this@ChargeHistoryActivity, mini = true).apply { whole = true }
            f.addView(ch, LayoutParams(-1, -1).apply { topMargin = kit.dp(200) })
            curve(s) { ch.session = it }
            val col = kit.column().apply { setPadding(kit.dp(22), kit.dp(18), kit.dp(22), 0) }
            col.addView(badge(s.kind), kit.lp(-2, -2))
            col.addView(kit.text(ChargeText.title(this@ChargeHistoryActivity, s), 30f).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }, kit.lp(-1, -2, t = 8))
            col.addView(kit.text(ChargeText.dateLine(this@ChargeHistoryActivity, s), 16f, R.color.text_sub), kit.lp(-1, -2, t = 2))
            val figs = kit.row()
            val figures = listOfNotNull(
                getString(R.string.chg_t_battery) to ChargeText.socRange(s),
                getString(if (s.kind == ChargeKind.V2L) R.string.chg_t_given else R.string.chg_t_energy) to (ChargeText.f1(s.kwh) + " kWh"),
                getString(R.string.chg_t_max) to (ChargeText.kw(s.kwMax) + " kW"),
                (getString(R.string.chg_range_10_80) to (s.tenToEighty?.let { ChargeText.minutes(this@ChargeHistoryActivity, Math.round(it).toLong()) } ?: "—")).takeIf { s.kind == ChargeKind.DC },
                (getString(R.string.chg_t_cost) to ChargeText.cost(this@ChargeHistoryActivity, s)).takeIf { s.kind != ChargeKind.V2L },
            )
            figures.forEach { (k, v) ->
                val one = kit.column()
                one.addView(kit.text(k.caps(this@ChargeHistoryActivity), 11f, R.color.text_title).apply { titleSpacing = .1f; isSingleLine = true })
                one.addView(kit.text(v, 19f).apply { isSingleLine = true }, kit.lp(-2, -2, t = 4))
                figs.addView(one, kit.lp(0, -2, 1f))
            }
            col.addView(figs, kit.lp(-1, -2, t = 16))
            f.addView(col, LayoutParams(-1, -2))
            f.setOnClickListener {
                val i = items.indexOfFirst { it.id == s.id }
                if (Math.round(pos) == i) open(s) else slideTo(i.toFloat())
            }
            return f
        }
    }
}
