package app.mg4dash.system

import android.content.Context
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager

/**
 * Phone numbers as they are written in the car's country ("06 12 34 56 78", "+33 6 12 34 56 78"). Android's phone book
 * sync writes every number the American way ("061-234-5678"): its separators are never kept. For display only, the number
 * dialled stays the one received.
 */
object PhoneNumbers {
    private val known = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** [number] as shown; anything that is not a plain number (letters, pauses, codes) stays as it is. */
    fun show(c: Context, number: String): String = show(number, country(c))

    /** A caller's or contact's [name], formatted too when it is only its number. */
    fun name(c: Context, name: String): String = if (name.count { it.isDigit() } >= 4) show(c, name) else name

    internal fun show(number: String, country: String): String {
        if (number.isBlank() || number.any { it.isLetter() || it in "*#,;@" }) return number
        return known.getOrPut("$country $number") {
            val plain = PhoneNumberUtils.stripSeparators(number)
            if (plain.isEmpty()) number
            // A number that is not valid in this country comes back as given, without the American dashes
            else try { PhoneNumberUtils.formatNumber(plain, country) } catch (_: Exception) { null } ?: plain
        }
    }

    /** The car's country: its own language setting's, not MG4Dash's. American English is also the "no country" choice. */
    internal fun country(c: Context): String {
        val car = AppLanguage.car().country.uppercase()
        if (car.length == 2 && car != "US") return car
        val phone = c.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val network = listOf(phone?.networkCountryIso, phone?.simCountryIso).firstOrNull { it?.length == 2 }?.uppercase()
        return network ?: car.ifEmpty { "FR" }
    }
}
