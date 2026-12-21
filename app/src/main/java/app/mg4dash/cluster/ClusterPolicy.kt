/*
 * MG4Dash — standalone instrument cluster gauges policy & math.
 * Cluster display geometry, tab IDs, ready-signal IDs and logarithmic gauge curves informed by
 * MG4Control (GPL-3.0-or-later) and MG4Link (GPL-3.0-or-later).
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.mg4dash.cluster

import app.mg4dash.system.Firmware
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/** Tabs of the MG4 instrument cluster (`IPK_CLUSTER_TAB_BTN_STS`, 0x21407b18). */
enum class ClusterTab(val value: Int) {
    TRIP_COMPUTER(0),
    NAVIGATION(1),
    MEDIA(2),
    CALL(3),
    WARNINGS(4),
    SETTINGS(5),
    ADAS(6),
    RESERVED(7);

    companion object {
        fun fromValue(value: Int?): ClusterTab? = values().firstOrNull { it.value == value }
    }
}

/** Custom gauges that MG4Dash renders directly inside the 7" instrument cluster's 260×260 window. */
enum class ClusterGaugeKind(val id: String) {
    /** High-fidelity Drive-mode-aware Drift Power Gauge (mirrors Driver screen 1:1). */
    DRIFT_POWER("drift"),
    /** Lightweight vector Drive-mode Drift Power Gauge (minimal cluster styling, zero particles/shaders). */
    DRIFT_LITE("drift_lite"),
    POWER("power"),
    CONSUMPTION("consumption"),
    BATTERY_CABIN("battery_cabin"),
    TYRES("tyres"),
    CHARGING("charging");

    companion object {
        /** Gauges cycled with the steering wheel joystick while driving. */
        val DRIVING_CYCLE: List<ClusterGaugeKind> = listOf(DRIFT_POWER, DRIFT_LITE, POWER, CONSUMPTION, BATTERY_CABIN, TYRES)

        /** Optional value meaning "leave the stock cluster page untouched". */
        const val NONE = "none"

        fun fromId(id: String?): ClusterGaugeKind = values().firstOrNull { it.id == id } ?: DRIFT_POWER

        fun fromIdOrNull(id: String?): ClusterGaugeKind? =
            if (id.isNullOrBlank() || id == NONE) null else values().firstOrNull { it.id == id }

        fun next(current: ClusterGaugeKind, step: Int): ClusterGaugeKind {
            val idx = DRIVING_CYCLE.indexOf(current).let { if (it < 0) 0 else it }
            val size = DRIVING_CYCLE.size
            return DRIVING_CYCLE[((idx + step) % size + size) % size]
        }
    }
}

/** Consumption gauge display unit. */
enum class ClusterConsUnit(val id: String) {
    WH_PER_DIST("wh"),
    KWH_PER_100("kwh100");

    companion object {
        fun fromId(id: String?): ClusterConsUnit = values().firstOrNull { it.id == id } ?: KWH_PER_100
    }
}

/**
 * Pure policy, display geometry, visibility rules, and gauge math for the MG4 7" instrument cluster.
 * Kept free of Android framework calls so every rule is exhaustively unit-tested.
 */
object ClusterPolicy {
    /** Visible square of SAIC's cluster projection app on Display #1 (800×480). */
    const val SIDE_PX = 260
    const val OFFSET_X_PX = 424
    const val OFFSET_Y_PX = 32

    /** Display.TYPE_BUILT_IN (1) and Display.TYPE_HDMI (2) — physical displays only, never virtual. */
    private val PHYSICAL_DISPLAY_TYPES = setOf(1, 2)

    /** Raw gear value for Reverse across all MG4 SWI firmwares (1=P, 2=R, 3=N, 4=D). */
    const val GEAR_REVERSE = 2

    /** Maximum age of a cached cluster tab reading before falling back. */
    const val TAB_STALE_MS = 5_000L

    /** Speed threshold below which consumption switches to live idle kW. */
    const val STOP_KMH = 5f

    /** Logarithmic scale bounds & curvature for Power/Regen and Consumption gauges. */
    const val DEFAULT_MAX_KW = 170f
    const val REGEN_MAX_KW = 60f
    const val IDLE_MAX_KW = 20f
    const val WH_DIST_MAX = 3000f
    const val POWER_CURVE_KW = 20f
    const val REGEN_CURVE_KW = 10f
    const val WH_DIST_CURVE = 100f
    const val KM_PER_MI = 1.609344f
    const val HP_PER_KW = 1.35962f

    /** Preset full-scale power options in kW (0 = Auto). */
    val POWER_MAX_CHOICES = listOf(0, 125, 150, 170, 200, 320)

    /** Refresh interval choices in milliseconds. */
    val REFRESH_CHOICES_MS = listOf(250, 500, 1000)

    /** Firmwares known to route Display #1 into the instrument cluster. */
    val KNOWN_CLUSTER_FIRMWARES = setOf(Firmware.Gen.SWI133, Firmware.Gen.SWI68, Firmware.Gen.SWI165)

    /** SAIC system packages that drive Display #1 projection into the cluster MCU. */
    val CLUSTER_HOST_PACKAGES = listOf("com.saicmotor.hmi.clusterprojection", "com.saicmotor.caripk")

    /** Vendor properties for cluster tab & "image ready" handshake. */
    const val PROP_CLUSTER_TAB = 0x21407b18
    const val VPM_CLUSTER_TAB = 0x2030013
    const val PROP_MEDIA_READY = 0x21407b01
    const val PROP_NAVI_READY = 0x21407b16
    const val VPM_SWC_FUNCTION = 0x7010001
    const val SWC_MODE_CLUSTER = 1

    data class DisplayInfo(val id: Int, val type: Int?, val valid: Boolean = true)
    data class Placement(val x: Int, val y: Int, val side: Int)

    /**
     * Picks the physical cluster display among Android's displays:
     * Display #1 first (if physical or unknown type), otherwise the first non-default physical display.
     * Virtual displays (phone mirroring, screen capture) are never selected.
     */
    fun pickClusterDisplay(displays: List<DisplayInfo>): Int? {
        displays.firstOrNull { it.id == 1 && it.valid }?.let { d ->
            if (d.type == null || d.type in PHYSICAL_DISPLAY_TYPES) return d.id
        }
        return displays.firstOrNull { it.id != 0 && it.valid && it.type in PHYSICAL_DISPLAY_TYPES }?.id
    }

    /**
     * Exact square placement on a cluster display of [width] × [height] px.
     * On the MG4's 800×480 Display #1 this produces (482, 126) with side 260 px, matching
     * the visible cutout to the right of the physical/rendered cluster dials.
     */
    fun placement(width: Int, height: Int): Placement {
        val side = minOf(SIDE_PX, width, height).coerceAtLeast(0)
        val x = if (width >= OFFSET_X_PX + side) OFFSET_X_PX + (width - OFFSET_X_PX - side) / 2 else (width - side) / 2
        val y = if (height >= OFFSET_Y_PX + side) OFFSET_Y_PX + (height - OFFSET_Y_PX - side) / 2 else (height - side) / 2
        return Placement(x, y, side)
    }

    /** Whether this firmware/head-unit image is known to project Display #1 to the cluster. */
    fun isHardwareSupported(gen: Firmware.Gen, hasClusterHostApp: Boolean, hasClusterDisplay: Boolean): Boolean =
        gen in KNOWN_CLUSTER_FIRMWARES || hasClusterHostApp || hasClusterDisplay

    /**
     * Resolves the effective cluster tab, keeping [lastTab] for [TAB_STALE_MS] if the latest read
     * failed transiently so brief binder hiccups never flicker the gauge.
     */
    fun effectiveTab(readNow: Int?, lastTab: Int?, lastTabAgeMs: Long): ClusterTab? {
        val raw = readNow ?: lastTab?.takeIf { lastTabAgeMs in 0L..TAB_STALE_MS }
        return ClusterTab.fromValue(raw)
    }

    /**
     * Signals to write for the cluster MCU's "image ready" handshake (target tab written last,
     * matching SAIC's `McuDataRepository.sendFicmReady`). Null for tabs drawn by the cluster itself.
     */
    fun readySignalsFor(tab: ClusterTab?): List<Int>? = when (tab) {
        ClusterTab.NAVIGATION -> listOf(PROP_MEDIA_READY, PROP_NAVI_READY)
        ClusterTab.MEDIA -> listOf(PROP_NAVI_READY, PROP_MEDIA_READY)
        else -> null
    }

    /**
     * Decides which gauge to render on the cluster right now, or `null` to leave the overlay
     * transparent so the stock cluster page shows cleanly underneath.
     */
    fun resolveVisibleGauge(
        navTakeover: Boolean,
        navGauge: ClusterGaugeKind,
        mediaGauge: ClusterGaugeKind?,
        alwaysShow: Boolean,
        chargeAuto: Boolean,
        charging: Boolean,
        tab: ClusterTab?,
        gearRaw: Int?,
        screenOn: Boolean,
        maintenance: Boolean,
    ): ClusterGaugeKind? {
        if (maintenance || !screenOn || gearRaw == GEAR_REVERSE) return null
        if (!navTakeover && mediaGauge == null) return null

        val target: ClusterGaugeKind? = when {
            alwaysShow && navTakeover -> navGauge
            tab == ClusterTab.NAVIGATION && navTakeover -> navGauge
            tab == ClusterTab.MEDIA && mediaGauge != null -> mediaGauge
            alwaysShow && mediaGauge != null -> mediaGauge
            else -> null
        } ?: return null

        return if (chargeAuto && charging) ClusterGaugeKind.CHARGING else target
    }

    /** Signed fraction for the Power/Regen arc: -1 (max regen) .. 0 .. +1 (full discharge). */
    fun powerArcFraction(kw: Float, maxKw: Float = DEFAULT_MAX_KW): Float {
        if (!kw.isFinite()) return 0f
        val cap = maxKw.coerceAtLeast(40f)
        return if (kw < 0f) {
            -(ln(1.0 + (-kw) / REGEN_CURVE_KW) / ln(1.0 + REGEN_MAX_KW / REGEN_CURVE_KW)).toFloat().coerceIn(0f, 1f)
        } else {
            (ln(1.0 + kw / POWER_CURVE_KW) / ln(1.0 + cap / POWER_CURVE_KW)).toFloat().coerceIn(0f, 1f)
        }
    }

    /** Consumption ring fraction (0..1) on a logarithmic scale up to 3000 Wh/unit. */
    fun consumptionFraction(whPerUnit: Float): Float {
        if (!whPerUnit.isFinite() || whPerUnit <= 0f) return 0f
        return (ln(1.0 + whPerUnit / WH_DIST_CURVE) / ln(1.0 + WH_DIST_MAX / WH_DIST_CURVE)).toFloat().coerceIn(0f, 1f)
    }

    /** Idle/stopped power fraction (0..1) up to [IDLE_MAX_KW]. */
    fun idlePowerFraction(kw: Float): Float =
        if (!kw.isFinite() || kw <= 0f) 0f else (kw / IDLE_MAX_KW).coerceIn(0f, 1f)

    /** Instant consumption in Wh per distance unit (km or mi), or null when stopped/regenerating. */
    fun instantWhPerUnit(kw: Float?, speedKmh: Float?, miles: Boolean): Float? {
        if (kw == null || speedKmh == null || !kw.isFinite() || !speedKmh.isFinite()) return null
        if (speedKmh < STOP_KMH || kw < 0f) return null
        val whPerKm = kw * 1000f / speedKmh
        return if (miles) whPerKm * KM_PER_MI else whPerKm
    }

    /** Auto-learned power ceiling snapped up to clean car tiers (125 / 150 / 170 / 200 / 320 kW). */
    fun effectiveMaxKw(choiceKw: Int, learnedKw: Int, observedKw: Float? = null): Int {
        if (choiceKw in POWER_MAX_CHOICES && choiceKw > 0) return choiceKw
        val base = learnedKw.coerceAtLeast(150)
        val peak = observedKw?.takeIf { it.isFinite() && it > 0f } ?: 0f
        val need = maxOf(base.toFloat(), peak)
        return when {
            need <= 150f -> 150
            need <= 170f -> 170
            need <= 200f -> 200
            else -> 320
        }
    }

    /** Power value converted to kW or hp. */
    fun displayPower(kw: Float, hp: Boolean): Float = if (hp) kw * HP_PER_KW else kw

    /** Exponential smoothing towards [target] given elapsed [dtMs] and time constant [tauMs]. */
    fun smooth(previous: Float?, target: Float, dtMs: Long, tauMs: Long = 350L): Float {
        if (previous == null || !previous.isFinite() || dtMs <= 0L) return target
        val alpha = (dtMs.toFloat() / tauMs.coerceAtLeast(1L)).coerceIn(0.15f, 1f)
        return previous + (target - previous) * alpha
    }

    /** Format power magnitude cleanly (one decimal under 10, whole integer from 10+). */
    fun formatPower(value: Float, locale: Locale = Locale.getDefault()): String {
        val v = abs(value)
        return if (v < 9.95f) String.format(locale, "%.1f", v) else String.format(locale, "%d", v.roundToInt())
    }

    /** Format Wh/unit or kWh/100 units cleanly. */
    fun formatConsumption(whPerUnit: Float, unit: ClusterConsUnit, locale: Locale = Locale.getDefault()): String {
        val v = abs(whPerUnit)
        return when (unit) {
            ClusterConsUnit.WH_PER_DIST -> String.format(locale, "%d", v.roundToInt())
            ClusterConsUnit.KWH_PER_100 -> {
                val per100 = v / 10f
                if (per100 < 99.95f) String.format(locale, "%.1f", per100) else String.format(locale, "%d", per100.roundToInt())
            }
        }
    }

    /**
     * Steering-wheel right joystick stepper for cycling cluster gauges on short Up/Down releases.
     * Only active when `SWC_FUNCTION == 1` (driver's display focus) and a cluster gauge is visible.
     */
    class JoystickStepper {
        private val longHeld = HashSet<Int>()
        private var lastCode = 0
        private var lastReleaseMs = Long.MIN_VALUE / 2

        /** Returns -1 (Up), +1 (Down), or null if ignored. */
        fun onKey(keyCode: Int, down: Boolean, longPress: Boolean, nowMs: Long): Int? {
            val step = when (keyCode) {
                KEY_UP -> -1
                KEY_DOWN -> 1
                else -> return null
            }
            if (longPress) {
                longHeld += keyCode
                return null
            }
            if (down) {
                longHeld -= keyCode
                return null
            }
            if (longHeld.remove(keyCode)) return null
            val duplicate = keyCode == lastCode && nowMs - lastReleaseMs < DUPLICATE_WINDOW_MS
            lastCode = keyCode
            lastReleaseMs = nowMs
            return step.takeUnless { duplicate }
        }

        companion object {
            const val KEY_UP = 297
            const val KEY_DOWN = 298
            const val DUPLICATE_WINDOW_MS = 100L

            fun canStep(swcMode: Int?, gaugeVisible: Boolean, wheelCycleEnabled: Boolean, chargingOverride: Boolean): Boolean =
                wheelCycleEnabled && gaugeVisible && !chargingOverride && swcMode == SWC_MODE_CLUSTER
        }
    }
}
