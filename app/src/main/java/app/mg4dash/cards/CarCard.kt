package app.mg4dash.cards

import android.content.Context
import android.content.Intent
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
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
import app.mg4dash.showroom.PlugData
import app.mg4dash.showroom.PlugLayer
import app.mg4dash.showroom.PlugMode
import app.mg4dash.showroom.PlugTimeline
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.Units
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.Themes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * "Car" card (#171, validated mock-up 04/12): the driver's car as on the Vehicle page (its look, three-quarter view or
 * profile, its left windows and lamps), the four tyre pressures under its wheels, the battery and the range, the
 * padlock and the windows' commands on the right. A charge or a V2L starting while it is shown plays the plug film
 * (the flap opens, the plug comes from the right, the current's dashes run). A touch opens the Vehicle page, or the
 * Energy page during a charge or a V2L. Laid out in the mock-up's units (a 594 × 410 card), medium or tall place.
 */
class CarCard(context: Context) : FrameLayout(context), HomeCard {
    override val card = HomeSlots.Card.CAR
    override val view: View get() = this

    private val look = CarLook(context)
    private val light = Themes.isLight(context)
    // A feathered edge and a light on the floor in both themes, so the car does not look stuck on the card (v9)
    private val car = CarImage(context).apply { reflection = false; floorH = 0f; softEdge = true }
    private val lights = HeadLights(context).apply { dark = !light }
    private val plug by lazy { PlugLayer(context) }
    private val timeline by lazy { PlugData.get(context).let { PlugTimeline(it.rest, it.dock, it.frameTimes) } }
    private val live = CardScope()

    private fun tv(colorRes: Int, value: Boolean = false) = TextView(context).apply {
        setTextColor(Themes.color(context, colorRes)); maxLines = 1; includeFontPadding = false
        if (value) typeface = Themes.valueFont(context)
    }

    /** The gear engaged (P R N D, the parking telltale in P), hidden when unreadable, or plugged in (the line is the charge's). */
    private val gear = app.mg4dash.showroom.GearView(context, app.mg4dash.ui.Kit(context)).apply { visibility = View.GONE }
    private val tyres = List(4) { tv(R.color.text_value, value = true) }
    private val frontPair = pair(tyres[0], tyres[1])
    private val rearPair = pair(tyres[2], tyres[3])
    private val percent = tv(R.color.text_value, value = true)
    private val plugText = tv(R.color.text_value).apply { alpha = 0f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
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

    private fun pair(a: TextView, b: TextView) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(a); addView(b)
    }

    init {
        clipChildren = true
        addView(car, LayoutParams(-1, -1))
        addView(lights, LayoutParams(-1, -1))
        addView(frontPair, LayoutParams(-2, -2)); addView(rearPair, LayoutParams(-2, -2))
        addView(battery, LayoutParams(-2, -2))
        addView(gear, LayoutParams(-2, -2))
        // The whole card takes the touch (a swipe still changes card in its place); the column keeps its own touches
        isClickable = true
        setOnClickListener {
            val page = if (mode != null) EnergyActivity::class.java else VehicleActivity::class.java
            context.startActivity(Intent(context, page).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
        car.overlay = { canvas, bmp, cfg -> mode?.let { m -> plug.draw(canvas, car.box, bmp, cfg.view, cfg.paint, m, timeline.phase(now())) } }
        car.onPainted = { car.invalidate() }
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
    internal val rearPressures: View get() = rearPair

    /** The car render's frame in the card (tests). */
    internal val carBox: android.graphics.RectF get() = car.box

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // The mock-up's units, the card fitted whole in its place: a medium place is shorter with the bottom bar (04/12)
        val w = MeasureSpec.getSize(widthMeasureSpec); val h = MeasureSpec.getSize(heightMeasureSpec)
        val u = if (h > 0) minOf(w / MOCK_W, h / MOCK_H) else w / MOCK_W
        if (u > 0f && u != unit) {
            unit = u
            column(u)
            fun px(v: TextView, size: Float) = v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * u)
            tyres.forEach { px(it, 20f) }   // 6 % smaller, with the car
            tyres[1].setPadding((12 * u).toInt(), 0, 0, 0); tyres[3].setPadding((12 * u).toInt(), 0, 0, 0)
            px(percent, 46f); px(plugText, 20f); px(range, 20f)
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
        // The mock-up's frame centred in the place (wider than it with the bottom bar): its right edge
        val ox = ((width - MOCK_W * u) / 2f).coerceAtLeast(0f)
        val w = ox + MOCK_W * u
        if (w <= 0f || u <= 0f) return
        // A tall place: the medium card's content, centred
        val oy = ((height - MOCK_H * u) / 2f).coerceAtLeast(0f)
        // The padlock's top at the card's margin: the column keeps room above it for the halo (14 of its 72.5)
        // The padlock's top at the card's margin (the column keeps room above it for the halo), the windows' bar down
        // to the card's bottom margin (v9)
        col?.let { c ->
            val top = (oy + PAD_T * u - 68f * u * 14f / OpeningsColumn.BUTTON_DP).toInt()
            val bottom = (oy + (MOCK_H - PAD_B) * u).toInt()
            c.measure(MeasureSpec.makeMeasureSpec((76f * u).toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(bottom - top, MeasureSpec.EXACTLY))
            c.layout((w - (PAD_R + 76f) * u).toInt(), top, (w - PAD_R * u).toInt(), bottom)
        }
        // The gear, bottom right on the percentage's line, as on the Vehicle page (the mock-up's 224 × 54)
        val gs = GEAR_W * u / gear.measuredWidth.coerceAtLeast(1)
        gear.pivotX = gear.measuredWidth.toFloat(); gear.pivotY = gear.measuredHeight.toFloat()
        gear.scaleX = gs; gear.scaleY = gs
        val gr = (w - (PAD_R + 76f + 12f) * u).toInt(); val gb = (oy + (MOCK_H - PAD_B) * u).toInt()
        gear.layout(gr - gear.measuredWidth, gb - gear.measuredHeight, gr, gb)
        // The battery block, bottom left
        val bh = battery.measuredHeight
        val bTop = oy + (MOCK_H - PAD_B) * u - bh
        battery.layout((ox + PAD_L * u).toInt(), bTop.toInt(), (ox + PAD_L * u).toInt() + battery.measuredWidth, bTop.toInt() + bh)

        val q = look.threeQuarter
        val view = if (q) PaintShop.View.Q34 else PaintShop.View.SIDE
        val m = PaintShop.meta(context).getValue(view)
        val an = m.anchors
        fun pt(key: String, part: String, i: Int) = an.getJSONObject(key).getJSONArray(part).getDouble(i).toFloat()
        // About 470 units wide, its left 14 from the card's edge; the plug's whole film (it goes to the picture's right
        // edge) ends before the buttons' column (484, the column at 498): smaller in three-quarter view (#171, 04/12).
        // Centred in height above the battery block, pressures included
        val (left, top, right) = if (q) Triple(166f, 79f, 1442f) else Triple(61f, 31f, 1782f)
        // Centred in the free room (owner, 04/12): from the card's inner left edge to the column, from the top to the
        // bottom line, at the mock-up's size; the plug's film may go on behind the column (drawn over it)
        val cxU = (PAD_L + (MOCK_W - PAD_R - 76f)) / 2f
        val k = CAR_W / (right - left) * u
        val gF = pt("front", "ground", 1); val gR = pt("rear", "ground", 1)
        val labelH = frontPair.measuredHeight.toFloat()
        val gap = 6f * u
        val group = (maxOf(gF, gR) - top) * k + gap + labelH
        val room = bTop - (oy + PAD_T * u) - 8f * u
        val y0 = oy + PAD_T * u + ((room - group) / 2f).coerceAtLeast(0f)
        val bx = ox + cxU * u - (left + right) / 2f * k
        val by = y0 - top * k
        car.box.set(bx, by, bx + m.w * k, by + m.h * k)
        car.groundY = by + gF * k
        // The floor's light: under the car, 6 % in from each end, its bottom 10 below the lower wheels (v9)
        val vl = bx + left * k; val vr = bx + right * k; val gy = by + maxOf(gF, gR) * k
        // Tinted by the car's paint (owner, 04/12: "joli et ça intègre bien")
        car.floorColor = look.paint.hex and 0xFFFFFF
        car.floorRect = android.graphics.RectF(vl + (vr - vl) * .06f, gy + 10f * u - 34f * u, vr - (vr - vl) * .06f, gy + 10f * u)
        lights.box.set(car.box); lights.threeQuarter = q; lights.invalidate()
        car.show(look.config(view), (m.w * k).toInt())
        fun under(p: LinearLayout, wheel: String, ground: Float) {
            // Under its wheel, never under the column (the rear pair in three-quarter view)
            val x = (bx + pt(wheel, "c", 0) * k - p.measuredWidth / 2f).coerceAtMost(w - (PAD_R + 76f + 6f) * u - p.measuredWidth)
            val y = by + ground * k + gap
            p.layout(x.toInt(), y.toInt(), x.toInt() + p.measuredWidth, y.toInt() + p.measuredHeight)
        }
        under(frontPair, "front", gF); under(rearPair, "rear", gR)
        car.invalidate()
    }

    // ── Life ──

    override fun shown(on: Boolean) {
        if (!on) { live.set(false) {}; stopTicking(); return }
        timeline.reset()
        live.set(true) {
            launch { CarBridge.state.collect { render(it) } }
            launch { while (true) { readOpenings(); delay(1_000) } }
            launch { while (true) { readTyres(); delay(5_000) } }
            launch { while (true) { if (mode != null) readPower(); delay(3_000) } }
        }
        requestLayout()
    }

    private var mode: PlugMode? = null
    private var kw: Float? = null

    private fun render(s: VehicleState) {
        percent.text = s.batteryPercent?.let { "$it %" } ?: "—"
        range.text = s.rangeKm?.let { Units.distText(context, it.toFloat()) } ?: "—"
        setMode(debugMode ?: modeOf(s))
    }

    private fun setMode(m: PlugMode?) {
        val was = mode
        val t = now()
        val film = timeline.update(m, t)
        mode = timeline.mode
        showGear(gearNow)
        if (mode != was) { kw = null; showPower(); readPowerSoon() }
        val view = if (look.threeQuarter) PaintShop.View.Q34 else PaintShop.View.SIDE
        val cur = mode
        when {
            cur == null -> { plug.release(); stopTicking(); plugText.alpha = 0f; car.invalidate() }
            film -> kotlinx.coroutines.MainScope().launch {
                val ok = withContext(Dispatchers.Default) { plug.prepare(view, cur) }
                if (timeline.mode != cur) return@launch
                if (ok) timeline.begin(now()) else timeline.skip(now())
                tick()
            }
            mode != was -> kotlinx.coroutines.MainScope().launch {
                withContext(Dispatchers.Default) { plug.docked(view, cur) }
                tick()
            }
        }
    }

    // ── The film's frames ──

    private var ticking = false
    private val ticker = Runnable { ticking = false; tick() }

    private fun stopTicking() { removeCallbacks(ticker); ticking = false }

    private fun tick() {
        mode ?: return
        val t = now()
        val p = timeline.phase(t)
        plugText.alpha = when (p) { is PlugTimeline.Phase.Docked -> (p.sinceMs / TEXT_FADE_MS).coerceIn(0f, 1f); else -> 0f }
        if (timeline.filmDone(t)) plug.release()
        car.invalidate()
        if (ticking || !live.running) return
        ticking = true
        // At every frame while something moves; the dashes alone at 30 frames per second
        val settling = p !is PlugTimeline.Phase.Docked || PlugLayer.settling(p.sinceMs / 1000f) || !car.settled
        if (settling) postOnAnimation(ticker) else postDelayed(ticker, 33)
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

    /** Pressure (kPa) and sensor state: FL, FR, RL, RR. */
    private suspend fun readTyres() {
        val data = withContext(Dispatchers.IO) {
            (0..3).map { i -> CarProps.getInt(0x21401553 + i) to CarProps.getInt(0x21401557 + i) }
        }
        data.forEachIndexed { i, (kpa, state) ->
            val p = kpa?.takeIf { it in 50..600 }
            tyres[i].text = pressure(p)
            tyres[i].setTextColor(TyreStatus.color(TyreStatus.from(p, state), light, Themes.color(context, R.color.text_value), Themes.color(context, R.color.accent_danger)))
        }
        frontPair.requestLayout()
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
        stopTicking()
    }

    companion object {
        const val MOCK_W = 594f
        const val MOCK_H = 410f
        const val PAD_T = 16f
        const val PAD_R = 20f
        const val PAD_B = 18f
        const val PAD_L = 22f
        const val CAR_W = 440f   // the mock-up's 470, a little smaller (owner, 04/12)
        /** The gear block's width in the mock-up (its telltale, its gap and four letters). */
        const val GEAR_W = 224f
        const val TEXT_FADE_MS = 350f
        /** Debug builds: `am broadcast -a app.mg4dash.debug.PLUG --es mode charge|v2l|off --ef kw 11`. */
        const val DEBUG_PLUG = "app.mg4dash.debug.PLUG"
        @JvmField var debugMode: PlugMode? = null
        @JvmField var debugKw: Float? = null

        /** What the car is doing: V2L, a charge, or neither. */
        fun modeOf(s: VehicleState): PlugMode? = when {
            VehicleState.isDischarging(s) -> PlugMode.V2L
            VehicleState.isCharging(s.chargeStatus) -> PlugMode.CHARGE
            else -> null
        }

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
