package app.mg4dash

import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.ui.Dock
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.put
import app.mg4dash.ui.titleSpacing
import java.util.Locale

/** Removes the full power animation (Power card hidden, or home rebuilt). */
internal fun MainActivity.dropPowerFx() {
    powerFx?.let { fxHost?.overlay?.remove(it); it.onBadge = null; it.stop() }
    powerFx = null; fxHost = null
}

internal fun MainActivity.startBoost() {
    if (fxBoost) return
    val f = frameOf(Card.POWER) ?: return
    fxBoost = true
    boostFrame = f
    app.mg4dash.system.Log.i("Power", "full power: Power card shown during the animation")
    showFrame(f)
}

internal fun MainActivity.endBoost() {
    if (!fxBoost) return
    fxBoost = false
    val f = boostFrame
    boostFrame = null
    f?.let { showFrame(it) }
}

/** The driver changes the card of the Power card's place: no going back. */
internal fun MainActivity.cancelBoost(f: MainActivity.SlotFrame) {
    if (boostFrame !== f) return
    fxBoost = false
    boostFrame = null
}

internal fun MainActivity.statColumn(title: String, value: String, valueSp: Float = 28f, valueColor: Int = color(R.color.text_value)) =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        addView(TextView(this@statColumn).apply {
            text = value; setTextColor(valueColor); setTextSize(TypedValue.COMPLEX_UNIT_SP, valueSp)
            fontFeatureSettings = "tnum"; maxLines = 1; gravity = Gravity.CENTER
        })
        addView(TextView(this@statColumn).apply {
            text = title; setTextColor(color(R.color.text_title)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            titleSpacing = 0.12f; maxLines = 1; gravity = Gravity.CENTER; Soft.words(this)
        })
    }

internal fun MainActivity.kwh(v: Float) = String.format(Locale.getDefault(), "%.1f", v)

internal fun MainActivity.renderTripEnergy() {
    val g = secondary[Card.TRIP]?.grid ?: return
    val t = app.mg4dash.energy.EnergyMonitor.sinceStart.value
    val ok = t.outKwh > 0f
    val key = "$ok ${t.driveKwh} ${t.climKwh} ${t.heatKwh} ${t.accKwh} ${t.outKwh}"
    if (key == tripShown && g.childCount > 0) return
    tripShown = key
    g.removeAllViews()
    g.orientation = LinearLayout.VERTICAL
    // Readable at a glance: a big coloured bar and the percentages; the detail is on the Energy page.
    val d = resources.displayMetrics.density
    val parts = listOfNotNull(
        Triple(R.string.sw_drive, t.driveKwh, color(R.color.accent_energy)),
        Triple(R.string.sw_clim, t.climKwh, color(R.color.accent_cold)),
        Triple(R.string.sw_batt, t.heatKwh, color(R.color.accent_battery)).takeIf { t.heatKwh >= app.mg4dash.energy.EnergyMonitor.HEAT_SHOWN_KWH },
        Triple(R.string.sw_acc, t.accKwh, color(R.color.accent_heat)),
    )
    g.addView(app.mg4dash.ui.StackedBar(this).apply {
        this.parts = if (ok) parts.map { app.mg4dash.ui.StackedBar.Part(it.second, it.third) } else emptyList()
    }, LinearLayout.LayoutParams(-1, (34 * d).toInt()).apply { marginStart = (8 * d).toInt(); marginEnd = (8 * d).toInt() })
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    parts.forEach { (label, v, c) ->
        row.addView(statColumn(getString(label), if (ok) "${Math.round(v / t.outKwh * 100)} %" else "—", 38f, c),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }
    g.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * d).toInt() })
}

internal fun MainActivity.buildPower() {
    val g = secondary[Card.POWER]?.grid ?: return
    powerBuilt = true
    g.removeAllViews()
    g.orientation = LinearLayout.VERTICAL
    val d = resources.displayMetrics.density
    // Same presentation as trip energy: big bar, then the large numbers
    powerBar = app.mg4dash.ui.PowerBar(this).apply {
        // Scale by model (motor power: 51 kWh 170 hp / 125 kW, 64 kWh 204 hp / 150 kW,
        // 77 kWh 245 hp / 180 kW), plus a margin for losses; it widens by itself if the
        // car draws more (XPower 435 hp / 320 kW), in 50 kW steps, and remembers it.
        configureFor(prefs.batteryModel, prefs.xpower)
        maxDrawKw = maxOf(maxDrawKw, prefs.raw.getFloat("power_scale_kw", 0f))
        onScale = { prefs.raw.edit().putFloat("power_scale_kw", it).apply() }
    }
    g.addView(powerBar, LinearLayout.LayoutParams(-1, (40 * d).toInt()).apply { marginStart = (8 * d).toInt(); marginEnd = (8 * d).toInt() })
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val left = statColumn(getString(R.string.sw_drawn), "—", 38f)
    powerValue = left.getChildAt(0) as TextView; powerLabel = left.getChildAt(1) as TextView
    // A long label ("INSTANT CONSUMPTION", #224) smaller rather than cut
    powerLabel?.let { it.layoutParams = LinearLayout.LayoutParams(-1, -2); app.mg4dash.ui.FitText.apply(it, 18f, 14f) }
    val right = statColumn(getString(R.string.sw_trip_avg), "—", 38f)
    powerAvg = right.getChildAt(0) as TextView
    row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    row.addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    g.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * d).toInt() })
    // Detail: voltage, current (green when recovering), centred in the space left under the numbers
    powerExtra = TextView(this).apply {
        setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); gravity = Gravity.CENTER
        fontFeatureSettings = "tnum"
    }
    g.addView(powerExtra, LinearLayout.LayoutParams(-1, 0, 1f))
}

/** Full power animation (settings) of the Power card: the peak replaces the voltage · current line. */
internal fun MainActivity.ensurePowerFx() {
    if (cardPower || powerFx != null) return
    powerFx = app.mg4dash.ui.PowerFx(this).also { fx ->
        // The peak is at the top of the screen, the widget's own line stays (06/12); at the end, back to the
        // card shown before (not while the animation is drawing)
        fx.onBadge = { on -> if (!on) b.root.post { endBoost() } }
    }
}

/**
 * "Power" energy card (#29, setting): no drive mode, KERS or average consumption at
 * the top; the range moves to the right, the live power bar under the battery one,
 * then kW on the left, voltage · current in the centre, kWh/100 on the right. It takes the place of
 * the scrolling widget's Power page, full power animation included.
 */
/** Bottom bar (Full layout): the energy card is shorter, smaller numbers (#43). */
internal fun MainActivity.compactEnergyCard() {
    val d = resources.displayMetrics.density
    b.battery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 46f)
    b.range.setTextSize(TypedValue.COMPLEX_UNIT_SP, 25f)
    b.consumption.setTextSize(TypedValue.COMPLEX_UNIT_SP, 25f)
    b.consAvgLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
    b.rangePlug.layoutParams = b.rangePlug.layoutParams.apply { height = (18 * d).toInt() }
    b.batteryGauge.layoutParams = b.batteryGauge.layoutParams.apply { height = (52 * d).toInt() }
}

internal fun MainActivity.buildPowerEnergyCard() {
    val d = resources.displayMetrics.density
    (b.driveMode.parent as View).visibility = View.GONE
    (b.consumption.parent as View).visibility = View.GONE
    (b.range.parent as LinearLayout).gravity = Gravity.END
    (b.chargeState.parent as View).visibility = View.GONE
    // More vertical room: slightly smaller numbers, lower battery bar
    // % and km at the same size, units at half size, pin at the numbers' height (#29)
    b.battery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
    b.range.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f); b.range.typeface = b.battery.typeface
    // Numbers close to the bar (#29), solid plug with a lightning bolt, more readable marks
    (b.battery.parent as LinearLayout).gravity = Gravity.BOTTOM
    // Solid plug with a lightning bolt, reduced so km + plug match the % height (#29)
    // Long thick cable, under the full width of the km; same gap with the bar as the % (#29)
    b.rangePlug.setImageResource(R.drawable.ic_range_plug_bolt_long)
    b.rangePlug.layoutParams = (b.rangePlug.layoutParams as LinearLayout.LayoutParams).apply {
        width = (110 * d).toInt(); height = (20 * d).toInt(); topMargin = (2 * d).toInt(); bottomMargin = (9 * d).toInt()
    }
    b.batteryGauge.smallSp = 16f; b.batteryGauge.tickSp = 15f
    // No icon before the km (#29)
    b.rangePlug.visibility = View.GONE
    // The km always on the % line (23/11): with little height both texts are cut to the row, and the km's
    // logo moved its line down; its baseline is set on the %'s after each layout
    (b.battery.parent as View).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignRange() }
    b.range.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignRange() }
    (b.batteryGauge.layoutParams as LinearLayout.LayoutParams).apply { height = (62 * d).toInt(); bottomMargin = (-2 * d).toInt() }
    val card = b.energyCard
    val at = card.indexOfChild(b.batteryGauge) + 1
    powerBar = app.mg4dash.ui.PowerBar(this).apply {
        configureFor(prefs.batteryModel, prefs.xpower)
        maxDrawKw = maxOf(maxDrawKw, prefs.raw.getFloat("power_scale_kw", 0f))
        onScale = { prefs.raw.edit().putFloat("power_scale_kw", it).apply() }
        labelSp = 15f
    }
    card.addView(powerBar, at, LinearLayout.LayoutParams(-1, (42 * d).toInt()).apply { topMargin = (4 * d).toInt() })
    val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    fun tv(sp: Float, colorRes: Int, g: Int) = TextView(this).apply {
        setTextColor(color(colorRes)); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); gravity = g; maxLines = 1; fontFeatureSettings = "tnum"
    }
    powerValue = tv(26f, R.color.text_value, Gravity.START)
    // V · A on one line, 50 % larger than before (#29), reduced only if room is short
    powerExtra = tv(22f, R.color.text_value, Gravity.CENTER).apply {
        maxLines = 1
        setAutoSizeTextTypeUniformWithConfiguration(12, 22, 1, TypedValue.COMPLEX_UNIT_SP)
    }
    powerAvg = tv(26f, R.color.text_value, Gravity.END)
    // A tap anywhere on the card changes the consumption, and the range with it (#29); a long press anywhere opens
    // its options (21/11: before, only the right half took the tap, and there the long press was lost)
    card.setOnClickListener { nextConsSource() }
    powerLabel = null
    row.addView(powerValue, LinearLayout.LayoutParams(-2, -2))
    row.addView(powerExtra, LinearLayout.LayoutParams(0, -2, 1f))
    row.addView(powerAvg, LinearLayout.LayoutParams(-2, -2))
    card.addView(row, at + 1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * d).toInt() })
    // V / A optional (#29): without them, kW and average consumption take the space and grow
    val va = prefs.powerVa
    if (!va) { powerExtra?.visibility = View.INVISIBLE; powerValue?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f); powerAvg?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f) }
    else row.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or_, _ -> if (r - l != or_ - ol && r > l) v.post { fixVaSize(r - l) } }
    powerFx = app.mg4dash.ui.PowerFx(this)
    // Bottom bar (Full layout): shorter card, everything tightened (#43)
    if (!mapLayout && !Dock.vertical(this)) {
        b.battery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
        b.range.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
        b.rangePlug.layoutParams = (b.rangePlug.layoutParams as LinearLayout.LayoutParams).apply { height = (16 * d).toInt(); bottomMargin = (6 * d).toInt() }
        b.batteryGauge.layoutParams = (b.batteryGauge.layoutParams as LinearLayout.LayoutParams).apply { height = (50 * d).toInt() }
        powerBar?.layoutParams = (powerBar?.layoutParams as LinearLayout.LayoutParams).apply { height = (36 * d).toInt(); topMargin = 0 }
        (row.layoutParams as LinearLayout.LayoutParams).topMargin = (2 * d).toInt()
        b.chargeAction.layoutParams = b.chargeAction.layoutParams.apply { height = (36 * d).toInt() }
        val sz = if (va) 22f else 28f
        powerValue?.setTextSize(TypedValue.COMPLEX_UNIT_SP, sz); powerAvg?.setTextSize(TypedValue.COMPLEX_UNIT_SP, sz)
    }
}

/** The km's baseline on the %'s (power card): a shift only, the row's layout untouched. */
internal fun MainActivity.alignRange() {
    val r = b.range; val p = r.parent as? View ?: return
    if (b.battery.height == 0 || r.height == 0) return
    val want = b.battery.top + b.battery.baseline
    val has = p.top + r.top + r.baseline
    val dy = (want - has).toFloat()
    if (r.translationY != dy) r.translationY = dy
}

/**
 * Fixed size V / A line (#29): kW and average consumption take the width of their longest
 * values, and V / A the size that fits its longest line in what remains. It no longer
 * shrinks when the numbers change.
 */
internal fun MainActivity.fixVaSize(rowW: Int) {
    val pv = powerValue ?: return; val pa = powerAvg ?: return; val ex = powerExtra ?: return
    val unit = android.graphics.Paint(pv.paint).apply { textSize = (powerBar?.labelSp ?: 15f) * resources.displayMetrics.scaledDensity }
    val wv = (pv.paint.measureText("188.8") + unit.measureText(" kW")).toInt() + 2
    // With the logo of the consumption shown (#29)
    val wa = (pa.textSize * MainActivity.CONS_ICON + pa.paint.measureText(" 88.8") + unit.measureText(" kWh/100")).toInt() + 2
    (pv.layoutParams as LinearLayout.LayoutParams).width = wv
    (pa.layoutParams as LinearLayout.LayoutParams).width = wa
    ex.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
    val room = rowW - wv - wa - (12 * resources.displayMetrics.density)
    val probe = android.graphics.Paint(ex.paint).apply { textSize = 22f * resources.displayMetrics.scaledDensity }
    val worst = probe.measureText("888 V  ·  888 min   |   888.8 A  ·  888.8 max")
    val sp = (22f * minOf(1f, room / worst)).coerceAtLeast(12f)
    ex.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    pv.requestLayout()
}

/** kW and kWh/100 units at the size of the power bar's marks (#29). */
internal fun MainActivity.scaleUnitText(t: CharSequence): CharSequence {
    val i = t.lastIndexOf(' ').takeIf { it > 0 } ?: return t
    val sp = powerBar?.labelSp ?: 15f
    return android.text.SpannableString(t).apply { setSpan(android.text.style.AbsoluteSizeSpan(sp.toInt(), true), i, t.length, 0) }
}

/** Unit (after the last space) at half size: "79.7 %", "347 km". */
internal fun MainActivity.halfUnit(t: CharSequence): CharSequence {
    val i = t.lastIndexOf(' ').takeIf { it > 0 } ?: return t
    return android.text.SpannableString(t).apply { setSpan(android.text.style.RelativeSizeSpan(0.5f), i, t.length, 0) }
}

/** kWh/100 km of [src] now; null while unknown (under 0.5 km, no km driven yet). */
internal fun MainActivity.consNow(src: MainActivity.ConsSource): Float? = when (src) {
    MainActivity.ConsSource.CHARGE -> app.mg4dash.energy.EnergyMonitor.sinceCharge.value.per100
    MainActivity.ConsSource.TRIP -> app.mg4dash.energy.EnergyMonitor.sinceStart.value.per100
    MainActivity.ConsSource.LAST_KM -> app.mg4dash.energy.EnergyMonitor.lastKm.value
    MainActivity.ConsSource.CAR -> carImpliedCons() ?: carCons
}?.takeIf { it in 3f..60f }

/** kWh/100 km of [src] as shown on the card, and the range with it. */
internal fun MainActivity.consOf(src: MainActivity.ConsSource): Float? {
    if (src == MainActivity.ConsSource.CAR) return consNow(src)
    val now = android.os.SystemClock.elapsedRealtime()
    val held = consShown[src]
    if (held != null && held.second != null && now - held.first < MainActivity.CONS_REFRESH_MS) return held.second
    // Within ±0.5 kWh/100 of the one shown, the shown one stays, and the range computed from it (#29),
    // but for 1 min at most: then the fresh one shows even if closer
    val since = consSince[src] ?: now
    val fresh = consNow(src)
    return app.mg4dash.energy.ConsHold.held(held?.second, fresh, now - since).also {
        if (it == fresh) consSince[src] = now
        consShown[src] = now to it
    }
}

/**
 * The car's consumption: the one its range assumes, energy left ÷ range announced by the car, so that the
 * SAIC logo's kWh/100 and km agree. Its own "recent consumption" property is only kept while either is unknown.
 */
internal fun MainActivity.carImpliedCons(): Float? {
    val s = CarBridge.state.value
    val km = s.rangeKm?.takeIf { it > 5 } ?: return null
    // The car's range counts on the car's %
    val left = energyLeft(s, shown = false) ?: return null
    return left / km * 100f
}

/**
 * Energy left (kWh): charge level × estimated health × new usable capacity, as on the Vehicle page. The level
 * [shown] (the true SOC with its option on) for MG4Dash's own range, the car's for what the car's range assumes.
 */
internal fun MainActivity.energyLeft(s: VehicleState, shown: Boolean = true): Float? {
    val soc = (if (shown) app.mg4dash.system.TrueSocStore.shown(s) else app.mg4dash.system.TrueSocStore.car(s)) ?: return null
    val now = android.os.SystemClock.uptimeMillis()
    if (sohAt == 0L || now - sohAt > 60_000L) { sohAt = now; sohPercent = app.mg4dash.energy.BatteryCapacity.health(this)?.percent }
    return soc / 100f * (sohPercent ?: 100f) / 100f * app.mg4dash.energy.BatteryCapacity.nominal(this)
}

/** Range of the power card: from the chosen consumption; the car's with SAIC, or while that consumption is unknown. */
internal fun MainActivity.powerRange(s: VehicleState): CharSequence {
    val src = consSource
    val cons = consOf(src)?.takeIf { src != MainActivity.ConsSource.CAR }
    val left = energyLeft(s)
    val from = if (cons != null && left != null) src else MainActivity.ConsSource.CAR
    val km = if (from == src && cons != null && left != null) left / cons * 100f else s.rangeKm?.toFloat()
    val text = km?.let { app.mg4dash.system.Units.distText(this, it) } ?: "— ${app.mg4dash.system.Units.distUnit(this)}"
    return withConsIcon(from, halfUnit(text), b.range.textSize, MainActivity.RANGE_ICON)
}

/** kWh/100 of the power card, after its logo; TalkBack says which consumption it is. */
internal fun MainActivity.putPowerCons() {
    val tv = powerAvg ?: return
    val src = consSource
    val text = consOf(src)?.let { "${app.mg4dash.system.Units.consText(this, it)} ${if (app.mg4dash.system.Units.miles(this)) "mi/kWh" else "kWh/100"}" }
    tv.put(withConsIcon(src, text?.let { scaleUnitText(it) } ?: "—", tv.textSize, MainActivity.CONS_ICON))
    tv.contentDescription = getString(R.string.cd_cons_source, getString(src.label), text ?: "—")
}

/** [text] after the logo of [src], the logo's bottom on the numbers' baseline (its viewport ends at the drawing). */
internal fun MainActivity.withConsIcon(src: MainActivity.ConsSource, text: CharSequence, textPx: Float, scale: Float): CharSequence {
    val w = (textPx * scale).toInt().coerceAtLeast(1)
    val d = consIcons.getOrPut(src.ordinal * 10_000 + w) {
        ContextCompat.getDrawable(this, src.icon)!!.mutate().apply {
            setBounds(0, 0, w, w * intrinsicHeight / intrinsicWidth)
            setTint(color(R.color.text_sub))
        }
    }
    // One character per logo: the text changes with the logo, even with the same numbers
    return android.text.SpannableStringBuilder((0xE000 + src.ordinal).toChar().toString()).apply {
        setSpan(android.text.style.ImageSpan(d, android.text.style.DynamicDrawableSpan.ALIGN_BASELINE), 0, 1, 0)
        append(" ").append(text)
    }
}

/**
 * Tap on the kWh/100: next consumption, known or not yet (#29). While unknown, "—" with its logo and the car's
 * range; its value and range come by themselves once known.
 */
internal fun MainActivity.nextConsSource() {
    val all = MainActivity.ConsSource.entries
    val next = all[(consSource.ordinal + 1) % all.size]
    prefs.consSource = next.ordinal
    putPowerCons()
    b.range.put(powerRange(CarBridge.state.value))
    showConsPill(next)
}

/** Name of the consumption, with its logo, for 2 s above the kWh/100: the logos are learnt without a legend. */
internal fun MainActivity.showConsPill(src: MainActivity.ConsSource) {
    val card = b.energyCard; val anchor = powerAvg ?: return
    val d = resources.displayMetrics.density
    val pill = consPill ?: TextView(this).apply {
        setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        typeface = app.mg4dash.ui.Fonts.medium
        gravity = Gravity.CENTER_VERTICAL; maxLines = 1
        setPadding((10 * d).toInt(), 0, (14 * d).toInt(), 0)
        compoundDrawablePadding = (7 * d).toInt()
        background = android.graphics.drawable.GradientDrawable().apply {
            corners(this@showConsPill, 17 * d); setColor(color(R.color.button_idle)); edge(this@showConsPill, (1.5f * d).toInt(), color(R.color.panel_border))
        }
    }.also { consPill = it }
    pill.animate().cancel()
    card.overlay.remove(pill)
    pill.text = getString(src.label)
    val icon = ContextCompat.getDrawable(this, src.icon)!!.mutate().apply {
        val w = (20 * d).toInt(); setBounds(0, 0, w, w * intrinsicHeight / intrinsicWidth); setTint(color(R.color.text_sub))
    }
    pill.setCompoundDrawables(icon, null, null, null)
    pill.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.makeMeasureSpec((34 * d).toInt(), View.MeasureSpec.EXACTLY))
    // Right edge with the kWh/100's, just above it
    val r = android.graphics.Rect(); anchor.getDrawingRect(r); card.offsetDescendantRectToMyCoords(anchor, r)
    val right = r.right.coerceAtMost(card.width); val bottom = r.top - (2 * d).toInt()
    pill.layout(right - pill.measuredWidth, bottom - pill.measuredHeight, right, bottom)
    card.overlay.add(pill)
    pill.alpha = 0f
    pill.animate().alpha(1f).setStartDelay(0).setDuration(150).withEndAction {
        pill.animate().alpha(0f).setStartDelay(2000).setDuration(300).withEndAction { card.overlay.remove(pill) }.start()
    }.start()
}
