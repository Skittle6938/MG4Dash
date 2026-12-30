package app.mg4dash.ui.shortcuts

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Zorst
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.Kit
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.ShortcutTiles.Tile
import app.mg4dash.ui.Soft
import app.mg4dash.ui.ZorstControls
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge

/**
 * Modal boxes shown over the shortcuts menu (or directly over the screen from [app.mg4dash.ui.ShortcutsPanel.touch]):
 * charge limit selector, radio turn-off confirmation, driving aids toggles, and MG4Zorst engine sound controls.
 */
internal object ShortcutsModalDialogs {
    class Host(
        val ctx: Context,
        val main: Handler,
        val c: (Int) -> Int,
        val accent: Int,
        val accentText: Int,
        val accentBorder: Int,
        val accentTint: Int,
        val showBox: (LinearLayout, Int) -> Unit,
        val closeBox: () -> Unit,
        val closeMenu: () -> Unit,
        val onLimitChosen: (Int) -> Unit,
        val onRadioConfirmed: (Tile) -> Unit,
        val onAidsChanged: (ShortcutTiles.Aids) -> Unit,
        val setAidsRefresh: ((() -> Unit)?) -> Unit,
        val onZorstOpened: (ZorstControls, TextView, ImageView) -> Unit,
    ) {
        val kit = Kit(ctx)
    }

    /** The charge limit (#250): its values side by side, the car's lit; a touch sends one and closes the box. */
    fun limitBox(host: Host, current: Int?) {
        val ctx = host.ctx
        val kit = host.kit
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        // What is sent to the car stays in the car's %: said while True SOC is on, as on the Energy page
        box.addView(
            boxTitle(host, R.string.sc_charge_limit).apply {
                if (TrueSocStore.on) append(" " + ctx.getString(R.string.tsoc_car_suffix))
            },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(20) },
        )
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        ChargeLimit.CHOICES.forEachIndexed { i, percent ->
            val on = percent == current
            row.addView(TextView(ctx).apply {
                text = "$percent %"
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                maxLines = 1
                setTextColor(if (on) host.accentText else host.c(R.color.text_value))
                background = GradientDrawable().apply {
                    setColor(if (on) Soft.lit(ctx, host.accentTint) else host.c(R.color.button_idle))
                    corners(ctx, kit.dp(18).toFloat(), Soft.BUTTON)
                    if (on) edge(ctx, kit.dp(2), host.accentBorder)
                }
                setOnClickListener { host.closeBox(); host.onLimitChosen(percent) }
            }, LinearLayout.LayoutParams(0, kit.dp(84), 1f).apply { if (i > 0) leftMargin = kit.dp(12) })
        }
        box.addView(row, LinearLayout.LayoutParams(-1, -2))
        box.addView(buttons(host, boxButton(host, R.string.sc_close) { host.closeBox() }), LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(22) })
        host.showBox(box, 1000)
    }

    /** Switching off a radio something uses: what will be cut, then Cancel / Turn off. */
    fun radioBox(host: Host, tile: Tile, cuts: List<String>) {
        val ctx = host.ctx
        val kit = host.kit
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        box.addView(
            boxTitle(host, if (tile == Tile.WIFI) R.string.sc_wifi_off_q else R.string.sc_bt_off_q),
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(12) },
        )
        box.addView(
            TextView(ctx).apply {
                text = cuts.joinToString("\n")
                setTextColor(host.c(R.color.text_sub))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        box.addView(
            buttons(host, boxButton(host, R.string.cancel) { host.closeBox() }, boxButton(host, R.string.sc_turn_off) { host.closeBox(); host.onRadioConfirmed(tile) }),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(22) },
        )
        host.showBox(box, 820)
    }

    /** Long press on the engine sound's tile: its window, MG4Zorst's settings (engine, volume, induction, lift-off). */
    fun zorstBox(host: Host) {
        val ctx = host.ctx
        val kit = host.kit
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val icon = ImageView(ctx)
        head.addView(icon, LinearLayout.LayoutParams(kit.dp(44), kit.dp(44)))
        head.addView(boxTitle(host, R.string.zs_title), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = kit.dp(14) })
        val state = TextView(ctx).apply { setTextColor(host.c(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f) }
        head.addView(state)
        box.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(14) })
        val controls = ZorstControls(ctx, { host.c(it) }, host.accent, withProfiles = false, stacked = false, columns = 4, rowDp = 74)
        box.addView(controls, LinearLayout.LayoutParams(-1, -2))
        box.addView(
            buttons(host, boxButton(host, R.string.zs_open) { if (Zorst.open(ctx)) host.closeMenu() }, boxButton(host, R.string.sc_close) { host.closeBox() }),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(22) },
        )
        host.showBox(box, 1000)
        host.onZorstOpened(controls, state, icon)
    }

    fun aidsBox(host: Host) {
        val ctx = host.ctx
        val kit = host.kit
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        box.addView(boxTitle(host, R.string.sc_adas), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(8) })
        data class Row(
            val label: Int,
            val read: (ShortcutTiles.Aids) -> Boolean?,
            val with: (ShortcutTiles.Aids, Boolean) -> ShortcutTiles.Aids,
            val set: (Boolean) -> Unit,
        )
        val rows = listOf(
            Row(R.string.sc_lane, { it.lane }, { a, v -> a.copy(lane = v) }) { ShortcutTiles.setLane(ctx, it) },
            Row(R.string.sc_fcw, { it.fcw }, { a, v -> a.copy(fcw = v) }) { ShortcutTiles.setFcw(ctx, it) },
            Row(R.string.sc_udw, { it.udw }, { a, v -> a.copy(udw = v) }) { ShortcutTiles.setUdw(it) },
            Row(R.string.sc_auto_high_beam, { it.autoHighBeam }, { a, v -> a.copy(autoHighBeam = v) }) { ShortcutTiles.setAutoHighBeam(it) },
        )
        val switches = ArrayList<Triple<Row, Switch, View>>()
        var aids = ShortcutTiles.Aids(null, null, null, null)
        rows.forEach { r ->
            val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            line.addView(
                TextView(ctx).apply { text = ctx.getString(r.label); setTextColor(host.c(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f) },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            val sw = Switch(ctx, host.c, host.accent)
            line.addView(sw, LinearLayout.LayoutParams(kit.dp(64), kit.dp(36)))
            // Shown at once; a quick second touch starts from the state shown
            line.setOnClickListener { r.read(aids)?.let { on -> r.set(!on); sw.set(!on); aids = r.with(aids, !on); host.onAidsChanged(aids) } }
            box.addView(line, LinearLayout.LayoutParams(-1, kit.dp(64)))
            val divider = View(ctx).apply { setBackgroundColor(host.c(R.color.panel_border)) }
            box.addView(divider, LinearLayout.LayoutParams(-1, 1))
            switches += Triple(r, sw, divider)
        }
        box.addView(
            buttons(host, boxButton(host, R.string.sc_all_off) {
                switches.forEach { (r, sw, _) -> if (r.read(aids) == true) { r.set(false); sw.set(false); aids = r.with(aids, false) } }
                host.onAidsChanged(aids)
            }, boxButton(host, R.string.sc_close) { host.closeBox() }),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(24) },
        )
        // The box first: showing it closes the previous one, which also drops its refresh (the switches were
        // then never read: all shown off, touches without effect)
        host.showBox(box, 640)
        val refresh = {
            Thread {
                val a = ShortcutTiles.aids(CarBridge.state.value)
                host.main.post {
                    aids = a
                    // An aid the car does not answer for is left out
                    switches.forEach { (r, sw, divider) ->
                        val v = r.read(a)
                        val vis = if (v == null) View.GONE else View.VISIBLE
                        (sw.parent as View).visibility = vis
                        divider.visibility = vis
                        if (v != null) sw.set(v)
                    }
                }
            }.start()
        }
        host.setAidsRefresh { refresh() }
        refresh()
    }

    private fun boxTitle(host: Host, text: Int) = TextView(host.ctx).apply {
        this.text = host.ctx.getString(text)
        setTextColor(host.c(R.color.text_value))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
        typeface = Fonts.medium
    }

    private fun boxButton(host: Host, text: Int, onClick: () -> Unit) = TextView(host.ctx).apply {
        this.text = host.ctx.getString(text)
        setTextColor(host.c(R.color.text_value))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        gravity = Gravity.CENTER
        background = GradientDrawable().apply { setColor(host.c(R.color.button_idle)); corners(host.ctx, host.kit.dp(18).toFloat(), Soft.BUTTON) }
        setOnClickListener { onClick() }
    }

    private fun buttons(host: Host, vararg b: TextView) = LinearLayout(host.ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        b.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, host.kit.dp(70), 1f).apply { if (i > 0) leftMargin = host.kit.dp(16) }) }
    }

    /** Switch: on, the knob on the right over a track in the theme's accent. */
    private class Switch(private val ctx: Context, private val c: (Int) -> Int, private val accent: Int) : View(ctx) {
        private val kit = Kit(ctx)
        private var on = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        fun set(v: Boolean) { on = v; invalidate() }
        override fun onDraw(cv: Canvas) {
            val h = height.toFloat()
            val w = width.toFloat()
            val r = h / 2
            paint.color = if (on) Soft.lit(ctx, accent) else c(R.color.button_idle)
            cv.drawRoundRect(0f, 0f, w, h, r, r, paint)
            paint.color = if (on) 0xFFFFFFFF.toInt() else c(R.color.text_sub)
            cv.drawCircle(if (on) w - r else r, r, r - kit.dp(4), paint)
        }
    }
}
