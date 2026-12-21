package app.mg4dash.cards

import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.CarWindows
import app.mg4dash.car.VehicleState
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.showroom.CarImage
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.HeadLights
import app.mg4dash.showroom.OpeningsColumn
import app.mg4dash.showroom.PaintShop
import app.mg4dash.showroom.PlugAnimation
import app.mg4dash.showroom.PlugMode
import app.mg4dash.showroom.PlugState
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.Units
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import app.mg4dash.ui.edge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * "Car" card (#171, validated mock-up 04/12): the driver's car as on the Vehicle page (its look, three-quarter view or
 * profile, its left windows and lamps), the four tyre pressures under its wheels, the battery and the range, the
 * padlock and the windows' commands on the right. Connecting the cable plays the plug film. The current's dashes
 * run while charging or discharging. A touch opens the Vehicle page, or the
 * Energy page during a charge or a V2L. Laid out in the mock-up's units (a 594 × 410 card), medium or tall place.
 * Its options (#178, long press, per profile, both off by default): the padlock and windows hidden, the car then larger
 * and centred; the live power under the car, in READY only.
 */
class CarCard(context: Context) : FrameLayout(context), HomeCard {
    override val card = HomeSlots.Card.CAR
    override val view: View get() = this

    private val look = CarLook(context)
    private val light = Themes.isLight(context)
    // A faded outline in both themes so the car does not look stuck on the card; in the dark theme a light on the floor
    // in the paint's colour, in the light theme only the wheels' contact shadows (05/12, #178)
    private val car = CarImage(context).apply { reflection = false }
    private val lights = HeadLights(context).apply { dark = !light; car = this@CarCard.car }
    /** #182: the indicators blinking on the car, its wheels turning with its speed. */
    private val motion = app.mg4dash.showroom.CarMotion(context).apply {
        picture = { car.picture }; settled = { car.settled }; config = { car.shown }; appear = { car.appear() }; car.followers.add(this)
    }
    private val live = CardScope()

    private fun tv(colorRes: Int, value: Boolean = false) = TextView(context).apply {
        setTextColor(Themes.color(context, colorRes)); maxLines = 1; includeFontPadding = false
        if (value) typeface = Themes.valueFont(context)
    }

    /** The gear engaged (P R N D, the parking telltale in P), hidden when unreadable, or plugged in (the line is the charge's). */
    private val gear = app.mg4dash.showroom.GearView(context, app.mg4dash.ui.Kit(context)).apply { visibility = View.GONE }
    /** Left / right label above each tyre (#246), localized and compact. */
    private val sides = List(4) { i ->
        tv(R.color.text_title).apply {
            text = context.getString(if (i % 2 == 0) R.string.cc_tyre_left else R.string.cc_tyre_right)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }
    }
    private val tyres = List(4) { tv(R.color.text_value, value = true) }
    /** Each tyre's temperature under its pressure (19:17), "28°"; an option, on by default. */
    private val temps = List(4) { tv(R.color.text_sub, value = true).apply { visibility = View.GONE } }
    private val cells = List(4) { i ->
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(tyres[i]); addView(temps[i])
        }
    }
    private val dividers = List(2) {
        View(context).apply { setBackgroundColor(ColorUtils.setAlphaComponent(Themes.color(context, R.color.text_title), 0x40)) }
    }
    private val frontPair = pair(sides[0], cells[0], dividers[0], cells[1], sides[1])
    private val rearPair = pair(sides[2], cells[2], dividers[1], cells[3], sides[3])
    private val percent = tv(R.color.text_value, value = true)
    private val plugText = tv(R.color.text_value).apply { alpha = 0f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
    private val plug = PlugAnimation(car, dashScale = 1.5f) { since ->
        plugText.alpha = since?.let { (it / TEXT_FADE_MS).coerceIn(0f, 1f) } ?: 0f
    }
    private val range = tv(R.color.text_sub)
    private val battery = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL   // baselines aligned: the charge text on the percentage's line
            addView(percent); addView(plugText)
        })
        addView(range)
    }
    /** The padlock and windows' column, built at the card's scale ([column]). */
    private var col: OpeningsColumn? = null
    private var lockedNow: Boolean? = null
    private var windowsNow: List<Float?> = listOf(null, null, null, null)
    private var windowsShown = BuildConfig.MOCK

    // ── #178: the card's options ──

    private val opts = CardPrefs(context, HomeSlots.Card.CAR)
    /** The padlock and windows' column hidden: the car larger and centred in its room. */
    private var hideOpenings = opts.bool(HIDE_OPENINGS, false)
    /** The live power bar under the car (in READY only). */
    private var livePower = opts.bool(LIVE_POWER, false)
    /** The tyres' temperatures under their pressures (19:17: an option, on by default). */
    private var tyreTemps = opts.bool(TYRE_TEMPS, true)
    /** #182: the indicators and the wheels animated (an option, on by default since 19:59). */
    private var animations = opts.bool(ANIMATIONS, true)
    /** The power bar shown now: the option on, READY, and no charge or V2L. */
    private var powerShown = false
    private val bar by lazy {
        app.mg4dash.ui.PowerBar(context).apply {
            showScale = false
            val p = app.mg4dash.system.Prefs(context)
            configureFor(p.batteryModel, p.xpower)
            maxDrawKw = maxOf(maxDrawKw, p.raw.getFloat("power_scale_kw", 0f))
            visibility = View.GONE
        }
    }
    private val barKw by lazy { tv(R.color.text_value, value = true).apply { visibility = View.GONE } }

    /** The animations' option as read for the current profile (tests). */
    internal val animated: Boolean get() = animations
    /** The indicator the car shows now (tests). */
    internal val motionSignal get() = motion.shownSignal
    internal val motionBrake get() = motion.shownBrake

    override fun options(popup: app.mg4dash.ui.OptionsPopup): app.mg4dash.ui.OptionsPopup = popup
        .toggle(context.getString(R.string.cc_opt_hide), context.getString(R.string.cc_opt_hide_desc), { hideOpenings }) {
            opts.setBool(HIDE_OPENINGS, it); readOptions()
        }
        .toggle(context.getString(R.string.cc_opt_power), context.getString(R.string.cc_opt_power_desc), { livePower }) {
            opts.setBool(LIVE_POWER, it); readOptions(); if (it) readLiveSoon()
        }
        // #224: the same setting as the Power card's, here too for who uses only this card
        .toggle(context.getString(R.string.st_instant_cons), context.getString(R.string.st_instant_cons_desc), { app.mg4dash.system.Prefs(context).instantCons }) {
            app.mg4dash.system.Prefs(context).instantCons = it; readLiveSoon()
        }
        .toggle(context.getString(R.string.cc_opt_temps), context.getString(R.string.cc_opt_temps_desc), { tyreTemps }) {
            opts.setBool(TYRE_TEMPS, it); readOptions(); if (it) readTyresSoon()
        }
        .toggle(context.getString(R.string.cc_opt_motion), context.getString(R.string.cc_opt_motion_desc), { animations }) {
            opts.setBool(ANIMATIONS, it); readOptions()
        }

    /** The options as stored for the current profile (read again when the card is shown: a profile may have changed). */
    private fun readOptions() {
        hideOpenings = opts.bool(HIDE_OPENINGS, false)
        livePower = opts.bool(LIVE_POWER, false)
        animations = opts.bool(ANIMATIONS, true)
        val tempsWere = tyreTemps
        tyreTemps = opts.bool(TYRE_TEMPS, true)
        if (!tyreTemps) showTemps(listOf(null, null, null, null)) else if (!tempsWere) showTemps(tempsNow)
        if (!animations) motion.stop()
        col?.visibility = if (hideOpenings) View.GONE else View.VISIBLE
        if (!livePower) showLivePower(false, null)
        requestLayout()
    }

    /** #224: the instant consumption instead of the kW, when chosen (the Power card's setting). */
    private val instant = app.mg4dash.energy.InstantCons()

    private fun showLivePower(on: Boolean, kw: Float?, kmh: Float? = null) {
        if (on) {
            val v = kw?.takeIf { kotlin.math.abs(it) >= .05f } ?: 0f
            bar.kw = v
            val cons = if (!app.mg4dash.system.Prefs(context).instantCons) { instant.clear(); null }
                else instant.add(android.os.SystemClock.elapsedRealtime(), kw, kmh)
            barKw.text = if (cons != null) smallUnit(app.mg4dash.energy.InstantCons.text(cons, app.mg4dash.system.Units.miles(context)))
                else (if (v < 0f) "−" else "") + power(kotlin.math.abs(v)) + " kW"
            barKw.setTextColor(Themes.color(context, if (v < 0f) R.color.accent_energy else R.color.text_value))
        } else instant.clear()
        if (on == powerShown) return
        powerShown = on
        bar.visibility = if (on) View.VISIBLE else View.GONE
        barKw.visibility = bar.visibility
        requestLayout()
    }

    /** "14.2 kWh/100": the unit smaller, as the energy card shows it, the value keeping the room. */
    private fun smallUnit(t: String): CharSequence {
        val i = t.lastIndexOf(' ').takeIf { it > 0 } ?: return t
        return android.text.SpannableString(t).apply { setSpan(android.text.style.RelativeSizeSpan(0.55f), i, t.length, 0) }
    }

    private fun readLiveSoon() { if (live.running) kotlinx.coroutines.MainScope().launch { readLive() } }

    /** The battery's power, signed (negative while regenerating), and READY: once a second while the option is on. */
    private suspend fun readLive() {
        if (!livePower) return
        val (ready, kw) = withContext(Dispatchers.IO) {
            if (BuildConfig.MOCK) true to debugLiveKw
            else try {
                val r = app.mg4dash.car.ReadyState.ready()
                val v = CarProps.getFloat(CarProps.BMS_PACK_VOL)?.takeIf { it in 100f..900f }
                val a = CarProps.getFloat(CarProps.BMS_PACK_CRNT)
                r to (if (v != null && a != null) v * a / 1000f else null)
            } catch (_: Exception) { null to null }
        }
        showLivePower(ready == true && mode == null, kw, if (BuildConfig.MOCK) debugSpeed ?: CarBridge.state.value.speedKmh else app.mg4dash.energy.InstantCons.speedNow())
    }

    private fun pair(leftTag: View, left: View, div: View, right: View, rightTag: View) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(leftTag)
        addView(left)
        addView(div, LinearLayout.LayoutParams(1, LinearLayout.LayoutParams.MATCH_PARENT))
        addView(right)
        addView(rightTag)
    }

    /** Theme-adapted axle pill (#246): filled without outline in Soft, subtle chip with border in Classic. */
    private fun pairBackground(u: Float) = GradientDrawable().apply {
        setColor(Themes.color(context, R.color.button_idle))
        cornerRadius = (if (Soft.on(context)) 16f else 11f) * u
        edge(context, (1f * u).toInt().coerceAtLeast(1), Themes.color(context, R.color.panel_border))
    }

    init {
        clipChildren = true
        addView(car, LayoutParams(-1, -1))
        addView(lights, LayoutParams(-1, -1))
        addView(motion, LayoutParams(-1, -1))
        addView(frontPair, LayoutParams(-2, -2)); addView(rearPair, LayoutParams(-2, -2))
        addView(battery, LayoutParams(-2, -2))
        addView(gear, LayoutParams(-2, -2))
        addView(bar, LayoutParams(-1, -1)); addView(barKw, LayoutParams(-2, -2))
        // The whole card takes the touch (a swipe still changes card in its place); the column keeps its own touches
        isClickable = true
        setOnClickListener {
            val page = if (mode != null) EnergyActivity::class.java else VehicleActivity::class.java
            context.startActivity(Intent(context, page).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
        car.onPainted = { car.invalidate(); motion.pictureChanged(); plug.pictureChanged() }
        // The tyre pressures with the car, never before it (07/12)
        car.onAppear = { a -> frontPair.alpha = a; rearPair.alpha = a }
        frontPair.alpha = 0f; rearPair.alpha = 0f
        tyres.forEach { it.text = "—" }
    }

    private fun now() = android.os.SystemClock.uptimeMillis()

    // ── Layout: the mock-up's units ──

    /** The column of the mock-up's [u] units: built again when the card's scale changes. */
    private fun column(u: Float) {
        val px = (68f * u); val w = (76f * u).toInt()
        col?.let { removeView(it) }
        val c = OpeningsColumn(context,
            onLock = { val l = lockedNow; kotlinx.coroutines.MainScope().launch(Dispatchers.IO) { if (l != null) CarBridge.setDoors(!l) else CarBridge.lockDoors() } },
            onWindows = { open -> CarWindows.all(open, "card") },
            onStop = { CarWindows.stopAll("card") },
            compact = OpeningsColumn.Compact(px, w) { store -> memory(store) })
        c.locked = lockedNow; c.windows = windowsNow; c.windowsShown = windowsShown; c.moving = CarWindows.moving
        c.memorySet = WindowMemory.get(context) != null
        c.visibility = if (hideOpenings) View.GONE else View.VISIBLE
        addView(c, LayoutParams(w, -2))
        col = c
    }

    private var gearNow: Int? = null

    private fun showGear(raw: Int?) {
        gearNow = raw?.takeIf { it in 1..4 }
        gear.gear = gearNow
        gear.visibility = if (gearNow != null && mode == null) View.VISIBLE else View.GONE
    }

    /** C: a long press stores the four windows' positions, a short touch puts them back there. */
    private fun memory(store: Boolean) = WindowMemory.press(context, store) { col?.memorySet = true }

    private var unit = 0f
    /** The gear block's bounds on the card, as drawn (scaled), and the windows' column's (tests). */
    internal val gearBounds: android.graphics.RectF get() = android.graphics.RectF(
        gear.right - gear.width * gear.scaleX, gear.bottom - gear.height * gear.scaleY, gear.right.toFloat(), gear.bottom.toFloat())
    internal val columnBounds: android.graphics.RectF? get() = col?.let { android.graphics.RectF(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }

    /** The car's and the column's views (tests: the column drawn over the car's film). */
    internal val carView: View get() = car
    internal val columnView: View? get() = col
    internal val frontPressures: View get() = frontPair
    internal val rearPressures: View get() = rearPair
    /** The live power's value as shown, null when the row is hidden (tests). */
    internal val powerRow: String? get() = if (powerShown) barKw.text.toString() else null
    /** The live power bar's bounds when shown (tests). */
    internal val powerBounds: android.graphics.RectF? get() = if (powerShown) android.graphics.RectF(
        bar.left.toFloat(), minOf(bar.top, barKw.top).toFloat(), barKw.right.toFloat(), maxOf(bar.bottom, barKw.bottom).toFloat()
    ) else null

    /** The car render's frame in the card (tests). */
    internal val carBox: android.graphics.RectF get() = car.box

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // The mock-up's units from the place's width (texts at 20 or more whatever the height); a shorter or wider place
        // moves the blocks to its edges and only the car gets smaller (04/12)
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val u = (w / MOCK_W).coerceIn(1f, 1.2f)
        if (w > 0 && u != unit) {
            unit = u
            column(u)
            fun px(v: TextView, size: Float) = v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * u)
            sides.forEach { px(it, 12f) }
            tyres.forEach { px(it, 19f) }
            temps.forEach { px(it, 16f) }
            val cellMin = (36 * u).toInt()
            cells.forEach { it.minimumWidth = cellMin }
            val tagGap = (5 * u).toInt()
            listOf(0, 2).forEach { (sides[it].layoutParams as? LinearLayout.LayoutParams)?.rightMargin = tagGap }
            listOf(1, 3).forEach { (sides[it].layoutParams as? LinearLayout.LayoutParams)?.leftMargin = tagGap }
            val padH = (9 * u).toInt(); val padV = (3 * u).toInt()
            listOf(frontPair, rearPair).forEach {
                it.background = pairBackground(u)
                it.setPadding(padH, padV, padH, padV)
            }
            val divH = (7 * u).toInt(); val divV = (2 * u).toInt()
            dividers.forEach { (it.layoutParams as? LinearLayout.LayoutParams)?.setMargins(divH, divV, divH, divV) }
            px(percent, 46f); px(plugText, 20f); px(range, 20f); px(barKw, 26f)
            plugText.setPadding((14 * u).toInt(), 0, 0, 0)
            (range.layoutParams as? LinearLayout.LayoutParams)?.topMargin = (4 * u).toInt()
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        place()
    }

    private fun place() {
        val u = unit
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f || u <= 0f) return
        // The padlock and windows' column against the right edge, its bar down to the bottom margin (v9); the column
        // keeps room above the padlock for its halo. Hidden (#178): the room goes to the car, the gear to the edge
        val colLeft = if (hideOpenings) w - PAD_R * u else w - (PAD_R + 76f) * u
        col?.let { c ->
            val top = (PAD_T * u - 68f * u * 14f / OpeningsColumn.BUTTON_DP).toInt()
            val bottom = (h - PAD_B * u).toInt()
            c.measure(MeasureSpec.makeMeasureSpec((76f * u).toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(bottom - top, MeasureSpec.EXACTLY))
            c.layout(colLeft.toInt(), top, (w - PAD_R * u).toInt(), bottom)
        }
        // The gear, bottom right against the column, on the percentage's line (the mock-up's 224 × 54)
        val gs = GEAR_W * u / gear.measuredWidth.coerceAtLeast(1)
        gear.pivotX = gear.measuredWidth.toFloat(); gear.pivotY = gear.measuredHeight.toFloat()
        gear.scaleX = gs; gear.scaleY = gs
        val gr = (colLeft - (if (hideOpenings) 0f else 12f) * u).toInt(); val gb = (h - PAD_B * u).toInt()
        gear.layout(gr - gear.measuredWidth, gb - gear.measuredHeight, gr, gb)
        // The battery block, bottom left
        val bh = battery.measuredHeight
        val bTop = h - PAD_B * u - bh
        battery.layout((PAD_L * u).toInt(), bTop.toInt(), (PAD_L * u).toInt() + battery.measuredWidth, bTop.toInt() + bh)
        // The free room: from the inner left edge to the column, from the top margin to the bottom line
        val lineTop = minOf(bTop, gb - gear.measuredHeight * gs)
        val freeL = PAD_L * u; val freeR = colLeft; val freeT = PAD_T * u; var freeB = lineTop - 5f * u
        // #178: the live power above the bottom line, the whole free width, its value on the right; the car above it
        if (powerShown) {
            val rowH = BAR_H * u
            val rowB = lineTop - 10f * u; val rowT = rowB - rowH
            barKw.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
            val tw = barKw.measuredWidth; val mid = rowT + rowH / 2f
            barKw.layout((freeR - tw).toInt(), (mid - barKw.measuredHeight / 2f).toInt(), freeR.toInt(), (mid + barKw.measuredHeight / 2f).toInt())
            val barR = (freeR - tw - 14f * u).toInt()
            bar.measure(MeasureSpec.makeMeasureSpec(barR - freeL.toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rowH.toInt(), MeasureSpec.EXACTLY))
            bar.layout(freeL.toInt(), rowT.toInt(), barR, rowB.toInt())
            freeB = rowT - 6f * u
        }

        val q = look.threeQuarter
        val view = if (q) PaintShop.View.Q34 else PaintShop.View.SIDE
        val m = PaintShop.meta(context).getValue(view)
        val an = m.anchors
        fun pt(key: String, part: String, i: Int) = an.getJSONObject(key).getJSONArray(part).getDouble(i).toFloat()
        val (left, top, right) = if (q) Triple(166f, 79f, 1442f) else Triple(61f, 31f, 1782f)
        val gF = pt("front", "ground", 1); val gR = pt("rear", "ground", 1)
        val labelH = maxOf(frontPair.measuredHeight, rearPair.measuredHeight).toFloat()
        val gap = 4f * u
        // The car at its size (CAR_W units wide), smaller only when the free room is too short or too narrow; the
        // car and its pressures centred in it; the plug's film may go on behind the column (drawn over it)
        fun scaleOf(three: Boolean): Float {
            val v = if (three) PaintShop.View.Q34 else PaintShop.View.SIDE
            val a = PaintShop.meta(context).getValue(v).anchors
            fun g(key: String) = a.getJSONObject(key).getJSONArray("ground").getDouble(1).toFloat()
            val (l, t, r) = if (three) Triple(166f, 79f, 1442f) else Triple(61f, 31f, 1782f)
            val kWide = minOf((if (hideOpenings) CAR_W_ALONE else CAR_W) * u, freeR - freeL) / (r - l)
            val kTall = (freeB - freeT - gap - labelH).coerceAtLeast(1f) / (maxOf(g("front"), g("rear")) - t)
            return minOf(kWide, kTall)
        }
        val k = scaleOf(q)
        // The other view painted ahead, so switching between three-quarter and profile is immediate (07/12)
        val other = if (q) PaintShop.View.SIDE else PaintShop.View.Q34
        car.preload(look.config(other), (PaintShop.meta(context).getValue(other).w * scaleOf(!q)).toInt())
        val group = (maxOf(gF, gR) - top) * k + gap + labelH
        val y0 = freeT + ((freeB - freeT - group) / 2f).coerceAtLeast(0f)
        val bx = (freeL + freeR) / 2f - (left + right) / 2f * k
        val by = y0 - top * k
        car.box.set(bx, by, bx + m.w * k, by + m.h * k)
        car.groundY = by + gF * k
        // The mirror on the floor in profile, as on the Vehicle page (05/12)
        car.reflection = !q
        lights.box.set(car.box); lights.threeQuarter = q; lights.invalidate()
        motion.box.set(car.box); motion.threeQuarter = q; motion.invalidate()
        car.show(look.config(view), (m.w * k).toInt())
        // Under each wheel, clamped inside the free width and pushed apart if a short card brings both boxes together (#246)
        val maxR = colLeft - (if (hideOpenings) 0f else 6f) * u
        val fw = frontPair.measuredWidth.toFloat(); val rw = rearPair.measuredWidth.toFloat()
        var fx = (bx + pt("front", "c", 0) * k - fw / 2f).coerceIn(freeL, (maxR - fw).coerceAtLeast(freeL))
        var rx = (bx + pt("rear", "c", 0) * k - rw / 2f).coerceIn(freeL, (maxR - rw).coerceAtLeast(freeL))
        val pairGap = 8f * u
        if (fx + fw + pairGap > rx) {
            val mid = (fx + fw / 2f + rx + rw / 2f) / 2f
            val total = fw + pairGap + rw
            val start = (mid - total / 2f).coerceIn(freeL, (maxR - total).coerceAtLeast(freeL))
            fx = start
            rx = (start + fw + pairGap).coerceAtMost((maxR - rw).coerceAtLeast(freeL))
        }
        val fy = by + gF * k + gap
        val ry = by + gR * k + gap
        frontPair.layout(fx.toInt(), fy.toInt(), fx.toInt() + frontPair.measuredWidth, fy.toInt() + frontPair.measuredHeight)
        rearPair.layout(rx.toInt(), ry.toInt(), rx.toInt() + rearPair.measuredWidth, ry.toInt() + rearPair.measuredHeight)
        car.invalidate()
    }

    // ── Life ──

    override fun shown(on: Boolean) {
        if (!on) { live.set(false) {}; plug.stop(); motion.stop(); return }
        readOptions()
        live.set(true) {
            launch { CarBridge.state.collect { render(it) } }
            launch { while (true) { readOpenings(); delay(1_000) } }
            launch { while (true) { readTyres(); delay(5_000) } }
            launch { while (true) { if (mode != null) readPower(); delay(3_000) } }
            launch { while (true) { if (livePower) readLive(); delay(1_000) } }
            launch { while (true) { if (animations) readMotion(); delay(MOTION_MS) } }
        }
        requestLayout()
    }

    private var mode: PlugMode? = null
    private var kw: Float? = null

    private fun render(s: VehicleState) {
        percent.text = app.mg4dash.system.TrueSocStore.shownPercent(s)?.let { "$it %" } ?: "—"
        range.text = s.rangeKm?.let { Units.distText(context, it.toFloat()) } ?: "—"
        val cable = debugMode?.let { PlugState(true, it, true) } ?: PlugState.from(s)
        val previous = mode
        mode = cable.mode.takeIf { cable.flowing }
        showGear(gearNow)
        if (mode != previous) { kw = null; showPower(); readPowerSoon() }
        if (live.running) plug.update(cable)
    }

    private fun showPower() {
        val m = mode
        val text = when (m) {
            PlugMode.CHARGE -> context.getString(R.string.cc_charging, power(kw))
            PlugMode.V2L -> context.getString(R.string.cc_v2l, power(kw))
            null -> ""
        }
        plugText.text = text
        plugText.setTextColor(plugColor(m, light))
    }

    private fun readPowerSoon() { if (mode != null && live.running) kotlinx.coroutines.MainScope().launch { readPower() } }

    /** The battery's power as on the Energy page: pack voltage × current. */
    private suspend fun readPower() {
        val v = debugKw ?: withContext(Dispatchers.IO) {
            val volt = CarProps.getFloat(CarProps.BMS_PACK_VOL); val amp = CarProps.getFloat(CarProps.BMS_PACK_CRNT)
            if (volt != null && amp != null) kotlin.math.abs(volt * amp / 1000f) else null
        }
        kw = v?.takeIf { it >= .1f }
        showPower()
    }

    private suspend fun readOpenings() {
        val (windows, locked, lit) = withContext(Dispatchers.IO) {
            if (BuildConfig.MOCK) Triple(VehicleActivity.MOCK_WINDOWS, VehicleActivity.MOCK_LOCKED, VehicleActivity.MOCK_LIGHTS)
            else try {
                Triple(CarWindows.positions(), CarBridge.doorsLocked(),
                    CarProps.readAny(VehicleActivity.SIDE_LIGHTS).let { it.isNotEmpty() && it != "0" && it != "false" })
            } catch (_: Exception) { Triple(listOf<Float?>(null, null, null, null), null, false) }
        }
        val g = withContext(Dispatchers.IO) { if (BuildConfig.MOCK) VehicleActivity.MOCK_GEAR else try { app.mg4dash.car.ReadyState.gearRaw() } catch (_: Exception) { null } }
        showGear(g)
        lockedNow = locked; windowsNow = windows; windowsShown = BuildConfig.MOCK || CarWindows.available
        col?.let { c -> c.windows = windows; c.locked = locked; c.moving = CarWindows.moving; c.windowsShown = windowsShown }
        car.showWindows(windows[0], windows[2])
        lights.lightsOn = lit
        // The look chosen on the Vehicle page (view, paint): followed while shown
        val cfg = look.config(if (look.threeQuarter) PaintShop.View.Q34 else PaintShop.View.SIDE)
        if (cfg != lastLook) { lastLook = cfg; requestLayout() }
    }

    private var lastLook: PaintShop.Config? = null

    private var turnSeen: Int? = null
    private var braking = false

    /**
     * #182, with its option on and while the card is shown, never in maintenance: the indicators (0x21409326: 1 left, 2 right)
     * the brake pedal's pressure (the stop lights) and the speed, four times a second; the gear (R) comes with the openings, once a second. The hazard lights cannot be
     * shown on the MG4 (07/12): no property of its firmware follows them (0x11400e03 is not declared, 0x21209324/25 are the
     * turn lamps' validity flags), so nothing else is read.
     */
    private suspend fun readMotion() {
        if (app.mg4dash.system.Maintenance.on(context)) { motion.setSignal(app.mg4dash.showroom.CarMotion.Signal.NONE); motion.setBrake(false); braking = false; motion.setMotion(0f, false); return }
        val (turn, speed, pedal) = readMotionNow()
        braking = app.mg4dash.showroom.CarMotion.brakeOf(pedal, braking)
        motion.setBrake(braking)
        // The raw value logged at each change
        if (turnSeen != turn) {
            turnSeen = turn
            app.mg4dash.system.Log.i("CarCard", "indicators: 0x21409326 = $turn")
        }
        motion.setSignal(app.mg4dash.showroom.CarMotion.signalOf(turn))
        motion.setMotion(speed, gearNow == GEAR_R)
    }

    private fun readTyresSoon() { if (live.running) kotlinx.coroutines.MainScope().launch { readTyres() } }

    /** The temperatures last read (°C, null unknown): FL, FR, RL, RR. */
    private var tempsNow: List<Int?> = listOf(null, null, null, null)

    /**
     * The temperatures under the pressures, "28°" (19:17): none with the option off or none known; one unknown
     * leaves its place empty so the others stay under their pressures.
     */
    private fun showTemps(t: List<Int?>) {
        val any = tyreTemps && t.any { it != null }
        temps.forEachIndexed { i, v ->
            val c = t.getOrNull(i)
            v.text = c?.let { tempText(it) } ?: ""
            v.visibility = when { !any -> View.GONE; c == null -> View.INVISIBLE; else -> View.VISIBLE }
        }
        frontPair.requestLayout(); rearPair.requestLayout(); requestLayout()
    }

    /** The tyres' temperatures as shown (tests): "" when hidden. */
    internal val tempTexts: List<String> get() = temps.map { if (it.visibility == View.VISIBLE) it.text.toString() else "" }

    /** Pressure (kPa), temperature (°C) and sensor state: FL, FR, RL, RR. */
    private suspend fun readTyres() {
        val data = withContext(Dispatchers.IO) {
            (0..3).map { i -> Triple(CarProps.getInt(0x21401553 + i), CarProps.getInt(0x21401557 + i), if (tyreTemps) CarProps.getInt(0x2140155b + i) else null) }
        }
        tempsNow = data.map { (_, _, t) -> t?.takeIf { it in -40..150 } }
        showTemps(tempsNow)
        data.forEachIndexed { i, (kpa, state, _) ->
            val p = kpa?.takeIf { it in 50..600 }
            tyres[i].text = pressure(p)
            tyres[i].setTextColor(TyreStatus.color(TyreStatus.from(p, state), light, Themes.color(context, R.color.text_value), Themes.color(context, R.color.accent_danger)))
        }
        frontPair.requestLayout(); rearPair.requestLayout(); requestLayout()
    }

    // ── A debug way to show the plug without a charger (debug builds only) ──

    private val debugReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            debugMode = when (i.getStringExtra("mode")) { "charge" -> PlugMode.CHARGE; "v2l" -> PlugMode.V2L; else -> null }
            debugKw = if (i.hasExtra("kw")) i.getFloatExtra("kw", 0f) else null
            render(CarBridge.state.value)
            readPowerSoon()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (BuildConfig.DEBUG) androidx.core.content.ContextCompat.registerReceiver(context, debugReceiver,
            android.content.IntentFilter(DEBUG_PLUG), androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (BuildConfig.DEBUG) try { context.unregisterReceiver(debugReceiver) } catch (_: Exception) {}
        plug.stop()
    }

    companion object {
        const val MOCK_W = 594f
        const val PAD_T = 16f
        const val PAD_R = 20f
        const val PAD_B = 18f
        const val PAD_L = 22f
        const val CAR_W = 440f   // the mock-up's 470, a little smaller (04/12)
        /** The car's width with the padlock and windows hidden (#178): 20 % larger. */
        const val CAR_W_ALONE = CAR_W * 1.2f
        /** The live power's row height (#178): the bar without its scale, the value beside it. */
        const val BAR_H = 22f
        const val HIDE_OPENINGS = "hide_openings"
        const val LIVE_POWER = "live_power"
        /** #182's option: the indicators and wheels animated; on by default (19:59). */
        const val ANIMATIONS = "animations"
        /** The tyres' temperatures under their pressures; on by default. */
        const val TYRE_TEMPS = "tyre_temps"

        /** A tyre's temperature as the card shows it, as its pressure: the number alone, "28°". */
        fun tempText(c: Int) = "$c°"
        /** Mock builds (screens, tests): the live power shown. */
        @JvmField var debugLiveKw: Float? = 0f
        /** The gear block's width in the mock-up (its telltale, its gap and four letters). */
        const val GEAR_W = 224f
        const val TEXT_FADE_MS = 350f
        /** #182: the indicators' and the speed's reading period while the card is shown. */
        const val MOTION_MS = 250L
        const val TURN = 0x21409326
        /** SENSOR_BRAKE_PEDAL_DRIVER_APPLIED_PRESSURE (its validity flag 0x214015a3 stays 0 pressed or not, 07/12: not used). */
        const val BRAKE_PRESSURE = 0x2140159d
        /** GearView's R. */
        const val GEAR_R = 2
        /**
         * The indicators, the speed and the brake pedal's pressure, read off the main thread: the car card's and the
         * Vehicle page's car (07/12). The brake pedal's pressure (22:13: the stop lights); a property the car does
         * not list is dropped at its first failed read.
         */
        suspend fun readMotionNow(): Triple<Int?, Float?, Int?> = withContext(Dispatchers.IO) {
            if (BuildConfig.MOCK) readMotionValues({ if (it == TURN) debugTurn else CarProps.getInt(it) }) {
                debugSpeed ?: CarBridge.state.value.speedKmh
            } else readMotionValues(CarProps::getInt, CarBridge::readSpeed)
        }

        /** A missing property on one firmware must not suppress the other animations. */
        internal fun readMotionValues(readInt: (Int) -> Int?, readSpeed: () -> Float?): Triple<Int?, Float?, Int?> {
            val pedal = try { readInt(BRAKE_PRESSURE) } catch (_: Exception) { null }
            val turn = try { readInt(TURN) } catch (_: Exception) { null }
            val speed = try { readSpeed() } catch (_: Exception) { null }
            return Triple(turn, speed, pedal)
        }

        /** Mock builds (screens, tests): the indicators and the speed. */
        @JvmField var debugTurn: Int? = null
        @JvmField var debugSpeed: Float? = null
        /** Debug builds: `am broadcast -a app.mg4dash.debug.PLUG --es mode charge|v2l|off --ef kw 11`. */
        const val DEBUG_PLUG = "app.mg4dash.debug.PLUG"
        @JvmField var debugMode: PlugMode? = null
        @JvmField var debugKw: Float? = null

        /** What the car is doing: V2L, a charge, or neither. */

        /** A pressure in bar, two decimals, the language's separator ("2,52"); "—" when unknown. */
        fun pressure(kpa: Int?, locale: Locale = Locale.getDefault()): String =
            kpa?.let { String.format(locale, "%.2f", it / 100f) } ?: "—"

        /** "11", "7,4", "1,8": whole from 20 kW or when its tenth is 0 (as the mock-up), else to the tenth; "—" when unknown. */
        fun power(kw: Float?, locale: Locale = Locale.getDefault()): String = kw?.let {
            val tenths = Math.round(it * 10)
            if (it >= 20f || tenths % 10 == 0) Math.round(it).toString() else String.format(locale, "%.1f", tenths / 10f)
        } ?: "—"

        /** The charge text's colour: green while charging, orange in V2L, darker in the light theme. */
        fun plugColor(m: PlugMode?, light: Boolean): Int = when (m) {
            PlugMode.CHARGE -> if (light) 0xFF1B8A4C.toInt() else 0xFF3DDC84.toInt()
            PlugMode.V2L -> if (light) 0xFFB35C00.toInt() else 0xFFFF9F43.toInt()
            null -> 0
        }
    }
}

/** The windows' stored position (C on the car card, 04/12): FL FR RL RR, 0 closed to 1 open, per profile. */
object WindowMemory {
    private fun prefs(c: Context) = CardPrefs(c, HomeSlots.Card.CAR)

    fun get(c: Context): List<Float>? = prefs(c).string("windows", null)?.let { decode(it) }

    /**
     * C pressed (home card, Vehicle page): [store] (a long press) saves the four positions, refused with a message if
     * one is unknown, then [stored]; a short touch puts the windows back there, or says how to store one.
     */
    fun press(c: Context, store: Boolean, stored: () -> Unit = {}) {
        val ac = c.applicationContext
        if (!store) {
            val target = get(ac) ?: return app.mg4dash.ui.Toasts.show(ac, app.mg4dash.R.string.cc_memory_hint)
            CarWindows.moveTo(target, "C"); return
        }
        kotlinx.coroutines.MainScope().launch {
            val pos = withContext(Dispatchers.IO) { if (BuildConfig.MOCK) VehicleActivity.MOCK_WINDOWS else CarWindows.positions() }
            val known = pos.takeIf { p -> p.size == 4 && p.all { it != null } }?.map { it!! }
                ?: return@launch app.mg4dash.ui.Toasts.show(ac, app.mg4dash.R.string.cc_memory_unknown)
            set(ac, known)
            stored()
            app.mg4dash.ui.Toasts.show(ac, app.mg4dash.R.string.cc_memory_saved)
        }
    }

    fun set(c: Context, positions: List<Float>) = prefs(c).setString("windows", encode(positions))

    internal fun encode(p: List<Float>) = p.joinToString(",") { String.format(java.util.Locale.US, "%.3f", it.coerceIn(0f, 1f)) }

    internal fun decode(s: String): List<Float>? = s.split(',').mapNotNull { it.trim().toFloatOrNull() }
        .takeIf { it.size == 4 }?.map { it.coerceIn(0f, 1f) }
}
