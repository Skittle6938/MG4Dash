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

    /** A caller's or contact's [name], formatted too when it is only its [number] (a date or a code is left alone). */
    fun name(c: Context, name: String, number: String): String = if (isNumber(name, number)) show(c, number) else name

    internal fun isNumber(name: String, number: String): Boolean =
        name.none { it.isLetter() } && name.any { it.isDigit() } && name.filter { it.isDigit() } == number.filter { it.isDigit() }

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
        val car = AppLanguage.car().country
        if (car.length == 2 && car.uppercase() != "US") return car.uppercase()
        val phone = c.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        return pick(car, listOf(phone?.networkCountryIso, phone?.simCountryIso))
    }

    internal fun pick(car: String, networks: List<String?>): String = when {
        car.length == 2 && car.uppercase() != "US" -> car.uppercase()
        else -> networks.firstOrNull { it?.length == 2 }?.uppercase() ?: car.uppercase().ifEmpty { "FR" }
    }
}
