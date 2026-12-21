/*
 * MG4Dash — standalone instrument cluster hardware bridge.
 * Reads cluster display, active tab, steering-wheel focus, and live vehicle telemetry off the main thread,
 * and sends SAIC's cluster ready signal directly without requiring MG4Link or MG4Control.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.mg4dash.cluster

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.view.Display
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.CabinTempRepo
import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.energy.InstantCons
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.Firmware
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units
import app.mg4dash.ui.DriftGaugeMath
import app.mg4dash.ui.DriftGaugeThemes

/** Tyre pressure / sensor alert level exposed publicly for [ClusterGaugeView]. */
enum class ClusterTyreAlert { NORMAL, WATCH, LOW, SENSOR }

/** One wheel's live TPMS reading for the cluster tyres gauge. */
data class ClusterTyre(
    val pressureKpa: Int?,
    val pressureText: String?,
    val tempC: Int?,
    val status: ClusterTyreAlert,
)

/** Live telemetry snapshot rendered by [ClusterGaugeView]. */
data class ClusterSnapshot(
    val powerKw: Float? = null,
    val packVolts: Float? = null,
    val packAmps: Float? = null,
    val battery12V: Float? = null,
    val speedKmh: Float? = null,
    val socPercent: Float? = null,
    val socExact: Boolean = false,
    val rangeKm: Int? = null,
    val driveMode: Int? = null,
    val tripAvgPer100: Float? = null,
    val tripRegenKwh: Float? = null,
    val tripDistKm: Float? = null,
    val cabinTempC: Float? = null,
    val outsideTempC: Float? = null,
    val tyres: List<ClusterTyre> = emptyList(),
    val charging: Boolean = false,
    val chargeKind: ChargeKind? = null,
    val chargeRemainMin: Int? = null,
    val chargeTargetPct: Int? = null,
    val chargeAddedKwh: Float? = null,
    val chargeDone: Boolean = false,
    val miles: Boolean = false,
    val useHp: Boolean = false,
    val consUnit: ClusterConsUnit = ClusterConsUnit.KWH_PER_100,
    val maxKw: Int = ClusterPolicy.DEFAULT_MAX_KW.toInt(),
    val showHvPack: Boolean = false,
    val powerUnit: DriftGaugeMath.PowerUnit = DriftGaugeMath.PowerUnit.KW,
    val shiftLights: Boolean = true,
    val openingSweep: Boolean = true,
    val clusterFx: Boolean = true,
    val consPer100: Float? = null,
    val consSource: DriftGaugeMath.GaugeConsSource = DriftGaugeMath.GaugeConsSource.INSTANT,
    val batteryModel: Int = 64,
    val xpower: Boolean = false,
    val driftTheme: DriftGaugeThemes.ResolvedTheme? = null,
)

/** Hardware access for the MG4 7" instrument cluster (secondary display, tab, ready signal, telemetry). */
internal object ClusterHardware {
    private const val TAG = "ClusterHW"
    private const val AREA_GLOBAL = 0x1000000
    private const val MG4LINK_YIELD_ACTION = "com.allgo.app.androidauto.CLUSTER_YIELD"
    private val READY_AREAS = intArrayOf(0, AREA_GLOBAL)

    @Volatile private var cachedHostApp: String? = null

    /** Returns the installed SAIC cluster projection package name, or null if absent. */
    fun clusterHostApp(context: Context): String? {
        cachedHostApp?.let { return it.ifEmpty { null } }
        val found = ClusterPolicy.CLUSTER_HOST_PACKAGES.firstOrNull { Firmware.installed(context, it) }
        cachedHostApp = found ?: ""
        return found
    }

    /** Finds the physical cluster display (Display #1 on MG4), or null if none is attached. */
    fun findClusterDisplay(context: Context): Display? {
        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return null
        val list = runCatching { dm.displays.toList() }.getOrNull().orEmpty()
        val infos = list.map { d -> ClusterPolicy.DisplayInfo(d.displayId, displayType(d), d.isValid) }
        val targetId = ClusterPolicy.pickClusterDisplay(infos)
            ?: if (BuildConfig.MOCK) list.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.isValid }?.displayId else null
            ?: return null
        return list.firstOrNull { it.displayId == targetId }
    }

    private fun displayType(d: Display): Int? =
        runCatching { d.javaClass.getMethod("getType").invoke(d) as? Int }.getOrNull()

    /**
     * Reads `IPK_CLUSTER_TAB_BTN_STS` (0=Trip, 1=Navigation, 2=Media, 4=Warnings/TPMS, 5=Settings)
     * off the main thread. Tries vendorinstrumentcluster first, then CarPropertyManager (global & 0),
     * then legacy VPM on SWI133.
     */
    fun readClusterTab(): Int? {
        if (BuildConfig.MOCK) return ClusterTab.NAVIGATION.value
        readTabVendor()?.let { return it }
        CarProps.readIntArea(ClusterPolicy.PROP_CLUSTER_TAB, AREA_GLOBAL)?.takeIf { it in 0..7 }?.let { return it }
        CarProps.getInt(ClusterPolicy.PROP_CLUSTER_TAB)?.takeIf { it in 0..7 }?.let { return it }
        if (Firmware.gen == Firmware.Gen.SWI133) {
            DriveSettings.vpmInt(ClusterPolicy.VPM_CLUSTER_TAB).takeIf { it in 0..7 }?.let { return it }
        }
        return null
    }

    private fun readTabVendor(): Int? {
        val mgr = CarProps.vendorClusterManager() ?: return null
        return try {
            var value: Any? = mgr.javaClass
                .getMethod("getGlobalProperty", Class::class.java, Int::class.javaPrimitiveType)
                .invoke(mgr, Integer::class.java, ClusterPolicy.PROP_CLUSTER_TAB)
            if (value != null && value !is Int) {
                val status = runCatching { value.javaClass.getMethod("getStatus").invoke(value) as? Int }.getOrNull()
                if (status != null && status != 0) return null
                value = value.javaClass.getMethod("getValue").invoke(value)
            }
            (value as? Int)?.takeIf { it in 0..7 }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Reads `SWC_FUNCTION` (0=head unit, 1=instrument cluster, 2=climate popup) across VPM and CPM,
     * preferring any non-zero valid value.
     */
    fun readSwcFocus(): Int? {
        if (BuildConfig.MOCK) return ClusterPolicy.SWC_MODE_CLUSTER
        val vpm = if (Firmware.gen == Firmware.Gen.SWI133) {
            DriveSettings.vpmInt(ClusterPolicy.VPM_SWC_FUNCTION).takeIf { it in 0..2 }
        } else null
        val cpm0 = CarProps.getInt(CarProps.SWC_FUNCTION)?.takeIf { it in 0..2 }
        val cpmG = CarProps.readIntArea(CarProps.SWC_FUNCTION, AREA_GLOBAL)?.takeIf { it in 0..2 }
        val valid = listOfNotNull(vpm, cpm0, cpmG)
        return valid.firstOrNull { it != 0 } ?: valid.firstOrNull()
    }

    /**
     * Sends SAIC's cluster "image ready" handshake (`PROP_MEDIA_READY` / `PROP_NAVI_READY` = 1)
     * so the cluster MCU switches the center tile to Display #1 reliably even after a cold boot.
     */
    fun sendReadySignal(tab: ClusterTab, reason: String): Boolean {
        val signals = ClusterPolicy.readySignalsFor(tab) ?: return false
        if (BuildConfig.MOCK) return true
        var allOk = true
        for (propId in signals) {
            var wrote = false
            for (area in READY_AREAS) {
                if (CarProps.setIntArea(propId, area, 1, "cluster ready ($reason)")) {
                    wrote = true
                    break
                }
            }
            if (!wrote) allOk = false
        }
        Log.i(TAG, "ready signal ($reason, tab=${tab.name}): ok=$allOk")
        return allOk
    }

    /**
     * Courtesy broadcast for MG4Link (if it happens to be installed on the head unit) so it yields
     * the cluster page cleanly while MG4Dash is drawing there. Zero dependency — harmless if absent.
     */
    fun sendMg4LinkYield(context: Context, hidden: Boolean, page: String) {
        runCatching {
            context.sendBroadcast(Intent(MG4LINK_YIELD_ACTION).apply {
                putExtra("hidden", hidden)
                putExtra("page", page)
            })
        }
    }

    /** Resolves the Drive-Mode / Custom Drift Power Gauge theme from live drive mode + Prefs. */
    fun resolveDriftTheme(prefs: Prefs, driveMode: Int?): DriftGaugeThemes.ResolvedTheme =
        DriftGaugeThemes.resolve(
            driveMode = driveMode,
            customLayout = prefs.simpleGaugeLayout,
            accentOverride = prefs.simpleGaugeAccent,
            regenOverride = prefs.simpleGaugeRegenColor,
            needleOverride = prefs.simpleGaugeNeedle,
            finishOverride = prefs.simpleGaugeFinish,
            fxLevelId = prefs.simpleGaugeFx,
        )

    /** Reads current live telemetry off the main thread for rendering on the cluster or preview. */
    fun readTelemetry(context: Context, maxKw: Int): ClusterSnapshot {
        val prefs = Prefs(context)
        val s = CarBridge.state.value
        val miles = Units.miles(context)
        val useHp = prefs.clusterUseHp || prefs.simpleGaugeUnit == 1
        val consUnit = ClusterConsUnit.fromId(prefs.clusterConsUnit)

        val volts = CarProps.getFloat(CarProps.BMS_PACK_VOL)?.takeIf { it in 100f..900f }
        val amps = CarProps.getFloat(CarProps.BMS_PACK_CRNT)?.takeIf { it.isFinite() && it in -600f..1200f }
        val rawKw = if (volts != null && amps != null) volts * amps / 1000f else null
        val v12 = CarProps.battery12V()
        val speed = InstantCons.speedNow()?.takeIf { it in 0f..260f }

        val socPrecise = s.socPrecise?.takeIf { v ->
            s.batteryPercent == null || kotlin.math.abs(v - s.batteryPercent) < 1.5f
        }
        val shownSoc = TrueSocStore.shown(s)
        val socExact = socPrecise != null && shownSoc != null

        val trip = EnergyMonitor.sinceStart.value
        val cabin = CabinTempRepo.shown.value?.tempC
        val outside = s.outsideTemp?.takeIf { it in -50f..70f }

        val tyres = (0..3).map { idx ->
            val kpa = CarProps.getInt(0x21401553 + idx)?.takeIf { it in 10..600 }
            val state = CarProps.getInt(0x21401557 + idx)
            val temp = CarProps.getInt(0x2140155b + idx)?.takeIf { it in -40..120 }
            val alert = when (TyreStatus.from(kpa, state)) {
                TyreStatus.NORMAL -> ClusterTyreAlert.NORMAL
                TyreStatus.WATCH -> ClusterTyreAlert.WATCH
                TyreStatus.LOW_PRESSURE -> ClusterTyreAlert.LOW
                TyreStatus.SENSOR_WARNING -> ClusterTyreAlert.SENSOR
            }
            ClusterTyre(
                pressureKpa = kpa,
                pressureText = kpa?.let { Units.pressureNumber(context, it) },
                tempC = temp,
                status = alert,
            )
        }

        val liveCharge = ChargeLog.live.value
        val isCharging = VehicleState.isCharging(s.chargeStatus)
        val pluggedAc = CarProps.getInt(CarProps.PLUG_AC) == 2
        val pluggedDc = CarProps.getInt(CarProps.PLUG_DC) == 2
        val chargeKind = when {
            liveCharge != null && liveCharge.kind != ChargeKind.V2L -> liveCharge.kind
            pluggedDc -> ChargeKind.DC
            pluggedAc -> ChargeKind.AC
            else -> null
        }
        val targetPct = CarProps.targetSocPercent(CarProps.getInt(CarProps.CHRG_TRGT_SOC))
        val chargeDone = !isCharging && (pluggedAc || pluggedDc) && s.chargeStatus == 2
        val consSource = DriftGaugeMath.GaugeConsSource.of(prefs.simpleGaugeCons)
        val instantPer100 = if (rawKw != null && speed != null && speed > 5f) {
            (rawKw / speed) * 100f
        } else null
        val activeConsPer100 = when (consSource) {
            DriftGaugeMath.GaugeConsSource.INSTANT -> instantPer100 ?: trip.per100
            DriftGaugeMath.GaugeConsSource.TRIP -> trip.per100
            DriftGaugeMath.GaugeConsSource.LAST_KM -> EnergyMonitor.lastKm.value
            DriftGaugeMath.GaugeConsSource.CHARGE -> EnergyMonitor.sinceCharge.value.per100
        }
        val powerUnit = if (prefs.clusterUseHp) DriftGaugeMath.PowerUnit.HP else DriftGaugeMath.PowerUnit.of(prefs.simpleGaugeUnit)

        return ClusterSnapshot(
            powerKw = rawKw,
            packVolts = volts,
            packAmps = amps,
            battery12V = v12,
            speedKmh = speed,
            socPercent = shownSoc,
            socExact = socExact,
            rangeKm = s.rangeKm?.takeIf { it >= 0 },
            driveMode = s.driveMode,
            tripAvgPer100 = trip.per100,
            tripRegenKwh = trip.regenKwh.takeIf { it >= 0f },
            tripDistKm = trip.distKm.takeIf { it > 0f },
            cabinTempC = cabin,
            outsideTempC = outside,
            tyres = tyres,
            charging = isCharging,
            chargeKind = chargeKind,
            chargeRemainMin = s.chargeRemainMin?.takeIf { it > 0 },
            chargeTargetPct = targetPct,
            chargeAddedKwh = liveCharge?.kwh?.takeIf { it > 0f },
            chargeDone = chargeDone,
            miles = miles,
            useHp = useHp,
            consUnit = consUnit,
            maxKw = maxKw,
            showHvPack = prefs.simpleGaugeHv,
            powerUnit = powerUnit,
            shiftLights = prefs.simpleGaugeShift,
            openingSweep = prefs.simpleGaugeSweep,
            clusterFx = prefs.clusterFx,
            consPer100 = activeConsPer100,
            consSource = consSource,
            batteryModel = prefs.batteryModel,
            xpower = prefs.xpower,
            driftTheme = resolveDriftTheme(prefs, s.driveMode),
        )
    }

    /** Sample snapshot for live preview when the car service is not connected (e.g., emulator). */
    fun demoSnapshot(context: Context, maxKw: Int): ClusterSnapshot {
        val prefs = Prefs(context)
        val s = CarBridge.state.value
        val mode = s.driveMode ?: DriftGaugeThemes.MODE_NORMAL
        val miles = Units.miles(context)
        val consSource = DriftGaugeMath.GaugeConsSource.of(prefs.simpleGaugeCons)
        val powerUnit = if (prefs.clusterUseHp) DriftGaugeMath.PowerUnit.HP else DriftGaugeMath.PowerUnit.of(prefs.simpleGaugeUnit)
        val tyres = listOf(252, 248, 272, 276).mapIndexed { i, kpa ->
            ClusterTyre(kpa, Units.pressureNumber(context, kpa), 22 + i % 2, ClusterTyreAlert.NORMAL)
        }
        return ClusterSnapshot(
            powerKw = 28.4f,
            packVolts = 358.2f,
            packAmps = 79.3f,
            battery12V = 13.4f,
            speedKmh = 72f,
            socPercent = s.batteryPercent?.toFloat() ?: 76.4f,
            socExact = true,
            rangeKm = s.rangeKm ?: 278,
            driveMode = mode,
            tripAvgPer100 = 15.4f,
            tripRegenKwh = 1.2f,
            tripDistKm = 18.6f,
            cabinTempC = CabinTempRepo.shown.value?.tempC ?: 21.5f,
            outsideTempC = s.outsideTemp ?: 14.0f,
            tyres = tyres,
            charging = false,
            chargeKind = ChargeKind.DC,
            chargeRemainMin = 24,
            chargeTargetPct = 80,
            chargeAddedKwh = 14.8f,
            chargeDone = false,
            miles = miles,
            useHp = prefs.clusterUseHp || prefs.simpleGaugeUnit == 1,
            consUnit = ClusterConsUnit.fromId(prefs.clusterConsUnit),
            maxKw = maxKw,
            showHvPack = prefs.simpleGaugeHv,
            powerUnit = powerUnit,
            shiftLights = prefs.simpleGaugeShift,
            openingSweep = prefs.simpleGaugeSweep,
            clusterFx = prefs.clusterFx,
            consPer100 = 16.2f,
            consSource = consSource,
            batteryModel = prefs.batteryModel,
            xpower = prefs.xpower,
            driftTheme = resolveDriftTheme(prefs, mode),
        )
    }
}
