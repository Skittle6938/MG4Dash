package app.mg4dash.ui

import android.content.Context
import app.mg4dash.R
import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargeSession
import java.util.Locale

/** The charge history's words and numbers, the same on the card, the pages and the history (01/12/2026). */
object ChargeText {
    fun badge(k: ChargeKind) = when (k) { ChargeKind.DC -> "DC"; ChargeKind.AC -> "AC"; ChargeKind.V2L -> "V2L" }

    /** "Fast charge", "Slow charge", "V2L". */
    fun kind(c: Context, k: ChargeKind) = c.getString(when (k) { ChargeKind.DC -> R.string.chg_fast; ChargeKind.AC -> R.string.chg_slow; ChargeKind.V2L -> R.string.chg_v2l })

    /** "Fast charge in progress", "V2L in progress". */
    fun kindLive(c: Context, k: ChargeKind) = c.getString(when (k) { ChargeKind.DC -> R.string.chg_fast_live; ChargeKind.AC -> R.string.chg_slow_live; ChargeKind.V2L -> R.string.chg_v2l_live })

    /** Its name: the driver's, the place's, or the kind. */
    fun title(c: Context, s: ChargeSession) = ChargeLog.placeTitle(s) ?: kind(c, s.kind)

    fun f1(v: Float) = String.format(Locale.getDefault(), "%.1f", v)
    fun f2(v: Float) = String.format(Locale.getDefault(), "%.2f", v)

    /** kW: whole above 20 kW (fast charge), to the tenth below. */
    fun kw(v: Float?) = v?.let { if (it >= 20f) Math.round(it).toString() else f1(it) } ?: "—"

    /** "+24.7 kWh", "−5.6 kWh" for V2L. */
    fun kwhSigned(s: ChargeSession) = (if (s.kind == ChargeKind.V2L) "−" else "+") + f1(s.kwh) + " kWh"

    fun soc(v: Float?) = v?.let { Math.round(it).toString() + " %" } ?: "—"

    /** "9 → 80 %". */
    fun socRange(s: ChargeSession) = if (s.socStart != null && s.socEnd != null) "${Math.round(s.socStart)} → ${Math.round(s.socEnd)} %" else "—"

    /** "12 min", "4 h 51". */
    fun minutes(c: Context, min: Long): String = if (min < 60) c.getString(R.string.chg_min, min) else c.getString(R.string.tr_duration, min / 60, min % 60)

    fun duration(c: Context, ms: Long) = minutes(c, ms / 60_000L)

    fun time(c: Context, at: Long): String = android.text.format.DateFormat.getTimeFormat(c).format(java.util.Date(at))

    /** "Tue 1 Dec · 07:52". */
    fun date(c: Context, s: ChargeSession): String =
        java.text.SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(java.util.Date(s.start)) + " · " + time(c, s.start)

    /** "Tue 1 Dec · 07:52 · 27 min". */
    fun dateLine(c: Context, s: ChargeSession) = date(c, s) + " · " + duration(c, s.durationMs)

    /** "0.39 €/kWh". */
    fun perKwh(v: Float) = TripText.money(v) + "/kWh"

    /** Its cost, "free", or "—". */
    fun cost(c: Context, s: ChargeSession): String = when {
        s.kind == ChargeKind.V2L -> "—"
        s.free -> c.getString(R.string.chg_free)
        else -> s.cost?.let { TripText.money(it) } ?: "—"
    }

    /** About how many km the charge gave: the range the car shows, at the end minus at the start. */
    fun kmGained(c: Context, s: ChargeSession): String? {
        val a = s.rangeStart ?: return null; val b = s.rangeEnd ?: return null
        val km = b - a
        if (s.kind == ChargeKind.V2L || km <= 0) return null
        return "≈ +" + app.mg4dash.system.Units.distText(c, km.toFloat())
    }

    /** The month's line over the history: "November: 8 sessions · 226.3 kWh · 70.31 €". */
    fun monthLine(c: Context, month: String, list: List<ChargeSession>): String {
        val charged = list.filter { it.kind != ChargeKind.V2L }
        val kwh = charged.sumOf { it.kwh.toDouble() }.toFloat()
        val costs = charged.mapNotNull { it.cost }
        val n = list.size
        // "1 session", and Czech's own word for 2 to 4
        val count = when (n) { 1 -> c.getString(R.string.chg_session_one); in 2..4 -> c.getString(R.string.chg_sessions_few, n); else -> c.getString(R.string.chg_sessions, n) }
        val parts = mutableListOf(count, f1(kwh) + " kWh")
        if (costs.isNotEmpty()) parts += TripText.money(costs.sum())
        return c.getString(R.string.chg_month_line, month, parts.joinToString(" · "))
    }

    fun monthName(at: Long): String = java.text.SimpleDateFormat("LLLL yyyy", Locale.getDefault()).format(java.util.Date(at))
        .replaceFirstChar { it.titlecase(Locale.getDefault()) }
}
