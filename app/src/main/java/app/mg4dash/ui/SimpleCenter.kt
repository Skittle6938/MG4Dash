package app.mg4dash.ui

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.IceAlert
import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargeSession
import app.mg4dash.map.NavRepo
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Clock
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units
import app.mg4dash.weather.WeatherRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The Simple home's line under the middle (18/12): the time, the connections, the sky and the outside temperature. */
class SimpleHeader(private val a: Activity) {
    private val kit = Kit(a)
    private val clock = kit.text("", 68f, light = true).apply { typeface = Themes.valueFont(a); maxLines = 1 }
    internal val connections = ConnectionRow(a, large = true)
    private val icon = ImageView(a)
    private val temp = kit.text("—", 54f, light = true).apply { typeface = Themes.valueFont(a); maxLines = 1 }
    val view: LinearLayout = kit.panel().apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(kit.dp(22), 0, kit.dp(20), 0)
        addView(clock, kit.lp(-2, -2))
        addView(connections, kit.lp(0, -1, 1f, l = 10, r = 10))
        addView(kit.row().apply {
            isClickable = true; contentDescription = a.getString(R.string.title_weather)
            setOnClickListener { WeatherRepo.refreshNow(a) }
            addView(icon, LinearLayout.LayoutParams(kit.dp(50), kit.dp(50)))
            addView(temp, kit.lp(-2, -2, l = 10))
        }, kit.lp(-2, -1))
    }

    init {
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = tick.run()
            override fun onViewDetachedFromWindow(v: View) { view.removeCallbacks(tick) }
        })
    }
    private val tick: Runnable = object : Runnable {
        override fun run() {
            clock.put(Clock.hm(a))
            view.removeCallbacks(this); view.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L)
        }
    }

    /** The car's own sensor first, else the forecast's temperature. */
    fun render(w: WeatherRepo.Weather?, s: VehicleState) {
        icon.putImage(w?.let { WeatherRepo.icon(it.code) } ?: R.drawable.ic_cloud)
        icon.putTint(kit.color(w?.let { WeatherRepo.iconColor(it.code) } ?: R.color.text_sub))
        val n = s.outsideTemp?.let { Math.round(it) } ?: w?.tempC
        if (n == null) temp.put("—") else IceAlert.put(temp, "$n°", "$n°", s.outsideTemp)
    }
}

/**
 * The middle of the Simple home (18/12, #280): plugged in, the charge or V2L takes over; otherwise Weather (full height
 * by default, or stacked above a sober Car + tyres view when [Prefs.simpleShowCar] is enabled). When navigation (active
 * guidance or live MG4Link picture) is available, a horizontal or vertical swipe switches between Weather and Navigation.
 * Starting navigation focuses it automatically while still letting the user swipe away; ending navigation returns to
 * Weather. The Android Auto card stays laid out under the others, always at the same size.
 */
class SimpleSlot(private val a: Activity) {
    enum class Show { CHARGE, AA, GUIDANCE, WEATHER }
    private enum class Page { HOME, NAV }

    private val kit = Kit(a)
    private val prefs = Prefs(a)
    internal val tile = ProjectionTileCard(a).apply { onLook = { choose() } }
    private val aa = FrameLayout(a).apply {
        setBackgroundResource(R.drawable.bg_panel); elevation = kit.dp(6).toFloat()
        tag = FadeOutline.FRONT; setTag(R.id.card_opaque, true)
        addView(tile, FrameLayout.LayoutParams(-1, -1))
    }
    internal val carCard = app.mg4dash.cards.CarCard(a).apply {
        simple = true
        setOnClickListener { app.mg4dash.MainActivity.openPage(a, Dock.Page.VEHICLE) }
        setOnLongClickListener { openWeatherOptions(includeCar = true); true }
    }
    private val charge = ChargeFace()
    private val guidance = GuidanceFace()
    private val weather = WeatherFace()
    val view: SwipeBox = SwipeBox(a, vertical = true, horizontal = true) { dir -> swipe(dir) }.apply {
        active = { !plugged() && carouselPages().size > 1 }
    }

    internal var now: Show? = null
        private set
    private var visible = false
    private var carCardActive = false
    private var car = VehicleState()
    private var nav: NavRepo.Nav? = null
    private var wasNavActive = false
    private var currentPage: Page = Page.HOME

    init {
        for (v in listOf(aa, weather.view, guidance.view, charge.view)) view.addView(v, FrameLayout.LayoutParams(-1, -1))
        choose()
    }

    private fun openWeatherOptions(includeCar: Boolean) {
        val title = a.getString(if (includeCar) HomeSlots.Card.CAR.label else R.string.title_weather)
        val icon = if (includeCar) HomeSlots.Card.CAR.icon else R.drawable.ic_cloud
        val popup = OptionsPopup(a, title, icon).toggle(
            a.getString(R.string.sh_car_under_weather),
            a.getString(R.string.sh_car_under_weather_desc),
            { prefs.simpleShowCar },
        ) { on ->
            prefs.simpleShowCar = on
            weather.applyLayout()
            syncCarCard()
        }
        if (includeCar) carCard.options(popup)
        popup.show { if (includeCar) carCard.optionsClosed() }
    }

    private fun navAvailable(): Boolean = nav != null || tile.look != ProjectionTileCard.Look.FACE
    private fun carouselPages(): List<Page> =
        if (navAvailable()) listOf(Page.HOME, Page.NAV) else listOf(Page.HOME)

    /** Home in sight: only then MG4Link (and the optional Car view while shown) draws. */
    fun shown(on: Boolean) { visible = on; follow(); syncCarCard() }

    /** Refreshes the Weather/Car layout after returning from Settings or a profile switch. */
    fun refresh() {
        weather.applyLayout()
        syncCarCard()
        if (carCardActive) carCard.shown(true)
    }

    private fun plugged() = VehicleState.isPlugged(car.chargeStatus)
    private fun follow() = tile.shown(visible && !plugged())

    internal fun swipe(dir: Int) {
        if (plugged()) return
        val pages = carouselPages()
        if (pages.size < 2) return
        val idx = pages.indexOf(currentPage).takeIf { it >= 0 } ?: 0
        currentPage = pages[(idx + dir + pages.size) % pages.size]
        choose()
    }

    fun render(s: VehicleState, session: ChargeSession?) {
        val before = plugged(); car = s
        if (before != plugged()) follow()
        choose()
        if (now == Show.CHARGE) charge.render(s, session)
    }
    fun render(n: NavRepo.Nav?) {
        val navNow = n != null
        val started = !wasNavActive && navNow
        val ended = wasNavActive && !navNow
        wasNavActive = navNow
        nav = n
        if (started) currentPage = Page.NAV
        else if (ended) currentPage = Page.HOME
        choose()
        n?.let { guidance.render(it) }
    }
    fun render(w: WeatherRepo.Weather?, s: VehicleState) = weather.render(w, s)

    private fun choose() {
        if (!plugged() && currentPage !in carouselPages()) currentPage = Page.HOME
        val want = when {
            plugged() -> Show.CHARGE
            currentPage == Page.NAV -> if (tile.look != ProjectionTileCard.Look.FACE) Show.AA else Show.GUIDANCE
            else -> Show.WEATHER
        }
        if (want != now) {
            now = want
            // Laid out all the time (its surface keeps its size), only not drawn; the others have their opaque place over it
            aa.alpha = if (want == Show.AA) 1f else 0f
            charge.view.visibility = if (want == Show.CHARGE) View.VISIBLE else View.INVISIBLE
            guidance.view.visibility = if (want == Show.GUIDANCE) View.VISIBLE else View.INVISIBLE
            weather.view.visibility = if (want == Show.WEATHER) View.VISIBLE else View.INVISIBLE
        }
        syncCarCard()
    }

    private fun syncCarCard() {
        val active = visible && now == Show.WEATHER && prefs.simpleShowCar
        if (active != carCardActive) {
            carCardActive = active
            carCard.shown(active)
        }
    }

    private fun face() = kit.panel().apply { setPadding(kit.dp(26), kit.dp(18), kit.dp(26), kit.dp(20)); isClickable = true }
    private fun LinearLayout.gap() = addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
    private fun one(sp: Float, colour: Int = R.color.text_value, light: Boolean = false) = kit.text("", sp, colour, light).apply {
        maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; if (light) typeface = Themes.valueFont(a)
    }

    // ── The charge, V2L ──

    private inner class ChargeFace {
        private val title = one(30f, R.color.text_title)
        private val pct = one(128f, light = true)
        private val kw = one(56f, light = true)
        private val kwUnit = one(28f, R.color.text_sub).apply { text = "kW" }
        private val speed = one(28f, R.color.text_sub)
        private val powerBox = kit.column().apply {
            gravity = Gravity.END
            addView(kit.row().apply {
                gravity = Gravity.BOTTOM; isBaselineAligned = false
                addView(kw, kit.lp(-2, -2)); addView(kwUnit, kit.lp(-2, -2, l = 8, b = 8))
            }, kit.lp(-2, -2))
            addView(speed, kit.lp(-2, -2, t = 2))
        }
        private val bar = LimitBar(a).apply { drag.chosen = { ChargeLimit.set(a, it) } }
        private val line = one(30f, R.color.text_sub)
        private val button = kit.text("", 32f).apply {
            gravity = Gravity.CENTER; isClickable = true; isFocusable = true; background = GradientDrawable()
            typeface = app.mg4dash.ui.Fonts.medium
            setOnClickListener {
                // Greyed and disabled by paint() while the car has not answered; once it has, "Stop" works at once
                busyFor = text.toString(); busyUntil = SystemClock.uptimeMillis() + BUSY_MS; paint(car)
                postDelayed({ paint(car) }, BUSY_MS + 50)
                ChargeButton.press()
            }
        }
        private var busyUntil = 0L
        private var busyFor: String? = null
        private var session: ChargeSession? = null
        private var paintedKey: Array<Any?>? = null

        val view = face().apply {
            setOnClickListener { if (session != null) ChargeCard.open(a) else app.mg4dash.MainActivity.openPage(a, Dock.Page.ENERGY) }
            addView(title, kit.lp(-1, -2))
            gap()
            addView(kit.row().apply {
                gravity = Gravity.BOTTOM
                addView(pct, kit.lp(0, -2, 1f)); addView(powerBox, kit.lp(-2, -2, l = 8, b = 12))
            }, kit.lp(-1, -2))
            addView(bar, kit.lp(-1, kit.dp(LimitBar.HEIGHT), t = 4))
            addView(line, kit.lp(-1, -2, t = 10))
            gap()
            addView(button, kit.lp(-1, kit.dp(96)))
            bar.reachedFrom(this)
        }

        fun render(s: VehicleState, live: ChargeSession?) {
            session = live
            val v2l = VehicleState.isDischargeMode(s.chargeStatus)
            val flows = live != null && ChargeLog.flowing(live, s)
            title.put(if (flows) ChargeText.kindLive(a, live!!.kind) else VehicleState.chargeStatusLabel(s.chargeStatus))
            val soc = TrueSocStore.shownPercent(s)
            pct.put(soc?.let { "$it %" } ?: "— %")
            val liveKw = if (flows) live!!.points.lastOrNull()?.kw else null
            powerBox.visibility = if (flows) View.VISIBLE else View.GONE
            kw.put(if (flows) ChargeText.kw(liveKw) else "")
            val sp = if (flows && !v2l) app.mg4dash.energy.ChargeSpeed.format(a, liveKw, s, v2l = v2l) else null
            speed.put(sp); speed.visibility = if (sp != null) View.VISIBLE else View.GONE
            // As on the pane's Energy page; during V2L, the V2L's own stop, which is not changed here
            val limit = prefs.chargeLimit.takeIf { ChargeLimit.offered(a) && !v2l }
            bar.show(soc, if (v2l) live?.v2lStop else limit, !v2l, if (v2l) kit.color(R.color.accent_heat) else null, movable = !v2l)
            val min = s.chargeRemainMin?.takeIf { VehicleState.isCharging(s.chargeStatus) && it in 1..2000 }
            line.put(when {
                live?.kind == ChargeKind.V2L -> live.v2lStop?.let { a.getString(R.string.chg_v2l_stops_at, it) }
                min != null -> a.getString(R.string.chg_end_at, limit ?: 100, Clock.hm(a, Date(System.currentTimeMillis() + min * 60_000L)))
                limit != null -> a.getString(R.string.sh_limit, limit)
                else -> null
            })
            line.visibility = if (line.text.isEmpty()) View.GONE else View.VISIBLE
            paint(s)
        }

        private fun paint(s: VehicleState) {
            val visible = ChargeButton.shown(s)
            val label = if (VehicleState.isDischargeMode(s.chargeStatus)) Soft.sentence(ChargeButton.label(a, s), a.resources.configuration.locales[0])
                else a.getString(if (ChargeButton.stops(s)) R.string.sh_charge_stop else R.string.sh_charge_start)
            // Pressed: greyed until the car changed, 8 s at most
            val busy = SystemClock.uptimeMillis() < busyUntil && label == busyFor
            val c = ChargeButton.color(a, s)
            val prev = paintedKey
            if (prev != null && prev[0] == visible && prev[1] == label && prev[2] == busy && prev[3] == c) return
            paintedKey = arrayOf(visible, label, busy, c)
            val vis = if (visible) View.VISIBLE else View.GONE
            if (button.visibility != vis) button.visibility = vis
            button.put(label)
            if (button.isEnabled != !busy) button.isEnabled = !busy
            val alpha = if (busy) .5f else 1f
            if (button.alpha != alpha) button.alpha = alpha
            button.putColor(c)
            (button.background as GradientDrawable).apply {
                corners(a, kit.dp(14).toFloat()); setColor((c and 0x00FFFFFF) or (0x26 shl 24)); edge(a, 2, (c and 0x00FFFFFF) or (0xB0 shl 24))
            }
        }
    }

    // ── The next turn ──

    private inner class GuidanceFace {
        private val arrow = NavArrowView(a)
        private val distance = one(96f, light = true)
        private val exit = one(32f, R.color.text_sub)
        private val road = kit.text("", 42f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        private val trip = one(34f).apply { gravity = Gravity.CENTER }
        private val strip = FrameLayout(a).apply {
            background = GradientDrawable().apply { corners(a, kit.dp(14).toFloat()); setColor(kit.color(R.color.button_idle)); edge(a, 1, kit.color(R.color.panel_border)) }
            setPadding(kit.dp(16), 0, kit.dp(16), 0)
            addView(trip, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
        }
        val view = face().apply {
            setOnClickListener { Dock.openProjection(a) }
            gap()
            addView(kit.row().apply {
                addView(arrow, LinearLayout.LayoutParams(kit.dp(200), kit.dp(200)))
                addView(kit.column().apply { addView(distance); addView(exit, kit.lp(-1, -2)) }, kit.lp(0, -2, 1f, l = 24))
            }, kit.lp(-1, -2))
            addView(road, kit.lp(-1, -2, t = 8))
            gap()
            addView(strip, kit.lp(-1, kit.dp(88)))
        }
        init { FitText.apply(trip, 34f, 28f) }

        fun render(n: NavRepo.Nav) {
            arrow.set(n)
            distance.put(n.distanceMeters?.takeIf { it >= 0 }?.let { Units.navDistance(a, it) })
            val street = n.road.ifBlank { n.actionText }
            road.put(street)
            exit.put(n.actionText.takeIf { it != street })
            exit.visibility = if (exit.text.isEmpty()) View.GONE else View.VISIBLE
            trip.put(listOfNotNull(
                n.totalSeconds?.takeIf { it > 0 }?.let { ChargeText.minutes(a, (it + 59) / 60) },
                n.totalMeters?.takeIf { it > 0 }?.let { Units.navDistance(a, it) },
                n.arrival.takeIf { it.isNotBlank() },
                n.arrivalBattery?.let { a.getString(R.string.nav_battery_short, it) }).joinToString("  ·  "))
            strip.visibility = if (trip.text.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    // ── The day and forecast, with optional sober car + tyres below ──

    private inner class WeatherFace {
        private val date = one(32f, R.color.text_title)
        private val icon = ImageView(a)
        private val temp = one(120f, light = true)
        private val label = kit.text("", 32f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        private val place = one(28f, R.color.text_sub)
        private val hours = kit.row()
        private val gapTop = View(a)
        private val gapBottom = View(a)
        private val nowRow = kit.row().apply {
            addView(icon, LinearLayout.LayoutParams(kit.dp(112), kit.dp(112)))
            addView(temp, kit.lp(-2, -2, l = 16))
            addView(kit.column().apply { addView(label); addView(place, kit.lp(-1, -2, t = 2)) }, kit.lp(0, -2, 1f, l = 20))
        }
        private val weatherTop = kit.column().apply {
            isClickable = true
            setOnClickListener { WeatherRepo.refreshNow(a) }
            setOnLongClickListener { openWeatherOptions(includeCar = false); true }
            addView(date, kit.lp(-1, -2))
            addView(gapTop, LinearLayout.LayoutParams(1, 0, 1f))
            addView(nowRow, kit.lp(-1, -2))
            addView(gapBottom, LinearLayout.LayoutParams(1, 0, 1f))
            addView(hours, kit.lp(-1, -2))
        }
        private val divider = View(a).apply { setBackgroundColor(kit.color(R.color.panel_border)) }
        val view = kit.panel().apply {
            addView(weatherTop, kit.lp(-1, 0, 1f))
            addView(divider, kit.lp(-1, 1, t = 6, b = 4))
            addView(carCard, kit.lp(-1, 0, 1f))
        }
        private var showingCar: Boolean? = null
        private var shownHours: List<WeatherRepo.Hour>? = null
        private var dateFmt: SimpleDateFormat? = null
        private var dateLocale: Locale? = null
        private var dateTimeZone: java.util.TimeZone? = null
        private var dateMinute = -1L
        private var dateText = ""

        init { applyLayout() }

        fun applyLayout() {
            val withCar = prefs.simpleShowCar
            if (showingCar == withCar) return
            showingCar = withCar
            if (withCar) {
                view.setPadding(kit.dp(20), kit.dp(12), kit.dp(20), kit.dp(8))
                weatherTop.layoutParams = kit.lp(-1, -2)
                gapTop.visibility = View.GONE
                gapBottom.visibility = View.GONE
                date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
                icon.layoutParams = LinearLayout.LayoutParams(kit.dp(76), kit.dp(76))
                temp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 88f)
                (temp.layoutParams as LinearLayout.LayoutParams).leftMargin = kit.dp(12)
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f); label.maxLines = 1
                (nowRow.layoutParams as LinearLayout.LayoutParams).topMargin = kit.dp(2)
                (hours.layoutParams as LinearLayout.LayoutParams).topMargin = kit.dp(4)
                divider.visibility = View.VISIBLE
                carCard.visibility = View.VISIBLE
            } else {
                view.setPadding(kit.dp(26), kit.dp(18), kit.dp(26), kit.dp(20))
                weatherTop.layoutParams = kit.lp(-1, 0, 1f)
                gapTop.visibility = View.VISIBLE
                gapBottom.visibility = View.VISIBLE
                date.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
                icon.layoutParams = LinearLayout.LayoutParams(kit.dp(112), kit.dp(112))
                temp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 120f)
                (temp.layoutParams as LinearLayout.LayoutParams).leftMargin = kit.dp(16)
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f); label.maxLines = 2
                (nowRow.layoutParams as LinearLayout.LayoutParams).topMargin = 0
                (hours.layoutParams as LinearLayout.LayoutParams).topMargin = 0
                divider.visibility = View.GONE
                carCard.visibility = View.GONE
            }
            // Rebuild hourly cells at the right icon/font size
            val prev = shownHours
            shownHours = null
            if (prev != null) populateHours(prev)
        }

        private fun populateHours(next: List<WeatherRepo.Hour>) {
            shownHours = next
            val withCar = prefs.simpleShowCar
            val iconDp = if (withCar) 36 else 60
            val tempSp = if (withCar) 32f else 38f
            val iconTop = if (withCar) 2 else 8
            val tempTop = if (withCar) 2 else 4
            hours.removeAllViews()
            for (h in next) hours.addView(kit.column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                addView(kit.text(Clock.hourLabel(a, h.label), 28f, R.color.text_sub).apply { gravity = Gravity.CENTER })
                addView(ImageView(a).apply { setImageResource(WeatherRepo.icon(h.code)); setColorFilter(kit.color(WeatherRepo.iconColor(h.code))) }, kit.lp(kit.dp(iconDp), kit.dp(iconDp), t = iconTop))
                addView(kit.text("${h.tempC}°", tempSp).apply { gravity = Gravity.CENTER }, kit.lp(-2, -2, t = tempTop))
            }, kit.lp(0, -2, 1f))
        }

        fun render(w: WeatherRepo.Weather?, s: VehicleState) {
            val locale = a.resources.configuration.locales[0]
            val tz = java.util.TimeZone.getDefault()
            val minute = System.currentTimeMillis() / 60_000L
            if (locale != dateLocale || tz != dateTimeZone || dateFmt == null) {
                dateLocale = locale
                dateTimeZone = tz
                dateFmt = SimpleDateFormat("EEEE d MMMM", locale).apply { timeZone = tz }
                dateMinute = -1L
            }
            if (minute != dateMinute) {
                dateMinute = minute
                dateText = dateFmt!!.format(Date(minute * 60_000L)).replaceFirstChar { it.titlecase(locale) }
            }
            date.put(dateText)
            icon.putImage(w?.let { WeatherRepo.icon(it.code) } ?: R.drawable.ic_cloud)
            icon.putTint(kit.color(w?.let { WeatherRepo.iconColor(it.code) } ?: R.color.text_sub))
            temp.put(w?.let { "${it.tempC}°" } ?: s.outsideTemp?.let { "${Math.round(it)}°" } ?: "—")
            label.put(if (w == null) a.getString(R.string.weather_pending) else WeatherRepo.label(w.code))
            place.put(listOfNotNull(w?.place?.takeIf { it.isNotBlank() }, w?.todayMin?.let { lo -> w.todayMax?.let { hi -> "$lo° / $hi°" } }).joinToString(" · "))
            val next = w?.hours?.take(5).orEmpty()
            if (next == shownHours) return
            populateHours(next)
        }
    }

    private companion object { const val BUSY_MS = 8_000L }
}

/**
 * The Simple home's three shortcuts (slots 100 to 102 of [Shortcuts]): an app, a Home Assistant action, ADB, a contact
 * to call or a tile of the shortcuts menu (#243), with its state. Chosen by a long press; an empty one is a quiet +, a touch chooses it.
 */
class SimpleShortcuts(private val a: Activity) {
    private val kit = Kit(a)
    private val prefs = Prefs(a)
    private val cells = List(COUNT) { FrameLayout(a) }
    val view: LinearLayout = kit.row().apply { id = R.id.simple_shortcuts; cells.forEachIndexed { i, c -> addView(c, kit.lp(0, -1, 1f, l = if (i > 0) 13 else 0)) } }

    /** The menu tiles shown: what shows each one's state. */
    private val tiles = LinkedHashMap<ShortcutTiles.Tile, MutableList<(ShortcutTiles.Shown) -> Unit>>()
    /** Their last states, shown at once when the row is built again. */
    private val states = HashMap<ShortcutTiles.Tile, ShortcutTiles.Shown>()

    fun render() {
        tiles.clear()
        cells.forEachIndexed { n, cell -> fill(n, cell) }
        FadeOutline.applyTo(view)
        chosen.value = tiles.keys.toSet()
    }

    private val chosen = kotlinx.coroutines.flow.MutableStateFlow<Set<ShortcutTiles.Tile>>(emptySet())

    /**
     * The menu tiles' states while the home is on screen, as the menu reads them; nothing read without any. Left, they
     * are forgotten: back here, a touch waits for the first reading rather than act on an old one.
     */
    suspend fun follow() = try { followChosen() } finally { states.clear() }

    private suspend fun followChosen() = chosen.collectLatest { set ->
        if (set.isEmpty()) return@collectLatest
        try {
            if (ShortcutTiles.Tile.ZORST in set) app.mg4dash.system.Zorst.listen(a, this) { show(ShortcutTiles.Tile.ZORST, ShortcutTiles.zorst(a)) }
            while (true) {
                val read = withContext(Dispatchers.IO) { set.associateWith { Shortcuts.readTile(a, it) } }
                // A state just touched stays until the car confirms it
                read.forEach { (t, s) -> show(t, ShortcutTiles.shown(t, s)) }
                delay(TILES_MS)
            }
        } finally { app.mg4dash.system.Zorst.unlisten(this) }
    }

    private fun show(t: ShortcutTiles.Tile, s: ShortcutTiles.Shown) { states[t] = s; tiles[t]?.forEach { it(s) } }

    private fun fill(n: Int, cell: FrameLayout) {
        val slot = FIRST + n; val s = Shortcuts.get(prefs, slot)
        val edit = View.OnLongClickListener { Shortcuts.edit(a, slot, density = false) { render() }; true }
        cell.removeAllViews()
        if (s == Shortcuts.Slot.Empty) { cell.addView(empty(slot, edit), FrameLayout.LayoutParams(-1, -1)); return }
        val icon = ImageView(a)
        val label = kit.text("", 28f).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        when (s) {
            Shortcuts.Slot.Empty -> Unit
            is Shortcuts.Slot.App -> {
                val d = Shortcuts.appIcon(a, s.component)
                if (d != null) icon.setImageDrawable(d) else { icon.setImageResource(R.drawable.ic_apps); icon.setColorFilter(kit.color(R.color.text_sub)) }
                label.text = Shortcuts.appLabel(a, s.component)
            }
            // Its state is told by the icon's colour: no room for a third line
            is Shortcuts.Slot.Ha -> { label.text = s.label; Shortcuts.bindHaState(a, prefs, slot, s, icon, TextView(a)) }
            Shortcuts.Slot.Adb -> { icon.setImageResource(R.drawable.ic_sc_adb); label.text = a.getString(R.string.sc_adb); tintAdb(icon) }
            is Shortcuts.Slot.Call -> { icon.setImageDrawable(Shortcuts.InitialDrawable(a, s.name)); label.text = app.mg4dash.system.PhoneNumbers.name(a, s.name, s.number) }
            // A long name on two lines rather than cut; no "…", which Android put on the first of two lines that hold
            is Shortcuts.Slot.Menu -> { label.includeFontPadding = false; FitText.apply(label, 28f, 14f, lines = 2, wrapBelow = 20f); label.ellipsize = null }
        }
        cell.addView(kit.panel().apply {
            if (s is Shortcuts.Slot.Menu) {
                val paint = { now: ShortcutTiles.Shown? -> paintTile(this, s.tile, icon, label, now) }
                paint(states[s.tile]); tiles.getOrPut(s.tile) { ArrayList() } += paint
            } else contentDescription = label.text
            gravity = Gravity.CENTER; setPadding(kit.dp(10), kit.dp(4), kit.dp(10), kit.dp(4)); isClickable = true; isFocusable = true
            addView(icon, LinearLayout.LayoutParams(kit.dp(44), kit.dp(44)))
            // The same height for all: the icons stay level
            addView(label, kit.lp(-1, kit.dp(LABEL_DP), t = 2))
            setOnLongClickListener(edit)
            setOnClickListener {
                when (s) {
                    Shortcuts.Slot.Empty -> Unit
                    is Shortcuts.Slot.App -> Shortcuts.launch(a, s.component)
                    is Shortcuts.Slot.Ha -> Shortcuts.runHa(a, s)
                    Shortcuts.Slot.Adb -> {
                        ShortcutTiles.act(a, ShortcutTiles.Tile.ADB, Shortcuts.adbShown(a))
                        for (ms in longArrayOf(1_500L, 4_000L)) icon.postDelayed({ if (icon.isAttachedToWindow) tintAdb(icon) }, ms)
                    }
                    is Shortcuts.Slot.Call -> app.mg4dash.pages.PhoneActivity.placeCall(a, s.number)
                    is Shortcuts.Slot.Menu -> ShortcutsPanel.touch(a, s.tile, states[s.tile]) { show(s.tile, it) }
                }
            }
        }, FrameLayout.LayoutParams(-1, -1))
    }

    /** A menu tile: its icon for its state, in the selection colour when on; greyed while the car does not answer for it. */
    private fun paintTile(box: View, tile: ShortcutTiles.Tile, icon: ImageView, label: TextView, s: ShortcutTiles.Shown?) {
        val known = s?.available == true && !s.disabled
        icon.putImage(ShortcutTiles.icon(tile, s))
        icon.putTint(when { ShortcutTiles.lit(tile, s) -> Themes.select(a); known -> kit.color(R.color.text_value); else -> kit.color(R.color.text_sub) })
        label.put(ShortcutTiles.word(a, tile, s))
        label.putColor(kit.color(if (known) R.color.text_value else R.color.text_sub))
        box.contentDescription = listOfNotNull(a.getString(tile.label), s?.state?.takeIf { it.isNotEmpty() }).joinToString(", ")
    }

    /** Nothing chosen yet: a + on a faint ground, no outline. */
    private fun empty(slot: Int, edit: View.OnLongClickListener) = FrameLayout(a).apply {
        val idle = kit.color(R.color.button_idle)
        background = GradientDrawable().apply { corners(a, FadeOutline.radiusDp(a) * resources.displayMetrics.density); setColor((idle and 0x00FFFFFF) or (0x66 shl 24)) }
        isClickable = true; isFocusable = true; contentDescription = a.getString(R.string.sc_edit)
        setOnClickListener { edit.onLongClick(it) }; setOnLongClickListener(edit)
        addView(ImageView(a).apply { setImageResource(R.drawable.ic_plus); setColorFilter(kit.color(R.color.text_sub)) }, FrameLayout.LayoutParams(kit.dp(36), kit.dp(36), Gravity.CENTER))
    }

    private fun tintAdb(icon: ImageView) =
        icon.setColorFilter(if (app.mg4dash.system.AdbSwitch.on(a)) Themes.select(a) else kit.color(R.color.text_value))

    companion object { const val FIRST = 100; const val COUNT = 3; private const val TILES_MS = 1_500L; private const val LABEL_DP = 42 }
}
