package app.mg4dash.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.CarWindows
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.LaneModes
import app.mg4dash.car.ReadyState
import app.mg4dash.car.VehicleState
import app.mg4dash.cards.CarCard
import app.mg4dash.energy.ConsumptionEstimator
import app.mg4dash.energy.TripLog
import app.mg4dash.media.MediaHub
import app.mg4dash.pages.SoundActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.showroom.CarImage
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarMotion
import app.mg4dash.showroom.HeadLights
import app.mg4dash.showroom.PaintShop
import app.mg4dash.showroom.PlugAnimation
import app.mg4dash.showroom.PlugState
import app.mg4dash.system.Apps
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import app.mg4dash.system.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Default 3-zone Hero view for the 1920x720 MG4 head unit:
 *  1. Slim left dock (mounted via [Dock.mount]: Home, Map, Music, Apps, Climate with temp, Settings).
 *  2. Center Hero stage: top-left MG4 EV + READY pill, battery/range line, door/lock subtitle;
 *     dominant borderless MG4 visual over dark radial glow; centered gear state at bottom with subtle cyan glow.
 *  3. Right column: Top Media card (artwork, title/artist, cyan progress bar + timestamps, circular controls, source)
 *     + Bottom Status & Quick Controls card (battery % / remaining range + slim cyan bar, Lane Assist & Drive Mode pills, Trip A).
 */
class HeroHome(private val a: AppCompatActivity) {
    private val kit = Kit(a)
    private val prefs = Prefs(a)
    private val light = Themes.isLight(a)
    private val look = CarLook(a)

    private val cyan = if (light) Themes.select(a) else 0xFF22D3EE.toInt()
    private val readyGreen = if (light) 0xFF16A34A.toInt() else 0xFF34D399.toInt()
    private val cardFill = if (light) kit.color(R.color.panel) else 0xFF131922.toInt()
    private val cardBorder = if (light) kit.color(R.color.panel_border) else 0xFF253041.toInt()
    private val pillFill = if (light) kit.color(R.color.button_idle) else 0xFF1B2330.toInt()
    private val pillBorder = if (light) kit.color(R.color.panel_border) else 0xFF313F54.toInt()
    private val textPrimary = if (light) kit.color(R.color.text_value) else 0xFFF8FAFC.toInt()
    private val textMuted = if (light) kit.color(R.color.text_sub) else 0xFF8C9BB0.toInt()

    val root: LinearLayout = kit.column()

    // ── Center Hero stage ──
    private lateinit var readyPill: TextView
    private lateinit var heroBatRange: TextView
    private lateinit var heroDoors: TextView
    private lateinit var gearText: TextView
    private lateinit var stage: HeroCarStage

    // ── Top-right Media card ──
    private lateinit var mediaArt: ImageView
    private lateinit var mediaTitle: TextView
    private lateinit var mediaArtist: TextView
    private lateinit var mediaProgress: HeroProgressBar
    private lateinit var mediaElapsed: TextView
    private lateinit var mediaDuration: TextView
    private lateinit var mediaPlay: ImageButton
    private lateinit var mediaSource: TextView
    private var lastMedia = MediaHub.NowPlaying()
    private var lastMediaAt = 0L

    // ── Bottom-right Status & Quick Controls card ──
    private lateinit var cardSoc: TextView
    private lateinit var cardRemaining: TextView
    private lateinit var cardBatteryBar: HeroBatteryBar
    private lateinit var pillLane: TextView
    private lateinit var pillMode: TextView
    private lateinit var cardTripA: TextView

    @Volatile private var lockedNow: Boolean? = null
    @Volatile private var gearNow: Int? = null
    private var braking = false
    private var lastLook: PaintShop.Config? = null

    init {
        if (light) root.setBackgroundResource(R.drawable.bg_root) else root.setBackgroundColor(0xFF0A0E14.toInt())
        root.setPadding(kit.dp(14), kit.dp(12), kit.dp(16), kit.dp(12))

        val body = kit.row().apply { isBaselineAligned = false }
        body.addView(buildCenterHero(), kit.lp(0, -1, 1.52f))

        val rightCol = kit.column()
        val media = buildMediaCard()
        val mediaSwipe = SwipeBox.wrap(media, vertical = true, horizontal = false) { MediaHub.cycleSource(it) }.apply {
            onHorizontal = { if (it > 0) MediaHub.next() else MediaHub.previous() }
        }
        rightCol.addView(mediaSwipe, kit.lp(-1, 0, 56f))
        rightCol.addView(buildStatusCard(), kit.lp(-1, 0, 44f, t = 12))
        body.addView(rightCol, kit.lp(0, -1, 1f, l = 14))

        root.addView(body, kit.lp(-1, 0, 1f))

        val dock = LinearLayout(a)
        root.addView(dock, kit.lp(-1, kit.dp(88), t = 12))
        Dock.mount(a, root, dock, Dock.Page.HOME)
    }

    fun start() {
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    CarBridge.state.collect { st ->
                        renderVehicle(st)
                        stage.updatePlug(st)
                    }
                }
                launch { CarBridge.drivePending.collect { renderVehicle(CarBridge.state.value) } }
                launch {
                    MediaHub.now.collect { m ->
                        lastMedia = m
                        lastMediaAt = SystemClock.elapsedRealtime()
                        renderMedia(m)
                    }
                }
                launch { TripLog.current.collect { renderTripA() } }
                launch { TripLog.trips.collect { renderTripA() } }
                launch { ConsumptionEstimator.trip.collect { renderTripA() } }
                launch { ConsumptionEstimator.average.collect { renderTripA() } }
                launch {
                    while (true) {
                        readHeroStatus()
                        tickMediaProgress()
                        delay(1_000L)
                    }
                }
                launch {
                    while (true) {
                        readHeroMotion()
                        delay(CarCard.MOTION_MS)
                    }
                }
            }
        }
    }

    fun onResume() {
        renderVehicle(CarBridge.state.value)
        renderTripA()
        stage.requestLayout()
    }

    fun onPause() {
        stage.stopAnimations()
    }

    // ── Center Hero Stage ──

    private fun buildCenterHero(): FrameLayout {
        val frame = FrameLayout(a)
        if (!light) {
            frame.addView(AmbientStageBg(), FrameLayout.LayoutParams(-1, -1))
        }

        stage = HeroCarStage().apply {
            isClickable = true
            isFocusable = true
            setOnClickListener {
                a.startActivity(Intent(a, VehicleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
            }
        }
        frame.addView(stage, FrameLayout.LayoutParams(-1, -1))

        // Top-left header block: MG4 EV + READY pill, battery/range line, doors/lock subtitle
        val header = kit.column().apply {
            setPadding(kit.dp(18), kit.dp(12), kit.dp(12), kit.dp(8))
        }

        val titleRow = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        val titleTv = TextView(a).apply {
            text = a.getString(R.string.hero_title)
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            letterSpacing = -0.01f
            includeFontPadding = false
            maxLines = 1
        }
        readyPill = TextView(a).apply {
            text = a.getString(R.string.hero_standby)
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            letterSpacing = 0.08f
            includeFontPadding = false
            setPadding(kit.dp(12), kit.dp(5), kit.dp(12), kit.dp(5))
            background = GradientDrawable().apply {
                cornerRadius = kit.dp(14).toFloat()
                setColor(pillFill)
                setStroke(kit.dp(1).coerceAtLeast(1), pillBorder)
            }
        }
        titleRow.addView(titleTv)
        titleRow.addView(readyPill, kit.lp(-2, -2, l = 12))
        header.addView(titleRow)

        val batRow = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        val batIcon = ImageView(a).apply {
            setImageResource(R.drawable.ic_battery)
            setColorFilter(cyan)
        }
        heroBatRange = TextView(a).apply {
            text = "—"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            includeFontPadding = false
            maxLines = 1
        }
        batRow.addView(batIcon, LinearLayout.LayoutParams(kit.dp(20), kit.dp(20)).apply { rightMargin = kit.dp(8) })
        batRow.addView(heroBatRange)
        header.addView(batRow, kit.lp(-2, -2, t = 8))

        heroDoors = TextView(a).apply {
            text = "—"
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            includeFontPadding = false
            maxLines = 1
            isClickable = true
            isFocusable = true
            setPadding(0, kit.dp(4), kit.dp(8), kit.dp(4))
            setOnClickListener { toggleDoors() }
        }
        header.addView(heroDoors, kit.lp(-2, -2, t = 4))

        frame.addView(header, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START))

        // Bottom-center gear/state label (e.g. "P • PARKED")
        gearText = TextView(a).apply {
            text = "—"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            letterSpacing = 0.06f
            includeFontPadding = false
            maxLines = 1
        }
        frame.addView(gearText, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = kit.dp(16)
        })

        return frame
    }

    private fun toggleDoors() {
        val current = lockedNow
        a.lifecycleScope.launch(Dispatchers.IO) {
            if (current != null) CarBridge.setDoors(!current) else CarBridge.lockDoors()
        }
    }

    private suspend fun readHeroStatus() {
        val (ready, gear, locked, windows, lit) = withContext(Dispatchers.IO) {
            if (BuildConfig.MOCK) {
                StatusSnapshot(true, VehicleActivity.MOCK_GEAR, VehicleActivity.MOCK_LOCKED, VehicleActivity.MOCK_WINDOWS, VehicleActivity.MOCK_LIGHTS)
            } else {
                val r = try { ReadyState.ready() } catch (_: Exception) { null }
                val g = try { ReadyState.gearRaw() } catch (_: Exception) { null }
                val l = try { CarBridge.doorsLocked() } catch (_: Exception) { null }
                val w = try { CarWindows.positions() } catch (_: Exception) { listOf(null, null, null, null) }
                val hl = try { CarProps.readAny(VehicleActivity.SIDE_LIGHTS).let { it.isNotEmpty() && it != "0" && it != "false" } } catch (_: Exception) { false }
                StatusSnapshot(r, g, l, w, hl)
            }
        }
        gearNow = gear
        lockedNow = locked

        // READY / STANDBY pill
        val readyOn = ready == true
        readyPill.text = a.getString(if (readyOn) R.string.ch_ready else R.string.hero_standby)
        readyPill.setTextColor(if (readyOn) readyGreen else textMuted)
        readyPill.background = GradientDrawable().apply {
            cornerRadius = kit.dp(14).toFloat()
            if (readyOn) {
                setColor(if (light) 0x2216A34A else 0xFF132D22.toInt())
                setStroke(kit.dp(1).coerceAtLeast(1), if (light) readyGreen else 0xFF287353.toInt())
            } else {
                setColor(pillFill)
                setStroke(kit.dp(1).coerceAtLeast(1), pillBorder)
            }
        }
        readyPill.alpha = if (ready == null) 0.55f else 1f

        // Bottom gear label with bold gear letter
        val rawGear = gearLabel(gear)
        gearText.text = styleGearLabel(rawGear)

        // Door / lock subtitle
        when (locked) {
            true -> {
                heroDoors.text = a.getString(R.string.hero_doors_closed_locked)
                heroDoors.setTextColor(textMuted)
            }
            false -> {
                heroDoors.text = a.getString(R.string.hero_doors_closed_unlocked)
                heroDoors.setTextColor(kit.color(R.color.accent_heat))
            }
            null -> {
                heroDoors.text = "—"
                heroDoors.setTextColor(textMuted)
            }
        }

        stage.showOpenings(windows, lit)
        val cfg = look.config(if (look.threeQuarter) PaintShop.View.Q34 else PaintShop.View.SIDE)
        if (cfg != lastLook) {
            lastLook = cfg
            stage.requestLayout()
        }
    }

    private fun styleGearLabel(label: String): CharSequence {
        if (label.length < 2 || label == "—") return label
        return SpannableStringBuilder(label).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private suspend fun readHeroMotion() {
        if (Maintenance.on(a)) {
            stage.clearMotion()
            braking = false
            return
        }
        val (turn, speed, pedal) = CarCard.readMotionNow()
        braking = CarMotion.brakeOf(pedal, braking)
        stage.updateMotion(CarMotion.signalOf(turn), braking, speed, gearNow == CarCard.GEAR_R)
    }

    internal fun gearLabel(gear: Int?): String = when (gear) {
        1 -> a.getString(R.string.hero_gear_p)
        2 -> a.getString(R.string.hero_gear_r)
        3 -> a.getString(R.string.hero_gear_n)
        4 -> a.getString(R.string.hero_gear_d)
        else -> "—"
    }

    private data class StatusSnapshot(
        val ready: Boolean?,
        val gear: Int?,
        val locked: Boolean?,
        val windows: List<Float?>,
        val lights: Boolean,
    )

    /** Dark ambient radial spotlight + subtle cyan bottom accent glow behind the MG4. */
    private inner class AmbientStageBg : View(a) {
        private val radialPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val barRect = RectF()
        private var lastW = 0
        private var lastH = 0

        override fun onDraw(canvas: Canvas) {
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return
            if (w != lastW || h != lastH) {
                lastW = w
                lastH = h
                val radius = maxOf(w, h) * 0.62f
                radialPaint.shader = RadialGradient(
                    w * 0.50f, h * 0.56f, radius,
                    intArrayOf(0xFF1F2B38.toInt(), 0xFF121822.toInt(), 0x000A0E14),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP,
                )
                glowPaint.shader = LinearGradient(
                    w * 0.30f, 0f, w * 0.70f, 0f,
                    intArrayOf(0x0022D3EE, 0xCC22D3EE.toInt(), 0x0022D3EE),
                    floatArrayOf(0f, 0.5f, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), radialPaint)
            val barH = kit.dp(3).toFloat()
            barRect.set(w * 0.30f, h - barH, w * 0.70f, h.toFloat())
            canvas.drawRoundRect(barRect, barH, barH, glowPaint)
        }
    }

    /** Dominant borderless MG4 visual filling the Center Hero stage. */
    private inner class HeroCarStage : FrameLayout(a) {
        private val car = CarImage(a).apply { reflection = false }
        private val lights = HeadLights(a).apply { dark = !light; car = this@HeroCarStage.car }
        private val motion = CarMotion(a).apply {
            picture = { car.picture }
            settled = { car.settled }
            config = { car.shown }
            appear = { car.appear() }
            car.followers.add(this)
        }
        private val plug = PlugAnimation(car, dashScale = 1.5f)

        init {
            clipChildren = true
            addView(car, LayoutParams(-1, -1))
            addView(lights, LayoutParams(-1, -1))
            addView(motion, LayoutParams(-1, -1))
            car.onPainted = { car.invalidate(); motion.pictureChanged(); plug.pictureChanged() }
        }

        fun showOpenings(windows: List<Float?>, lit: Boolean) {
            car.showWindows(windows.getOrNull(0), windows.getOrNull(2))
            lights.lightsOn = lit
        }

        fun updatePlug(s: VehicleState) {
            plug.update(PlugState.from(s))
        }

        fun updateMotion(signal: CarMotion.Signal, brake: Boolean, speed: Float?, reverse: Boolean) {
            motion.setBrake(brake)
            motion.setSignal(signal)
            motion.setMotion(speed, reverse)
        }

        fun clearMotion() {
            motion.setSignal(CarMotion.Signal.NONE)
            motion.setBrake(false)
            motion.setMotion(0f, false)
        }

        fun stopAnimations() {
            plug.stop()
            motion.stop()
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            placeCar()
        }

        private fun placeCar() {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val q = look.threeQuarter
            val view = if (q) PaintShop.View.Q34 else PaintShop.View.SIDE
            val m = PaintShop.meta(a).getValue(view)
            val an = m.anchors
            fun pt(key: String, part: String, i: Int) = an.getJSONObject(key).getJSONArray(part).getDouble(i).toFloat()
            val (cL, cT, cR) = if (q) Triple(166f, 79f, 1442f) else Triple(61f, 31f, 1782f)
            val gF = pt("front", "ground", 1)
            val gR = pt("rear", "ground", 1)
            val padX = kit.dp(24).toFloat()
            val topReserve = kit.dp(88).toFloat()
            val bottomReserve = kit.dp(62).toFloat()
            val availW = (w - padX * 2f).coerceAtLeast(1f)
            val availH = (h - topReserve - bottomReserve).coerceAtLeast(1f)
            val k = minOf(availW / (cR - cL), availH / (maxOf(gF, gR) - cT))
            val bx = w / 2f - (cL + cR) / 2f * k
            val groupH = (maxOf(gF, gR) - cT) * k
            val by = topReserve + (availH - groupH) / 2f - cT * k
            car.box.set(bx, by, bx + m.w * k, by + m.h * k)
            car.groundY = by + gF * k
            car.reflection = !q
            lights.box.set(car.box); lights.threeQuarter = q; lights.invalidate()
            motion.box.set(car.box); motion.threeQuarter = q; motion.invalidate()
            car.show(look.config(view), (m.w * k).toInt())
            car.invalidate()
        }
    }

    // ── Right Column: Top Media Card ──

    private fun heroCardContainer(): LinearLayout = kit.column().apply {
        setPadding(kit.dp(20), kit.dp(18), kit.dp(20), kit.dp(16))
        background = GradientDrawable().apply {
            cornerRadius = kit.dp(18).toFloat()
            setColor(cardFill)
            setStroke(kit.dp(1).coerceAtLeast(1), cardBorder)
        }
    }

    private fun buildMediaCard(): LinearLayout {
        val p = heroCardContainer()

        val info = kit.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
        }
        val frame = RoundedFrame(a).apply { setBackgroundResource(R.drawable.bg_art) }
        mediaArt = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        frame.addView(mediaArt, FrameLayout.LayoutParams(-1, -1))
        info.addView(frame, kit.lp(kit.dp(80), kit.dp(80)))

        val texts = kit.column()
        mediaTitle = TextView(a).apply {
            text = a.getString(R.string.no_media)
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        mediaArtist = TextView(a).apply {
            text = ""
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        texts.addView(mediaTitle)
        texts.addView(mediaArtist, kit.lp(-1, -2, t = 4))
        info.addView(texts, kit.lp(0, -2, 1f, l = 14))
        info.setOnClickListener {
            if (MediaHub.openCarPlayNowPlaying() || MediaHub.openServiceMediaApp()) return@setOnClickListener
            when (val t = MediaHub.tapTarget()) {
                is MediaHub.Tap.Open -> Apps.open(a, t.cn, "Media")
                MediaHub.Tap.Radio -> Apps.open(a, Apps.RADIO, "Radio")
                MediaHub.Tap.Web, MediaHub.Tap.Nothing -> Log.i("Media", "hero media card touched: nothing to open")
            }
        }
        p.addView(info, kit.lp(-1, -2))

        // Cyan progress bar + elapsed / duration timestamps
        mediaProgress = HeroProgressBar()
        p.addView(mediaProgress, kit.lp(-1, kit.dp(16), t = 14))

        val times = kit.row()
        mediaElapsed = TextView(a).apply {
            text = "00:00"
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            includeFontPadding = false
        }
        mediaDuration = TextView(a).apply {
            text = "00:00"
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            includeFontPadding = false
            gravity = Gravity.END
        }
        times.addView(mediaElapsed, kit.lp(0, -2, 1f))
        times.addView(mediaDuration, kit.lp(0, -2, 1f))
        p.addView(times, kit.lp(-1, -2, t = 2))

        // Circular transport controls: Prev / Play-Pause / Next
        val controls = kit.row().apply { gravity = Gravity.CENTER }
        val prev = circleTransportButton(R.drawable.ic_prev, 48, primary = false) { MediaHub.previous() }
        mediaPlay = circleTransportButton(R.drawable.ic_play, 60, primary = true) { MediaHub.playPause() }.apply {
            setOnLongClickListener {
                a.startActivity(Intent(a, SoundActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
                true
            }
        }
        val next = circleTransportButton(R.drawable.ic_next, 48, primary = false) { MediaHub.next() }
        controls.addView(prev)
        controls.addView(mediaPlay, kit.lp(kit.dp(60), kit.dp(60), l = 20, r = 20))
        controls.addView(next)
        p.addView(controls, kit.lp(-1, 0, 1f, t = 6))

        // Source subtitle (tappable for SourceMenu)
        mediaSource = TextView(a).apply {
            text = a.getString(R.string.title_media)
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(kit.dp(12), kit.dp(4), kit.dp(12), kit.dp(2))
            SourceMenu.attach(a, this)
        }
        p.addView(mediaSource, kit.lp(-1, -2, t = 4))

        return p
    }

    private fun circleTransportButton(iconRes: Int, sizeDp: Int, primary: Boolean, onClick: () -> Unit): ImageButton =
        ImageButton(a).apply {
            val px = kit.dp(sizeDp)
            layoutParams = LinearLayout.LayoutParams(px, px)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (primary) (if (light) kit.color(R.color.accent_action) else 0xFF283447.toInt()) else pillFill)
                setStroke(kit.dp(1).coerceAtLeast(1), if (primary) (if (light) kit.color(R.color.accent_action) else 0xFF3E4E67.toInt()) else pillBorder)
            }
            foreground = RippleDrawable(
                ColorStateList.valueOf(textPrimary and 0x00FFFFFF or (0x33 shl 24)),
                null,
                GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF000000.toInt()) },
            )
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = kit.dp(if (primary) 16 else 13)
            setPadding(pad, pad, pad, pad)
            setColorFilter(if (primary && light) kit.color(R.color.on_action) else textPrimary)
            setOnClickListener { onClick() }
        }

    private fun renderMedia(m: MediaHub.NowPlaying) {
        if (!m.available) {
            mediaTitle.text = a.getString(R.string.no_media)
            mediaArtist.text = ""
            mediaSource.text = a.getString(R.string.title_media)
        } else {
            mediaTitle.text = m.title.ifEmpty { m.source }
            mediaArtist.text = listOf(m.artist, m.album, m.radioText).filter { it.isNotBlank() }.joinToString(" · ")
            mediaSource.text = m.source.ifEmpty { a.getString(R.string.title_media) }
        }
        val art = m.art.takeUnless { prefs.mediaHideArt }
        mediaArt.setImageBitmap(art)
        mediaPlay.setImageResource(if (m.playing) R.drawable.ic_pause else R.drawable.ic_play)
        mediaPlay.isEnabled = m.available
        tickMediaProgress()
    }

    private fun tickMediaProgress() {
        val m = lastMedia
        if (!m.available || m.durationMs <= 0L) {
            mediaProgress.setProgress(0f, hasDuration = false)
            mediaElapsed.text = "—"
            mediaDuration.text = "—"
            return
        }
        val delta = if (m.playing && lastMediaAt > 0L) (SystemClock.elapsedRealtime() - lastMediaAt).coerceAtLeast(0L) else 0L
        val pos = (m.positionMs + delta).coerceIn(0L, m.durationMs)
        mediaProgress.setProgress(pos.toFloat() / m.durationMs.toFloat(), hasDuration = true)
        mediaElapsed.text = formatDuration(pos)
        mediaDuration.text = formatDuration(m.durationMs)
    }

    // ── Right Column: Bottom Status & Quick Controls Card ──

    private fun buildStatusCard(): LinearLayout {
        val p = heroCardContainer()

        // Top row: Battery icon + bold SoC% (left) and "<range> km remaining" (right)
        val topRow = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        val batIcon = ImageView(a).apply {
            setImageResource(R.drawable.ic_battery)
            setColorFilter(textMuted)
        }
        cardSoc = TextView(a).apply {
            text = "—"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            includeFontPadding = false
            maxLines = 1
        }
        cardRemaining = TextView(a).apply {
            text = "—"
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            includeFontPadding = false
            maxLines = 1
            gravity = Gravity.END
        }
        topRow.addView(batIcon, LinearLayout.LayoutParams(kit.dp(20), kit.dp(20)).apply { rightMargin = kit.dp(8) })
        topRow.addView(cardSoc, kit.lp(-2, -2))
        topRow.addView(cardRemaining, kit.lp(0, -2, 1f, l = 8))
        p.addView(topRow, kit.lp(-1, -2))

        // Slim full-width cyan battery progress bar
        cardBatteryBar = HeroBatteryBar()
        p.addView(cardBatteryBar, kit.lp(-1, kit.dp(7), t = 12))

        // Middle row: two side-by-side pill buttons (Lane Assist + Drive Mode)
        val pillsRow = kit.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
        }
        pillLane = quickPill(
            onClick = { toggleLaneAssist() },
            onLongClick = { DrivingCard.openAll(a) },
        )
        pillMode = quickPill(
            onClick = { cycleDriveMode() },
            onLongClick = { DrivingCard.openAll(a) },
        )
        pillsRow.addView(pillLane, kit.lp(0, kit.dp(46), 1f, r = 5))
        pillsRow.addView(pillMode, kit.lp(0, kit.dp(46), 1f, l = 5))
        p.addView(pillsRow, kit.lp(-1, -2, t = 16))

        // Bottom row: compact Trip A line
        cardTripA = TextView(a).apply {
            text = a.getString(R.string.hero_trip_a) + " —"
            setTextColor(textMuted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        p.addView(cardTripA, kit.lp(-1, -2, t = 14))

        return p
    }

    private fun quickPill(onClick: () -> Unit, onLongClick: () -> Unit): TextView = TextView(a).apply {
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        setPadding(kit.dp(12), 0, kit.dp(12), 0)
        isClickable = true
        isFocusable = true
        foreground = RippleDrawable(
            ColorStateList.valueOf(textPrimary and 0x00FFFFFF or (0x33 shl 24)),
            null,
            GradientDrawable().apply { cornerRadius = kit.dp(23).toFloat(); setColor(0xFF000000.toInt()) },
        )
        setOnClickListener { onClick() }
        setOnLongClickListener { onLongClick(); true }
    }

    private fun paintPill(tv: TextView, highlighted: Boolean, pending: Boolean, enabled: Boolean) {
        tv.isEnabled = enabled
        tv.alpha = if (enabled) 1f else 0.55f
        val d = a.resources.displayMetrics.density
        tv.background = GradientDrawable().apply {
            cornerRadius = kit.dp(23).toFloat()
            setColor(
                when {
                    highlighted && !light -> 0xFF142834.toInt()
                    highlighted && light -> cyan and 0x00FFFFFF or (0x20 shl 24)
                    else -> pillFill
                },
            )
            when {
                highlighted && pending -> setStroke((1.5f * d).toInt().coerceAtLeast(1), cyan, kit.dp(6).toFloat(), kit.dp(4).toFloat())
                highlighted -> setStroke((1.5f * d).toInt().coerceAtLeast(1), cyan)
                pending -> setStroke((1.5f * d).toInt().coerceAtLeast(1), textMuted, kit.dp(6).toFloat(), kit.dp(4).toFloat())
                else -> setStroke((1f * d).toInt().coerceAtLeast(1), pillBorder)
            }
        }
    }

    private fun toggleLaneAssist() {
        val cur = CarBridge.state.value.lasMode
        val available = LaneModes.current()
        if (cur != null && cur != 1) {
            prefs.shortcutLaneMode = cur
            CarBridge.setLaneMode(1)
        } else {
            val restore = LaneModes.equivalent(prefs.shortcutLaneMode.takeIf { it != 1 } ?: 3, available)
            CarBridge.setLaneMode(restore)
        }
        renderVehicle(CarBridge.state.value)
    }

    private fun cycleDriveMode() {
        val cur = CarBridge.state.value.driveMode
        val modes = DriveSettings.DRIVE_MODES
        val idx = modes.indexOf(cur)
        val next = modes[(idx + 1) % modes.size]
        CarBridge.setDriveMode(next)
        renderVehicle(CarBridge.state.value)
    }

    private fun renderVehicle(st: VehicleState) {
        val pending = CarBridge.drivePending.value
        val soc = st.batteryPercent
        val range = st.rangeKm

        // Top-left Hero battery & range line
        heroBatRange.text = when {
            soc != null && range != null -> a.getString(R.string.hero_range_line, soc, Units.distText(a, range.toFloat()))
            soc != null -> "$soc%"
            range != null -> "${Units.distText(a, range.toFloat())} ${a.getString(R.string.range_label)}"
            else -> "—"
        }

        // Bottom-right card battery % + remaining + slim cyan bar
        cardSoc.text = if (soc != null) "$soc%" else "—"
        cardRemaining.text = if (range != null) a.getString(R.string.hero_remaining_line, Units.distText(a, range.toFloat())) else "—"
        cardBatteryBar.setFraction((soc ?: 0).coerceIn(0, 100) / 100f, known = soc != null)

        // Lane Assist pill ("Lane Assist: ON" / "Lane Assist: OFF")
        val laneKnown = st.lasMode != null
        val laneOn = st.lasMode != null && st.lasMode != 1
        val lanePrefix = a.getString(R.string.hero_lane_label)
        val laneVal = when {
            !laneKnown -> "—"
            laneOn -> a.getString(R.string.hero_on)
            else -> a.getString(R.string.off)
        }
        val laneText = SpannableStringBuilder("$lanePrefix $laneVal").apply {
            setSpan(ForegroundColorSpan(textPrimary), 0, lanePrefix.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(
                ForegroundColorSpan(if (laneOn) cyan else textMuted),
                lanePrefix.length + 1,
                length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        pillLane.text = laneText
        paintPill(pillLane, highlighted = laneOn, pending = "lasMode" in pending, enabled = laneKnown)

        // Drive Mode pill ("Drive Mode: Normal")
        val modeKnown = st.driveMode != null
        val modePrefix = a.getString(R.string.hero_drive_mode_label)
        val modeVal = if (modeKnown) VehicleState.driveModeLabel(st.driveMode) else "—"
        pillMode.text = "$modePrefix $modeVal"
        pillMode.setTextColor(if (modeKnown) textPrimary else textMuted)
        paintPill(pillMode, highlighted = false, pending = "driveMode" in pending, enabled = modeKnown)
    }

    private fun renderTripA() {
        val cur = TripLog.current.value ?: TripLog.trips.value.firstOrNull()
        val estTrip = ConsumptionEstimator.trip.value
        val distKm: Float? = when {
            cur != null && cur.km >= 0.1f -> cur.km
            estTrip.distanceKm > 0 -> estTrip.distanceKm.toFloat()
            else -> null
        }
        val per100: Float? = cur?.per100 ?: estTrip.kwhPer100 ?: ConsumptionEstimator.average.value
        val prefix = a.getString(R.string.hero_trip_a)
        cardTripA.text = when {
            distKm != null && per100 != null ->
                "$prefix ${Units.distText(a, distKm, decimals = 1)} • ${Units.consText(a, per100)} ${Units.consUnit(a)}"
            distKm != null ->
                "$prefix ${Units.distText(a, distKm, decimals = 1)}"
            per100 != null ->
                "$prefix ${Units.consText(a, per100)} ${Units.consUnit(a)}"
            else ->
                "$prefix —"
        }
    }

    // ── Custom Cyan Progress Bars ──

    /** Thin media progress bar with cyan fill and glowing thumb dot. */
    private inner class HeroProgressBar : View(a) {
        private var fraction = 0f
        private var hasDuration = false
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (light) kit.color(R.color.panel_border) else 0xFF283447.toInt()
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan }
        private val rect = RectF()

        fun setProgress(f: Float, hasDuration: Boolean) {
            fraction = f.coerceIn(0f, 1f)
            this.hasDuration = hasDuration
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cy = h / 2f
            val trackH = kit.dp(3).toFloat()
            val thumbR = kit.dp(5).toFloat()
            val left = thumbR
            val right = (w - thumbR).coerceAtLeast(left)
            rect.set(left, cy - trackH / 2f, right, cy + trackH / 2f)
            canvas.drawRoundRect(rect, trackH, trackH, trackPaint)
            if (hasDuration) {
                val fillX = left + (right - left) * fraction
                rect.set(left, cy - trackH / 2f, fillX, cy + trackH / 2f)
                canvas.drawRoundRect(rect, trackH, trackH, fillPaint)
                canvas.drawCircle(fillX, cy, thumbR, fillPaint)
            }
        }
    }

    /** Full-width slim cyan horizontal battery bar. */
    private inner class HeroBatteryBar : View(a) {
        private var fraction = 0f
        private var known = false
        private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (light) kit.color(R.color.panel_border) else 0xFF263244.toInt()
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cyan }
        private val rect = RectF()

        fun setFraction(f: Float, known: Boolean) {
            fraction = f.coerceIn(0f, 1f)
            this.known = known
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val r = h / 2f
            rect.set(0f, 0f, w, h)
            canvas.drawRoundRect(rect, r, r, trackPaint)
            if (known && fraction > 0f) {
                rect.set(0f, 0f, (w * fraction).coerceAtLeast(h), h)
                canvas.drawRoundRect(rect, r, r, fillPaint)
            }
        }
    }

    companion object {
        internal fun formatDuration(ms: Long): String {
            val totalSec = (ms / 1000L).coerceAtLeast(0L)
            val mins = totalSec / 60L
            val secs = totalSec % 60L
            return String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    }
}
