package app.mg4dash.settings

import android.app.Activity
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.system.Profiles
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Themes

/**
 * Profile picker and creation dialog.
 */
object ProfileWindow {
    /** The banner's button, its name following the current profile. */
    fun button(activity: Activity, viewContext: Context = activity, onSwitched: () -> Unit): TextView = TextView(viewContext).apply {
        val d = activity.resources.displayMetrics.density
        text = bannerText(activity)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.BUTTON_SP); gravity = Gravity.CENTER; maxLines = 2
        maxWidth = (440 * d).toInt(); minimumHeight = (Rows.CONTROL_DP * d).toInt()
        ellipsize = android.text.TextUtils.TruncateAt.END
        setTextColor(androidx.core.content.ContextCompat.getColorStateList(activity, R.color.chip_text))
        setBackgroundResource(R.drawable.bg_chip); setPadding((20 * d).toInt(), (4 * d).toInt(), (20 * d).toInt(), (4 * d).toInt())
        setOnClickListener { menu(activity, it, onSwitched) }
    }

    private fun bannerText(activity: Activity): String {
        val active = Profiles.current(activity)
        val owner = Profiles.dashboardOwner(activity)
        val name = activity.getString(R.string.pf_menu, active.name) + "  ▾"
        if (owner.id == active.id) return name
        return "$name\n" + activity.getString(R.string.pf_owner, owner.name)
    }

    /** Quick switch; the manager selects a draft independently from the active driver. */
    fun menu(activity: Activity, anchor: View, onSwitched: () -> Unit) {
        val list = Profiles.list(activity)
        val labels = list.map { it.name } + activity.getString(R.string.pf_manage)
        app.mg4dash.ui.SourceMenu.choose(activity, anchor, labels, list.indexOf(Profiles.current(activity))) { i ->
            if (i == list.size) ProfileManager(activity, onSwitched).show {
                if (anchor is TextView) anchor.text = bannerText(activity)
            }
            else Profiles.switchTo(activity, list[i].id, "Settings") {
                if (!activity.isFinishing && !activity.isDestroyed) onSwitched()
            }
        }
    }

    /** Phones paired with the head unit: (address, name). */
    // System app: the runtime permissions are granted at install (privileged, platform-signed)
    @android.annotation.SuppressLint("MissingPermission")
    internal fun pairedPhones(): List<Pair<String, String>> = try {
        android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.bondedDevices?.map { it.address to (it.name ?: it.address) }?.sortedBy { it.second } ?: emptyList()
    } catch (_: Throwable) { emptyList() }

    /** Create a profile without activating it. */
    fun create(activity: Activity, duplicate: Profiles.Profile? = null,
             onSaved: (Profiles.Profile) -> Unit) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun label(res: Int) = Rows.header(activity, activity.getString(res)).apply { setPadding(0, dp(16), 0, dp(8)) }
        fun chip(text: String, onClick: () -> Unit) = TextView(activity).apply {
            this.text = text; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.BUTTON_SP)
            setTextColor(androidx.core.content.ContextCompat.getColorStateList(activity, R.color.chip_text))
            setBackgroundResource(R.drawable.bg_chip); setPadding(dp(18), dp(8), dp(18), dp(8)); minHeight = dp(Rows.CONTROL_DP); setOnClickListener { onClick() }
        }
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(28), dp(4), dp(28), 0) }
        box.addView(label(R.string.pf_name))
        val name = EditText(activity).apply {
            setSingleLine(); setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.VALUE_SP)
            filters = arrayOf(android.text.InputFilter.LengthFilter(Profiles.NAME_MAX))
            setTextColor(Themes.color(activity, R.color.text_value))
        }
        box.addView(name, LinearLayout.LayoutParams(-1, dp(Rows.CONTROL_DP)))
        var fromCurrent = true
        if (duplicate == null) {
            box.addView(label(R.string.pf_start))
            val row = LinearLayout(activity)
            lateinit var a: TextView; lateinit var b: TextView
            fun paint() { a.isSelected = fromCurrent; b.isSelected = !fromCurrent }
            a = chip(activity.getString(R.string.pf_from_current)) { fromCurrent = true; paint() }
            b = chip(activity.getString(R.string.pf_from_defaults)) { fromCurrent = false; paint() }
            row.addView(a, LinearLayout.LayoutParams(0, -1, 1f)); row.addView(b, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(10) })
            paint(); box.addView(row)
        }
        val error = TextView(activity).apply { setTextSize(TypedValue.COMPLEX_UNIT_SP, Rows.SUB_SP); setTextColor(Themes.color(activity, R.color.accent_heat)); setPadding(0, dp(8), 0, 0) }
        box.addView(error)
        lateinit var dialog: android.app.AlertDialog
        fun save() {
            val n = name.text.toString()
            val (saved, refused) = if (duplicate == null) Profiles.create(activity, n, fromCurrent)
                else Profiles.duplicate(activity, duplicate.id, n)
            if (refused != null) { error.text = activity.getString(refusalText(refused)); return }
            if (saved != null) {
                dialog.dismiss()
                onSaved(saved)
            }
        }
        box.setPadding(0, 0, 0, 0)
        val holder = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; addView(android.widget.ScrollView(activity).apply { addView(box) }, LinearLayout.LayoutParams(-1, -2)) }
        dialog = app.mg4dash.ui.Windows.show(activity, activity.getString(if (duplicate != null) R.string.pf_duplicate else R.string.pf_new), holder, widthDp = 900,
            buttons = listOf(app.mg4dash.ui.Rows.actionButton(activity, activity.getString(R.string.pf_save)) { save() }))
        app.mg4dash.ui.CarKeyboard.attachInDialog(name, dialog, box, onDone = { save() })
    }

    fun refusalText(r: Profiles.Refusal): Int = when (r) {
        Profiles.Refusal.EMPTY -> R.string.pf_refused_empty
        Profiles.Refusal.TOO_LONG -> R.string.pf_refused_long
        Profiles.Refusal.TAKEN -> R.string.pf_refused_taken
        Profiles.Refusal.FULL -> R.string.pf_refused_full
        Profiles.Refusal.LAST -> R.string.pf_refused_last
    }
}
