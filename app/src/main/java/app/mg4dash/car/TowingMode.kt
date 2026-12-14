package app.mg4dash.car

/**
 * Towing mode (#214), as the stock settings app handles it (VehicleSettings EhMgPilotFragment / TowingModeModel,
 * CarAdapter ParkingAssistance and Setting managers):
 * - offered only when byte 0 of 0x2170426e is 0: named CAL_MECHANICAL_COUP_COMP, but it is the parking sensors'
 *   configuration (SystemUI fetchPdcConfigData reads the same byte, "1: NOT EQUIPPED"), not a tow bar: the stock
 *   switch shows on cars without one. CarAdapter keeps 0 when the read fails, so the stock switch then shows too:
 *   same here, hidden only once a byte other than 0 is made sure of (the tile still needs PDC readable).
 * - the mode is not a property of its own: it is park distance control switched off (PDC 0x2140b912 at 0) and, on a
 *   car with rear drive assist (RDA byte 0x21704222 in 0, 1, 3, 4, 14), RDA switched off too. The car's ECUs then
 *   limit the other aids themselves (the stock text: ACC, ICA, lane keeping off, front collision assist limited).
 * - the stock switch is locked while the car sees a trailer it handles itself (TDM available and trailer connected).
 * - on the old SDK's firmwares (SWI68, SWI165) the mode is a switch of its own (VehicleSettingManager
 *   get/setTowingModeSwitch): Dash sets only that switch, and the car's own system switches off the parking sensors,
 *   rear drive assist and the other aids, as with the stock switch. PDC and RDA are not written there.
 */
object TowingMode {
    /** CAL_MECHANICAL_COUP_COMP: 0 = parking sensors fitted (CarAdapter fetchMechanicalCoupCompConfigData, SystemUI fetchPdcConfigData). */
    const val CONFIG = 0x2170426e
    /** Rear drive assist configuration (CarAdapter fetchRdaConfigData). */
    const val RDA_CONFIG = 0x21704222
    /** PDC_CHANGE: read and written as is, 0 = off (towing), 1 = on (CarAdapter setPdcStatus). */
    const val PDC = 0x2140b912
    /** AAD_REAR_DRIVE_ASST_SYS_RDA: write 1 = off, 2 = on; read 0 = on, 1 or 2 = off (CarAdapter set/getRdaState). */
    const val RDA = 0x2140a10c
    /** TDM available (1) and trailer connected (TRLR_CNCT_STS, 1): the stock switch is locked. */
    const val TDM_AVAILABLE = 0x2140b914
    const val TRAILER_CONNECTED = 0x2140b915
    internal const val PREF = "towing_config"

    @Volatile private var cached: Int? = null
    @Volatile private var loaded = false

    /** The byte kept (0 to 255), or null. */
    fun value(): Int? {
        if (loaded) return cached
        val p = CarBridge.lanePrefs() ?: return null
        return p.getInt(PREF, -1).takeIf { it in 0..255 }.also { cached = it; loaded = true }
    }

    /** As the stock app: offered when the byte is 0, or not known (CarAdapter's default 0). */
    fun offered(): Boolean = value()?.let { it == 0 } ?: true

    /** The byte as read now (0 to 255), or null. */
    internal fun fromBytes(b: ByteArray?): Int? = b?.firstOrNull()?.toInt()?.and(0xff)

    internal fun kept(v: Int) { cached = v; loaded = true }

    /** RDA fitted, by the stock app's list of RDA bytes; unread: not fitted (PDC alone, as the stock app then does). */
    internal fun rdaFitted(b: ByteArray?): Boolean = b?.firstOrNull()?.toInt() in RDA_BYTES
    private val RDA_BYTES = setOf(0, 1, 3, 4, 14)

    /** On as the stock switch shows it: PDC off, and RDA off on a car that has it; null if PDC is not read. */
    internal fun on(pdc: Int?, rda: Int?, hasRda: Boolean): Boolean? = when {
        pdc == null || pdc !in 0..2 -> null
        !hasRda -> pdc == 0
        // RDA not read: by PDC alone
        rda == null -> pdc == 0
        else -> pdc == 0 && rda in 1..2
    }

    /** Locked by the car: TDM available and a trailer connected. */
    internal fun locked(tdm: Int?, trailer: Int?): Boolean = tdm == 1 && trailer == 1

    /** The writes for [on], in the stock app's order (RDA first): property to value. */
    internal fun writes(on: Boolean, hasRda: Boolean): List<Pair<Int, Int>> =
        (if (hasRda) listOf(RDA to if (on) 1 else 2) else emptyList()) + (PDC to if (on) 0 else 1)

    @Volatile private var rdaKnown: Boolean? = null

    /** RDA fitted, read once from the car. */
    fun hasRda(): Boolean = rdaKnown ?: CarProps.readBytes(RDA_CONFIG).let { b -> rdaFitted(b).also { if (b != null) rdaKnown = it } }

    /** The mode now, read from the car. */
    fun read(): Boolean? = stateForTest ?: on(CarProps.getInt(PDC), CarProps.getInt(RDA), hasRda()).let { if (legacy()) legacyOn(LegacyCar.towingSwitch(), it) else it }

    /** Old SDK: the towing switch says it; unread, PDC and RDA as elsewhere. */
    internal fun legacyOn(switch: Int?, byPdc: Boolean?): Boolean? = when (switch) { 1 -> true; 0 -> false; else -> byPdc }

    /** The old SDK's firmwares, where the mode has its own switch. */
    internal fun legacy(): Boolean = legacyForTest ?: (app.mg4dash.system.Firmware.family == app.mg4dash.system.Firmware.Family.LEGACY)
    @Volatile internal var legacyForTest: Boolean? = null

    fun lockedNow(): Boolean = lockedForTest ?: locked(CarProps.getInt(TDM_AVAILABLE), CarProps.getInt(TRAILER_CONNECTED))

    /** For the screenshot tests: the car's readings. */
    @Volatile internal var stateForTest: Boolean? = null
    @Volatile internal var lockedForTest: Boolean? = null

    /** Switches the mode as the stock switch does; true if every write was taken. */
    fun set(context: android.content.Context, on: Boolean): Boolean {
        val ok = if (legacy()) setSwitch(on)
            else writes(on, hasRda()).all { (id, v) -> CarProps.setInt(id, v, "towing mode ${if (on) "on" else "off"} (${Integer.toHexString(id)}=$v)") }
        // Turned off: the current profile's lane keeping and collision warning, held meanwhile
        if (!on && ok) app.mg4dash.system.ProfileVehicle.afterTowing(context)
        return ok
    }

    /** Old SDK: the car's own towing switch, and nothing else. */
    private fun setSwitch(on: Boolean): Boolean =
        (switchForTest?.invoke(on) ?: LegacyCar.setTowingSwitch(on)).also { app.mg4dash.system.Log.i("BMS", "SET towing switch ${if (on) 1 else 0}: $it") }
    @Volatile internal var switchForTest: ((Boolean) -> Boolean)? = null

    /** For the tests: as if the car had declared [v]; null to forget. */
    internal fun setForTest(v: Int?, rda: Boolean? = null) { cached = v; loaded = v != null; rdaKnown = rda; stateForTest = null; lockedForTest = null; legacyForTest = null; switchForTest = null }
}
