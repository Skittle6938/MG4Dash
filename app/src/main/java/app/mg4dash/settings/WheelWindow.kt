package app.mg4dash.settings

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.provider.Settings
import android.widget.LinearLayout
import app.mg4dash.R
import app.mg4dash.car.CarWindows
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.*
import app.mg4dash.ui.*

internal class WheelWindow(private val a: Activity) {
    private val columns = LinearLayout(a)
    private fun s(id: Int) = a.getString(id)

    fun show() {
        paint()
        val test = Rows.actionButton(a, s(R.string.wh_test)) {
            val message = Windows.message(a, s(R.string.wh_press))
            WheelShortcuts.test { side, press -> message.text = s(side.title) + " · " + s(press.title) }
            Windows.show(a, s(R.string.wh_test), message, onDismiss = { WheelShortcuts.test(null) })
        }
        val input = Rows.ghostButton(a, s(R.string.wh_input)) { configureInput() }
        // A "*" MG4Dash could not set: its line appears as soon as that is known
        WheelNative.onStatus = { paint() }
        // MG4Dash's joystick climate actions and redrawn popup (06/12 review): can be turned off, the car's own then
        val content = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        content.addView(columns)
        val group = Rows.group(a)
        val sw = SwitchView(a).apply { on = Prefs(a).wheelClimateLong }
        Rows.add(group, Rows.row(a, s(R.string.wh_climate_long), s(R.string.wh_climate_long_desc), sw) {
            Prefs(a).wheelClimateLong = !Prefs(a).wheelClimateLong; sw.on = Prefs(a).wheelClimateLong
            app.mg4dash.system.HvacPopupOverlay.applyAsync(a)
        })
        content.addView(group, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (16 * a.resources.displayMetrics.density).toInt() })
        Windows.show(a, s(R.string.wh_title), content, widthDp = 1300, sub = s(R.string.pf_all), buttons = listOf(input, test),
            onDismiss = { WheelNative.onStatus = null })
    }

    private fun paint() {
        columns.removeAllViews()
        WheelSide.values().forEach { side ->
            val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            box.addView(Rows.header(a, s(side.title)))
            val group = Rows.group(a)
            WheelPress.values().forEach { press ->
                Rows.add(group, Rows.row(a, s(press.title), WheelShortcuts.label(a, WheelShortcuts.action(a, side, press)), Rows.chevron(a)) {
                    pick(side, press)
                })
            }
            box.addView(group)
            // Climate pop-up or "None" chosen where MG4Dash cannot set the car's "*" (or the car did not read it back)
            val short = WheelShortcuts.action(a, side, WheelPress.SHORT)
            val byHand = when {
                !WheelNative.manual(side) -> null
                short == WheelShortcuts.HVAC_POPUP -> R.string.wh_set_in_car
                short == null -> R.string.wh_set_none_in_car
                else -> null
            }
            if (byHand != null)
                box.addView(android.widget.TextView(a).apply {
                    text = s(byHand)
                    setTextColor(Themes.color(a, R.color.text_sub))
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 20f)
                    val p = (12 * a.resources.displayMetrics.density).toInt(); setPadding(p, p, p, 0)
                })
            columns.addView(box, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (side == WheelSide.RIGHT) leftMargin = (16 * a.resources.displayMetrics.density).toInt()
            })
        }
    }

    private fun pick(side: WheelSide, press: WheelPress) {
        val current = WheelShortcuts.action(a, side, press)
        fun set(target: String?) { WheelShortcuts.set(a, side, press, target); paint() }
        val ids = mutableListOf(R.string.wh_none, R.string.wh_profile, R.string.wh_page, R.string.wh_projection)
        // The car's climate pop-up: short press only, the only one the car acts on (30/11)
        if (WheelShortcuts.popupOffered(press)) ids.add(1, R.string.wh_hvac_popup)
        if (Prefs(a).haConfigured) ids += R.string.sc_ha
        val windows = listOf(WheelShortcuts.OPEN, WheelShortcuts.CLOSE, WheelShortcuts.STOP)
        if (CarWindows.available) ids += windows.mapNotNull(WheelShortcuts::windowLabel)
        // Heated seats and wheel (#162): equipped cars only
        val heat = listOf(WheelShortcuts.SEAT_HEAT_L, WheelShortcuts.SEAT_HEAT_R, WheelShortcuts.WHEEL_HEAT)
        ids += heat.filter { WheelShortcuts.heatOffered(a, it) }.mapNotNull(WheelShortcuts::heatLabel)
        // MG4Zorst's engine sound: with MG4Zorst 0.2.10 or later
        if (app.mg4dash.system.Zorst.offered(a)) ids += R.string.zs_wheel
        Windows.pick(a, s(side.title) + " · " + s(press.title), ids.map(::s)) { i ->
            when (val id = ids[i]) {
                R.string.wh_none -> set(null)
                R.string.wh_hvac_popup -> set(WheelShortcuts.HVAC_POPUP)
                R.string.wh_projection -> set(WheelShortcuts.PROJECTION)
                R.string.zs_wheel -> set(WheelShortcuts.ZORST)
                R.string.wh_profile -> {
                    val profiles = Profiles.list(a)
                    Windows.pick(a, s(R.string.wh_profile), profiles.map { it.name }, selected = profiles.indexOfFirst { current == "profile/" + it.id }) { set("profile/" + profiles[it].id) }
                }
                R.string.wh_page -> {
                    val pages = WheelPage.values()
                    Windows.pick(a, s(R.string.wh_page), pages.map { s(it.title) }, selected = pages.indexOfFirst { current == "page/" + it.name }) { set("page/" + pages[it].name) }
                }
                R.string.sc_ha -> Shortcuts.pickHa(a) { set(it.encode()) }
                else -> set(heat.firstOrNull { WheelShortcuts.heatLabel(it) == id } ?: windows.first { WheelShortcuts.windowLabel(it) == id })
            }
        }
    }

    private fun configureInput() {
        if (!WheelKeyFilter.connected) {
            Windows.confirm(a, s(R.string.wh_input), s(R.string.wh_service_desc), s(R.string.dock_settings), danger = false) {
                try { a.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                catch (_: android.content.ActivityNotFoundException) { Toasts.show(a, R.string.dv_unavailable) }
            }
            return
        }
        val sides = WheelSide.values()
        Windows.pick(a, s(R.string.wh_input), sides.map { s(it.title) }) { i ->
            val side = sides[i]
            var dialog: Dialog? = null
            WheelKeyFilter.learn(side) { dialog?.dismiss() }
            dialog = Windows.show(a, s(side.title), Windows.message(a, a.getString(R.string.wh_learn, s(side.title))),
                onDismiss = { WheelKeyFilter.learn(null, null) })
        }
    }
}
