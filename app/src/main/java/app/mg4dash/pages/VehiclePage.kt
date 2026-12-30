package app.mg4dash.pages

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ConsumptionEstimator
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarStage
import app.mg4dash.showroom.MiniSwitch
import app.mg4dash.showroom.PlugState
import app.mg4dash.showroom.ShowroomKit
import app.mg4dash.showroom.StyleWindow
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.Apps
import app.mg4dash.system.Units
import app.mg4dash.ui.PageContent
import app.mg4dash.ui.PageHost
import app.mg4dash.ui.SegmentedGauge
import app.mg4dash.ui.Soft
import app.mg4dash.ui.TripText
import app.mg4dash.ui.put
import app.mg4dash.ui.titleSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Vehicle page controller shared by [VehicleActivity] and inline [app.mg4dash.ui.PageDeck].
 */
class VehiclePage(internal val host: PageHost) : PageContent {
    private val activity get() = host.activity
    private val kit get() = host.kit
    private val header get() = host.header
    private val body get() = host.body
    private val simple get() = host.simple

    internal var simpleView: SimpleVehicle? = null
    internal var doorToggleForTest: ((Boolean?) -> Unit)? = null

    internal fun toggleDoors(locked: Boolean?) {
        doorToggleForTest?.let { it(locked); return }
        host.pageLifecycle.lifecycleScope.launch(Dispatchers.IO) {
            if (locked != null) CarBridge.setDoors(!locked) else CarBridge.lockDoors()
        }
    }

    private lateinit var sk: ShowroomKit
    private lateinit var look: CarLook
    private lateinit var stage: CarStage
    private lateinit var openings: app.mg4dash.showroom.OpeningsColumn
    private lateinit var beamOverlay: app.mg4dash.showroom.BeamOverlay
    private lateinit var showMode: (Int?) -> Unit
    private lateinit var steering: ShowroomKit.Tile
    private lateinit var brake: ShowroomKit.Tile
    private lateinit var customRow: LinearLayout
    private lateinit var regenValue: TextView
    private lateinit var regenGauge: SegmentedGauge
    private lateinit var onePedal: MiniSwitch
    private var onePedalRow: View? = null
    private var savingSwitch: MiniSwitch? = null
    private var savingText: TextView? = null
    private lateinit var savingRow: View
    private lateinit var cruise: ShowroomKit.Tile
    private lateinit var lane: ShowroomKit.Tile
    private lateinit var tsr: ShowroomKit.Tile
    private lateinit var udw: ShowroomKit.Tile
    private lateinit var autoHighBeam: ShowroomKit.Tile
    private lateinit var aeb: ShowroomKit.Tile
    private lateinit var range: TextView
    private lateinit var soc: TextView
    private lateinit var socGauge: app.mg4dash.ui.SocBar
    private lateinit var cons: TextView
    private lateinit var todayKm: TextView
    private lateinit var todayCount: TextView
    private lateinit var todayLast: TextView
    private lateinit var odo: ShowroomKit.Tile
    private lateinit var speed: ShowroomKit.Tile
    private lateinit var outside: ShowroomKit.Tile
    private lateinit var charge: ShowroomKit.Tile
    private lateinit var cpu: Pair<TextView, android.widget.ProgressBar>
    private lateinit var ram: Pair<TextView, android.widget.ProgressBar>
    /** Processor and memory on one line, with the bottom dock. */
    private var unitLine: TextView? = null
    private var last = VehicleState()
    /** The gear last read (R turns the wheels backwards). */
    private var gearNow: Int? = null
    private var builtLookSig = 0

    private fun lookSig(): Int =
        listOf(look.version, look.paint.id, look.roof, look.wheel.id, look.livery.id, look.threeQuarter).hashCode()

    private val modes = listOf(2 to R.string.dm_eco, 3 to R.string.dm_normal, 4 to R.string.dm_sport, 6 to R.string.dm_snow, 7 to R.string.dm_custom)

    override fun onResume() {
        if (host.closedForMaintenance || app.mg4dash.ui.Themes.changing) return
        if (::openings.isInitialized) openings.memorySet = app.mg4dash.cards.WindowMemory.get(activity) != null
        simpleView?.refreshMemory()
        if (::look.isInitialized && ::stage.isInitialized) {
            val sig = lookSig()
            if (sig != builtLookSig) { builtLookSig = sig; stage.refresh() }
            stage.plug.update(PlugState.from(last))
        }
    }

    override fun onStop() {
        if (::stage.isInitialized) stage.plug.stop()
        if (!activity.isChangingConfigurations) app.mg4dash.ui.GaugePopup.on(activity)?.close()
    }

    override fun buildBody() {
        // The frames' backgrounds (27/11): half see-through in the dark theme, the headlights' light passing behind them
        val dark = !app.mg4dash.ui.Themes.isLight(activity)
        sk = ShowroomKit(activity, kit, cardAlpha = if (dark) 0xBF else 0xF2, tileAlpha = if (dark) 0xBF else 0xF7)
        look = CarLook(activity)
        builtLookSig = lookSig()
        stage = CarStage(activity, kit, look) { StyleWindow.show(activity, look) { builtLookSig = lookSig(); stage.refresh() } }
        if (simple) {
            simpleView = SimpleVehicle(this, stage, modes) { StyleWindow.show(activity, look) { builtLookSig = lookSig(); stage.refresh() } }.also { it.mount(body) }
        } else buildFull()
        stage.refresh()
        watchVehicle()
        app.mg4dash.ui.GaugePopup.attach(activity)
    }

    private fun buildFull() {
        header.addView(headButton(R.string.vh_sound) { activity.startActivity(android.content.Intent(activity, SoundActivity::class.java)) }, kit.lp(-2, -2, r = 12))
        header.addView(headButton(R.string.vh_saic) { Apps.open(activity, Apps.stock(activity, Apps.VEHICLE, Apps.VEHICLE_HMI), "SAIC") }, kit.lp(-2, -2, r = 12))
        // MG4Control's button only when it is installed (28/11)
        if (mg4ControlInstalled(activity)) header.addView(kit.text(activity.getString(R.string.vh_mg4control), 18f, R.color.on_action).apply {
            setPadding(kit.dp(20), kit.dp(12), kit.dp(20), kit.dp(12))
            setBackgroundResource(R.drawable.bg_aa_tile)
            setOnClickListener { Apps.open(activity, Apps.MG4_CONTROL, "MG4 Control") }
        })

        body.addView(left(), kit.lp(kit.dp(412), -1))
        body.addView(stage, kit.lp(0, -1, 1f, l = 6, r = 6))
        body.addView(right(), kit.lp(kit.dp(412), -1))
        // Doors and windows (28/11, validated mock-up): the column right of the car, the windows drawn in its doors
        openings = app.mg4dash.showroom.OpeningsColumn(activity,
            onLock = { toggleDoors(openings.locked) },
            onWindows = { open -> app.mg4dash.car.CarWindows.all(open, "vehicle page") },
            onStop = { app.mg4dash.car.CarWindows.stopAll("vehicle page") },
            // C, the windows' stored position, shared with the home card (04/12)
            onMemory = { store -> app.mg4dash.cards.WindowMemory.press(activity, store) { openings.memorySet = true } })
        openings.memorySet = app.mg4dash.cards.WindowMemory.get(activity) != null
        stage.mountOpenings(openings)
        // The headlights' pool on the floor, over the whole page (it falls on the left column)
        // Under the page's content, over its background: the light is behind the frames, their text stays sharp over it
        beamOverlay = app.mg4dash.showroom.BeamOverlay(activity, stage.lights)
        val backdrop = host.backdropLayer
        if (backdrop != null) {
            backdrop.addView(beamOverlay, 0, android.widget.FrameLayout.LayoutParams(-1, -1))
            val floor = app.mg4dash.showroom.FloorOverlay(activity, stage.car)
            backdrop.addView(floor, 0, android.widget.FrameLayout.LayoutParams(-1, -1))
            stage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> beamOverlay.post { beamOverlay.refresh(); floor.invalidate() } }
        } else {
            val content = activity.window.decorView.findViewById<android.view.ViewGroup>(android.R.id.content)
            val pageRoot = content.getChildAt(0)
            content.background = pageRoot.background; pageRoot.background = null
            content.addView(beamOverlay, 0, android.widget.FrameLayout.LayoutParams(-1, -1))
            // The car's floor over the whole page, under the headlights' pool (05/12): it goes on under the driving tiles
            val floor = app.mg4dash.showroom.FloorOverlay(activity, stage.car)
            content.addView(floor, 0, android.widget.FrameLayout.LayoutParams(-1, -1))
            stage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> beamOverlay.post { beamOverlay.refresh(); floor.invalidate() } }
        }
        // The pool of light with the car, never before it (07/12)
        stage.car.followers.add(beamOverlay)
    }

    private fun watchVehicle() {
        host.pageLifecycle.lifecycleScope.launch {
            host.pageLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    simpleView?.shown(true)
                    try { kotlinx.coroutines.awaitCancellation() } finally { simpleView?.shown(false) }
                }
                launch { while (true) { refreshTires(); renderTrips(); kotlinx.coroutines.delay(5_000) } }
                // The car alive as on the home's card (#182, the owner 07/12): indicators, stop lights, wheels; its option is the card's
                launch {
                    var braking = false
                    try {
                        while (true) {
                            val on = VehicleActivity.motionOn(activity)
                            if (!on) { stage.motion.stop(); braking = false }
                            else {
                                val (turn, speedNow, pedal) = VehicleActivity.motionReader()
                                braking = app.mg4dash.showroom.CarMotion.brakeOf(pedal, braking)
                                stage.motion.setBrake(braking)
                                stage.motion.setSignal(app.mg4dash.showroom.CarMotion.signalOf(turn))
                                stage.motion.setMotion(speedNow, gearNow == app.mg4dash.cards.CarCard.GEAR_R)
                            }
                            kotlinx.coroutines.delay(app.mg4dash.cards.CarCard.MOTION_MS)
                        }
                    } finally { stage.motion.stop() }
                }
                // The gear and the lights (27/11), read off the main thread
                launch {
                    while (true) {
                        val (gear, lightsOn) = withContext(Dispatchers.IO) { readGear() to readLights() }
                        gearNow = gear
                        stage.lights.lightsOn = lightsOn
                        if (!simple) { stage.showGear(gear); beamOverlay.refresh() }
                        val (windows, locked) = withContext(Dispatchers.IO) { readOpenings() }
                        val available = app.mg4dash.BuildConfig.MOCK || app.mg4dash.car.CarWindows.available
                        if (simple) simpleView?.openings(gear, windows, locked, available)
                        else {
                            openings.windows = windows; openings.locked = locked; openings.moving = app.mg4dash.car.CarWindows.moving
                            openings.windowsShown = available
                        }
                        stage.car.showWindows(windows[0], windows[2])
                        kotlinx.coroutines.delay(VehicleActivity.GEAR_POLL_MS)
                    }
                }
                while (true) {
                    val (c, m) = withContext(Dispatchers.IO) { app.mg4dash.system.HeadUnitLoad.cpuPercent() to app.mg4dash.system.HeadUnitLoad.memoryMb() }
                    if (simple) { simpleView?.load(c, m); kotlinx.coroutines.delay(2_000); continue }
                    cpu.first.text = c?.let { "$it %" } ?: "—"; cpu.second.progress = c ?: 0
                    ram.first.text = m?.let { (u, t) -> String.format(Locale.getDefault(), "%,d / %,d %s", u, t, activity.getString(R.string.unit_mb)) } ?: "—"
                    unitLine?.text = activity.getString(R.string.vh_cpu) + " " + (c?.let { "$it %" } ?: "—") + "  ·  " + activity.getString(R.string.vh_ram) + " " +
                        (m?.let { (u, t) -> if (t > 0) "${u * 100 / t} %" else null } ?: "—")
                    ram.second.progress = m?.let { (u, t) -> if (t > 0) u * 100 / t else 0 } ?: 0
                    kotlinx.coroutines.delay(2_000)
                }
            }
        }
    }

    /** The windows (FL FR RL RR) and the doors' lock. */
    private fun readOpenings(): Pair<List<Float?>, Boolean?> = if (app.mg4dash.BuildConfig.MOCK) VehicleActivity.MOCK_WINDOWS to VehicleActivity.MOCK_LOCKED
        else try { app.mg4dash.car.CarWindows.positions() to CarBridge.doorsLocked() } catch (_: Exception) { listOf<Float?>(null, null, null, null) to null }

    /** MG4Control installed on this car. */
    internal fun mg4ControlInstalled(c: android.content.Context): Boolean = VehicleActivity.isMg4ControlInstalled(c)

    private fun readGear(): Int? = if (app.mg4dash.BuildConfig.MOCK) VehicleActivity.MOCK_GEAR else try { app.mg4dash.car.ReadyState.gearRaw() } catch (_: Exception) { null }

    /** VEH_SIDE_LGHT: 0 = lights off, anything else = on (parking or dipped beam, the car does not tell them apart). */
    private fun readLights(): Boolean = if (app.mg4dash.BuildConfig.MOCK) VehicleActivity.MOCK_LIGHTS else try {
        CarProps.readAny(VehicleActivity.SIDE_LIGHTS).let { it.isNotEmpty() && it != "0" && it != "false" }
    } catch (_: Exception) { false }

    private fun headButton(label: Int, onClick: () -> Unit) = kit.text(activity.getString(label), 19f, R.color.text_sub).apply {
        setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
        setBackgroundResource(R.drawable.bg_button); Soft.onPage(this, R.drawable.bg_button)
        setOnClickListener { onClick() }
    }

    /**
     * With the bottom dock the columns are about 100 dp shorter: the left one is made compact (smaller tiles, no
     * "adjustable in mode" line), else the driving assistance tiles lost their value (#141).
     */
    private val tight by lazy { !app.mg4dash.ui.Dock.vertical(activity) }

    /** A tile of the left column, compact when [tight]. */
    private fun leftTile(title: Int, onClick: () -> Unit) = sk.Tile(compact = true).apply {
        this.title.text = activity.getString(title); view.setOnClickListener { onClick() }
        // Compact in both docks since the texts are 20 sp at least (04/12): their value kept in the tile
        app.mg4dash.ui.FitText.apply(value, if (tight) 20f else 22f, app.mg4dash.ui.MinText.PAGE_SP)
        view.setPadding(kit.dp(12), kit.dp(6), kit.dp(12), kit.dp(6)); value.layoutParams = kit.lp(-1, -2, t = 2)
    }

    // ── Left: driving, set from here ──
    private fun left(): LinearLayout {
        val col = kit.column()
        val drive = sk.card()
        drive.addView(sk.label(activity.getString(R.string.vh_drive_mode)))
        val (seg, show) = sk.segments(modes.map { activity.getString(it.second) }) { i -> CarBridge.setDriveMode(modes[i].first) }
        showMode = show
        drive.addView(seg, kit.lp(-1, -2, t = if (tight) 8 else 12))
        customRow = kit.row()
        steering = leftTile(R.string.vh_steering) { cycleCustom(true) }
        brake = leftTile(R.string.vh_brake) { cycleCustom(false) }
        customRow.addView(steering.view, kit.lp(0, -2, 1f, r = 5))
        customRow.addView(brake.view, kit.lp(0, -2, 1f, l = 5))
        drive.addView(customRow, kit.lp(-1, -2, t = if (tight) 6 else 10))
        col.addView(drive, kit.lp(-1, -2))

        val regen = sk.card()
        val head = kit.row()
        // Its letters a little closer than the other titles: the long names ("Récupération d'énergie") keep a gap before the value
        head.addView(sk.label(activity.getString(R.string.vh_regen).substringBefore(" (")).apply { titleSpacing = .05f }, kit.lp(0, -2, 1f, r = 12))
        regenValue = kit.text("—", 19f, R.color.accent_energy)
        head.addView(regenValue)
        regen.addView(head, kit.lp(-1, -2))
        regenGauge = SegmentedGauge(activity).apply {
            segments = 4; onColor = kit.color(R.color.accent_energy)
            setPadding(0, kit.dp(6), 0, kit.dp(6))
            onSegmentTap = { CarBridge.setRegenLevel(it) }
        }
        regen.addView(regenGauge, kit.lp(-1, kit.dp(if (tight) 30 else 36), t = if (tight) 6 else 10))
        val (pRow, p) = sk.switchRow(activity.getString(R.string.vh_one_pedal)) { CarBridge.toggleOnePedal() }
        onePedal = p
        onePedalRow = pRow
        regen.addView(pRow, kit.lp(-1, -2, t = 6))
        // Energy saving (Range+): a switch where the car takes the command (MG4Control's), a plain value elsewhere
        val sRow: LinearLayout
        if (app.mg4dash.car.DriveSettings.enduranceSettable) {
            val (r, sw) = sk.switchRow(activity.getString(R.string.vh_endurance)) { CarBridge.setEndurance(last.enduranceMode != 1) }
            sRow = r; savingSwitch = sw
        } else {
            sRow = kit.row().apply { minimumHeight = kit.dp(40) }
            sRow.addView(kit.text(activity.getString(R.string.vh_endurance), 18f, R.color.text_sub), kit.lp(0, -2, 1f))
            savingText = kit.text("—", 18f).also { sRow.addView(it) }
        }
        savingRow = sRow
        regen.addView(sRow, kit.lp(-1, -2))
        col.addView(regen, kit.lp(-1, -2, t = if (tight) 8 else 10))

        col.addView(sk.label(activity.getString(R.string.vh_adas)), kit.lp(-1, -2, l = 4, t = if (tight) 8 else 12))
        val grid = kit.row().apply { isBaselineAligned = false }
        // #231: off, ACC, TJA in turn, where the car gives it
        cruise = leftTile(R.string.vh_cruise) { last.cruiseMode?.let { app.mg4dash.system.AidSwitch.set(activity, app.mg4dash.system.AidSwitch.Aid.CRUISE, app.mg4dash.car.CruiseMode.next(it), say = false) } }
        lane = leftTile(R.string.vh_lane) { nextLane() }
        aeb = leftTile(R.string.vh_aeb) { nextAeb() }
        cruise.view.visibility = View.GONE // until the car gives its mode
        grid.addView(cruise.view, kit.lp(0, -1, 1f, r = 8))
        grid.addView(lane.view, kit.lp(0, -1, 1f, r = 4))
        grid.addView(aeb.view, kit.lp(0, -1, 1f, l = 4))
        col.addView(grid, kit.lp(-1, 0, 1f, t = if (tight) 6 else 8))
        // Sign recognition, drowsiness warning and auto high beams (when fitted), under them
        val grid2 = kit.row().apply { isBaselineAligned = false }
        tsr = leftTile(R.string.vh_tsr) { last.tsr?.let { CarBridge.setTsr(it != 1) } }
        udw = leftTile(R.string.vh_udw) { last.udw?.let { CarBridge.setUdw(it != 1) } }
        autoHighBeam = leftTile(R.string.vh_auto_high_beam) { last.autoHighBeam?.let { CarBridge.setAutoHighBeam(it != 1) } }
        autoHighBeam.view.visibility = View.GONE // until the car gives it
        grid2.addView(tsr.view, kit.lp(0, -1, 1f, r = 4))
        grid2.addView(udw.view, kit.lp(0, -1, 1f, l = 4))
        grid2.addView(autoHighBeam.view, kit.lp(0, -1, 1f, l = 8))
        col.addView(grid2, kit.lp(-1, 0, 1f, t = if (tight) 6 else 10))
        return col
    }

    private var threeAids = false
    private var threeAids2 = false

    /**
     * The first row of driving aids with the cruise control (#231): three tiles in the width of two, so short names,
     * and each tile as wide as the widest text it can show in this language asks. Two tiles: as before.
     */
    private fun aidRow(three: Boolean) {
        cruise.view.visibility = if (three) View.VISIBLE else View.GONE
        if (three == threeAids) return
        threeAids = three
        val off = activity.getString(R.string.st_off); val alert = activity.getString(R.string.alert); val pad = kit.dp(if (three) 8 else 12)
        val m = app.mg4dash.car.CruiseMode
        val rows = listOf(
            Triple(cruise, if (three) R.string.vh_cruise_s else R.string.vh_cruise, listOf(off, m.label(m.ACC), m.label(m.TJA))),
            Triple(lane, if (three) R.string.vh_lane_s else R.string.vh_lane, listOf(off, alert, activity.getString(R.string.assist), activity.getString(R.string.emergency))),
            Triple(aeb, R.string.vh_aeb, listOf(off, alert, activity.getString(R.string.aeb_alert_brake))),
        )
        sizeAidTiles(rows, three, pad)
    }

    /** Second row of driving aids with auto high beams (#283): matches [aidRow] when 3 tiles are shown. */
    private fun aidRow2(three: Boolean) {
        autoHighBeam.view.visibility = if (three) View.VISIBLE else View.GONE
        if (three == threeAids2) return
        threeAids2 = three
        val pad = kit.dp(if (three) 8 else 12)
        val values = listOf(activity.getString(R.string.st_off), activity.getString(R.string.st_on))
        val rows = listOf(
            Triple(tsr, R.string.vh_tsr, values),
            Triple(udw, R.string.vh_udw, values),
            Triple(autoHighBeam, R.string.vh_auto_high_beam, values),
        )
        sizeAidTiles(rows, three, pad)
    }

    private fun sizeAidTiles(rows: List<Triple<ShowroomKit.Tile, Int, List<String>>>, three: Boolean, pad: Int) {
        for ((t, name, values) in rows) {
            t.title.text = activity.getString(name)
            t.view.setPadding(pad, t.view.paddingTop, pad, t.view.paddingBottom)
            fun width(v: TextView, s: String) = android.text.TextPaint(v.paint)
                .apply { textSize = app.mg4dash.ui.MinText.PAGE_SP * activity.resources.displayMetrics.scaledDensity }.measureText(s)
            val need = maxOf(width(t.title, activity.getString(name)) + kit.dp(16), values.maxOf { width(t.value, it) })
            (t.view.layoutParams as LinearLayout.LayoutParams).weight = if (three) need + 2 * pad else 1f
            t.view.requestLayout()
        }
    }

    private fun cycleCustom(steer: Boolean) {
        if (last.driveMode != 7) return
        if (steer) {
            // 1 comfort, 2 normal, 3 sport → index 0..2
            val i = when (last.steeringMode) { 1 -> 0; 2 -> 1; 3 -> 2; else -> 1 }
            CarBridge.setSteering((i + 1) % 3)
        } else {
            // 1 comfort, 0 normal, 2 sport
            val i = when (last.brakePedalMode) { 1 -> 0; 0 -> 1; 2 -> 2; else -> 1 }
            CarBridge.setBrakePedal((i + 1) % 3)
        }
    }

    /** The modes this car offers in turn (off → warning → assist → off on an MG4), from the one shown. */
    private fun nextLane() {
        val aid = app.mg4dash.system.AidSwitch.Aid.LANE
        // Not read: nothing to go on from
        aid.next(last)?.let { app.mg4dash.system.AidSwitch.set(activity, aid, it, say = false) }
    }

    /** Off → warning → warning + braking → off. */
    private fun nextAeb() {
        val cur = when { last.fcwState == 1 -> 0; last.fcwBrakeMode == 2 -> 2; last.fcwState == 2 -> 1; else -> 0 }
        CarBridge.setFcw((cur + 1) % 3)
    }

    // ── Right: the car's state ──
    private fun right(): LinearLayout {
        val col = kit.column()
        // With the bottom dock: tighter cards, so the head unit's line keeps its room (texts of 20 sp at least)
        val padV = if (tight) 10 else 16
        val r = sk.card(padV = padV)
        r.addView(sk.label(activity.getString(R.string.vh_range)))
        val big = kit.row().apply { gravity = android.view.Gravity.BOTTOM }
        range = kit.text("—", if (tight) 44f else 52f, light = true)
        soc = kit.text("", 28f, R.color.accent_energy, light = true)
        big.addView(range, kit.lp(0, -2, 1f)); big.addView(soc)
        r.addView(big, kit.lp(-1, -2, t = 6))
        // A continuous bar, the Energy card's own (28/11), its trip start marker without the bubble
        socGauge = app.mg4dash.ui.SocBar(activity).apply { currentBubble = false }
        r.addView(socGauge, kit.lp(-1, kit.dp(if (tight) 24 else 30), t = 6))
        val cr = kit.row()
        cr.addView(kit.text(activity.getString(R.string.vh_avg_cons), 19f, R.color.text_sub).apply { app.mg4dash.ui.FitText.apply(this, 19f, 14f) }, kit.lp(0, -2, 1f))
        cons = kit.text("—", 19f)
        cr.addView(cons)
        r.addView(cr, kit.lp(-1, -2, t = 10))
        col.addView(r, kit.lp(-1, -2))

        val today = sk.card(padV = padV).apply { setOnClickListener { activity.startActivity(android.content.Intent(activity, TripsActivity::class.java)) } }
        val th = kit.row()
        th.addView(sk.label(activity.getString(R.string.tr_today)), kit.lp(0, -2, 1f))
        th.addView(kit.text(activity.getString(R.string.sr_trips), 18f, R.color.accent_action))
        today.addView(th, kit.lp(-1, -2))
        val tr = kit.row()
        todayKm = kit.text("—", if (tight) 30f else 36f, light = true)
        val tRight = kit.column().apply { gravity = android.view.Gravity.END }
        todayCount = kit.text("", 19f); todayLast = kit.text("", 17f, R.color.text_sub)
        tRight.addView(todayCount, kit.lp(-1, -2)); tRight.addView(todayLast, kit.lp(-1, -2, t = 3))
        // The distance whole, then the trips' lines in the room left (the last trip on two lines if needed)
        tr.addView(todayKm, kit.lp(-2, -2)); tr.addView(tRight, kit.lp(0, -2, 1f, l = 12))
        app.mg4dash.ui.FitText.apply(todayLast, 20f, app.mg4dash.ui.MinText.PAGE_SP, lines = 2); todayLast.gravity = android.view.Gravity.END
        todayCount.gravity = android.view.Gravity.END
        today.addView(tr, kit.lp(-1, -2, t = 6))
        col.addView(today, kit.lp(-1, -2, t = if (tight) 6 else 10))

        odo = sk.Tile(true).apply { title.text = activity.getString(R.string.vh_odometer) }
        speed = sk.Tile(true).apply { title.text = activity.getString(R.string.vh_speed) }
        outside = sk.Tile(true).apply { title.text = activity.getString(R.string.vh_outside) }
        // The charge state on two lines when long ("Connected, not charging")
        charge = sk.Tile(true).apply { title.text = activity.getString(R.string.vh_charge); app.mg4dash.ui.FitText.apply(value, 22f, app.mg4dash.ui.MinText.PAGE_SP, lines = 2) }
        // With the bottom dock the column is shorter: a little smaller there, the head unit's two lines still shown
        if (tight) listOf(odo, speed, outside, charge).forEach { app.mg4dash.ui.FitText.apply(it.title, 15f, 12f); it.view.setPadding(kit.dp(14), kit.dp(6), kit.dp(14), kit.dp(6)) }
        listOf(odo to speed, outside to charge).forEachIndexed { i, (a, b) ->
            val row = kit.row().apply { isBaselineAligned = false }
            row.addView(a.view, kit.lp(0, -2, 1f, r = 5)); row.addView(b.view, kit.lp(0, -2, 1f, l = 5))
            col.addView(row, kit.lp(-1, -2, t = if (tight) 6 else if (i == 0) 10 else 8))
        }

        val unit = sk.card(padV = if (tight) 8 else 12).apply { setOnClickListener { app.mg4dash.ui.ProcessDialog.show(activity) } }
        val uh = kit.row()
        uh.addView(sk.label(activity.getString(R.string.vh_head_unit)), kit.lp(0, -2, 1f))
        uh.addView(kit.text(activity.getString(R.string.ps_hint), 18f, R.color.accent_action))
        unit.addView(uh, kit.lp(-1, -2))
        cpu = bar(unit, activity.getString(R.string.vh_cpu))
        ram = bar(unit, activity.getString(R.string.vh_ram))
        // With the bottom dock the column is shorter (04/12, texts of 20 sp at least): processor and memory on one line
        if (tight) {
            listOf(cpu.first, ram.first).forEach { (it.parent as View).visibility = View.GONE }
            unitLine = kit.text("—", 20f, R.color.text_sub).also { unit.addView(it, kit.lp(-1, -2, t = 4)) }
        }
        col.addView(unit, kit.lp(-1, 0, 1f, t = if (tight) 6 else 10))
        return col
    }

    private fun bar(parent: LinearLayout, label: String): Pair<TextView, android.widget.ProgressBar> {
        val row = kit.row()
        val sp = if (tight) 16f else 18f
        row.addView(kit.text(label, sp, R.color.text_sub).apply { app.mg4dash.ui.FitText.apply(this, sp, 13f) }, kit.lp(kit.dp(118), -2))
        val pb = android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progressTintList = android.content.res.ColorStateList.valueOf(kit.color(R.color.accent_action))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(kit.color(R.color.gauge_off))
        }
        row.addView(pb, kit.lp(0, kit.dp(10), 1f, l = 8, r = 12))
        val v = kit.text("—", sp).apply { gravity = android.view.Gravity.END; app.mg4dash.ui.FitText.apply(this, sp, 13f) }
        row.addView(v, kit.lp(kit.dp(150), -2))
        parent.addView(row, kit.lp(-1, -2, t = if (tight) 4 else 8))
        return v to pb
    }

    private fun renderTrips(now: Long = System.currentTimeMillis()) {
        if (!::todayKm.isInitialized && !simple) return
        val trips = app.mg4dash.energy.TripLog.trips.value
        val day = app.mg4dash.energy.TripLog.today(trips, app.mg4dash.energy.TripLog.current.value, now)
        val lastTrip = trips.firstOrNull()?.let { activity.getString(R.string.tr_last, TripText.span(activity, it)) } ?: activity.getString(R.string.tr_none)
        simpleView?.let { it.trips(TripText.dist(activity, day.km), TripText.count(activity, day.trips), lastTrip.takeIf { trips.isNotEmpty() }); return }
        todayKm.text = TripText.dist(activity, day.km)
        todayCount.text = TripText.count(activity, day.trips)
        todayLast.text = lastTrip
    }

    /** Pressure (kPa, shown in bar), temperature (°C) and sensor state: FL, FR, RL, RR. */
    private suspend fun refreshTires() {
        val data = withContext(Dispatchers.IO) {
            (0..3).map { i -> Triple(CarProps.getInt(0x21401553 + i), CarProps.getInt(0x2140155b + i), CarProps.getInt(0x21401557 + i)) }
        }
        data.forEachIndexed { i, (kpa, temp, state) ->
            val pressure = kpa?.takeIf { it in 50..600 }
            val p = pressure?.let { Units.pressureText(activity, it) } ?: "—"
            if (simple) {
                simpleView?.tyre(i, p, temp?.takeIf { it in -40..150 }, TyreStatus.from(pressure, state))
                return@forEachIndexed
            }
            val side = activity.getString(if (i % 2 == 0) R.string.sr_left else R.string.sr_right)
            val sub = temp?.takeIf { it in -40..150 }?.let { "$side $it °C" } ?: side
            (if (i < 2) stage.front else stage.rear).set(i % 2 == 0, p, sub, TyreStatus.from(pressure, state))
        }
    }

    override fun render(s: VehicleState) {
        last = s
        stage.plug.update(PlugState.from(s))
        simpleView?.let { it.render(s); return }
        showMode(modes.indexOfFirst { it.first == s.driveMode }.takeIf { it >= 0 })
        val custom = s.driveMode == 7
        // Old firmwares give neither steering nor brake pedal: the row goes, no hole
        customRow.visibility = if (s.steeringMode == null && s.brakePedalMode == null) View.GONE else View.VISIBLE
        listOf(steering to VehicleState.steeringLabel(s.steeringMode), brake to VehicleState.pedalLabel(s.brakePedalMode)).forEach { (t, v) ->
            t.value.put(v); t.enabled(custom)
            if (!tight) t.subText(activity.getString(if (custom) R.string.sr_tap_change else R.string.sr_custom_only))   // dimmed is enough when compact
        }
        regenGauge.value = if (s.onePedal == 1) 4 else VehicleState.regenGauge(s.regenLevel)
        regenValue.put(VehicleState.regenLabel(s.regenLevel, s.onePedal))
        onePedal.on = s.onePedal == 1
        // Not fitted on this car (#213): hidden, as in the stock settings app
        onePedalRow?.visibility = if (app.mg4dash.car.OnePedalConfig.offered()) View.VISIBLE else View.GONE
        savingRow.visibility = if (s.enduranceMode == null) View.GONE else View.VISIBLE
        savingSwitch?.on = s.enduranceMode == 1
        savingText?.put(VehicleState.onOff(s.enduranceMode))
        aidRow(s.cruiseMode != null)
        cruise.value.put(app.mg4dash.car.CruiseMode.label(s.cruiseMode)); cruise.dot(s.cruiseMode?.let { it != app.mg4dash.car.CruiseMode.OFF })
        lane.value.put(VehicleState.lasLabel(s.lasMode)); lane.dot(s.lasMode?.let { it != 1 })
        aeb.value.put(VehicleState.aebLabel(s.fcwState, s.fcwBrakeMode)); aeb.dot(s.fcwState?.let { it == 2 })
        tsr.value.put(VehicleState.onOff(s.tsr)); tsr.dot(s.tsr?.let { it == 1 })
        udw.value.put(VehicleState.onOff(s.udw)); udw.dot(s.udw?.let { it == 1 })
        aidRow2(s.autoHighBeam != null)
        autoHighBeam.value.put(VehicleState.onOff(s.autoHighBeam)); autoHighBeam.dot(s.autoHighBeam?.let { it == 1 })
        range.put(s.rangeKm?.let { Units.distText(activity, it.toFloat()) } ?: "—")
        soc.put(VehicleState.socLabel(s) ?: "")
        socGauge.soc = app.mg4dash.system.TrueSocStore.shown(s) ?: 0f
        socGauge.tripStart = app.mg4dash.system.TrueSocStore.tripStart()
        cons.put(ConsumptionEstimator.average.value?.let { "${Units.consText(activity, it)} ${Units.consUnit(activity)}" } ?: "—")
        odo.value.put(s.odometerKm?.let { String.format(Locale.getDefault(), "%,d %s", Math.round(Units.dist(activity, it.toFloat())), Units.distUnit(activity)) } ?: "—")
        speed.value.put(s.speedKmh?.let { Units.speedText(activity, it) } ?: "—")
        s.outsideTemp.let { t -> if (t == null) outside.value.put("—") else app.mg4dash.climate.IceAlert.put(outside.value, "${Math.round(t)} °C", "${Math.round(t)} °C", t) }
        charge.value.put(VehicleState.chargeStatusLabel(s.chargeStatus))
    }
}
