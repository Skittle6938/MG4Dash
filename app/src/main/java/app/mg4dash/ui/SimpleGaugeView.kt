package app.mg4dash.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import app.mg4dash.R
import app.mg4dash.system.Units
import java.util.Locale
import kotlin.math.roundToInt

/** What a gauge shows: the power on a dial ([DriftPowerGaugeView]), or something on a [SimpleGaugeView]; [energy]: drawn by [EnergyGauges]. */
enum class GaugeKind(val titleRes: Int, val energy: Boolean = false) {
    DIAL(R.string.sg_title),
    CONSUMPTION(R.string.wc_consumption),
    BATTERY(R.string.vh_battery),
    HISTORY(R.string.chg_history, energy = true),
    LIVE(R.string.sg_t_live, energy = true),
    ORB(R.string.sg_t_orb, energy = true),
}

/**
 * The simple gauges of the Vehicle page: one arc, one big value and two facts under it, or those of the drive's energy ([EnergyGauges]).
 * In the colours of the gauges' look ([GaugeLook]), straight on their card; nothing written under 20 sp, and only the value moves.
 */
class SimpleGaugeView(context: Context) : View(context) {
    /** The colour it is drawn on, its card's, and the look as given, before it was made for it. */
    internal val page = simplePaneColour(context)
    private var asked: DriftGaugeThemes.ResolvedTheme? = null
    var kind = GaugeKind.CONSUMPTION; set(v) { if (field != v) { field = v; energy.reset(); describe(); invalidate() } }
    var theme = DriftGaugeThemes.onPage(GaugeLook().theme(Gauge.CONSUMPTION, null), page); set(v) { if (asked != v) { asked = v; field = DriftGaugeThemes.onPage(v, page); invalidate() } }
    var snapshot = GaugeSnapshot(); set(v) { if (field != v) { field = v; describe(); invalidate() } }

    internal val d = resources.displayMetrics.density
    internal val sp = resources.displayMetrics.scaledDensity
    internal val locale: Locale get() = resources.configuration.locales[0]
    internal val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { fontFeatureSettings = "tnum" }
    internal val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val regular = Typeface.create("sans-serif", Typeface.NORMAL)
    private val r = RectF()
    private val energy = EnergyGauges(this)
    private val strip = GaugeStrip(context, d, sp)

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES; describe() }

    /** The value, its unit, where the arc goes to (0 to 1), its colour, the two facts under it. */
    private class Shown(val value: String, val unit: String, val to: Float, val colour: Int, val facts: List<Pair<String, String>>)

    internal fun text(res: Int) = context.getString(res)
    internal fun power(kw: Float?): Pair<String, String> = (if (kw == null) "—" else minus(kw) + DriftGaugeMath.formatKw(kw, locale)) to "kW"
    /** The regeneration, as a negative power. */
    private fun minus(kw: Float) = if (kw < -0.05f) "−" else ""
    internal fun cons(per100: Float?) = DriftGaugeMath.formatConsNumber(per100, snapshot.miles, locale)

    private fun shown(): Shown {
        val s = snapshot
        return when (kind) {
            GaugeKind.CONSUMPTION -> {
                val c = s.consPer100
                val to = c?.let { (it / CONS_FULL).coerceIn(0f, 1f) } ?: 0f
                Shown(cons(c), Units.consUnit(context), to, when { c == null || c < 20f -> theme.cruise; c < 28f -> theme.boost; else -> theme.redline },
                    listOf(text(R.string.sg_trip) to cons(s.tripAvgPer100), text(R.string.wc_power) to power(s.powerKw).let { "${it.first} ${it.second}" }))
            }
            else -> {
                val soc = s.socPercent?.takeIf { it.isFinite() }
                Shown(soc?.roundToInt()?.toString() ?: "—", "%", ((soc ?: 0f) / 100f).coerceIn(0f, 1f), when { soc == null || soc > 20f -> theme.charge; soc > 10f -> theme.boost; else -> theme.redline },
                    listOf(text(R.string.vh_range) to (s.rangeKm?.let { "${Units.dist(context, it.toFloat()).roundToInt()} ${Units.distUnit(context)}" } ?: "—"),
                        "12 V" to (s.battery12V?.let { String.format(locale, "%.1f V", it) } ?: "—")))
            }
        }
    }

    /** Written at [size] sp, smaller when it does not fit in [room] px, never under 20 sp. */
    internal fun write(c: Canvas, t: String, x: Float, y: Float, size: Float, colour: Int, room: Float, align: Paint.Align = Paint.Align.CENTER, face: Typeface = regular) {
        words.typeface = face; words.color = colour; words.textAlign = align; words.textSize = size * sp
        while (words.textSize > MIN_SP * sp && words.measureText(t) > room) words.textSize = (words.textSize - sp).coerceAtLeast(MIN_SP * sp)
        var shownText = t
        while (shownText.length > 2 && words.measureText(shownText) > room) shownText = shownText.dropLast(2).trimEnd() + "…"
        c.drawText(shownText, x, y, words)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); if (w < 40 * d || h < 40 * d) return
        val free = h - GaugeStrip.room(theme, d)
        if (kind.energy) energy.draw(c, w, free) else arc(c, w, free, shown())
        if (free < h) strip.draw(c, w, free + GaugeStrip.above(d), h - GaugeStrip.under(d), snapshot.energy, energy.kw ?: snapshot.powerKw, theme, still = !isAttachedToWindow)
    }

    private fun arc(c: Canvas, w: Float, h: Float, s: Shown) {
        val top = 22 * d; val facts = 74 * d
        // The arc opens at the bottom: it is 1.5 radius high
        val thick = 20 * d
        val radius = minOf((h - top - facts - thick) / 1.5f, w * 0.42f).coerceAtLeast(40 * d)
        val cx = w / 2; val cy = top + thick / 2 + radius
        r.set(cx - radius, cy - radius, cx + radius, cy + radius)
        line.strokeWidth = thick; line.color = theme.trackOff
        c.drawArc(r, START, SWEEP, false, line)
        if (s.to > 0.004f) { line.color = s.colour; c.drawArc(r, START, SWEEP * s.to, false, line) }
        val size = (radius * 0.72f / sp).coerceIn(34f, 110f)
        val room = (radius - thick) * 1.75f
        write(c, s.value, cx, cy + size * sp * 0.22f, size, theme.textHero, room, face = medium)
        write(c, s.unit, cx, cy + size * sp * 0.22f + 42 * d, 22f, theme.textSub, room)
        s.facts.forEachIndexed { i, (name, value) ->
            val x = w * if (i == 0) 0.25f else 0.75f
            write(c, name, x, h - 48 * d, 20f, theme.textSub, w * 0.44f)
            write(c, value, x, h - 18 * d, 26f, theme.textHero, w * 0.44f, face = medium)
        }
    }

    private fun describe() {
        contentDescription = "${text(kind.titleRes)}: " + if (kind.energy) energy.said() else shown().let { "${it.value} ${it.unit}" }
    }

    private companion object {
        const val MIN_SP = 20f
        const val START = 150f
        const val SWEEP = 240f
        /** kWh/100 km. */
        const val CONS_FULL = 40f
    }
}
