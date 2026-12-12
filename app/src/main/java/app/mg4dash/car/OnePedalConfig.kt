package app.mg4dash.car

/**
 * Whether this car offers one-pedal driving (#213): the stock settings app shows its row only when byte 0 of
 * 0x2170426c (CarAdapter fetchOnePedalConfigData, ONE_PEDAL_CONFIG_DATA_H17A = 0, H17X = 1) is 0. Kept once made sure
 * of; unread or any other value: offered, as before.
 */
object OnePedalConfig {
    const val ID = 0x2170426c
    internal const val PREF = "one_pedal_config"

    @Volatile private var cached: Int? = null
    @Volatile private var loaded = false

    /** The byte kept (0 or 1), or null. */
    fun value(): Int? {
        if (loaded) return cached
        val p = CarBridge.lanePrefs() ?: return null
        return p.getInt(PREF, -1).takeIf { it in 0..1 }.also { cached = it; loaded = true }
    }

    fun offered(): Boolean = value() != 1

    /** The byte as read now: 0 or 1, else null. */
    internal fun fromBytes(b: ByteArray?): Int? = b?.firstOrNull()?.toInt()?.takeIf { it in 0..1 }

    internal fun kept(v: Int) { cached = v; loaded = true }

    /** For the tests: as if the car had declared [v]; null to forget. */
    internal fun setForTest(v: Int?) { cached = v; loaded = v != null }
}
