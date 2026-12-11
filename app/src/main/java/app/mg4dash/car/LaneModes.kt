package app.mg4dash.car

import android.content.SharedPreferences

/**
 * The lane keeping modes the stock settings app offers for this car (SWI69 R45 VehicleSetting, EhMgPilotFragment
 * l. 348-351, 418-436, 555-567): 1 off (its own switch), 2 warning, 3 assist ("Aider"), 4 LKA, 5 emergency (ELK).
 * Taken from the LDW configuration byte (0x21704204 byte 0, getAdasLdwConfigData) and the raw car model
 * (getCarModelConfigData), as kept by [CarBridge]. Nothing proven (unreadable, LDW byte not 3 to 5, other firmwares):
 * the four modes MG4Dash always offered. A mode is only taken away on proof.
 */
object LaneModes {
    /** What MG4Dash offered before (and still offers without proof). */
    val ALL = intArrayOf(1, 2, 3, 5)
    /** ELK instead of assist: EH32 TT (86, raw 173) and AS32 (112, 113, 115); EH32 SA (raw 131) with the LDW byte at 4. */
    private val ELK_MODELS = setOf(86, 173, 112, 113, 115)

    internal const val PREF_MODEL = "lane_config_model"
    internal const val PREF_LDW = "lane_config_ldw"

    fun forCar(model: Int?, ldw: Int?): IntArray = when {
        model == null || ldw == null || ldw !in 3..5 -> ALL
        model in ELK_MODELS || model == 131 && ldw == 4 -> intArrayOf(1, 2, 5)
        model == 83 -> intArrayOf(1, 2, 3, 4)
        else -> intArrayOf(1, 2, 3)
    }

    @Volatile private var cached: IntArray? = null

    /** The modes offered now: from the configuration kept (this session's or an earlier one's). */
    fun current(): IntArray = cached ?: (CarBridge.lanePrefs()?.let { load(it) } ?: ALL)

    internal fun load(p: SharedPreferences): IntArray =
        forCar(p.getInt(PREF_MODEL, -1).takeIf { it >= 0 }, p.getInt(PREF_LDW, -1).takeIf { it >= 0 }).also { cached = it }

    /** For the tests: as if the car had declared [model] and [ldw]; null both to forget. */
    internal fun setForTest(model: Int?, ldw: Int?) { cached = if (model == null && ldw == null) null else forCar(model, ldw) }

    /** A mode this car does not offer, as the stock app maps it (towing mode exit: 5 with ELK, 3 otherwise). */
    fun equivalent(v: Int, modes: IntArray = current()): Int = when {
        v in modes -> v
        (v == 5 || v == 4) && 3 in modes -> 3
        (v == 3 || v == 4) && 5 in modes -> 5
        else -> v
    }
}
