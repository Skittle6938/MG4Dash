package app.mg4dash.radio.model

/**
 * Station models shared across the native MG4Dash radio engine, store, UI, and bridges.
 * Band constants match SAIC / MG4Radio: AM = 0, FM = 1, DAB = 4.
 */
object RadioBands {
    const val AM = 0
    const val FM = 1
    const val DAB = 4

    const val FM_MIN_KHZ = 87500
    const val FM_MAX_KHZ = 108000
    const val FM_STEP_KHZ = 100

    const val AM_MIN_KHZ = 522
    const val AM_MAX_KHZ = 1620
    const val AM_STEP_KHZ = 9
}

/** Analog FM or AM station. */
data class RadioStation(
    val channelNumber: Int,
    val subChannel: Int = 0,
    val band: Int = RadioBands.FM,
    val programService: String = "",
    val radioText: String = "",
    val songArtist: String = "",
    val songTitle: String = "",
    val piCode: Int = 0,
) {
    val key: Long get() = channelNumber.toLong()
}

/** DAB+ service entry. */
data class DabStation(
    val pty: Int = 0,
    val serviceName: String = "",
    val serviceId: Long = 0L,
    val ensembleName: String = "",
    val ensembleId: Int = 0,
    val frequencyIndex: Int = 0,
    val type: Int = 0,
    val frequencyChannel: Int = 0,
) {
    /** Unique key for the exact service/ensemble/frequency tuple. */
    val codeKey: String
        get() = "${java.lang.Long.toHexString(serviceId)}/${Integer.toHexString(ensembleId)}/$frequencyIndex"

    val frequencyKhz: Int get() = dabFrequencyKhz(frequencyIndex, frequencyChannel)
}

/** Standard Band III DAB+ frequency lookup (kHz) from SAIC frequency index or stored channel. */
fun dabFrequencyKhz(frequencyIndex: Int, frequencyChannel: Int): Int {
    if (frequencyChannel in 174000..240000) return frequencyChannel
    val table = DAB_FREQ_KHZ
    if (frequencyIndex in table.indices) return table[frequencyIndex]
    return 0
}

/** Band III DAB+ channel name (e.g. "11C") from frequency kHz. */
fun dabChannelLabel(khz: Int): String {
    if (khz <= 0) return ""
    return DAB_CHANNELS[khz] ?: ""
}

private val DAB_FREQ_KHZ = intArrayOf(
    174928, 176640, 178352, 180064,
    181936, 183648, 185360, 187072,
    188928, 190640, 192352, 194064,
    195936, 197648, 199360, 201072,
    202928, 204640, 206352, 208064,
    209936, 210096, 211648, 213360,
    215072, 216928, 218640, 220352,
    222064, 223936, 225648, 227360,
    229072, 230784, 232496, 234208,
    235776, 237488, 239200,
)

private val DAB_CHANNELS = mapOf(
    174928 to "5A", 176640 to "5B", 178352 to "5C", 180064 to "5D",
    181936 to "6A", 183648 to "6B", 185360 to "6C", 187072 to "6D",
    188928 to "7A", 190640 to "7B", 192352 to "7C", 194064 to "7D",
    195936 to "8A", 197648 to "8B", 199360 to "8C", 201072 to "8D",
    202928 to "9A", 204640 to "9B", 206352 to "9C", 208064 to "9D",
    209936 to "10A", 210096 to "10N", 211648 to "10B", 213360 to "10C", 215072 to "10D",
    216928 to "11A", 218640 to "11B", 220352 to "11C", 222064 to "11D",
    223936 to "12A", 225648 to "12B", 227360 to "12C", 229072 to "12D",
    230784 to "13A", 232496 to "13B", 234208 to "13C", 235776 to "13D", 237488 to "13E", 239200 to "13F",
)

/** FM RDS bit flags matching RadioStationManager.setRdsConfig(int). */
object RdsFlags {
    const val REGION = 0x01
    const val DISTANT = 0x02
    const val AF = 0x04
    const val TA = 0x08
    const val SERVICE_FOLLOW = 0x10
    const val DEFAULT = AF or SERVICE_FOLLOW
}

/** DAB+ announcement bit flags matching DabRadioStationManager.setDabAnnouncement(int). */
object DabAnnouncementFlags {
    const val ALARM = 0x001
    const val ROAD_TRAFFIC = 0x002
    const val WARNING = 0x004
    const val PROGRAMME_INFO = 0x008
    const val SPECIAL_EVENT = 0x010
    const val EVENT = 0x020
    const val TRANSPORT = 0x040
    const val FINANCIAL = 0x080
    const val SPORT = 0x100
    const val WEATHER = 0x200
    const val NEWS = 0x400
    const val DEFAULT = ALARM or ROAD_TRAFFIC or WARNING
}
