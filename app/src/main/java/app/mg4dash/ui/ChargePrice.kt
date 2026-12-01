package app.mg4dash.ui

import android.app.Activity
import app.mg4dash.R
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargeSession

/**
 * A session's price (owner Q5, Q6, 01/12/2026): one default price (the Trips page's kWh price) for slow charges, and for
 * a given session its own: a price per kWh, the total paid, or free. Asked on the card from the start of a fast charge.
 */
object ChargePrice {
    private fun parse(v: String): Float? = v.replace(',', '.').replace("€", "").trim().toFloatOrNull()?.takeIf { it >= 0f && it < 1000f }

    fun ask(a: Activity, s: ChargeSession, done: () -> Unit = {}) {
        val def = TripText.price(a)
        val labels = mutableListOf<CharSequence>(a.getString(R.string.chg_price_kwh), a.getString(R.string.chg_price_total), a.getString(R.string.chg_free))
        if (def != null) labels += a.getString(R.string.chg_price_default, ChargeText.perKwh(def))
        labels += a.getString(R.string.chg_price_none)
        val selected = when {
            s.free -> 2
            s.paid != null -> 1
            s.price != null && s.price == def -> 3
            s.price != null -> 0
            else -> -1
        }
        Windows.pick(a, a.getString(R.string.chg_price_title), labels, selected = selected, sub = ChargeText.title(a, s)) { i ->
            when (labels[i]) {
                labels[0] -> Ask.show(a, a.getString(R.string.chg_price_kwh), s.pricePerKwh?.takeIf { s.paid == null && !s.free }?.let { ChargeText.f2(it) } ?: "", secret = false, number = true) { v ->
                    parse(v)?.let { ChargeLog.setPrice(a, s.id, it, null, false); done() }
                }
                labels[1] -> Ask.show(a, a.getString(R.string.chg_price_total), s.paid?.let { ChargeText.f2(it) } ?: "", secret = false, number = true) { v ->
                    parse(v)?.let { ChargeLog.setPrice(a, s.id, null, it, false); done() }
                }
                labels[2] -> { ChargeLog.setPrice(a, s.id, null, null, true); done() }
                else -> {
                    val none = i == labels.lastIndex
                    ChargeLog.setPrice(a, s.id, if (none) null else def, null, false); done()
                }
            }
        }
    }
}
