package app.mg4dash.settings

import android.app.AlertDialog
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.climate.BleThermometer
import app.mg4dash.climate.CabinTemp
import app.mg4dash.climate.Ismart
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Ask
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Toasts
import app.mg4dash.ui.Windows
import app.mg4dash.ui.windowTextSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray

/**
 * Where the inside temperature comes from (Settings > Car, idea from #251): the source, off by default, what it gives
 * now, and what it needs. Everything about it is set here, nowhere else.
 */
class CabinTempWindow(private val a: AppCompatActivity) {
    private val prefs = Prefs(a)
    private fun s(id: Int) = a.getString(id)
    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }

    private val source = Rows.value(a, "")
    private val now = TextView(a).apply { setTextColor(Themes.color(a, R.color.text_value)); windowTextSize(Rows.WINDOW_TITLE_SP) }
    private val state = Windows.message(a, "").apply { setPadding(0, 0, 0, dp(16)) }
    private val top = Rows.group(a)
    private val reading = LinearLayout(a).let { control ->
        control.gravity = Gravity.CENTER_VERTICAL
        control.addView(now)
        control.addView(Rows.actionButton(a, s(R.string.st_ha_test)) { CabinTemp.refresh() }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(24) })
        Rows.row(a, s(R.string.cabin_now), null, control, null)
    }
    /** What the source needs: written again when something changes. */
    private val needs = column()
    private var carUnknown = false
    private var window: AlertDialog? = null

    fun show(closed: () -> Unit = {}) {
        val help = Rows.Help(a, s(R.string.cabin_title), s(R.string.cabin_desc))
        val box = column()
        box.addView(help.caption(bottomDp = 8), LinearLayout.LayoutParams(-1, -2))
        val all = CabinTemp.Source.values()
        Rows.add(top, Rows.row(a, s(R.string.tsoc_col_source), null, source) {
            Windows.pick(a, s(R.string.tsoc_col_source), all.map { name(a, it) }, selected = all.indexOf(CabinTemp.source(a))) { i -> prefs.cabinTempSource = all[i].id; changed() }
        })
        Rows.add(top, reading)
        top.addView(state, LinearLayout.LayoutParams(-1, -2))
        box.addView(top)
        box.addView(needs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        paint()
        val live = a.lifecycleScope.launch { a.repeatOnLifecycle(Lifecycle.State.STARTED) { follow() } }
        window = Windows.show(a, s(R.string.cabin_title), box, R.drawable.ic_cabin_temp, widthDp = 1100, help = help) { live.cancel(); closed() }
    }

    /** The reading as it comes: following it is also what makes it read, this window being a screen that shows it. */
    private suspend fun follow() = coroutineScope {
        launch { CabinTemp.follow(a) { now.text = it.orEmpty() } }
        val tick = flow { while (true) { emit(Unit); delay(AGE_EVERY_MS) } }
        combine(CabinTemp.state, tick) { last, _ -> last }.collect { last ->
            state.text = said(last)
            // The first car of the account, found by the first reading
            if (carUnknown && last.reading != null) paint()
        }
    }

    /** How old the reading is and why there is no newer one. */
    private fun said(last: CabinTemp.State): String {
        if (last.busy) return s(R.string.cabin_reading)
        val age = last.reading?.let { r ->
            val min = (r.ageMs / 60_000).toInt()
            if (min == 0) s(R.string.cc_now) else a.getString(R.string.cc_ago, a.getString(R.string.cc_min, min))
        }
        return listOfNotNull(age, trouble(last.trouble)).joinToString("\n")
    }

    private fun trouble(t: CabinTemp.Trouble): String? = when (t) {
        CabinTemp.Trouble.NONE -> null
        CabinTemp.Trouble.NOT_SET -> R.string.sm_ha_none
        CabinTemp.Trouble.OFFLINE -> if (CabinTemp.source(a) == CabinTemp.Source.HA) R.string.ha_error else R.string.cabin_offline
        CabinTemp.Trouble.NO_WIFI -> R.string.ha_no_wifi
        CabinTemp.Trouble.NO_VALUE -> R.string.cabin_no_value
        CabinTemp.Trouble.REFUSED -> R.string.cabin_refused
        CabinTemp.Trouble.TAKEN -> R.string.cabin_taken
        CabinTemp.Trouble.NO_BLUETOOTH -> R.string.cabin_bt_off
        CabinTemp.Trouble.SILENT -> R.string.cabin_silent
    }?.let { s(it) }

    private fun changed() { CabinTemp.changed(); paint() }

    private fun paint() {
        val chosen = CabinTemp.source(a)
        source.text = "${name(a, chosen)}  ▾"
        val on = chosen != CabinTemp.Source.OFF
        reading.visibility = if (on) View.VISIBLE else View.GONE
        state.visibility = reading.visibility
        Rows.tidyDividers(top)
        carUnknown = false
        needs.removeAllViews()
        val group = Rows.group(a)
        when (chosen) {
            CabinTemp.Source.OFF -> return
            CabinTemp.Source.ISMART -> ismart(group)
            CabinTemp.Source.HA -> homeAssistant(group)
            CabinTemp.Source.BLE -> Rows.add(group, Rows.rowWithHelp(a, name(a, chosen), s(R.string.cabin_ble_desc), Rows.value(a, prefs.cabinBleName ?: NONE)) { chooseThermometer() })
        }
        needs.addView(group, 0)
    }

    private fun homeAssistant(group: LinearLayout) {
        Rows.add(group, Rows.row(a, HA, null, Rows.value(a, if (prefs.haConfigured) prefs.haUrl else s(R.string.sm_ha_none))) { HaWindow.show(a) { changed() } })
        if (prefs.haConfigured) Rows.add(group, Rows.row(a, s(R.string.cabin_sensor), null, Rows.value(a, prefs.cabinHaName ?: NONE)) { chooseSensor() })
    }

    private fun ismart(group: LinearLayout) {
        val account = Ismart.account(a)
        val regions = Ismart.Region.values()
        Rows.add(group, Rows.row(a, s(R.string.cabin_region), null, Rows.value(a, account.region.label(a))) {
            Windows.pick(a, s(R.string.cabin_region), regions.map { it.label(a) }, selected = regions.indexOf(account.region)) { kept(Ismart.edit(a, region = regions[it])) }
        })
        Rows.add(group, Rows.rowWithHelp(a, s(R.string.cabin_account), s(R.string.cabin_account_desc), Rows.value(a, account.user.ifEmpty { NONE })) {
            Ask.show(a, s(R.string.cabin_account), account.user, secret = false, address = true) { typed ->
                if (Ismart.valid(typed)) kept(Ismart.edit(a, user = typed)) else if (typed.isNotBlank()) Toasts.show(a, R.string.cabin_phone_code, long = true)
            }
        })
        Rows.add(group, Rows.rowWithHelp(a, s(R.string.cabin_password), s(R.string.cabin_password_desc),
            Rows.value(a, s(if (account.password.isEmpty()) R.string.ha_token_off else R.string.ha_token_on))) {
            Ask.show(a, s(R.string.cabin_password), "", secret = true) { if (it.isNotEmpty()) kept(Ismart.edit(a, password = it)) }
        })
        if (account.ready) {
            carUnknown = account.vin.isEmpty()
            Rows.add(group, Rows.row(a, s(R.string.wc_car), null, Rows.value(a, account.car.ifEmpty { account.vin.takeLast(VIN_END) }.ifEmpty { NONE })) { chooseCar(account.vin) })
            Rows.add(group, Rows.row(a, s(R.string.cabin_forget), null, null) {
                Windows.confirm(a, s(R.string.cabin_forget), s(R.string.cabin_forget_ask), s(R.string.ch_erase)) { Ismart.forget(a); changed() }
            })
        }
        needs.addView(Windows.message(a, s(R.string.cabin_ismart_desc)), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
    }

    /** The account typed was kept, or this screen cannot encrypt it. */
    private fun kept(done: Boolean) {
        if (!done) Toasts.show(a, R.string.cabin_not_kept, long = true)
        changed()
    }

    private fun chooseCar(current: String) = fetch({ Ismart.cars(a) }) { cars ->
        if (cars.isEmpty()) Toasts.show(a, R.string.cabin_no_value, long = true)
        else Windows.pick(a, s(R.string.wc_car), cars.map { "${it.name}  ·  ${it.vin.takeLast(VIN_END)}" }, selected = cars.indexOfFirst { it.vin == current }) { kept(Ismart.choose(a, cars[it])) }
    }

    private fun chooseSensor() = fetch({ CabinTemp.sensors(JSONArray(Shortcuts.request(prefs, "GET", "/api/states", null))) }) { found ->
        if (found.isEmpty()) Toasts.show(a, R.string.cabin_no_sensor, long = true)
        else Shortcuts.searchList(a, s(R.string.cabin_sensor), found.map { "${it.name}  ·  ${it.value}" }, also = found.map { it.id }) { i ->
            prefs.cabinHaEntity = found[i].id; prefs.cabinHaName = found[i].name
            changed()
        }
    }

    /** Asks the network for a list, saying so meanwhile, and says why when it gives none. */
    private fun <T> fetch(ask: suspend () -> List<T>, then: (List<T>) -> Unit) {
        Toasts.show(a, R.string.cabin_reading)
        a.lifecycleScope.launch {
            val list = try { withContext(Dispatchers.IO) { ask() } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                trouble(CabinTemp.why(e))?.let { Toasts.show(a, it, long = true) }
                return@launch
            }
            if (window?.isShowing == true) then(list)
        }
    }

    /** The thermometers around, each on its row as soon as it is heard, its temperature following. */
    private fun chooseThermometer() {
        val group = Rows.group(a)
        val rows = HashMap<String, View>()
        lateinit var list: AlertDialog
        val stop = BleThermometer.scan(null, fast = true) { heard ->
            val row = rows.getOrPut(heard.address) {
                Rows.row(a, name(a, CabinTemp.Source.BLE), heard.address, TextView(a).apply { setTextColor(Themes.color(a, R.color.text_value)); windowTextSize(Rows.VALUE_SP) }) {
                    prefs.cabinBleMac = heard.address
                    prefs.cabinBleName = title(rows.getValue(heard.address)).text.toString().takeIf { it != name(a, CabinTemp.Source.BLE) } ?: heard.address
                    list.dismiss()
                    changed()
                }.also { Rows.add(group, it) }
            }
            ((row as ViewGroup).getChildAt(1) as TextView).text = "%.1f°".format(heard.tempC)
            if (heard.name.isNotEmpty()) title(row).text = heard.name
        }
        if (stop == null) { Toasts.show(a, R.string.cabin_bt_off, long = true); return }
        val box = column()
        box.addView(Windows.message(a, s(R.string.cabin_ble_listening)), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        box.addView(group)
        list = Windows.show(a, name(a, CabinTemp.Source.BLE), box, widthDp = 820) { stop() }
    }

    private fun title(row: View): TextView = generateSequence(row) { (it as? ViewGroup)?.getChildAt(0) }.filterIsInstance<TextView>().first()

    companion object {
        private const val HA = "Home Assistant"
        private const val NONE = "—"
        /** The end of a car's number: enough to tell two cars apart. */
        private const val VIN_END = 6
        private const val AGE_EVERY_MS = 10_000L

        fun name(c: Context, s: CabinTemp.Source): String = when (s) {
            CabinTemp.Source.OFF -> c.getString(R.string.sc_inactive)
            CabinTemp.Source.ISMART -> "MG iSMART"
            CabinTemp.Source.HA -> HA
            CabinTemp.Source.BLE -> c.getString(R.string.cabin_src_ble)
        }
    }
}
