package app.mg4dash.pages

import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.CabinTemp
import app.mg4dash.system.Apps
import app.mg4dash.ui.PageContent
import app.mg4dash.ui.PageHost
import app.mg4dash.ui.SegmentedGauge
import app.mg4dash.ui.Soft
import app.mg4dash.ui.TileDrawing
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.put
import app.mg4dash.ui.titleSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Climate page controller shared by [ClimateActivity] and inline [app.mg4dash.ui.PageDeck]. */
class ClimatePage(internal val host: PageHost) : PageContent {
    private companion object {
        /** The dashboard picture at 80 % of the page's width, faded into the page background over 12 % of its width (27/11). */
        const val PICTURE_SCALE = .8f
        /** 1808-wide layout units per pixel of the 2400-wide picture. */
        const val K = 1808f / 2400f
        /** The tall picture shown from this line of its 1400 (the mock-up's framing, 29/11). */
        const val TALL_FROM = 230f
        /** The seats' pills: the airflow tags' height (66 dp, the owner 29/11). */
        const val PILL_W = 140
        const val PILL_H = 66
        const val WHEEL_PILL = 72
        const val FADE = .12f
        /** Height of the temperature and fan bars (same as the climate card's), and the touch margin above and below. */
        const val BAR_DP = 18
        const val BAR_TOUCH = 14
        /** The painted cabin of the last opening: the same side, colour and theme open at once. */
        @Volatile var cached: Pair<String, android.graphics.Bitmap>? = null
        /** Over the night photo; the light theme has the day photo and dark texts on white glass (26/11). */
        const val NIGHT_VALUE = 0xFFFFFFFF.toInt()
        const val NIGHT_TITLE = 0xFF9AA4B6.toInt()
        const val NIGHT_OFF = 0xFF5A6376.toInt()
        const val DAY_VALUE = 0xFF111418.toInt()
        const val DAY_TITLE = 0xFF4A5366.toInt()
        const val DAY_OFF = 0xFF9AA4B6.toInt()
        const val SMALL_SP = 20f
        /** The icons alone on their tile; two of them side by side; the tags' on the picture. */
        const val ICON_DP = 60
        const val PAIR_DP = 46
        const val TAG_ICON_DP = 40
        /** The centre screen in the 2400 × 900 cabin picture (left-hand drive): top left, top right, bottom right, bottom left. */
        val SCREEN_L = floatArrayOf(1080f, 436.5f, 1350f, 440f, 1350f, 545f, 1080f, 539.5f)
    }

    private val activity get() = host.activity
    private val kit get() = host.kit
    private val header get() = host.header
    private val body get() = host.body
    private val simple get() = host.simple

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var power: ImageButton
    private lateinit var inside: TextView
    private lateinit var outside: TextView
    private lateinit var temp: TextView
    private lateinit var tempGauge: SegmentedGauge
    private lateinit var fanValue: TextView
    private lateinit var fanGauge: SegmentedGauge
    private lateinit var face: TextView
    private lateinit var feet: TextView
    private lateinit var screen: TextView
    private lateinit var auto: TextView
    private lateinit var defLink: TextView
    private lateinit var ecoLink: TextView
    private lateinit var ac: TextView
    private lateinit var eco: TextView
    private lateinit var recirc: TextView
    private lateinit var defFront: TextView
    private lateinit var defRear: TextView
    private val controls = mutableListOf<View>()

    private var simpleView: SimpleClimate? = null

    override fun buildBody() {
        // Header: the temperature inside if a source was chosen for it (#251), the outside one, on/off
        inside = kit.text("", 36f, R.color.text_sub).apply { visibility = View.GONE }
        header.addView(inside, kit.lp(-2, -2, r = 40))
        outside = kit.text("", 36f, R.color.text_sub)   // twice as large (28/11)
        header.addView(outside, kit.lp(-2, -2, r = 20))
        // Read only while this page is in sight
        host.pageLifecycle.lifecycleScope.launch {
            host.pageLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                CabinTemp.follow(activity, ::showInside)
            }
        }
        power = kit.roundButton(R.drawable.ic_power, 76) { CarBridge.togglePower() }
            .apply { setOnLongClickListener { if (app.mg4dash.system.Prefs(context).climateHoldEnabled) { app.mg4dash.climate.ClimateHoldPanel.show(context as android.app.Activity); true } else false } }
        // Soft: lit by its full background, as the modes
        if (Soft.on(activity)) { power.setBackgroundResource(R.drawable.bg_chip); Soft.onPage(power) }
        if (!simple) header.addView(power)

        // ── Redesign "Showroom" (26/11): the real dashboard, the air streams from its outlets, glass panels on it ──
        val cab = object : android.widget.FrameLayout(activity) {
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(changed, l, t, r, b); if (changed) post { placeCabin() } }
        }.apply {
            background = android.graphics.drawable.GradientDrawable().apply { setColor(0xFF05070B.toInt()); cornerRadius = kit.dp(22).toFloat() }
            clipToOutline = true
        }
        cabin = cab
        cabImage = android.widget.ImageView(activity).apply { scaleType = android.widget.ImageView.ScaleType.FIT_XY }
        cab.background = null
        // Cabin edges are pre-faded once into cabImage's bitmap on IO so 60 fps airflow needs zero saveLayer on GPU (#272)
        val stage = android.widget.FrameLayout(activity).also { cab.addView(it, android.widget.FrameLayout.LayoutParams(-1, -1)) }
        stage.addView(cabImage, android.widget.FrameLayout.LayoutParams(0, 0))
        // Heated seats and wheel added in the heat colour on the picture (29/11), on cars that have them
        heat = app.mg4dash.showroom.CabinHeat(activity).apply { visibility = View.GONE; onWheel = { CarBridge.toggleWheelHeat() } }
        stage.addView(heat, android.widget.FrameLayout.LayoutParams(0, 0))
        tint = CabinTint(activity)
        stage.addView(tint, android.widget.FrameLayout.LayoutParams(-1, -1))
        mirror = ScreenMirror(activity)
        stage.addView(mirror, android.widget.FrameLayout.LayoutParams(-1, -1))
        air = app.mg4dash.showroom.AirFlow(activity).apply { subtle = simple }
        cab.addView(air, android.widget.FrameLayout.LayoutParams(0, 0))
        // Touch zones on the picture: windscreen, face, feet
        zones = listOf(2, 0, 1).map { k -> View(activity).apply { setOnClickListener { toggleFlow(k) } }.also { cab.addView(it, android.widget.FrameLayout.LayoutParams(0, 0)) } }
        // The wheel: no button, a touch anywhere on it (its hub included) turns its heat on or off (29/11)
        wheelTouch = object : View(activity) {
            override fun onTouchEvent(e: MotionEvent) = heat.onTouchEvent(e)
            override fun performClick(): Boolean { super.performClick(); return true }
        }.apply { visibility = View.GONE; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        cab.addView(wheelTouch, android.widget.FrameLayout.LayoutParams(0, 0))
        if (simple) {
            rhd = look.rhd ?: app.mg4dash.ui.Dock.rightSide(activity)
            cab.setOnLongClickListener { chooseSide(); true }
            zones.forEach { it.setOnLongClickListener { chooseSide(); true } }
            val ui = SimpleClimate(this, power, ::toggleFlow) { render(CarBridge.state.value) }
            simpleView = ui
            temp = ui.temp; fanValue = ui.fan
            tempGauge = ui.tempGauge; fanGauge = ui.fanGauge
            ui.mount(body, cab)
            return
        }
        // At its hub, the button that tells it can be touched (#242)
        wheelPill = app.mg4dash.showroom.WheelPill(activity, app.mg4dash.showroom.AirFlow.colour(heat = true, day = day)).apply {
            visibility = View.GONE; isClickable = true; contentDescription = activity.getString(R.string.cl_wheel_heat)
            setOnClickListener { CarBridge.toggleWheelHeat() }
        }
        cab.addView(wheelPill, android.widget.FrameLayout.LayoutParams(kit.dp(WHEEL_PILL), kit.dp(WHEEL_PILL)))
        pills = listOf(true, false).map { left ->
            app.mg4dash.showroom.SeatPill(activity, right = !left, accent = app.mg4dash.showroom.AirFlow.colour(heat = true, day = day)).apply {
                visibility = View.GONE; isClickable = true
                setOnClickListener { CarBridge.stepSeatHeat(left) }
            }.also { cab.addView(it, android.widget.FrameLayout.LayoutParams(kit.dp(PILL_W), kit.dp(PILL_H))) }
        }
        screen = outlet(cab, activity.getString(R.string.cl_windshield), R.drawable.ic_flow_screen) { toggleFlow(2) }
        face = outlet(cab, activity.getString(R.string.cl_face), R.drawable.ic_flow_face) { toggleFlow(0) }
        feet = outlet(cab, activity.getString(R.string.cl_feet), R.drawable.ic_flow_feet) { toggleFlow(1) }
        rearTag = tag(cab, activity.getString(R.string.cl_rear_window), R.drawable.ic_sc_defrost) {}.apply { isClickable = false; textSize = if (Soft.on(context)) SMALL_SP else 15f }

        // ── Driver's glass: temperature and fan ──
        val tPanel = glass()
        tPanel.addView(label(activity.getString(R.string.cl_driver_temp)))
        temp = kit.text("—", 76f, light = true).apply {
            gravity = Gravity.CENTER
            setOnLongClickListener { app.mg4dash.ui.TempCalibration.show(activity) { render(CarBridge.state.value) }; true }
        }
        val tRow = kit.row().apply { gravity = Gravity.CENTER }
        val down = kit.roundButton(R.drawable.ic_minus, 86, R.color.accent_cold) {}
        val up = kit.roundButton(R.drawable.ic_plus, 86, R.color.accent_heat) {}
        repeatOnHold(down) { CarBridge.stepTemp(-1) }
        repeatOnHold(up) { CarBridge.stepTemp(1) }
        tRow.addView(down); tRow.addView(temp, kit.lp(0, -2, 1f)); tRow.addView(up)
        tPanel.addView(tRow, kit.lp(-1, -2, t = 10))
        // Touched or slid along: that set point (LO, the numbers, HI); the same bar height as the fan's, a taller touch zone
        tempGauge = SegmentedGauge(activity).apply {
            segments = 17; setPadding(0, kit.dp(BAR_TOUCH), 0, kit.dp(BAR_TOUCH))
            onSegmentPick = { CarBridge.setTempSlot(it) }
        }
        tPanel.addView(tempGauge, kit.lp(-1, kit.dp(BAR_DP + 2 * BAR_TOUCH), t = 12 - BAR_TOUCH))
        tPanel.addView(kit.row().apply {
            // From the car's range (#107): 20 / 24 / 28 with 18 to 32, 18 / 22 / 26 with 16 to 30
            val f = VehicleState.tempFirst.toInt()
            listOf("LO", "${f + 2}°", "${f + 6}°", "${f + 10}°", "HI").forEachIndexed { i, s ->
                addView(kit.text(s, small(17f), R.color.text_title).apply {
                    setTextColor(GLASS_TITLE)
                    gravity = when (i) { 0 -> Gravity.START; 4 -> Gravity.END; else -> Gravity.CENTER }
                }, kit.lp(0, -2, 1f))
            }
        }, kit.lp(-1, -2, t = 4))
        tPanel.addView(View(activity).apply { setBackgroundColor(0x1FFFFFFF) }, kit.lp(-1, 1, t = 14, b = 12))
        tPanel.addView(label(activity.getString(R.string.cl_fan)))
        fanValue = kit.text("—", 56f, light = true).apply { gravity = Gravity.CENTER }
        fanGauge = SegmentedGauge(activity).apply {
            segments = VehicleState.FAN_MAX; setPadding(0, kit.dp(BAR_TOUCH), 0, kit.dp(BAR_TOUCH))
            onSegmentPick = { CarBridge.setFanLevel(it + 1) }
        }
        val fRow = kit.row().apply { gravity = Gravity.CENTER }
        // As on home: − at the first notch turns the climate off, and does nothing with the climate off (#34)
        val fDown = kit.roundButton(R.drawable.ic_minus, 78) {
            val s = CarBridge.state.value
            if (s.hvacOn == true) {
                if (s.autoOn != true && (s.fanSpeed ?: 0) <= VehicleState.FAN_MIN) CarBridge.togglePower()
                else CarBridge.stepFan(-1)
            }
        }
        val fUp = kit.roundButton(R.drawable.ic_plus, 78) { CarBridge.stepFan(1) }
        // Long press − = minimum, long press + = maximum (same as the home climate widget)
        fDown.setOnLongClickListener { if (CarBridge.state.value.hvacOn == true) CarBridge.setFanLevel(VehicleState.FAN_MIN); true }
        fUp.setOnLongClickListener { CarBridge.setFanLevel(VehicleState.FAN_MAX); true }
        fRow.addView(fDown); fRow.addView(fanValue, kit.lp(0, -2, 1f)); fRow.addView(fUp)
        tPanel.addView(fRow, kit.lp(-1, -2, t = 8))
        tPanel.addView(fanGauge, kit.lp(-1, kit.dp(BAR_DP + 2 * BAR_TOUCH), t = 10 - BAR_TOUCH))
        autoNote = kit.text("", small(16f), R.color.text_title).apply { setTextColor(GLASS_TITLE) }
        tPanel.addView(autoNote, kit.lp(-1, -2, t = 6))
        controls += listOf(down, up, fDown, fUp, face, feet, screen)
        driverGlass = tPanel
        cab.addView(tPanel, android.widget.FrameLayout.LayoutParams(kit.dp(410), -2))

        // ── Passenger's glass: modes ──
        val mPanel = glass()
        mPanel.addView(label(activity.getString(R.string.cl_modes)))
        auto = kit.toggleTile(activity.getString(R.string.chip_auto)) { CarBridge.toggleAuto() }
        app.mg4dash.climate.AutoAirVolume.attach(activity, auto)
        ac = kit.toggleTile(activity.getString(R.string.chip_ac)) { CarBridge.toggleAc() }
        app.mg4dash.climate.AcCycle.attach(ac)
        eco = kit.toggleTile("ECO") { CarBridge.toggleEco() }
        recirc = kit.toggleTile(activity.getString(R.string.cl_recirc)) { CarBridge.toggleRecirc() }
        defFront = kit.toggleTile(activity.getString(R.string.cl_def_front), heat = true) { CarBridge.toggleDefrostFront() }
        defRear = kit.toggleTile(activity.getString(R.string.cl_def_rear), heat = true) { CarBridge.toggleDefrostRear() }
        // Stock climate settings (#65), hidden if the car does not give them
        defLink = kit.toggleTile(activity.getString(R.string.cl_defrost_link)) { CarBridge.setDefrostLinked(CarBridge.state.value.defrostLinked != true) }
        ecoLink = kit.toggleTile(activity.getString(R.string.cl_eco_link)) { CarBridge.setEcoLinked(CarBridge.state.value.ecoLinked != true) }
        // Bigger words, filling the tiles (28/11), on two lines where they need it
        listOf(auto, ac, eco).let { l -> l.forEach { it.textSize = 23f; it.maxLines = 2; Soft.button(it, lines = 2) }; app.mg4dash.ui.FitText.together(l) }
        // The others told by drawings, the same size in every language (#242)
        fun icon(res: Int, dp: Int = ICON_DP) = TileDrawing.Part.Icon(res, dp)
        TileDrawing.set(defFront, activity.getString(R.string.cl_def_front), listOf(icon(R.drawable.ic_defrost_windscreen)))
        TileDrawing.set(defRear, activity.getString(R.string.cl_def_rear), listOf(icon(R.drawable.ic_sc_defrost)))
        TileDrawing.set(defLink, activity.getString(R.string.cl_defrost_link), listOf(icon(R.drawable.ic_defrost_windscreen, PAIR_DP), TileDrawing.Part.Plus, icon(R.drawable.ic_sc_defrost, PAIR_DP)))
        TileDrawing.set(ecoLink, activity.getString(R.string.cl_eco_link), listOf(icon(R.drawable.ic_sc_mode_eco, PAIR_DP), TileDrawing.Part.Arrow, icon(R.drawable.ic_fan, PAIR_DP)), top = "ECO")
        listOf(auto, ac, eco, recirc, defFront, defRear, defLink, ecoLink).forEach {
            it.setPadding(kit.dp(8), kit.dp(4), kit.dp(8), kit.dp(4)); it.setLineSpacing(0f, .95f)
        }
        val grid = listOf(listOf(auto, ac), listOfNotNull(eco.takeIf { CarBridge.ecoShown }, recirc), listOf(defFront, defRear), listOf(defLink, ecoLink))
        grid.forEach { pair ->
            val r = kit.row()
            pair.forEachIndexed { i, v -> r.addView(v, kit.lp(0, -1, 1f, l = if (i > 0) 9 else 0)) }
            mPanel.addView(r, kit.lp(-1, 0, 1f, t = 9))
        }
        val origin = kit.text(activity.getString(R.string.cl_stock), small(17f), R.color.accent_action).apply {
            gravity = Gravity.CENTER; setPadding(0, kit.dp(11), 0, kit.dp(2))
            setOnClickListener { Apps.open(activity, Apps.stock(activity, Apps.HVAC, Apps.HVAC_HMI), "SAIC") }
        }
        mPanel.addView(origin, kit.lp(-1, -2))
        controls += listOf(auto, ac, eco, recirc, defFront, defRear, defLink, ecoLink, power)
        modesGlass = mPanel
        cab.addView(mPanel, android.widget.FrameLayout.LayoutParams(kit.dp(436), kit.dp(540)))

        val hint = kit.text(activity.getString(R.string.cl_side_hint), small(15f), R.color.text_title).apply {
            setTextColor(GLASS_TITLE)
            background = android.graphics.drawable.GradientDrawable().apply { setColor(if (day) 0xC8FFFFFF.toInt() else 0xB810151F.toInt()); corners(activity, kit.dp(20).toFloat()); edge(activity, 1, 0x12FFFFFF) }
            setPadding(kit.dp(16), kit.dp(9), kit.dp(16), kit.dp(9))
            setOnClickListener { chooseSide() }
        }
        cab.addView(hint, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = kit.dp(12) })
        // Long press on the picture, out of the panels and tags: left- or right-hand drive
        cab.setOnLongClickListener { chooseSide(); true }
        zones.forEach { it.setOnLongClickListener { chooseSide(); true } }
        body.addView(cab, kit.lp(-1, -1))
        rhd = look.rhd ?: (app.mg4dash.car.CarProps.rightHandDrive() ?: app.mg4dash.system.Prefs(activity).raw.getBoolean("rhd_cached", false))
    }

    private val look by lazy { app.mg4dash.showroom.CarLook(activity) }
    private var rhd = false
    private lateinit var cabin: android.widget.FrameLayout
    private lateinit var cabImage: android.widget.ImageView
    private lateinit var tint: CabinTint
    private lateinit var heat: app.mg4dash.showroom.CabinHeat
    private lateinit var wheelTouch: View
    private lateinit var wheelPill: app.mg4dash.showroom.WheelPill
    /** The seats' pills, left then right of the picture. */
    private lateinit var pills: List<app.mg4dash.showroom.SeatPill>
    /** The tall picture, its seats in sight: only on a car with heated seats and wheel. */
    private var tall = false
    private var cabImgTop = 0f
    private var cabImgH = 0f

    /** Soft elliptical cabin colour wash without any offscreen saveLayer (replaces flat tint inside FadeStage #272). */
    private class CabinTint(ctx: android.content.Context) : View(ctx) {
        val rect = android.graphics.RectF()
        var color = 0
            set(v) { if (field != v) { field = v; cachedColor = -1; invalidate() } }
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val shaderMatrix = android.graphics.Matrix()
        private val cachedRect = android.graphics.RectF()
        private var cachedColor = -1

        override fun onDraw(canvas: android.graphics.Canvas) {
            if (color == 0 || rect.isEmpty) return
            if (cachedColor != color || cachedRect != rect) {
                cachedColor = color; cachedRect.set(rect)
                val rx = rect.width() * .52f
                val ry = rect.height() * .55f
                if (rx <= 0f || ry <= 0f) { paint.shader = null; return }
                val g = android.graphics.RadialGradient(
                    0f, 0f, 1f,
                    intArrayOf(color, color, 0),
                    floatArrayOf(0f, .55f, 1f),
                    android.graphics.Shader.TileMode.CLAMP,
                )
                shaderMatrix.reset()
                shaderMatrix.setScale(rx, ry)
                shaderMatrix.postTranslate(rect.centerX(), rect.centerY())
                g.setLocalMatrix(shaderMatrix)
                paint.shader = g
            }
            if (paint.shader != null) canvas.drawRect(rect, paint)
        }
    }

    private lateinit var air: app.mg4dash.showroom.AirFlow
    private lateinit var zones: List<View>
    private lateinit var rearTag: TextView
    private lateinit var autoNote: TextView
    private lateinit var driverGlass: LinearLayout
    private lateinit var modesGlass: LinearLayout
    private var cabKey: String? = null
    private var wantedCabKey: String? = null
    private var cabinJob: kotlinx.coroutines.Job? = null
    private lateinit var mirror: ScreenMirror
    /** For the tests, where the window never has the focus. */
    @androidx.annotation.VisibleForTesting internal var forceShot = false

    /**
     * The cabin's centre screen shows this very page, its own screen showing it again, and so on (26/11): a small
     * picture of the page, taken now and then, drawn in perspective into the screen.
     */
    private inner class ScreenMirror(c: android.content.Context) : View(c) {
        val quad = FloatArray(8)
        private var shot: android.graphics.Bitmap? = null
        private var small: android.graphics.Bitmap? = null
        private var spare: android.graphics.Bitmap? = null
        private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG or android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            // A screen inside the cabin: a little darker
            colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setScale(.94f, .94f, .94f, 1f) })
        }
        private val m = android.graphics.Matrix()
        private val tick = Runnable { take() }

        private var dirtyGen = 1
        private var capturedGen = 0
        private val dirty: Boolean get() = dirtyGen != capturedGen

        /** A setting changed: the screen is taken again a moment later (not on a timer any more, 26/11). */
        fun changed() {
            dirtyGen++
            if (isShown) { removeCallbacks(tick); postDelayed(tick, 700) }
        }
        /** While the page is drawn into the snapshot: the screen keeps the picture's own (one level only, 26/11). */
        private var capturing = false

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            removeCallbacks(tick)
            if (small == null || dirty) postDelayed(tick, 1200)
        }
        private var lastState: Any? = null
        /** Only what the page shows counts as a change (the car's state also carries speed, odometer…). */
        fun state(s: VehicleState) {
            val k = listOf(s.hvacOn, s.autoOn, s.acOn, s.ecoOn, s.recirc, s.fanSpeed, s.fanDirection, s.driverTemp, s.defrostFront, s.defrostRear, s.autoAirVolume, s.outsideTemp?.let { Math.round(it) })
            if (k != lastState) { if (lastState != null) changed(); lastState = k }
        }
        override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(tick) }

        fun cancel() { removeCallbacks(tick) }

        fun resume() {
            if (small == null || dirty) {
                removeCallbacks(tick)
                postDelayed(tick, if (small == null) 1200L else 400L)
            }
        }

        private val srcPoly = FloatArray(8)
        private var lastPolyW = -1f
        private var lastPolyH = -1f
        private var lastQuadSig = 0

        private var inFlight = false

        private fun downscale(captured: android.graphics.Bitmap, tw: Int, th: Int): android.graphics.Bitmap {
            var r = captured
            while (r.width / 2 >= tw * 2) {
                val next = android.graphics.Bitmap.createScaledBitmap(r, r.width / 2, r.height / 2, true)
                if (r !== captured) r.recycle()
                r = next
            }
            val scaled = android.graphics.Bitmap.createScaledBitmap(r, tw * 2, th * 2, true)
            if (r !== captured && r !== scaled) r.recycle()
            val out = android.graphics.Bitmap.createBitmap(scaled.width + 2, scaled.height + 2, android.graphics.Bitmap.Config.ARGB_8888).also {
                android.graphics.Canvas(it).drawBitmap(scaled, 1f, 1f, null)
                it.setHasMipMap(true)
                it.prepareToDraw()
            }
            if (scaled !== captured) scaled.recycle()
            return out
        }

        fun take() {
            if (inFlight || !isShown || quad[2] <= quad[0] || quad[5] <= quad[3]) return
            val root = activity.window?.decorView ?: return
            if (root.width <= 0 || root.height <= 0 || (!hasWindowFocus() && !forceShot)) return
            val t0 = android.os.SystemClock.uptimeMillis()
            val w = 480; val h = w * root.height / root.width
            val tw = (quad[2] - quad[0]).toInt().coerceAtLeast(8); val th = (quad[5] - quad[3]).toInt().coerceAtLeast(4)
            val b = spare?.takeIf { it.width == w && it.height == h } ?: android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
            val snapGen = dirtyGen
            inFlight = true
            val finish: (android.graphics.Bitmap) -> Unit = { captured ->
                if (forceShot) {
                    try {
                        small = downscale(captured, tw, th)
                        spare = shot; shot = captured
                        capturedGen = snapGen
                        app.mg4dash.system.Log.i("Perf", "climate screen snapshot ${android.os.SystemClock.uptimeMillis() - t0} ms")
                        invalidate()
                    } finally {
                        capturing = false
                        inFlight = false
                    }
                } else {
                    capturing = false
                    (activity as androidx.lifecycle.LifecycleOwner).lifecycleScope.launch(Dispatchers.Default) {
                        try {
                            val out = downscale(captured, tw, th)
                            withContext(Dispatchers.Main) {
                                if (!isAttachedToWindow) { out.recycle(); return@withContext }
                                small = out
                                spare = shot; shot = captured
                                capturedGen = snapGen
                                app.mg4dash.system.Log.i("Perf", "climate screen snapshot ${android.os.SystemClock.uptimeMillis() - t0} ms")
                                invalidate()
                                if (dirty && isShown) { removeCallbacks(tick); postDelayed(tick, 400) }
                            }
                        } finally {
                            withContext(Dispatchers.Main) { inFlight = false }
                        }
                    }
                }
            }
            val win = activity.window
            if (!forceShot && win != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O && root.isHardwareAccelerated && root.windowToken != null) {
                try {
                    capturing = true
                    android.view.PixelCopy.request(win, b, { result ->
                        if (!isAttachedToWindow) { capturing = false; inFlight = false; return@request }
                        if (result == android.view.PixelCopy.SUCCESS) finish(b)
                        else fallbackCapture(root, b, w, h, finish)
                    }, handler ?: android.os.Handler(android.os.Looper.getMainLooper()))
                    return
                } catch (_: Throwable) { capturing = false }
            }
            fallbackCapture(root, b, w, h, finish)
        }

        private fun fallbackCapture(root: View, b: android.graphics.Bitmap, w: Int, h: Int, finish: (android.graphics.Bitmap) -> Unit) {
            val c = android.graphics.Canvas(b)
            c.scale(w / root.width.toFloat(), h / root.height.toFloat())
            capturing = true
            try { root.draw(c) } catch (_: Exception) { capturing = false; inFlight = false; return } finally { capturing = false }
            finish(b)
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            val b = small ?: return
            if (capturing || quad[2] <= quad[0]) return
            val w = b.width - 1f; val h = b.height - 1f
            val sig = java.util.Arrays.hashCode(quad)
            if (w != lastPolyW || h != lastPolyH || sig != lastQuadSig) {
                lastPolyW = w; lastPolyH = h; lastQuadSig = sig
                srcPoly[0] = 1f; srcPoly[1] = 1f; srcPoly[2] = w; srcPoly[3] = 1f
                srcPoly[4] = w; srcPoly[5] = h; srcPoly[6] = 1f; srcPoly[7] = h
                m.setPolyToPoly(srcPoly, 0, quad, 0, 4)
            }
            canvas.save(); canvas.concat(m)
            paint.alpha = 255
            canvas.drawBitmap(b, 0f, 0f, paint)
            canvas.restore()
        }
    }

    private val day by lazy { app.mg4dash.ui.Themes.isLight(activity) && app.mg4dash.showroom.Patched.exists(activity, "cabin_l_day.webp") }
    private val GLASS_VALUE get() = if (day) DAY_VALUE else NIGHT_VALUE
    private val GLASS_TITLE get() = if (day) DAY_TITLE else NIGHT_TITLE
    private val GLASS_OFF get() = if (day) DAY_OFF else NIGHT_OFF

    /** The Soft style's notes, all at one size (#242). */
    private fun small(classic: Float) = if (Soft.on(activity)) SMALL_SP else classic

    /** A glass' heading (driver's temperature, fan, modes): half as large again, only its first letter capital (28/11). */
    private fun label(t: String) = kit.text(t, 27f, R.color.text_title).apply { titleSpacing = .02f; setTextColor(GLASS_TITLE) }

    /** A glass panel over the picture. */
    private fun glass() = kit.column().apply {
        background = android.graphics.drawable.GradientDrawable().apply {
            if (day) { setColor(0x8CFFFFFF.toInt()); edge(activity, kit.dp(2), 0x4D1E2633) } else { setColor(0xA8090C13.toInt()); edge(activity, 1, 0x1FFFFFFF) }
            corners(activity, kit.dp(26).toFloat(), Soft.PANEL)
        }
        setPadding(kit.dp(18), kit.dp(18), kit.dp(18), kit.dp(14))
        if (day) elevation = kit.dp(4).toFloat()
    }

    /** An outlet's button on the picture (windscreen, face, feet): its drawing alone, as large as the seats' pills (#242). */
    private fun outlet(parent: android.widget.FrameLayout, meaning: String, icon: Int, onClick: () -> Unit) = tag(parent, "", icon, onClick).apply {
        setCompoundDrawables(null, null, null, null); setPadding(0, 0, 0, 0)
        layoutParams = android.widget.FrameLayout.LayoutParams(kit.dp(PILL_W), kit.dp(PILL_H))
        TileDrawing.set(this, meaning, listOf(TileDrawing.Part.Icon(icon, TAG_ICON_DP)))
    }

    /** A tag on the picture: the rear window's. */
    private fun tag(parent: android.widget.FrameLayout, text: String, icon: Int, onClick: () -> Unit): TextView = TextView(activity).apply {
        this.text = text; textSize = 21f; gravity = Gravity.CENTER_VERTICAL; maxLines = 1
        typeface = app.mg4dash.ui.Fonts.medium
        val d = androidx.core.content.ContextCompat.getDrawable(context, icon)?.mutate()
        d?.setBounds(0, 0, kit.dp(36), kit.dp(36))
        setCompoundDrawables(d, null, null, null); compoundDrawablePadding = kit.dp(10)
        setPadding(kit.dp(14), 0, kit.dp(24), 0)
        isClickable = true; setOnClickListener { onClick() }
        elevation = kit.dp(4).toFloat()
        parent.addView(this, android.widget.FrameLayout.LayoutParams(-2, kit.dp(66)))
    }

    /** Heating, cooling (also when unknown) or neutral: the airflow tags take the streams' colour (29/11; #34). */
    private var airTone: app.mg4dash.climate.AirTone? = null
    /** The tone shown (the card's always-neutral option included): the tags, the bars (05/12). */
    private var shownTone: app.mg4dash.climate.AirTone? = null

    private fun paintTag(t: TextView, on: Boolean) {
        val tone = shownTone ?: airTone ?: app.mg4dash.climate.AirTone.COOL
        val c = if (on) app.mg4dash.showroom.AirFlow.colour(tone, day && tone != app.mg4dash.climate.AirTone.NEUTRAL) else 0xFFD5DCE8.toInt()
        t.setTextColor(c)
        t.compoundDrawables[0]?.setTint(c)
        t.background = android.graphics.drawable.GradientDrawable().apply { setColor(0xB8090C12.toInt()); cornerRadius = kit.dp(33).toFloat(); edge(activity, kit.dp(2), if (on) c else 0x33FFFFFF) }
    }

    /** As in the mock-up (1808 × 644): the picture raised by 20 px, the tags at x = 1196 (mirrored in right-hand drive). */
    private fun placeCabin() {
        val w = cabin.width.toFloat(); val h = cabin.height.toFloat(); if (w <= 0f) return
        tall = (simple || CarBridge.heatingShown(activity)) && app.mg4dash.showroom.Patched.exists(activity, "cabin_l_tall.webp")
        val s = if (simple) minOf(w / 1808f, h / ((if (tall) 1400f else 900f) * K))
            else if (tall) minOf(w * PICTURE_SCALE / 1808f, h / ((1400f - TALL_FROM) * K)) else w * PICTURE_SCALE / 1808f
        val iw = 1808f * s
        val ox = (w - iw) / 2f; val oy = if (simple) (h - (if (tall) 1400f else 900f) * K * s) / 2f + 20f * s
            else if (tall) s * (20f - TALL_FROM * K) else (h - 644f * s) / 2f
        val imgTop = oy - 20f * s
        val imgH = (if (tall) 1400f else 900f) * K * s
        fun size(v: View, x: Float, y: Float, vw: Float, vh: Float) { v.layoutParams = (v.layoutParams as android.widget.FrameLayout.LayoutParams).apply { width = vw.toInt(); height = vh.toInt() }; v.translationX = x; v.translationY = y }
        cabImgTop = imgTop; cabImgH = imgH
        size(cabImage, ox, imgTop, iw, imgH)
        tint.rect.set(ox, maxOf(0f, imgTop), ox + iw, minOf(h, imgTop + imgH))
        tint.invalidate()
        size(heat, ox, imgTop, iw, imgH); size(wheelTouch, ox, imgTop, iw, imgH)
        heat.visibility = if (tall) View.VISIBLE else View.GONE
        wheelTouch.visibility = if (tall && CarBridge.wheelShown(activity)) View.VISIBLE else View.GONE
        if (simple) simpleView?.placeSeats(ox, imgTop, iw, imgH) else {
            wheelPill.visibility = wheelTouch.visibility
            app.mg4dash.showroom.CabinHeat.HUB.let { (px, py) ->
                wheelPill.translationX = ox + (if (rhd) 2400f - px else px) * K * s - kit.dp(WHEEL_PILL) / 2f
                wheelPill.translationY = imgTop + py * K * s - kit.dp(WHEEL_PILL) / 2f
            }
            val seatPills = if (tall && CarBridge.seatsShown(activity)) View.VISIBLE else View.GONE
            listOf(app.mg4dash.showroom.CabinHeat.PILL_L, app.mg4dash.showroom.CabinHeat.PILL_R).forEachIndexed { i, (px, py) ->
                val pill = pills[i]
                pill.visibility = seatPills
                pill.translationX = ox + px * K * s - kit.dp(PILL_W) / 2f
                pill.translationY = minOf(imgTop + py * K * s, h - kit.dp(PILL_H) / 2f - kit.dp(8)) - kit.dp(PILL_H) / 2f
            }
        }
        val airH = 644f * s
        size(air, ox, oy, iw, airH)
        val rectTop = maxOf(0f, imgTop)
        val rectBottom = minOf(h, imgTop + imgH)
        val fadeH = FADE * iw
        val fadeV = minOf(fadeH, (rectBottom - rectTop) * .3f)
        val edgeV = if (tall) fadeV * .45f else fadeV
        if (airH > 0f) {
            air.setVerticalFade(
                top0 = (rectTop - oy) / airH,
                top1 = (rectTop + edgeV - oy) / airH,
                bot1 = (rectBottom - edgeV - oy) / airH,
                bot0 = (rectBottom - oy) / airH,
            )
        }
        size(zones[0], ox + 340f * s, oy, iw - 680f * s, 300f * s)
        size(zones[1], ox + 340f * s, oy + 380f * s, iw - 680f * s, 106f * s)
        size(zones[2], ox + 340f * s, oy + 500f * s, iw - 680f * s, 144f * s)
        if (!simple) {
            fun x(v: Float) = ox + (if (rhd) 1808f - v else v) * s
            listOf(screen to 300f, face to 433f, feet to 566f).forEach { (t, y) -> t.post { t.translationX = x(1196f) - t.width / 2f; t.translationY = oy + y * s - t.height / 2f } }
            rearTag.post { rearTag.translationX = x(894f) - rearTag.width / 2f; rearTag.translationY = oy + 84f * s - rearTag.height / 2f }
            driverGlass.post { driverGlass.translationX = if (rhd) w - driverGlass.width - kit.dp(16) else kit.dp(16).toFloat(); driverGlass.translationY = (h - driverGlass.height) / 2 }
            modesGlass.post { modesGlass.translationX = if (rhd) kit.dp(16).toFloat() else w - modesGlass.width - kit.dp(16); modesGlass.translationY = (h - modesGlass.height) / 2 }
        }
        air.rhd = rhd
        val k = 1808f / 2400f
        for (i in 0 until 4) {
            val src = if (rhd) intArrayOf(1, 0, 3, 2)[i] else i
            val sx = SCREEN_L[src * 2]; val sy = SCREEN_L[src * 2 + 1]
            mirror.quad[i * 2] = ox + (if (rhd) 2400f - sx else sx) * k * s
            mirror.quad[i * 2 + 1] = oy + sy * k * s - 20f * s
        }
        mirror.invalidate()
        loadCabin()
    }

    private fun loadCabin() {
        val colour = 0xFF000000.toInt() or app.mg4dash.showroom.CarLook(activity).paint.hex
        val tw = cabImage.layoutParams.width.takeIf { it > 0 } ?: (cabin.width * PICTURE_SCALE).toInt()
        val th = ((if (tall) 1400f else 900f) / 2400f * tw).toInt()
        if (tw <= 0 || th <= 0) return
        loadHeat()
        val ch = cabin.height.toFloat().coerceAtLeast(1f)
        val imgTop = cabImgTop
        val imgH = cabImgH.takeIf { it > 0f } ?: th.toFloat()
        val rectTop = maxOf(0f, imgTop)
        val rectBottom = minOf(ch, imgTop + imgH)
        val fPx = FADE * tw
        val fvPx = minOf(fPx, (rectBottom - rectTop) / imgH * th * .3f)
        val edgeVPx = if (tall) fvPx * .45f else fvPx
        val topPx = ((rectTop - imgTop) / imgH * th).coerceIn(0f, th.toFloat())
        val botPx = ((rectBottom - imgTop) / imgH * th).coerceIn(0f, th.toFloat())
        val key = "$rhd|$colour|$day|$tw|$tall|${topPx.toInt()}|${botPx.toInt()}|${edgeVPx.toInt()}"
        wantedCabKey = key
        cabinJob?.cancel()
        if (cabKey == key) return
        cached?.takeIf { it.first == key }?.let { cabKey = key; cabImage.setImageBitmap(it.second); mirror.changed(); return }
        val side = rhd; val high = tall
        cabinJob = host.pageLifecycle.lifecycleScope.launch {
            val t0 = android.os.SystemClock.uptimeMillis()
            val b = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val full = paintedCabin(side, colour, high)
                val scaled = android.graphics.Bitmap.createScaledBitmap(full, tw, th, true).also { if (it !== full) full.recycle() }
                val out = if (scaled.isMutable) scaled else scaled.copy(android.graphics.Bitmap.Config.ARGB_8888, true).also { scaled.recycle() }
                out.setHasAlpha(true)
                fadeCabinEdges(out, fPx, topPx, botPx, edgeVPx)
                out.prepareToDraw()
                out
            }
            app.mg4dash.system.Log.i("Perf", "climate cabin painted in ${android.os.SystemClock.uptimeMillis() - t0} ms")
            cached = key to b
            if (wantedCabKey == key) { cabKey = key; cabImage.setImageBitmap(b); mirror.changed() }
        }
    }

    /** Pre-fades the cabin bitmap's 4 edges once on IO so the GPU never runs a per-frame saveLayer during airflow (#272). */
    private fun fadeCabinEdges(bmp: android.graphics.Bitmap, fPx: Float, topPx: Float, botPx: Float, edgeVPx: Float) {
        val c = android.graphics.Canvas(bmp)
        val fw = bmp.width.toFloat(); val fh = bmp.height.toFloat()
        val mask = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
        }
        val clear = 0; val full = 0xFF000000.toInt()
        if (fPx > 1f) {
            mask.shader = android.graphics.LinearGradient(0f, 0f, fPx, 0f, clear, full, android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, fPx, fh, mask)
            mask.shader = android.graphics.LinearGradient(fw, 0f, fw - fPx, 0f, clear, full, android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(fw - fPx, 0f, fw, fh, mask)
        }
        if (edgeVPx > 1f) {
            mask.shader = android.graphics.LinearGradient(0f, topPx, 0f, topPx + edgeVPx, clear, full, android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, fw, (topPx + edgeVPx).coerceAtMost(fh), mask)
            mask.shader = android.graphics.LinearGradient(0f, botPx, 0f, botPx - edgeVPx, clear, full, android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, (botPx - edgeVPx).coerceAtLeast(0f), fw, fh, mask)
        }
        mask.shader = null
    }

    private fun paintedCabin(side: Boolean, colour: Int, high: Boolean = false): android.graphics.Bitmap {
        val key = cabinKey(side)
        val o = android.graphics.BitmapFactory.Options().apply { inMutable = true; inScaled = false }
        val pic = app.mg4dash.showroom.Patched.decode(activity, "cabin_$key${if (high) "_tall" else ""}.webp", o)!!
        try {
            val patches = org.json.JSONObject(activity.assets.open("showroom/cabin.json").bufferedReader().use { it.readText() })
                .getJSONObject("paint").optJSONArray(key) ?: return pic
            val c = android.graphics.Canvas(pic)
            val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = android.graphics.PorterDuffColorFilter(colour, android.graphics.PorterDuff.Mode.SRC_IN)
                xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)
            }
            for (k in 0 until patches.length()) {
                val p = patches.getJSONObject(k)
                val m = activity.assets.open("showroom/" + p.getString("file")).use { android.graphics.BitmapFactory.decodeStream(it) } ?: continue
                paint.colorFilter = android.graphics.PorterDuffColorFilter(if (key.endsWith("_day") && cabinMirrorPatch(p.getString("file"))) dim(colour, .78f) else colour, android.graphics.PorterDuff.Mode.SRC_IN)
                c.drawBitmap(m, p.getDouble("x").toFloat(), p.getDouble("y").toFloat(), paint)
                m.recycle()
            }
        } catch (e: Exception) { app.mg4dash.system.Log.w("Clim", "cabin paint: ${e.message}") }
        return pic
    }

    private fun cabinKey(side: Boolean): String {
        val s = if (side) "r" else "l"
        return if (day && app.mg4dash.showroom.Patched.exists(activity, "cabin_${s}_day.webp")) "${s}_day" else s
    }

    private fun loadHeat() {
        if (!tall) return
        val key = cabinKey(rhd); val side = rhd
        if (heat.loaded(key)) return
        host.pageLifecycle.lifecycleScope.launch {
            val layers = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { heat.load(key, side) }
            if (side == rhd) heat.set(key, side, layers)
        }
    }

    private fun dim(c: Int, k: Float): Int {
        fun ch(s: Int) = (((c shr s) and 0xFF) * k).toInt().coerceIn(0, 255)
        return 0xFF000000.toInt() or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun chooseSide() {
        lateinit var d: android.app.AlertDialog
        val row = kit.row()
        listOf(false to R.string.cl_lhd, true to R.string.cl_rhd).forEachIndexed { i, (r, label) ->
            row.addView(kit.toggleTile(activity.getString(label)) { look.rhd = r; rhd = r; d.dismiss(); placeCabin() }.apply { isSelected = r == rhd }, kit.lp(0, kit.dp(60), 1f, l = if (i > 0) 10 else 0))
        }
        d = app.mg4dash.ui.Windows.show(activity, activity.getString(R.string.cl_side_title), row, widthDp = 560)
    }

    private fun toggleFlow(index: Int) {
        val parts = VehicleState.flowParts(CarBridge.state.value.fanDirection)?.copyOf() ?: booleanArrayOf(false, false, false)
        parts[index] = !parts[index]
        VehicleState.flowDirection(parts)?.let { CarBridge.setFanDirection(it) }
    }

    private var lastKnownAt = 0L

    private fun showInside(text: String?) {
        val v = simpleView?.inside ?: inside
        v.visibility = if (text != null) View.VISIBLE else View.GONE
        v.put(text?.let { activity.getString(if (simple) R.string.cl_in else R.string.cl_inside, it) })
    }

    override fun render(s: VehicleState) {
        val known = s.connected && s.hvacOn != null
        val now = android.os.SystemClock.elapsedRealtime()
        if (known) lastKnownAt = now
        else if (lastKnownAt != 0L && now - lastKnownAt < 10_000) { app.mg4dash.system.Log.i("Clim", "empty climate reading ignored"); return }
        val on = s.hvacOn == true
        controls.forEach { it.isEnabled = known }
        power.isSelected = on
        power.setColorFilter(kit.color(if (on) R.color.lit_icon else R.color.idle_icon))
        val outsideText = s.outsideTemp?.let { activity.getString(R.string.cl_outside, Math.round(it)) } ?: ""
        outside.text = app.mg4dash.ui.ShortcutTiles.climateMode(activity, s)?.let { m ->
            android.text.TextUtils.concat(outsideText, if (outsideText.isEmpty()) "" else "  ·  ", app.mg4dash.ui.ShortcutTiles.modeText(activity, m, outside.currentTextColor, outside.textSize.toInt()))
        } ?: outsideText
        temp.text = VehicleState.tempLabel(s.driverTemp)
        temp.setTextColor(if (on) GLASS_VALUE else GLASS_OFF)
        val t = s.driverTemp
        tempGauge.value = when {
            t == null -> 0
            t < VehicleState.tempFirst - 0.25f -> 1
            t > VehicleState.tempLast + 0.25f -> 17
            else -> (Math.round(t) - Math.round(VehicleState.tempFirst) + 2).coerceIn(1, 17)
        }
        val autoOn = on && s.autoOn == true
        val realFan = s.fanSpeed?.takeIf { it in 0..VehicleState.FAN_MAX }
        fanValue.text = when { !on -> "0"; autoOn || s.fanSpeed != null && realFan == null -> activity.getString(R.string.chip_auto); else -> realFan?.toString() ?: "—" }
        fanValue.setTextColor(if (!on) GLASS_OFF else GLASS_VALUE)
        fanGauge.value = if (on && !autoOn) realFan ?: 0 else 0
        val parts = VehicleState.flowParts(s.fanDirection) ?: if (s.fanDirection != null && (on || s.autoOn == true)) booleanArrayOf(true, true, false) else null
        airTone = app.mg4dash.climate.AirTone.of(app.mg4dash.climate.AirTone.setPoint(t), s.outsideTemp, s.acOn, airTone)
        val tone = app.mg4dash.climate.AirTone.shown(airTone!!, app.mg4dash.system.Prefs(activity).airNeutral)
        shownTone = tone
        val k = app.mg4dash.showroom.AirFlow.colour(tone, day)
        val neutralBar = app.mg4dash.showroom.AirFlow.colour(app.mg4dash.climate.AirTone.NEUTRAL, day)
        tempGauge.onColor = app.mg4dash.climate.AirTone.barColour(tone)?.let { kit.color(it) } ?: neutralBar
        fanGauge.onColor = when {
            autoOn -> kit.color(R.color.text_disabled)
            app.mg4dash.climate.AirTone.fanBarNeutral(tone) -> neutralBar
            else -> kit.color(R.color.fan)
        }
        val scr = on && (parts?.get(2) == true || s.defrostFront == true)
        if (!simple) {
            paintTag(face, on && parts?.get(0) == true); paintTag(feet, on && parts?.get(1) == true); paintTag(screen, scr)
            rearTag.visibility = if (on && s.defrostRear == true) View.VISIBLE else View.GONE
            paintTag(rearTag, true)
        }
        air.tone = tone
        air.power = if (!on) 0f else if (autoOn || realFan == null || realFan == 0) .55f else .2f + .8f * realFan / VehicleState.FAN_MAX
        air.day = day
        air.face = parts?.get(0) == true; air.feet = parts?.get(1) == true; air.screen = scr; air.defrost = s.defrostFront == true
        air.refresh()
        mirror.state(s)
        if (!simple && CarBridge.heatingShown(activity) != tall) placeCabin()
        heat.seatL = s.seatHeatL ?: 0; heat.seatR = s.seatHeatR ?: 0; heat.wheelOn = s.wheelHeat == 1; heat.invalidate()
        if (!simple) {
            wheelPill.on = s.wheelHeat == 1
            pills[0].level = s.seatHeatL ?: 0; pills[1].level = s.seatHeatR ?: 0
        }
        tint.color = if (on && !simple) (k and 0x00FFFFFF) or 0x16000000 else 0
        cabImage.colorFilter = if (on) null else android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply {
            val dim = if (day) .88f else .72f
            setSaturation(.55f); postConcat(android.graphics.ColorMatrix().apply { setScale(dim, dim, dim, 1f) })
        })
        simpleView?.let {
            wheelTouch.visibility = if (tall && CarBridge.wheelShown(activity)) View.VISIBLE else View.GONE
            it.render(s, known, parts, scr)
            return
        }
        autoNote.text = if (autoOn && s.autoAirVolume in 0..2) activity.getString(R.string.cl_auto_flow, activity.getString(listOf(R.string.cl_level_high, R.string.cl_level_medium, R.string.cl_level_low)[s.autoAirVolume!!])) else ""
        auto.isSelected = s.autoOn == true
        app.mg4dash.climate.AutoAirVolume.paint(auto, s.autoAirVolume)
        defLink.isSelected = s.defrostLinked == true
        ecoLink.isSelected = s.ecoLinked == true
        (defLink.parent as View).visibility = if (s.defrostLinked == null && s.ecoLinked == null) View.GONE else View.VISIBLE
        defLink.visibility = if (s.defrostLinked == null) View.INVISIBLE else View.VISIBLE
        ecoLink.visibility = if (s.ecoLinked == null) View.INVISIBLE else View.VISIBLE
        ac.isSelected = s.acOn == true
        app.mg4dash.climate.AcCycle.paint(ac)
        eco.isSelected = s.ecoOn == true
        recirc.isSelected = s.recirc == 2
        val insideIcon = TileDrawing.Part.Icon(R.drawable.ic_air_recirc, ICON_DP); val outdoors = R.drawable.ic_air_outside
        when (s.recirc) {
            0 -> TileDrawing.set(recirc, activity.getString(R.string.cl_air_recirc), listOf(insideIcon))
            1 -> TileDrawing.set(recirc, activity.getString(R.string.cl_air_outside), listOf(TileDrawing.Part.Icon(outdoors, ICON_DP)))
            2 -> TileDrawing.set(recirc, activity.getString(R.string.cl_air_auto), listOf(TileDrawing.Part.Icon(outdoors, PAIR_DP), TileDrawing.Part.Word(activity.getString(R.string.chip_auto))))
            else -> TileDrawing.set(recirc, activity.getString(R.string.cl_recirc), listOf(insideIcon))
        }
        defFront.isSelected = s.defrostFront == true
        defRear.isSelected = s.defrostRear == true
    }

    internal fun repeatOnHold(view: View, action: () -> Unit) {
        var repeated = false
        val repeat = object : Runnable { override fun run() {
            if (!view.isShown || !view.isEnabled) return
            repeated = true; action(); handler.postDelayed(this, 350)
        } }
        if (simple) view.setOnClickListener { action() }
        view.setOnTouchListener { v, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> if (v.isEnabled) {
                    v.isPressed = true; repeated = false
                    if (!simple) action()
                    handler.postDelayed(repeat, 500)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false; handler.removeCallbacks(repeat)
                    if (simple && !repeated && ev.action == MotionEvent.ACTION_UP && v.isEnabled) v.performClick()
                }
            }
            true
        }
    }

    /** Back from "Colours and style": the cabin takes the new body colour. */
    override fun onResume() {
        if (::cabImage.isInitialized && cabin.width > 0) loadCabin()
        if (::mirror.isInitialized) mirror.resume()
    }

    override fun onPause() {
        if (host.closedForMaintenance) return
        if (::mirror.isInitialized) mirror.cancel()
        handler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        if (::mirror.isInitialized) mirror.cancel()
        handler.removeCallbacksAndMessages(null)
    }
}
