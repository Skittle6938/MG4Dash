package app.mg4dash.system

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Time shown by MG4Dash: 24 h (default) or 12 h without AM / PM (Appearance setting, #18). */
object Clock {
    private val HOUR_LABEL_REGEX = Regex("^([0-9]{1,2})(h|:00)$")
    private val fmt24 = ThreadLocal.withInitial { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    private val fmt12 = ThreadLocal.withInitial { SimpleDateFormat("h:mm", Locale.getDefault()) }
    private var lastLocale: Locale = Locale.getDefault()

    private fun formatter(clock12: Boolean): SimpleDateFormat {
        val loc = Locale.getDefault()
        if (loc != lastLocale) {
            lastLocale = loc
            fmt24.remove()
            fmt12.remove()
        }
        return (if (clock12) fmt12.get() else fmt24.get())!!
    }

    fun hm(context: Context, date: Date = Date()): String = formatter(Prefs(context).clock12).format(date)

    /** Weather forecast time ("14h" or "14:00") changed to 12 h without AM / PM if the setting asks for it. */
    fun hourLabel(context: Context, label: String): String {
        if (!Prefs(context).clock12) return label
        val m = HOUR_LABEL_REGEX.find(label) ?: return label
        val h = m.groupValues[1].toInt() % 12
        return (if (h == 0) 12 else h).toString() + m.groupValues[2]
    }
}
