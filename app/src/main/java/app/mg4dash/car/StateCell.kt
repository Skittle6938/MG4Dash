package app.mg4dash.car

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The car's state shown, written by the driver's taps (shown at once) and by readings of the car taken over binder,
 * slowly, off the main thread. A reading is applied only to the fields nobody wrote since it started: a tap made
 * while the car was being read is never erased by that reading (B4), even when it comes back to the same value.
 */
internal class StateCell(initial: VehicleState) {
    /** Tests only: the state written directly, without the stamps. */
    @androidx.annotation.VisibleForTesting internal val flow = MutableStateFlow(initial)
    val state: StateFlow<VehicleState> get() = flow
    val value: VehicleState get() = flow.value

    private val lock = Any()
    private var seq = 0L
    /** For each field, the write that last changed it. */
    private val stamps = LongArray(FIELDS)

    /** A reading under way: the state when it started, and what had been written by then. */
    class Reading internal constructor(val before: VehicleState, internal val since: Long)

    fun write(f: (VehicleState) -> VehicleState): VehicleState = synchronized(lock) {
        val old = flow.value
        val new = f(old)
        if (new != old) {
            val s = ++seq
            changed(old, new) { stamps[it] = s }
            flow.value = new
        }
        new
    }

    fun begin(): Reading = synchronized(lock) { Reading(flow.value, seq) }

    /** [read] (taken from [r]'s state) applied to the fields not written since [r] began, then [then] (the holds). */
    fun commit(r: Reading, read: VehicleState, then: (VehicleState) -> VehicleState = { it }): VehicleState =
        write { cur -> then(merge(cur, read) { stamps[it] > r.since }) }

    companion object {
        const val FIELDS = 47

        /** [cur] for the fields [kept], [read] for the others. */
        fun merge(cur: VehicleState, read: VehicleState, kept: (Int) -> Boolean): VehicleState {
            fun <T> p(i: Int, c: T, r: T): T = if (kept(i)) c else r
            return VehicleState(
                connected = p(0, cur.connected, read.connected),
                hvacOn = p(1, cur.hvacOn, read.hvacOn),
                acOn = p(2, cur.acOn, read.acOn),
                autoOn = p(3, cur.autoOn, read.autoOn),
                recirc = p(4, cur.recirc, read.recirc),
                fanSpeed = p(5, cur.fanSpeed, read.fanSpeed),
                fanDirection = p(6, cur.fanDirection, read.fanDirection),
                driverTemp = p(7, cur.driverTemp, read.driverTemp),
                outsideTemp = p(8, cur.outsideTemp, read.outsideTemp),
                defrostFront = p(9, cur.defrostFront, read.defrostFront),
                defrostRear = p(10, cur.defrostRear, read.defrostRear),
                ecoOn = p(11, cur.ecoOn, read.ecoOn),
                autoAirVolume = p(12, cur.autoAirVolume, read.autoAirVolume),
                defrostLinked = p(13, cur.defrostLinked, read.defrostLinked),
                ecoLinked = p(14, cur.ecoLinked, read.ecoLinked),
                seatHeatL = p(15, cur.seatHeatL, read.seatHeatL),
                seatHeatR = p(16, cur.seatHeatR, read.seatHeatR),
                wheelHeat = p(17, cur.wheelHeat, read.wheelHeat),
                batteryPercent = p(18, cur.batteryPercent, read.batteryPercent),
                socPrecise = p(19, cur.socPrecise, read.socPrecise),
                rangeKm = p(20, cur.rangeKm, read.rangeKm),
                chargeStatus = p(21, cur.chargeStatus, read.chargeStatus),
                chargeRemainMin = p(22, cur.chargeRemainMin, read.chargeRemainMin),
                chargeCtrl = p(23, cur.chargeCtrl, read.chargeCtrl),
                dischargeCtrl = p(24, cur.dischargeCtrl, read.dischargeCtrl),
                dischargeRemainMin = p(25, cur.dischargeRemainMin, read.dischargeRemainMin),
                driveMode = p(26, cur.driveMode, read.driveMode),
                regenLevel = p(27, cur.regenLevel, read.regenLevel),
                onePedal = p(28, cur.onePedal, read.onePedal),
                steeringMode = p(29, cur.steeringMode, read.steeringMode),
                brakePedalMode = p(30, cur.brakePedalMode, read.brakePedalMode),
                enduranceMode = p(31, cur.enduranceMode, read.enduranceMode),
                lasMode = p(32, cur.lasMode, read.lasMode),
                fcwState = p(33, cur.fcwState, read.fcwState),
                fcwBrakeMode = p(34, cur.fcwBrakeMode, read.fcwBrakeMode),
                assist = p(35, cur.assist, read.assist),
                assistUnknown = p(36, cur.assistUnknown, read.assistUnknown),
                tsr = p(37, cur.tsr, read.tsr),
                udw = p(38, cur.udw, read.udw),
                overSpeedSound = p(39, cur.overSpeedSound, read.overSpeedSound),
                speedLimitSound = p(40, cur.speedLimitSound, read.speedLimitSound),
                odometerKm = p(41, cur.odometerKm, read.odometerKm),
                speedKmh = p(42, cur.speedKmh, read.speedKmh),
                calibrating = p(43, cur.calibrating, read.calibrating),
                chargeCableConnected = p(44, cur.chargeCableConnected, read.chargeCableConnected),
                cruiseMode = p(45, cur.cruiseMode, read.cruiseMode),
                autoHighBeam = p(46, cur.autoHighBeam, read.autoHighBeam),
            )
        }

        /** Calls [each] with the index of every field that differs between [a] and [b]. */
        inline fun changed(a: VehicleState, b: VehicleState, each: (Int) -> Unit) {
            if (a.connected != b.connected) each(0)
            if (a.hvacOn != b.hvacOn) each(1)
            if (a.acOn != b.acOn) each(2)
            if (a.autoOn != b.autoOn) each(3)
            if (a.recirc != b.recirc) each(4)
            if (a.fanSpeed != b.fanSpeed) each(5)
            if (a.fanDirection != b.fanDirection) each(6)
            if (a.driverTemp != b.driverTemp) each(7)
            if (a.outsideTemp != b.outsideTemp) each(8)
            if (a.defrostFront != b.defrostFront) each(9)
            if (a.defrostRear != b.defrostRear) each(10)
            if (a.ecoOn != b.ecoOn) each(11)
            if (a.autoAirVolume != b.autoAirVolume) each(12)
            if (a.defrostLinked != b.defrostLinked) each(13)
            if (a.ecoLinked != b.ecoLinked) each(14)
            if (a.seatHeatL != b.seatHeatL) each(15)
            if (a.seatHeatR != b.seatHeatR) each(16)
            if (a.wheelHeat != b.wheelHeat) each(17)
            if (a.batteryPercent != b.batteryPercent) each(18)
            if (a.socPrecise != b.socPrecise) each(19)
            if (a.rangeKm != b.rangeKm) each(20)
            if (a.chargeStatus != b.chargeStatus) each(21)
            if (a.chargeRemainMin != b.chargeRemainMin) each(22)
            if (a.chargeCtrl != b.chargeCtrl) each(23)
            if (a.dischargeCtrl != b.dischargeCtrl) each(24)
            if (a.dischargeRemainMin != b.dischargeRemainMin) each(25)
            if (a.driveMode != b.driveMode) each(26)
            if (a.regenLevel != b.regenLevel) each(27)
            if (a.onePedal != b.onePedal) each(28)
            if (a.steeringMode != b.steeringMode) each(29)
            if (a.brakePedalMode != b.brakePedalMode) each(30)
            if (a.enduranceMode != b.enduranceMode) each(31)
            if (a.lasMode != b.lasMode) each(32)
            if (a.fcwState != b.fcwState) each(33)
            if (a.fcwBrakeMode != b.fcwBrakeMode) each(34)
            if (a.assist != b.assist) each(35)
            if (a.assistUnknown != b.assistUnknown) each(36)
            if (a.tsr != b.tsr) each(37)
            if (a.udw != b.udw) each(38)
            if (a.overSpeedSound != b.overSpeedSound) each(39)
            if (a.speedLimitSound != b.speedLimitSound) each(40)
            if (a.odometerKm != b.odometerKm) each(41)
            if (a.speedKmh != b.speedKmh) each(42)
            if (a.calibrating != b.calibrating) each(43)
            if (a.chargeCableConnected != b.chargeCableConnected) each(44)
            if (a.cruiseMode != b.cruiseMode) each(45)
            if (a.autoHighBeam != b.autoHighBeam) each(46)
        }
    }
}
