package app.mg4dash.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.VehicleState
import app.mg4dash.cards.CardKit
import app.mg4dash.cards.CardPlace
import app.mg4dash.cards.HomeCard
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * "Driving" card (#38): drive mode, regeneration, Custom mode steering and brake pedal, lane keeping and front
 * collision, read and changed with MG4Control's commands ([DriveSettings]). Never locked while driving.
 * A setting the car does not answer is greyed ("not available"); steering and pedal only in Custom mode, as the
 * stock screen. Its content follows the place: [Form]. A [HomeCard]: it follows the car's state while shown.
 */
class DrivingCard(context: Context) : LinearLayout(context), HomeCard {
    override val card = HomeSlots.Card.DRIVING
    override val view: View get() = this

    override fun place(p: CardPlace) {
        form = when {
            p.small -> Form.COMPACT
            p.tall -> Form.FULL
            p.wide -> Form.WIDE
            else -> Form.MEDIUM
        }
    }

    private var scope: kotlinx.coroutines.CoroutineScope? = null

    /** A long press: one-pedal driving shown as the car says, always or never (#213: the detection can be corrected). */
    override fun options(popup: app.mg4dash.ui.OptionsPopup): app.mg4dash.ui.OptionsPopup =
        popup.choice(s(R.string.vh_one_pedal), s(R.string.dv_one_pedal_desc), listOf(s(R.string.st_mode_auto_short), s(R.string.yes), s(R.string.no)),
            { app.mg4dash.car.OnePedalConfig.choice }) {
            app.mg4dash.system.Prefs(context).onePedalChoice = it
            app.mg4dash.car.OnePedalConfig.choice = it
            show()
        }

    /** Shown: the car's state followed (speed and odometer left out: the card does not show them), and the choices pending. */
    override fun shown(on: Boolean) {
        if (on == (scope != null)) return
        scope?.cancel(); scope = null
        if (!on) return
        show()
        scope = kotlinx.coroutines.MainScope().also { s ->
            s.launch {
                var seen: VehicleState? = null
                CarBridge.state.collect { st ->
                    val quiet = st.copy(speedKmh = null, odometerKm = null)
                    if (quiet != seen) { seen = quiet; show(st) }
                }
            }
            s.launch { CarBridge.drivePending.collect { show() } }
        }
    }

    /**
     * COMPACT: small place, mode and regeneration. MEDIUM: + steering and pedal side by side, the aids summed up.
     * FULL: big square or tall place, everything in one column. WIDE: wide band, two columns (front collision in "All").
     * PANE: the Simple home's pane (18/12), mode, regeneration and lane keeping in large, no title nor padding.
     */
    enum class Form { COMPACT, MEDIUM, FULL, WIDE, PANE }

    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private fun color(res: Int) = Themes.color(context, res)

    var form = Form.MEDIUM
        set(v) { if (field != v) { field = v; build() } }

    /** A row of choices and its update ([selected] index, [enabled]). */
    private class Choices(val view: LinearLayout, val chips: List<TextView>)
    private val rows = HashMap<String, Choices>()
    private val notes = HashMap<String, TextView>()
    private var summary: TextView? = null

    init {
        orientation = VERTICAL
        CardKit.pad(this)
        // The whole card takes the touch, as the other cards: a swipe starting between the buttons is then seen by its
        // place (SwipeBox only sees a swipe while a child holds the touch), and still changes card
        isClickable = true
        build()
    }

    private fun tv(text: String, sp: Float, colorRes: Int, medium: Boolean = false) = TextView(context).apply {
        this.text = text; setTextColor(color(colorRes)); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); maxLines = 1
        includeFontPadding = false
        if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    /** Section title, with a note on the right ("in Custom mode", "not available"). */
    private fun section(key: String, label: String, top: Int) = LinearLayout(context).apply {
        orientation = HORIZONTAL; gravity = Gravity.BOTTOM
        val pane = form == Form.PANE
        setPadding(0, dp(top), 0, dp(if (pane) 10 else 7))
        addView(tv(if (pane) label else label.caps(context), if (pane) 28f else 14f, R.color.text_title).apply { if (!pane) titleSpacing = 0.1f }, LayoutParams(0, -2, 1f))
        addView(tv("", if (pane) 28f else 14f, R.color.text_sub).also { notes[key] = it })
    }

    private fun choices(key: String, labels: List<String>, height: Int, sp: Float, onPick: (Int) -> Unit): LinearLayout {
        val r = LinearLayout(context).apply { orientation = HORIZONTAL }
        val chips = labels.mapIndexed { i, l ->
            tv(l, sp, R.color.text_value).apply {
                gravity = Gravity.CENTER; isClickable = true
                // Pressed at once, before the finger leaves
                foreground = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(color(R.color.text_value) and 0x00FFFFFF or (0x40 shl 24)), null,
                    GradientDrawable().apply { corners(context, dp(14).toFloat()); setColor(0xFF000000.toInt()) })
                setOnClickListener { if (isEnabled) onPick(i) }
            }.also {
                r.addView(it, LayoutParams(0, dp(height), 1f).apply { if (i > 0) leftMargin = dp(8) })
                // The long words of some languages on a narrow chip
                if (form == Form.PANE) { it.setPadding(dp(4), 0, dp(4), 0); FitText.apply(it, sp, PANE_MIN_SP) }
            }
        }
        // A smaller word must not move its button down
        if (form == Form.PANE) r.isBaselineAligned = false
        rows[key] = Choices(r, chips)
        return r
    }

    /** [row] on two lines, the first [n] choices over the others. */
    private fun twoLines(row: LinearLayout, n: Int) = LinearLayout(context).apply {
        orientation = VERTICAL
        val chips = (0 until row.childCount).map { row.getChildAt(it) }
        row.removeAllViews()
        listOf(chips.take(n), chips.drop(n)).forEachIndexed { l, part ->
            addView(LinearLayout(context).apply {
                orientation = HORIZONTAL; isBaselineAligned = false
                part.forEachIndexed { i, c -> addView(c, (c.layoutParams as LayoutParams).apply { leftMargin = if (i > 0) dp(8) else 0 }) }
            }, LayoutParams(-1, -2).apply { if (l > 0) topMargin = dp(8) })
        }
    }

    private fun s(res: Int) = context.getString(res)

    private fun modeRow(h: Int, sp: Float) = choices("mode", listOf(s(R.string.dm_snow), s(R.string.dm_eco), s(R.string.dm_normal), s(R.string.dm_sport), s(R.string.dm_custom)), h, sp) {
        CarBridge.setDriveMode(DriveSettings.DRIVE_MODES[it]); show()
    }
    /** Regeneration: one-pedal driving only on a car that offers it (#213). */
    private fun regenRow(h: Int, sp: Float): LinearLayout {
        onePedalShown = app.mg4dash.car.OnePedalConfig.offered()
        val labels = listOf(s(R.string.rg_low), s(R.string.rg_medium), s(R.string.rg_high), s(R.string.rg_adaptive)) +
            (if (onePedalShown == true) listOf(s(R.string.rg_one_pedal)) else emptyList())
        return choices("regen", labels, h, sp) { if (it == 4) CarBridge.setOnePedal() else CarBridge.setRegenLevel(it); show() }
    }
    private var onePedalShown: Boolean? = null
    private val feel get() = listOf(s(R.string.cf_comfort), s(R.string.dm_normal), s(R.string.dm_sport))
    private fun steeringRow(h: Int, sp: Float) = choices("steering", feel, h, sp) { CarBridge.setSteering(it); show() }
    private fun pedalRow(h: Int, sp: Float) = choices("pedal", feel, h, sp) { CarBridge.setBrakePedal(it); show() }
    /** The lane modes this car offers ([app.mg4dash.car.LaneModes]); known from the start, from an earlier session. */
    private fun laneRow(h: Int, sp: Float): LinearLayout {
        val modes = app.mg4dash.car.LaneModes.current()
        laneModes = modes
        return choices("lane", modes.map { VehicleState.lasLabel(it) }, h, sp) { app.mg4dash.system.AidSwitch.set(context, app.mg4dash.system.AidSwitch.Aid.LANE, modes[it], say = false); show() }
    }
    private fun fcwRow(h: Int, sp: Float) = choices("fcw", listOf(s(R.string.st_off), s(R.string.alert), s(R.string.aeb_alert_brake)), h, sp) {
        CarBridge.setFcw(it); show()
    }

    /** Title, with "All ›" (the whole card in a window) where the place cannot hold everything. */
    private fun title() = LinearLayout(context).apply {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(tv(s(R.string.vh_driving), 17f, R.color.text_title, medium = true).apply { titleSpacing = 0.12f }, LayoutParams(0, -2, 1f))
        if (form != Form.FULL) addView(tv(s(R.string.dv_all), 18f, R.color.text_value, medium = true).apply {
            setPadding(dp(14), dp(6), 0, dp(6)); isClickable = true
            setOnClickListener { DrivingCard.openAll(context) }
        })
    }

    /** The lane modes the lane row was built with: the car's own list, read later, rebuilds it ([show]). */
    private var laneModes: IntArray? = null

    private fun build() {
        removeAllViews(); rows.clear(); notes.clear(); summary = null
        if (form == Form.PANE) setPadding(0, 0, 0, 0) else addView(title())
        when (form) {
            Form.COMPACT -> {
                addView(section("mode", s(R.string.dv_mode), 8)); addView(modeRow(44, 15f))
                addView(section("regen", s(R.string.dv_regen), 10)); addView(regenRow(44, 14f))
            }
            Form.MEDIUM -> {
                addView(section("mode", s(R.string.dv_mode), 10)); addView(modeRow(48, 16f))
                addView(section("regen", s(R.string.dv_regen), 12)); addView(regenRow(48, 15f))
                addView(LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    addView(column(section("steering", s(R.string.vh_steering), 12), steeringRow(44, 14f)), LayoutParams(0, -2, 1f))
                    addView(column(section("pedal", s(R.string.dv_pedal), 12), pedalRow(44, 14f)), LayoutParams(0, -2, 1f).apply { leftMargin = dp(18) })
                })
                addView(tv("", 16f, R.color.text_sub).also { summary = it }, LayoutParams(-1, -2).apply { topMargin = dp(18) })
            }
            Form.FULL -> {
                addView(section("mode", s(R.string.vh_drive_mode), 10)); addView(modeRow(54, 18f))
                addView(section("regen", s(R.string.dv_regen), 16)); addView(regenRow(54, 17f))
                addView(section("steering", s(R.string.vh_steering), 14)); addView(steeringRow(48, 17f))
                addView(section("pedal", s(R.string.vh_brake), 14)); addView(pedalRow(48, 17f))
                addView(section("lane", s(R.string.vh_lane), 14)); addView(laneRow(48, 17f))
                addView(section("fcw", s(R.string.vh_aeb), 14)); addView(fcwRow(48, 17f))
            }
            Form.PANE -> {
                // Spread over the pane's height, whatever it is
                fun gap() = addView(View(context), LayoutParams(1, 0, 1f))
                addView(section("mode", s(R.string.vh_drive_mode), 0)); addView(modeRow(PANE_DP, 28f)); gap()
                addView(section("regen", s(R.string.dv_regen), 0)); addView(twoLines(regenRow(PANE_DP, 28f), 3)); gap()
                addView(section("lane", s(R.string.vh_lane), 0)); addView(laneRow(PANE_DP, 28f))
            }
            Form.WIDE -> addView(LinearLayout(context).apply {
                orientation = HORIZONTAL
                addView(column(section("mode", s(R.string.vh_drive_mode), 10), modeRow(54, 18f), section("regen", s(R.string.dv_regen), 16), regenRow(54, 17f)),
                    LayoutParams(0, -2, 1f).apply { rightMargin = dp(26) })
                addView(column(section("steering", s(R.string.vh_steering), 10), steeringRow(48, 17f), section("pedal", s(R.string.vh_brake), 12), pedalRow(48, 17f),
                    section("lane", s(R.string.vh_lane), 12), laneRow(48, 17f)), LayoutParams(0, -2, 1f))
            })
        }
        show()
    }

    private fun column(vararg views: View) = LinearLayout(context).apply { orientation = VERTICAL; views.forEach { addView(it) } }


    /**
     * Paints a row: [sel] highlighted, greyed if not [enabled]. A choice the car has not confirmed yet: highlighted
     * at once, lighter, with an outline, until the car's reread confirms it.
     */
    private fun paint(key: String, sel: Int?, enabled: Boolean, note: String = "") {
        val r = rows[key] ?: return
        notes[key]?.text = note
        val waiting = fields[key].orEmpty().any { it in CarBridge.drivePending.value }
        r.chips.forEachIndexed { i, c ->
            val on = enabled && i == sel
            c.isEnabled = enabled
            // The choice with a light touch of the accent chosen in Settings › Look (a tint, the outline and the
            // text, as the Settings tabs); dashed while the car has not confirmed it; the others neutral
            val accent = Themes.select(context)
            c.setTextColor(if (!enabled) color(R.color.text_disabled) else if (on) Soft.onLit(context, accent) else color(R.color.text_value))
            c.typeface = Typeface.create(if (on) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
            c.background = GradientDrawable().apply {
                corners(context, dp(14).toFloat())
                setColor(when {
                    !on -> color(R.color.button_idle)
                    Soft.on(context) -> color(R.color.lit).let { if (waiting) it and 0x00FFFFFF or (0x99 shl 24) else it }
                    else -> accent and 0x00FFFFFF or ((if (waiting) 0x18 else 0x30) shl 24)
                })
                if (on && waiting) { if (!Soft.on(context)) setStroke((2 * d).toInt(), accent, dp(6).toFloat(), dp(4).toFloat()) }
                else if (on) edge(context, (2 * d).toInt(), accent)
                else edge(context, (1.5f * d).toInt().coerceAtLeast(1), color(if (enabled) R.color.text_disabled else R.color.panel_border))
            }
            c.tag = if (on && waiting) PENDING else null
        }
    }

    fun show(st: VehicleState = CarBridge.state.value) {
        // Built before the car's lane modes were known (all four), the row no longer matched them: built again
        if (rows.containsKey("lane") && laneModes?.contentEquals(app.mg4dash.car.LaneModes.current()) == false) { build(); return }
        if (rows.containsKey("regen") && onePedalShown != null && onePedalShown != app.mg4dash.car.OnePedalConfig.offered()) { build(); return }
        val na = s(R.string.dv_unavailable)
        paint("mode", st.driveMode?.let { DriveSettings.DRIVE_MODES.indexOf(it) }?.takeIf { it >= 0 }, st.driveMode != null, if (st.driveMode == null) na else "")
        val regen = when { st.onePedal == 1 || st.regenLevel == DriveSettings.REGEN_ONE_PEDAL -> 4; st.regenLevel in 0..3 -> st.regenLevel; else -> null }
        val regenKnown = st.regenLevel != null || st.onePedal != null
        paint("regen", regen, regenKnown, if (!regenKnown) na else "")
        val custom = st.driveMode == 7
        fun feelRow(key: String, setting: DriveSettings.Custom, v: Int?) =
            paint(key, DriveSettings.customIndex(setting, v), custom && v != null, if (v == null) na else if (!custom) s(R.string.dv_custom_only) else "")
        feelRow("steering", DriveSettings.Custom.STEERING, st.steeringMode)
        feelRow("pedal", DriveSettings.Custom.PEDAL, st.brakePedalMode)
        // A mode this car does not offer (e.g. 5 on an MG4 with three): its equivalent lit, as the stock app shows it
        paint("lane", st.lasMode?.let { m -> app.mg4dash.car.LaneModes.current().let { it.indexOf(app.mg4dash.car.LaneModes.equivalent(m, it)) } }?.takeIf { it >= 0 }, st.lasMode != null, if (st.lasMode == null) na else "")
        val fcw = when (st.fcwState) { 1 -> 0; 2 -> st.fcwBrakeMode?.takeIf { it in 1..2 } ?: 1; else -> null }
        paint("fcw", fcw, st.fcwState != null, if (st.fcwState == null) na else "")
        summary?.text = listOf(s(R.string.vh_lane) + " " + VehicleState.lasLabel(st.lasMode), s(R.string.vh_aeb) + " " + VehicleState.aebLabel(st.fcwState, st.fcwBrakeMode))
            .joinToString("  ·  ")
    }

    companion object {
        /** Tag of a chip whose choice waits for the car's confirmation. */
        const val PENDING = "pending"
        /** The pane's chips, and the smallest word on them. */
        private const val PANE_DP = 84
        private const val PANE_MIN_SP = 17f

        /** Row → the vehicle fields it changes (a choice of these not confirmed yet is shown pending). */
        private val fields = mapOf("mode" to listOf("driveMode"), "regen" to listOf("regenLevel", "onePedal"), "steering" to listOf("steeringMode"),
            "pedal" to listOf("brakePedalMode"), "lane" to listOf("lasMode"), "fcw" to listOf("fcwState", "fcwBrakeMode"))

        /** The whole card in a window over home ("All ›" of a smaller place), following the car while open. */
        fun openAll(context: Context) {
            val card = DrivingCard(context).apply { form = Form.FULL; getChildAt(0)?.visibility = View.GONE }   // the window's title bar names it
            val activity = context as? android.app.Activity ?: return
            // The settings' window (title, round close button), shown like every window over home: the car's bars stay hidden
            val dialog = Windows.show(activity, context.getString(R.string.wc_driving), card, icon = R.drawable.ic_car, widthDp = 1100)
            val scope = kotlinx.coroutines.MainScope()
            scope.launch { CarBridge.state.collect { card.show(it) } }
            scope.launch { CarBridge.drivePending.collect { card.show() } }
            dialog.setOnDismissListener { scope.cancel() }
        }
    }
}
