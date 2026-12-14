package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.system.Zorst

/**
 * MG4Zorst's engine sound controls (its issue #1): the sound on / off with its state, engine, volume, forced induction
 * with its style beside it, lift-off, and optionally MG4Zorst's own drive profiles. Everything shown is MG4Zorst's last
 * STATE: a touch sends one command and the control changes only once MG4Zorst confirms it ([show] on each STATE).
 * The volume is sent when the slider is let go. Used by the shortcuts menu's window and the Sound page.
 * [col] gives the host's colours, [stacked] puts the chips under their name (a narrow panel).
 */
@SuppressLint("ViewConstructor")
class ZorstControls(c: Context, private val col: (Int) -> Int, private val accent: Int, private val withProfiles: Boolean,
                    private val stacked: Boolean, private val columns: Int, private val rowDp: Int) : LinearLayout(c) {
    private enum class Page { MAIN, ENGINES, STYLES }
    private var page = Page.MAIN
    private var slider: Slider? = null
    private val kit = Kit(c)

    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private val rebuild = Runnable { build() }
    /** The volume just let go and when: shown until MG4Zorst confirms it, at most [HOLD_MS] (no jump back meanwhile). */
    private var sentVolume = -1
    private var sentAt = 0L

    init { orientation = VERTICAL; build() }

    private fun dp(v: Int) = kit.dp(v)
    private fun s(r: Int) = context.getString(r)

    /**
     * Rebuilt from MG4Zorst's last STATE, after the event being handled: a command sent from a touch tells the
     * listeners at once, and the slider's release used to remove every view while its own touch was being dispatched,
     * which crashed MG4Dash in the next layout pass (14/12, both the shortcuts window and the Sound page).
     */
    fun show() { ui.removeCallbacks(rebuild); ui.post(rebuild) }

    override fun onDetachedFromWindow() { ui.removeCallbacks(rebuild); super.onDetachedFromWindow() }

    /** The volume slider is left alone while a finger moves it. */
    internal fun build() {
        if (slider?.dragging == true) return
        removeAllViews(); slider = null
        val st = Zorst.status()
        val last = Zorst.last
        when {
            st == Zorst.Status.UNAVAILABLE -> note(s(R.string.zs_no_answer_title), s(R.string.zs_no_answer_body))
            st == Zorst.Status.NOT_ALLOWED -> note(s(R.string.zs_allow_title), s(R.string.zs_allow_path) + "\n" + s(R.string.zs_allow_body))
            last == null || st == Zorst.Status.WAITING -> add(line(s(R.string.sc_zorst), label(s(R.string.zs_waiting), 20f, sub = true).apply { gravity = Gravity.END } to LayoutParams(0, -2, 1f)))
            page == Page.ENGINES -> engines(last)
            page == Page.STYLES && last.induction in 1..2 && last.inductionOffered -> styles(last)
            else -> { page = Page.MAIN; main(st, last) }
        }
    }

    /** The state as a word, for the tile and the window's title row. */
    companion object {
        internal const val HOLD_MS = 1500L

        /** Volume to show: the one just sent while MG4Zorst has not confirmed it and it is recent, else MG4Zorst's. */
        internal fun shownVolume(reported: Int, sent: Int, sentAt: Long, now: Long): Int =
            if (sent >= 0 && reported != sent && now - sentAt < HOLD_MS) sent else reported

        fun stateText(c: Context, st: Zorst.Status): String = c.getString(when (st) {
            Zorst.Status.RUNNING -> R.string.zs_running
            Zorst.Status.STOPPED -> R.string.zs_stopped
            Zorst.Status.STOPPING -> R.string.zs_stopping
            Zorst.Status.UNAVAILABLE -> R.string.zs_unavailable
            Zorst.Status.NOT_ALLOWED -> R.string.zs_not_allowed
            Zorst.Status.WAITING -> R.string.zs_waiting
        })
    }

    private fun main(st: Zorst.Status, z: Zorst.State) {
        // The sound: its state and the switch on one line
        add(line(s(R.string.sc_zorst),
            label(stateText(context, st), 20f, sub = true).apply { gravity = Gravity.END } to LayoutParams(0, -2, 1f),
            Switch(st == Zorst.Status.RUNNING) to LayoutParams(dp(72), dp(40)).apply { leftMargin = dp(20) }).apply {
            setOnClickListener { Zorst.toggle(context) }
        })
        add(line(s(R.string.zs_engine), value(z.engineLabel) to LayoutParams(0, -2, 1f)).apply {
            setOnClickListener { page = Page.ENGINES; show() }
        })
        val vol = shownVolume(z.volume, sentVolume, sentAt, Zorst.clock())
        if (vol == z.volume) sentVolume = -1
        val pct = label(if (vol >= 0) "$vol %" else "—", 22f).apply { gravity = Gravity.END }
        val sl = Slider(vol.coerceAtLeast(0), { v -> pct.text = "$v %" }) { v ->
            sentVolume = v; sentAt = Zorst.clock()
            ui.postDelayed({ if (sentVolume == v) show() }, HOLD_MS + 50)
            Zorst.setVolume(context, v)
        }
        slider = sl
        add(line(s(R.string.zs_volume), sl to LayoutParams(0, dp(48), 1f), pct to LayoutParams(dp(84), -2)))
        // Forced induction and its style side by side; lift-off. Not on the engines without them.
        val offered = z.inductionOffered
        val inductions = listOf(s(R.string.zs_na), s(R.string.zs_turbo), s(R.string.zs_super))
        val style = Zorst.styles(z.induction).getOrNull(z.style)
        val styleValue = value(if (offered && style != null) context.getString(R.string.zs_style, style) else "—", dim = !offered || style == null).apply {
            if (offered && z.induction in 1..2) setOnClickListener { page = Page.STYLES; show() }
        }
        val induction = chips(inductions, z.induction, offered) { i -> Zorst.setInduction(context, i) }
        val overruns = listOf(s(R.string.sc_off), s(R.string.zs_subtle), s(R.string.zs_sport), s(R.string.zs_aggressive))
        val overrun = chips(overruns, z.overrun, offered) { i -> Zorst.setOverrun(context, i) }
        if (stacked) {
            add(stackedLine(s(R.string.zs_induction), styleValue, induction), -1)
            add(stackedLine(s(R.string.zs_overrun), null, overrun), -1)
        } else {
            add(line(s(R.string.zs_induction), induction to LayoutParams(0, -2, 1f), styleValue to LayoutParams(dp(215), -2).apply { leftMargin = dp(16) }))
            add(line(s(R.string.zs_overrun), overrun to LayoutParams(0, -2, 1f)))
        }
        if (withProfiles) add(line(s(R.string.zs_profiles),
            label(if (z.profiles) profileName(z.profile) else s(R.string.sc_off), 20f, sub = true).apply { gravity = Gravity.END } to LayoutParams(0, -2, 1f),
            Switch(z.profiles) to LayoutParams(dp(72), dp(40)).apply { leftMargin = dp(20) }).apply {
            setOnClickListener { Zorst.setProfiles(context, !z.profiles) }
        })
    }

    private fun profileName(p: Int): String = when (p) {
        0 -> s(R.string.zs_profile_eco); 1 -> s(R.string.zs_profile_normal); 2 -> s(R.string.zs_profile_sport); else -> "—"
    }

    private fun engines(z: Zorst.State) = grid(s(R.string.zs_choose_engine), Zorst.ENGINES.map { it.second }, Zorst.ENGINES.indexOfFirst { it.first == z.engine }) { i ->
        Zorst.setEngine(context, Zorst.ENGINES[i].first)
    }

    private fun styles(z: Zorst.State) = grid(s(R.string.zs_induction), Zorst.styles(z.induction), z.style) { i ->
        Zorst.setInduction(context, z.induction, i)
    }

    /** A list as chips, the current one selected; a touch sends the choice and comes back to the controls. */
    private fun grid(title: String, names: List<String>, current: Int, onPick: (Int) -> Unit) {
        val head = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(label(title, 22f), LayoutParams(0, -2, 1f))
        head.addView(kit.toggleTile("‹  " + s(R.string.wc_web_back)) { page = Page.MAIN; show() }.apply { textSize = 18f },
            LayoutParams(dp(170), dp(52)))
        addView(head, LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        names.chunked(columns).forEachIndexed { r, row ->
            val line = LinearLayout(context).apply { orientation = HORIZONTAL }
            row.forEachIndexed { j, n ->
                val i = r * columns + j
                line.addView(kit.toggleTile(n) { onPick(i); page = Page.MAIN; show() }.apply { isSelected = i == current; textSize = 18f; maxLines = 1 },
                    LayoutParams(0, dp(54), 1f).apply { if (j > 0) leftMargin = dp(10) })
            }
            repeat(columns - row.size) { line.addView(View(context), LayoutParams(0, dp(54), 1f).apply { leftMargin = dp(10) }) }
            addView(line, LayoutParams(-1, -2).apply { if (r > 0) topMargin = dp(10) })
        }
    }

    // ── Pieces ──

    private fun add(v: View, h: Int = rowDp) {
        if (childCount > 0) addView(View(context).apply { setBackgroundColor(col(R.color.panel_border)) }, LayoutParams(-1, 1))
        addView(v, LayoutParams(-1, if (h < 0) -2 else dp(h)))
    }

    private fun label(text: String, sp: Float = 22f, sub: Boolean = false) = TextView(context).apply {
        this.text = text; setTextColor(col(if (sub) R.color.text_sub else R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        maxLines = 1; includeFontPadding = false
    }

    /** One line: the name, then its control(s) side by side. */
    private fun line(name: String, vararg controls: Pair<View, LayoutParams>) = LinearLayout(context).apply {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(label(name).apply { maxLines = 2 }, LayoutParams(if (stacked) -2 else dp(205), -2).apply { if (stacked) rightMargin = dp(20) })
        controls.forEach { (v, lp) -> addView(v, lp) }
    }

    /** Narrow panel: the name and its linked value on a line, the chips under them. */
    private fun stackedLine(name: String, right: View?, chips: View) = LinearLayout(context).apply {
        orientation = VERTICAL; setPadding(0, dp(12), 0, dp(14))
        addView(LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(label(name), LayoutParams(0, -2, 1f))
            right?.let { addView(it, LayoutParams(-2, -2)) }
        }, LayoutParams(-1, dp(40)))
        addView(chips, LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    /** A value that opens its list: "V8 Cross ›". */
    private fun value(text: String, dim: Boolean = false) = TextView(context).apply {
        this.text = if (dim) text else "$text  ›"; setTextColor(col(if (dim) R.color.text_sub else R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        gravity = Gravity.CENTER_VERTICAL or Gravity.END; maxLines = 1
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** Chips showing MG4Zorst's value [sel]: a touch sends the choice, the selection stays MG4Zorst's until it confirms. */
    private fun chips(labels: List<String>, sel: Int, enabled: Boolean, onPick: (Int) -> Unit): View {
        lateinit var pick: (Int?) -> Unit
        val (row, p) = kit.segmented(labels) { i -> pick(sel); if (enabled && i != sel) onPick(i) }
        pick = p; pick(sel)
        if (!enabled) { row.alpha = 0.4f; for (i in 0 until row.childCount) row.getChildAt(i).isEnabled = false }
        return row
    }

    /** No answer, or the control to allow in MG4Zorst: what to do, and a button to ask again. */
    private fun note(title: String, body: String) {
        val box = LinearLayout(context).apply {
            orientation = VERTICAL
            background = GradientDrawable().apply { setColor(col(R.color.button_idle)); cornerRadius = dp(18).toFloat() }
            setPadding(dp(24), dp(18), dp(24), dp(18))
            addView(label(title, 22f).apply { maxLines = 2 })
            addView(label(body, 19f, sub = true).apply { maxLines = 5; setLineSpacing(0f, 1.15f) }, LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        addView(box, LayoutParams(-1, -2))
        addView(kit.toggleTile(s(R.string.zs_retry)) { Zorst.ask(context) }.apply { textSize = 18f },
            LayoutParams(dp(220), dp(52)).apply { topMargin = dp(14); gravity = Gravity.END })
    }

    /** Switch: on, the knob on the right over a track in the theme's accent (the shortcuts menu's). */
    private inner class Switch(private val on: Boolean) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val h = height.toFloat(); val w = width.toFloat(); val r = h / 2
            p.color = if (on) accent else col(R.color.button_idle)
            cv.drawRoundRect(0f, 0f, w, h, r, r, p)
            p.color = if (on) 0xFFFFFFFF.toInt() else col(R.color.text_sub)
            cv.drawCircle(if (on) w - r else r, r, r - dp(4), p)
        }
    }

    /** Volume 0 to 100 %: follows the finger, sent once let go ([onRelease]). */
    private inner class Slider(private var pct: Int, private val onMove: (Int) -> Unit, private val onRelease: (Int) -> Unit) : View(context) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        var dragging = false; private set
        private val knob get() = dp(13).toFloat()
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val cy = height / 2f; val th = dp(8).toFloat(); val k = knob
            val x = k + (w - 2 * k) * pct / 100f
            p.color = col(R.color.button_idle); cv.drawRoundRect(k, cy - th / 2, w - k, cy + th / 2, th / 2, th / 2, p)
            p.color = accent; cv.drawRoundRect(k, cy - th / 2, x, cy + th / 2, th / 2, th / 2, p)
            p.color = accent and 0x55FFFFFF; cv.drawCircle(x, cy, k + dp(6), p)
            p.color = accent; cv.drawCircle(x, cy, k, p)
            p.color = 0xFFFFFFFF.toInt(); cv.drawCircle(x, cy, k * 0.45f, p)
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val k = knob
            fun at() = Math.round(((e.x - k) / (width - 2 * k).coerceAtLeast(1f) * 100f).coerceIn(0f, 100f))
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dragging = true; parent?.requestDisallowInterceptTouchEvent(true); pct = at(); onMove(pct); invalidate() }
                MotionEvent.ACTION_MOVE -> { pct = at(); onMove(pct); invalidate() }
                MotionEvent.ACTION_UP -> { pct = at(); dragging = false; onRelease(pct) }
                MotionEvent.ACTION_CANCEL -> { dragging = false; show() }
            }
            return true
        }
    }
}
