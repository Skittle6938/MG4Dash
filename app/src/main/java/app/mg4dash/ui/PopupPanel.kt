package app.mg4dash.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.system.HvacPopupOverlay
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.WheelCentre
import app.mg4dash.ui.PopupLeds.Lamp

/**
 * The steering wheel's climate pop-up in MG4Dash's own style (18/12, the owner's version C): the whole panel, opaque
 * over SystemUI's (1257 × 490, the same place), in the current look (dark or light, Classic or Soft, the colours
 * chosen). Alone as MG4Dash's own pop-up ([app.mg4dash.climate.ClimatePopup], 22/12); over SystemUI's where that does not
 * hold, SystemUI's then the one that opens, closes and takes the joystick, its images emptied by the overlay
 * ([app.mg4dash.system.HvacPopupOverlay]).
 *
 * Each direction is a double key: the short press towards AUTO, the held one at its other end, lit while its function
 * is on. By touch (22/12) each half is a button of its own ([Key]). Coordinates are the panel's, from the mock-up (a
 * 1262 × 496 frame around it).
 */
internal class PopupPanel(base: Context) {
    /** What is shown: nothing is drawn again while it is the same. */
    data class Shown(val temp: String, val tempOn: Boolean, val fan: String, val fanOn: Boolean, val lit: Set<Lamp>)

    companion object {
        const val W = 1257f
        const val H = 490f
        /** The mock-up's frame around the panel. */
        private const val DX = -2.5f
        private const val DY = -3f
        const val NONE = "- -"
        private const val FAN_AUTO = 15
        private const val FAN_LAST = 11
        /** The widest fan text, "AUTO" holds whole. */
        private const val FAN_W = 150f
        private const val KEY_W = 126f
        private const val KEY_H = 116f
        /** The middle of the cross. */
        private const val CX = 726f
        private const val CY = 248f
        /** Around a button, for the finger. */
        private const val FINGER = 12f

        /** The button at ([px], [py]) of the panel, the nearest one; null beside them all. */
        internal fun keyAt(px: Float, py: Float): Key? = Key.values().filter { it.under(px, py) }
            .minByOrNull { Math.abs(px - DX - it.x - it.w / 2) + Math.abs(py - DY - it.y - it.h / 2) }

        /** Room for the legend's texts, up to the cross. */
        private const val TEXT_X = 98f
        private const val TEXT_END = 454f

        /**
         * The set point and the fan as SystemUI shows them (updateTemperature, updateFanSpeed): "- -" with the climate
         * off (on some models the last set point and "OFF", [keepsLast]), LO, HI, AUTO; the number is MG4Dash's calibrated one. [on]: false at once when MG4Dash switched it off.
         */
        fun shown(s: VehicleState, on: Boolean? = s.hvacOn, keepsLast: Boolean = HvacPopupOverlay.keepsLast()): Shown {
            val t = VehicleState.tempLabel(s.driverTemp).takeIf { (on == true || on == false && keepsLast) && it != "—" }
            val f = s.fanSpeed
            val auto = on == true && (s.autoOn == true || f == FAN_AUTO)
            val fan = when {
                keepsLast && (on == false || on == true && !auto && f == 0) -> app.mg4dash.Tr.s(R.string.hvacpopup_off)
                auto -> app.mg4dash.Tr.s(R.string.chip_auto)
                on != true || f == null || f <= 0 -> null
                else -> minOf(f, FAN_LAST).toString()
            }
            return Shown(t ?: NONE, t != null && on == true, fan ?: NONE, fan != null && on == true && (auto || f != 0), PopupLeds.lit(if (on == s.hvacOn) s else s.copy(hvacOn = on)))
        }

        /** "2^e symbole": the character after "^" raised. */
        internal fun runs(s: String): List<Pair<String, Boolean>> {
            val out = mutableListOf<Pair<String, Boolean>>()
            var i = 0
            while (i < s.length) {
                if (s[i] == '^' && i + 1 < s.length) { out += s[i + 1].toString() to true; i += 2; continue }
                val end = s.indexOf('^', i).let { if (it < 0) s.length else it }
                out += s.substring(i, maxOf(end, i + 1)) to false; i = maxOf(end, i + 1)
            }
            return out
        }
    }

    /** A button, where it is drawn, and what it does: the joystick's key [code], short or [held]. */
    internal enum class Key(val code: Int, val held: Boolean, val x: Float, val y: Float, val w: Float = KEY_W, val h: Float = KEY_H) {
        AUTO(WheelCentre.KEY_CENTRE, false, 640f, 194f, 172f, 108f),
        WARMER(WheelCentre.KEY_UP, false, 663f, 24f), DEFROST_FRONT(WheelCentre.KEY_UP, true, 799f, 24f),
        FAN_UP(WheelCentre.KEY_RIGHT, false, 856f, 190f), AC(WheelCentre.KEY_RIGHT, true, 856f, 316f),
        COOLER(WheelCentre.KEY_DOWN, false, 663f, 356f), DEFROST_REAR(WheelCentre.KEY_DOWN, true, 527f, 356f),
        FAN_DOWN(WheelCentre.KEY_LEFT, false, 470f, 190f), RECIRC(WheelCentre.KEY_LEFT, true, 470f, 64f);

        /** ([px], [py]) of the panel is on it, or just beside. */
        fun under(px: Float, py: Float) = px - DX in x - FINGER..x + w + FINGER && py - DY in y - FINGER..y + h + FINGER
    }

    private val c = Themes.themed(base, big = false)
    private val soft = Soft.on(c)
    private val light = ColorUtils.calculateLuminance(Themes.color(c, R.color.bg_bottom)) > .5

    // Opaque always: SystemUI's number is under it
    private fun solid(res: Int, over: Int) = Themes.color(c, res).let { if (it ushr 24 == 255) it else ColorUtils.compositeColors(it, over) }
    val panel = solid(R.color.panel, Themes.color(c, R.color.bg_bottom) or (0xFF shl 24))
    // Classic's dark buttons are close to its panel: one step lighter, the held half at the buttons' own colour
    private val key = solid(if (soft || light) R.color.button_idle else R.color.button_pressed, panel)
    private val held = when { light -> solid(R.color.button_pressed, panel); soft -> ColorUtils.blendARGB(panel, key, .5f); else -> solid(R.color.button_idle, panel) }
    private val lit = solid(R.color.lit, key)
    private val onLit = Themes.color(c, R.color.on_lit)
    private val ink = Themes.color(c, R.color.text_value)
    private val sub = Themes.color(c, R.color.text_sub)
    private val dim = Themes.color(c, R.color.text_disabled)
    private val icon = Themes.color(c, R.color.icon)
    private val hot = Themes.color(c, R.color.accent_heat)
    private val cold = Themes.color(c, R.color.accent_cold)

    private val radius = if (soft) 36f else Themes.dimen(c, R.attr.mgRadiusPanel, 14f)
    private val keyRadius = if (soft) 28f else Themes.dimen(c, R.attr.mgRadiusButton, 12f)

    private val fan = drawable(R.drawable.ic_fan)
    private val power = drawable(R.drawable.ic_power)
    private val recirc = drawable(R.drawable.ic_air_recirc)
    private val rear = drawable(R.drawable.ic_sc_defrost)
    private val front = drawable(R.drawable.ic_defrost_windscreen)
    private fun drawable(res: Int): Drawable = c.getDrawable(res)!!.mutate()

    private val auto = c.getString(R.string.chip_auto)
    private val ac = c.getString(R.string.chip_ac)
    private val exit = c.getString(R.string.hvacpopup_exit)
    private val holdOff = c.getString(R.string.hvacpopup_long) + " " + c.getString(R.string.hvacpopup_off)
    private val holdSecond = c.getString(R.string.hvacpopup_long) + " " + c.getString(R.string.hvacpopup_second)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val regular = app.mg4dash.ui.Fonts.regular
    private val medium = app.mg4dash.ui.Fonts.medium
    private val thin = app.mg4dash.ui.Fonts.light
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val path = Path()

    /** The legend's text size: 29, smaller only where a language needs it, the same for its three lines. */
    internal val legendSize: Float = run {
        var sp = 29f
        while (sp > 20f && listOf(exit, holdOff, holdSecond).any { legendWidth(it, sp) > TEXT_END - TEXT_X }) sp -= .5f
        sp
    }

    private fun legendWidth(s: String, size: Float): Float = runs(s).sumOf { (t, up) ->
        style(regular, if (up) size * .62f else size, 0); text.measureText(t).toDouble()
    }.toFloat()

    /** For the tests: every legend text holds before the cross. */
    internal fun legendFits() = listOf(exit, holdOff, holdSecond).all { legendWidth(it, legendSize) <= TEXT_END - TEXT_X }

    private fun style(face: Typeface, size: Float, colour: Int, align: Paint.Align = Paint.Align.LEFT, spacing: Float = 0f) {
        text.typeface = face; text.textSize = size; text.color = colour; text.textAlign = align; text.letterSpacing = spacing / size
    }

    /** The button under the finger, a shade nearer to the texts' colour. */
    private var finger: Key? = null
    private fun shade(k: Key, colour: Int) = if (k == finger) ColorUtils.blendARGB(colour, ink, .18f) else colour

    /** The panel with its top left corner at the canvas' origin, the button [under] the finger. */
    fun draw(canvas: Canvas, s: Shown, under: Key? = null) {
        finger = under
        fill.color = panel
        r.set(0f, 0f, W, H); canvas.drawRoundRect(r, radius, radius, fill)
        canvas.save()
        canvas.translate(DX, DY)
        legend(canvas)
        cross(canvas, s)
        values(canvas, s)
        canvas.restore()
    }

    // ---- Left: what the keys do ----
    private fun legend(canvas: Canvas) {
        val x = 58f
        star(canvas, x, 150f, 23f)
        words(canvas, exit, 150f)
        pad(canvas, x, 248f, 52f, centre = true)
        words(canvas, holdOff, 248f)
        // A small double key, its held half with the pad's arrows
        val k = RectF(28f, 327f, 88f, 365f)
        canvas.save(); path.rewind(); path.addRoundRect(k, 13f, 13f, Path.Direction.CW); canvas.clipPath(path)
        fill.color = key; canvas.drawRect(k.left, k.top, 57f, k.bottom, fill)
        fill.color = panel; canvas.drawRect(57f, k.top, 59f, k.bottom, fill)
        fill.color = held; canvas.drawRect(59f, k.top, k.right, k.bottom, fill)
        canvas.restore()
        pad(canvas, 73.5f, 346f, 28f, centre = false)
        words(canvas, holdSecond, 346f)
    }

    private fun words(canvas: Canvas, s: String, cy: Float) {
        style(regular, legendSize, sub)
        val base = cy + middle()
        var x = TEXT_X
        for ((t, up) in runs(s)) {
            style(regular, if (up) legendSize * .62f else legendSize, sub)
            canvas.drawText(t, x, if (up) base - legendSize * .32f else base, text)
            x += text.measureText(t)
        }
    }

    private fun star(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        path.rewind()
        for (i in 0 until 10) {
            val a = -Math.PI / 2 + i * Math.PI / 5; val q = if (i % 2 == 0) size else size * .42f
            val x = cx + (q * Math.cos(a)).toFloat(); val y = cy + (q * Math.sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close(); fill.color = ink; canvas.drawPath(path, fill)
    }

    /** The wheel's pad: four chevrons around a key, what the line is about in full colour. */
    private fun pad(canvas: Canvas, cx: Float, cy: Float, size: Float, centre: Boolean) {
        val k = size / 31f
        fill.color = if (centre) ink else dim
        r.set(cx - 5.6f * k, cy - 4.7f * k, cx + 5.6f * k, cy + 4.7f * k); canvas.drawRoundRect(r, 2 * k, 2 * k, fill)
        line.color = if (centre) dim else ink; line.strokeWidth = 2.3f * k
        canvas.save(); canvas.translate(cx, cy)
        repeat(4) {
            path.rewind(); path.moveTo(-5f * k, -8.6f * k); path.lineTo(0f, -13.4f * k); path.lineTo(5f * k, -8.6f * k)
            canvas.drawPath(path, line); canvas.rotate(90f)
        }
        canvas.restore()
    }

    // ---- The middle: AUTO and the four directions ----
    private fun cross(canvas: Canvas, s: Shown) {
        // The whole height but 21 px; AUTO in the middle, a column of keys on each side, a row above and below
        fill.color = shade(Key.AUTO, key)
        Key.AUTO.let { r.set(it.x, it.y, it.x + it.w, it.y + it.h) }; (if (soft) 34f else keyRadius).let { canvas.drawRoundRect(r, it, it, fill) }
        val maxAutoTextW = Key.AUTO.w - 24f - 46f - 8f
        style(medium, 38f, ink)
        val rawAutoW = text.measureText(auto)
        val autoSize = 38f * minOf(1f, maxAutoTextW / rawAutoW.coerceAtLeast(1f))
        style(medium, autoSize, ink)
        val w = text.measureText(auto); val x = CX - (46f + 8f + w) / 2
        image(canvas, power, x + 23f, CY, 46f, ink)
        style(medium, autoSize, ink); canvas.drawText(auto, x + 54f, CY + middle(), text)

        line.color = ink; line.strokeWidth = 5.5f
        chevron(canvas, 705f, 178f, CX, 157f, 747f, 178f)
        chevron(canvas, 705f, 318f, CX, 339f, 747f, 318f)
        chevron(canvas, 628f, 227f, 607f, CY, 628f, 269f)
        chevron(canvas, 824f, 227f, 845f, CY, 824f, 269f)

        double(canvas, Key.WARMER, Key.DEFROST_FRONT, Lamp.DEFROST_FRONT in s.lit)
        sign(canvas, CX, 82f, 72f, plus = true, hot)
        image(canvas, front, 862f, 82f, 72f, held(Lamp.DEFROST_FRONT, s))

        double(canvas, Key.FAN_UP, Key.AC, Lamp.AC in s.lit)
        fanSign(canvas, 919f, CY, plus = true)
        style(medium, 42f, held(Lamp.AC, s), Paint.Align.CENTER)
        canvas.drawText(ac, 919f, 374f + middle(), text)

        double(canvas, Key.COOLER, Key.DEFROST_REAR, Lamp.DEFROST_REAR in s.lit)
        sign(canvas, CX, 414f, 72f, plus = false, cold)
        image(canvas, rear, 590f, 414f, 72f, held(Lamp.DEFROST_REAR, s))

        double(canvas, Key.FAN_DOWN, Key.RECIRC, Lamp.RECIRC in s.lit)
        fanSign(canvas, 533f, CY, plus = false)
        image(canvas, recirc, 533f, 122f, 74f, held(Lamp.RECIRC, s))
    }

    private fun held(l: Lamp, s: Shown) = if (l in s.lit) onLit else icon

    /** One direction: its [short] press and its [long] one, one key cut in two. */
    private fun double(canvas: Canvas, short: Key, long: Key, on: Boolean) {
        val across = short.y == long.y
        r.set(minOf(short.x, long.x), minOf(short.y, long.y), maxOf(short.x, long.x) + KEY_W, maxOf(short.y, long.y) + KEY_H)
        canvas.save()
        path.rewind(); path.addRoundRect(r, keyRadius, keyRadius, Path.Direction.CW); canvas.clipPath(path)
        fill.color = shade(short, key); canvas.drawRect(r, fill)
        // The cut, in the middle of the 10 px between the two keys
        val cut = if (across) maxOf(short.x, long.x) - 5f else maxOf(short.y, long.y) - 5f
        fill.color = shade(long, if (on) lit else held)
        if (across) { if (long.x > short.x) canvas.drawRect(cut, r.top, r.right, r.bottom, fill) else canvas.drawRect(r.left, r.top, cut, r.bottom, fill) }
        else { if (long.y > short.y) canvas.drawRect(r.left, cut, r.right, r.bottom, fill) else canvas.drawRect(r.left, r.top, r.right, cut, fill) }
        fill.color = panel
        if (across) canvas.drawRect(cut - 1f, r.top, cut + 1f, r.bottom, fill) else canvas.drawRect(r.left, cut - 1f, r.right, cut + 1f, fill)
        canvas.restore()
    }

    private fun chevron(canvas: Canvas, x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        path.rewind(); path.moveTo(x1, y1); path.lineTo(x2, y2); path.lineTo(x3, y3); canvas.drawPath(path, line)
    }

    /** "+" or "−" in a [size] box, drawn as the icons (viewport 24, line 2.8). */
    private fun sign(canvas: Canvas, cx: Float, cy: Float, size: Float, plus: Boolean, colour: Int) {
        val h = size * 7f / 24f
        line.color = colour; line.strokeWidth = size * 2.8f / 24f
        canvas.drawLine(cx - h, cy, cx + h, cy, line)
        if (plus) canvas.drawLine(cx, cy - h, cx, cy + h, line)
    }

    private fun fanSign(canvas: Canvas, cx: Float, cy: Float, plus: Boolean) {
        image(canvas, fan, cx - 20f, cy, 62f, icon)
        sign(canvas, cx + 34f, cy, 44f, plus, icon)
    }

    // ---- Right: the set point and the fan ----
    private fun values(canvas: Canvas, s: Shown) {
        val cx = 1122f
        style(thin, 98f, if (s.tempOn) ink else dim, Paint.Align.CENTER, spacing = -2f)
        // The degree sign does not move the digits' centre
        canvas.drawText(s.temp, cx + if (s.temp.endsWith("°")) text.measureText("°") / 4 else 0f, 213f, text)
        style(regular, 58f, if (s.fanOn) ink else dim)
        // A long word ("KAPALI") holds beside the panel's edge
        val size = 58f * minOf(1f, FAN_W / text.measureText(s.fan))
        style(regular, size, if (s.fanOn) ink else dim)
        val w = text.measureText(s.fan); val x = cx - (46f + 14f + w) / 2
        image(canvas, fan, x + 23f, 301f, 46f, if (s.fanOn) icon else dim)
        style(regular, size, if (s.fanOn) ink else dim); canvas.drawText(s.fan, x + 60f, 301f + middle(), text)
    }

    /** From a middle line to the baseline, the capitals centred on it. */
    private fun middle() = text.textSize * .711f / 2

    private fun image(canvas: Canvas, d: Drawable, cx: Float, cy: Float, size: Float, colour: Int) {
        d.setTint(colour)
        d.setBounds((cx - size / 2).toInt(), (cy - size / 2).toInt(), (cx + size / 2).toInt(), (cy + size / 2).toInt())
        d.draw(canvas)
    }
}
