package app.mg4dash.settings

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.format.DateFormat
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.system.DataUsage
import app.mg4dash.system.Log
import app.mg4dash.ui.Rows
import app.mg4dash.ui.windowTextSize
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

// ── Settings backup on the USB stick (#129) ──
internal fun SettingsActivity.backup(tab: SettingsActivity.Tab) {
    val bk = panel(tab.right, getString(R.string.bk_title))
    explain(bk, R.string.bk_title, getString(R.string.bk_desc))
    val bkStatus = text(bk, "", R.color.text_value).apply { visibility = View.GONE }
    fun bkSay(s: String) { bkStatus.text = s; bkStatus.visibility = View.VISIBLE }
    val bkSave = button(getString(R.string.bk_save)) {}.apply { isEnabled = false; setTextColor(color(R.color.text_disabled)) }
    val bkRestore = button(getString(R.string.bk_restore)) {}.apply { isEnabled = false; setTextColor(color(R.color.text_disabled)) }
    row(bk, bkSave, bkRestore)
    toggle(bk, R.string.bk_history, R.string.bk_history_desc, { prefs.raw.getBoolean("backup_history", true) }) { prefs.raw.edit().putBoolean("backup_history", it).apply() }
    tab.advancedLast(bk)
    toggle(bk, R.string.bk_token, R.string.bk_token_desc, { prefs.raw.getBoolean("backup_token", false) }) { prefs.raw.edit().putBoolean("backup_token", it).apply() }
    tab.advancedLast(bk)
    // The status line under the options
    (bkStatus.parent as LinearLayout).removeView(bkStatus); bk.addView(bkStatus)
    fun applyBk(stick: Boolean) {
        listOf(bkSave, bkRestore).forEach { it.isEnabled = stick; it.setTextColor(color(if (stick) R.color.text_value else R.color.text_disabled)) }
        if (!stick && bkStatus.visibility != View.VISIBLE) bkSay(getString(R.string.bk_no_usb))
        else if (stick && bkStatus.text == getString(R.string.bk_no_usb)) bkStatus.visibility = View.GONE
    }
    fun paintBk() {
        if (BuildConfig.MOCK) {
            applyBk(app.mg4dash.system.UsbExport.stick(this) != null)
            return
        }
        val appCtx = applicationContext
        lifecycleScope.launch {
            val stick = withContext(Dispatchers.IO) { app.mg4dash.system.UsbExport.stick(appCtx) != null }
            if (!isFinishing && !isDestroyed) applyBk(stick)
        }
    }
    paintBk()
    bk.viewTreeObserver.addOnWindowFocusChangeListener { if (it) paintBk() }
    bkSave.setOnClickListener {
        val o = app.mg4dash.system.SettingsBackup.Options(prefs.raw.getBoolean("backup_history", true), prefs.raw.getBoolean("backup_token", false))
        bkSave.isEnabled = false
        Thread {
            val w = try { app.mg4dash.system.SettingsBackup.save(this, o, BuildConfig.VERSION_NAME) } catch (e: Exception) { Log.w("Backup", "save: ${e.message}"); null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                bkSave.isEnabled = true
                when {
                    w == null -> { bkSay(getString(R.string.bk_failed)); paintBk() }
                    w.internal -> bkSay(getString(R.string.usb_saved_internal, w.path))
                    else -> bkSay(getString(R.string.bk_saved, w.path))
                }
            }
        }.start()
    }
    bkRestore.setOnClickListener {
        val found = app.mg4dash.system.SettingsBackup.find(this)
        if (found.isEmpty()) { bkSay(getString(R.string.bk_none)); return@setOnClickListener }
        val df = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.LONG, java.text.DateFormat.SHORT)
        val items = found.map { f ->
            listOf(df.format(Date(f.created)), f.version.ifEmpty { "?" },
                (if (f.profiles == 1) getString(R.string.bk_profile_one) else getString(R.string.bk_profiles, f.profiles)),
                getString(if (f.history) R.string.bk_with_history else R.string.bk_settings_only),
                Formatter.formatShortFileSize(this, f.file.length())).joinToString("  ·  ")
        }.toTypedArray()
        app.mg4dash.ui.Windows.pick(this, getString(R.string.bk_list_title), items.toList()) { chosen ->
            val f = found[chosen]
            val msg = getString(R.string.bk_confirm, df.format(Date(f.created))) +
                (if (!f.haToken) "\n\n" + getString(R.string.bk_confirm_token) else "")
            app.mg4dash.ui.Windows.confirm(this, getString(R.string.bk_confirm_title), msg, getString(R.string.bk_confirm_ok), danger = false) {
                val ok = try { app.mg4dash.system.SettingsBackup.restore(this, JSONObject(f.file.readText())) } catch (e: Exception) { Log.w("Backup", "restore: ${e.message}"); false }
                if (ok) app.mg4dash.system.SettingsBackup.restart(this) else bkSay(getString(R.string.bk_unreadable))
            }
        }
    }
}

/** The car's 4G data: the months, the days, the alert, the reset (24/11, once a tab). */
internal fun SettingsActivity.dataWindow() {
    val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    cols.addView(l, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
    cols.addView(r, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
    val live = dataTab(l, r)
    activeDataDialog?.dismiss()
    var dlg: AlertDialog? = null
    dlg = app.mg4dash.ui.Windows.show(this, getString(R.string.du_tab), cols, widthDp = 1760, onDismiss = {
        DataUsage.unlisten(live)
        if (dataListener === live) dataListener = null
        if (activeDataDialog === dlg) activeDataDialog = null
        if (!isFinishing && !isDestroyed) refreshSummaries()
    })
    activeDataDialog = dlg
}

/** The windows: the close when leaving the car, and the travel time of those without a sensor (28/11, once a tab). */
internal fun SettingsActivity.windowsWindow() {
    lateinit var d: AlertDialog
    val cols = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val l = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    // A calibration changes the buttons and the times: the window built again
    windowsTab(l, r) { if (!isFinishing) { d.dismiss(); windowsWindow() } }
    val two = r.childCount > 0
    cols.addView(l, LinearLayout.LayoutParams(0, -2, if (two) 0.84f else 1f).apply { if (two) rightMargin = dp(8) })
    if (two) cols.addView(r, LinearLayout.LayoutParams(0, -2, 1.16f).apply { leftMargin = dp(8) })
    d = app.mg4dash.ui.Windows.show(this, getString(R.string.st_tab_windows), cols, widthDp = if (two) 1760 else 1000, onDismiss = { refreshSummaries() })
}

/** The startup sound's file, its test and its volume. */
internal fun SettingsActivity.soundWindow() {
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    soundSetting(box)
    app.mg4dash.ui.Windows.show(this, getString(R.string.st_sound_boot_trigger), box, R.drawable.ic_music, onDismiss = {
        app.mg4dash.sound.SoundTrigger.stop(this); refreshSummaries()
    })
}

// ── Windows (28/11): the automatic close when leaving the car (WinClose's logic) and the windows' travel time ──
internal fun SettingsActivity.windowsTab(left: LinearLayout, right: LinearLayout, rebuild: () -> Unit) {
    val W = app.mg4dash.car.WindowAutoClose
    val T = app.mg4dash.car.WindowAutoCloseTrigger
    fun s() = W.settings(this)
    fun set(f: (app.mg4dash.car.WindowAutoClose.Settings) -> app.mg4dash.car.WindowAutoClose.Settings) = W.save(this, f(s()))
    fun stepper(label: String, desc: String?, min: Int, max: Int, step: Int, unit: String, get: () -> Int, put: (Int) -> Unit) {
        val st = app.mg4dash.ui.Stepper(this, min, max, step = { _, _ -> step }, label = { "$it $unit" }, typedTitle = label,
            viewContext = pageContext, get = get, set = put)
        // Lined up with the steppers followed by a switch (84 dp and its 20 dp gap)
        st.view.setPadding(0, 0, dp(Rows.SWITCH_WIDTH_DP + 20), 0)
        app.mg4dash.ui.Rows.add(currentPanel!!, app.mg4dash.ui.Rows.row(pageContext, label, desc, st.view, null))
    }
    val auto = panel(left, getString(R.string.wc_panel_auto)); currentPanel = auto
    toggle(auto, R.string.wc_enable, R.string.wc_enable_desc, { s().enabled }) { v -> set { it.copy(enabled = v) } }
    explain(auto, R.string.wc_panel_auto, getString(R.string.wc_arm))
    // Each switch with its value on one line (30/11: denser and clearer); the value dimmed while it is off
    fun switchedStepper(labelRes: Int, descRes: Int?, on: () -> Boolean, setOn: (Boolean) -> Unit, st: app.mg4dash.ui.Stepper) {
        val sw = app.mg4dash.ui.SwitchView(this).apply { this.on = on() }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        controls.addView(st.view)
        controls.addView(sw, LinearLayout.LayoutParams(sw.layoutParams).apply { leftMargin = dp(20) })
        fun dim() { st.view.alpha = if (on()) 1f else 0.4f }
        dim()
        Rows.add(auto, Rows.rowWithHelp(this, getString(labelRes), descRes?.let { getString(it) }, controls, pageContext) {
            setOn(!on()); sw.on = on(); dim()
        })
    }
    fun stepperOf(title: String, min: Int, max: Int, step: Int, unit: String?, get: () -> Int, put: (Int) -> Unit) =
        app.mg4dash.ui.Stepper(this, min, max, step = { _, _ -> step }, label = { if (unit == null) getString(R.string.cc_min, it) else "$it $unit" }, typedTitle = title, viewContext = pageContext, get = get, set = put)
    switchedStepper(R.string.wc_speed, null, { s().speedOn }, { v -> set { it.copy(speedOn = v) } },
        stepperOf(getString(R.string.wc_speed), T.SPEED_MIN_KMH, T.SPEED_MAX_KMH, 5, "km/h", { s().speedKmh }) { v -> set { it.copy(speedKmh = v) } })
    switchedStepper(R.string.wc_time, null, { s().timeOn }, { v -> set { it.copy(timeOn = v) } },
        stepperOf(getString(R.string.wc_time), T.TIME_MIN_MIN, T.TIME_MAX_MIN, 1, null, { s().timeMin }) { v -> set { it.copy(timeMin = v) } })
    toggle(auto, R.string.wc_both, R.string.wc_both_desc, { s().both }) { v -> set { it.copy(both = v) } }
    stepper(getString(R.string.wc_delay), null, T.DELAY_MIN_S, T.DELAY_MAX_S, 1, "s", { s().delayS }) { v -> set { it.copy(delayS = v) } }
    // The beep and its volume, heard at each change (28/11)
    switchedStepper(R.string.wc_beep, R.string.wc_beep_desc, { s().beep }, { v -> set { it.copy(beep = v) } },
        stepperOf(getString(R.string.wc_beep_volume), W.VOLUME_MIN, W.VOLUME_MAX, W.VOLUME_STEP, "%", { s().beepVolume }) { v ->
            set { it.copy(beepVolume = v) }; W.beep(v)
        })
    val lastText = W.last(this)?.let { (r, at) ->
        val time = DateFormat.getTimeFormat(this).format(Date(at))
        val day = DateFormat.getMediumDateFormat(this).format(Date(at))
        getString(when (r) {
            app.mg4dash.car.WindowAutoClose.Result.DONE -> R.string.wc_last_done
            app.mg4dash.car.WindowAutoClose.Result.PARTIAL -> R.string.wc_last_partial
            app.mg4dash.car.WindowAutoClose.Result.CANCELLED -> R.string.wc_last_cancelled
        }, "$day $time")
    } ?: getString(R.string.wc_last_none)
    app.mg4dash.ui.Rows.add(auto, app.mg4dash.ui.Rows.row(pageContext, getString(R.string.wc_last), lastText, null, null))

    // MG4Control's own close would fight this one
    if (runCatching { packageManager.getPackageInfo("com.mg4.control", 0) }.isSuccess) text(auto, getString(R.string.wc_mg4control), R.color.accent_heat)
    // Each window without a sensor timed by the user (29/11, after MG4Control): its times replace the travel time
    if (app.mg4dash.car.CarWindows.available) {
        val cal = panel(right, getString(R.string.wcal_panel))
        explain(cal, R.string.wcal_panel, getString(R.string.wcal_desc) + "\n\n" + getString(R.string.wc_sensor_note))
        text(cal, getString(R.string.wc_sensor_short), R.color.text_sub)
        // Each window on one line (30/11, #156): its name, its down and up times (5 s, or calibrated, set by hand
        // by 0.1 s) under the two column headings, and its Calibrate / Recalibrate button at the end
        val step = app.mg4dash.car.CarWindows.CAL_STEP_MS
        val gap = dp(16)
        // The button column as wide as the longer of its two words in this language, so the columns line up
        val buttonW = listOf(R.string.wcal_calibrate, R.string.wcal_recalibrate).maxOf { id ->
            app.mg4dash.ui.Rows.actionButton(pageContext, getString(id)) {}.apply { measure(0, 0) }.measuredWidth
        }
        fun stepperFor(w: app.mg4dash.car.CarWindows.Win, name: Int, open: Boolean, way: Int) = app.mg4dash.ui.Stepper(this,
            (app.mg4dash.car.CarWindows.CAL_MIN_MS / step).toInt(), (app.mg4dash.car.CarWindows.CAL_MAX_MS / step).toInt(),
            label = { String.format(Locale.getDefault(), "%.1f s", it / 10f) }, typedTitle = "${getString(name)} · ${getString(way)}",
            parse = { t -> t.trim().removeSuffix("s").trim().replace(',', '.').toFloatOrNull()?.let { Math.round(it * 10) } },
            valueMinDp = 106, viewContext = pageContext,
            get = { Math.round(app.mg4dash.car.CarWindows.courseFor(w, open, this) / step.toFloat()) },
            set = { app.mg4dash.car.CarWindows.setTime(this, w, open, it * step) })
        // The steppers' width: − value + (56 + 6 + value + 6 + 56), the value wide enough for a two-digit duration
        val stepperW = stepperFor(WindowCalibration.WINDOWS[0].first, WindowCalibration.WINDOWS[0].second, true, R.string.wcal_down)
            .view.apply { measure(0, 0) }.measuredWidth
        // The headings, once, centred over their columns
        val heads = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; tag = "wcal_heads"; setPadding(0, dp(10), 0, 0) }
        heads.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        for (way in listOf(R.string.wcal_down, R.string.wcal_up)) heads.addView(TextView(pageContext).apply {
            text = getString(way); gravity = Gravity.CENTER; setTextColor(color(R.color.text_title))
            windowTextSize(app.mg4dash.ui.Rows.HEADER_SP)
        }, LinearLayout.LayoutParams(stepperW, -2).apply { leftMargin = gap })
        heads.addView(View(this), LinearLayout.LayoutParams(buttonW, 1).apply { leftMargin = gap })
        cal.addView(heads, LinearLayout.LayoutParams(-1, -2))
        WindowCalibration.WINDOWS.forEach { (w, name) ->
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; tag = "wcal_line"
                minimumHeight = dp(app.mg4dash.ui.Rows.ROW_DP); setPadding(0, dp(8), 0, dp(8))
            }
            // A long name goes on two lines rather than pushing the rest
            line.addView(TextView(pageContext).apply {
                text = getString(name); setTextColor(color(R.color.text_value)); windowTextSize(20f); maxLines = 2
            }, LinearLayout.LayoutParams(0, -2, 1f))
            for ((open, way) in listOf(true to R.string.wcal_down, false to R.string.wcal_up))
                line.addView(stepperFor(w, name, open, way).view, LinearLayout.LayoutParams(stepperW, -2).apply { leftMargin = gap })
            val label = if (app.mg4dash.car.CarWindows.calibration(w, this) != null) R.string.wcal_recalibrate else R.string.wcal_calibrate
            line.addView(app.mg4dash.ui.Rows.actionButton(pageContext, getString(label)) { WindowCalibration.show(this, w, getString(name)) { rebuild() } },
                LinearLayout.LayoutParams(buttonW, -2).apply { leftMargin = gap })
            if (w != WindowCalibration.WINDOWS.first().first) cal.addView(app.mg4dash.ui.Rows.divider(this), LinearLayout.LayoutParams(-1, maxOf(1, dp(1) / 2)))
            cal.addView(line, LinearLayout.LayoutParams(-1, -2))
        }
        val reset = app.mg4dash.ui.Rows.actionButton(pageContext, getString(R.string.wc_reset)) { app.mg4dash.car.CarWindows.clearCalibrations(this); rebuild() }
        Rows.add(cal, Rows.rowWithHelp(this, getString(R.string.wc_reset), getString(R.string.wcal_default_desc), reset, pageContext, null))
    }
    currentPanel = null
}

// ── 4G data: total of the month (02/12: calendar months, a year back), by use, day by day, alert ──
internal fun SettingsActivity.dataTab(left: LinearLayout, right: LinearLayout): (DataUsage.Snapshot) -> Unit {
    val total = panel(left, getString(R.string.du_panel_total))
    // The month shown: the current one (live), or one of the year kept
    val monthFormat = SimpleDateFormat("LLLL yyyy", Locale.getDefault())
    fun monthName(m: Int) = monthFormat.format(DataUsage.calendarOf(m * 100 + 1).time).replaceFirstChar { it.uppercase() }
    val months = DataUsage.months(this)
    var month = months.first()
    var render: (DataUsage.Snapshot) -> Unit = {}
    dropdown(total, getString(R.string.du_month), months.mapIndexed { i, m -> if (i == 0) getString(R.string.du_month_current, monthName(m)) else monthName(m) },
        { months.indexOf(month).coerceAtLeast(0) }) { i ->
        month = months[i]
        (if (i == 0) DataUsage.last else DataUsage.month(this, month))?.let { render(it) }
    }
    val big = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }
    val amount = TextView(pageContext).apply {
        setTextColor(color(R.color.text_value)); windowTextSize(40f)
        typeface = app.mg4dash.ui.Fonts.medium; includeFontPadding = false
    }
    big.addView(amount)
    big.addView(TextView(pageContext).apply {
        text = getString(R.string.du_used_of, DataUsage.formatRound(this@dataTab, DataUsage.MG_LIMIT))
        setTextColor(color(R.color.text_sub)); windowTextSize(20f); setPadding(dp(12), 0, 0, dp(3))
    })
    total.addView(big, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    val quota = app.mg4dash.ui.QuotaBar(this)
    total.addView(quota, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    text(total, getString(R.string.du_month_reset, DataUsage.MONTHS), R.color.text_title).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(4) }
    // Detail: on the car's 4G, the Wi-Fi client, or both (the quota above stays 4G only)
    var g = DataUsage.show4g(this); var w = DataUsage.showWifi(this)
    if (!g && !w) g = true
    val netRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    netRow.addView(TextView(pageContext).apply {
        text = getString(R.string.du_detail); setTextColor(color(R.color.text_value)); windowTextSize(20f)
    }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(16) })
    val kit = app.mg4dash.ui.Kit(pageContext)
    lateinit var chip4g: TextView
    lateinit var chipWifi: TextView
    var rerender: () -> Unit = {}
    fun pick(new4g: Boolean, newWifi: Boolean) {
        if (!new4g && !newWifi) return   // always one network shown
        g = new4g; w = newWifi
        DataUsage.setShown(this, g, w)
        chip4g.isSelected = g; chipWifi.isSelected = w
        rerender()
    }
    chip4g = kit.toggleTile(getString(R.string.du_net_4g)) { pick(!g, w) }.apply { textSize = Rows.BUTTON_SP; setPadding(dp(22), 0, dp(22), 0); isSelected = g }
    chipWifi = kit.toggleTile(getString(R.string.du_net_wifi)) { pick(g, !w) }.apply { textSize = Rows.BUTTON_SP; setPadding(dp(22), 0, dp(22), 0); isSelected = w }
    netRow.addView(chip4g, LinearLayout.LayoutParams(-2, dp(Rows.CONTROL_DP)))
    netRow.addView(chipWifi, LinearLayout.LayoutParams(-2, dp(Rows.CONTROL_DP)).apply { leftMargin = dp(8) })
    netRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
    val detailTotal = TextView(pageContext).apply {
        setTextColor(color(R.color.text_value)); windowTextSize(20f)
        typeface = app.mg4dash.ui.Fonts.medium
    }
    netRow.addView(detailTotal)
    total.addView(netRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    val shareLines = HashMap<DataUsage.Use, View>()
    val legendItems = HashMap<DataUsage.Use, List<View>>()
    val radioInstalled = app.mg4dash.system.RadioDashUpdater.installed(this)
    val shares = DataUsage.Use.values().map { u ->
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        line.addView(TextView(pageContext).apply {
            text = getString(u.label); setTextColor(color(R.color.text_sub)); windowTextSize(20f)
        }, LinearLayout.LayoutParams(dp(180), -2).apply { marginEnd = dp(10) })
        val useColor = color(u.colorRes)
        val bar = app.mg4dash.ui.ShareBar(this).also { it.color = useColor }
        line.addView(bar, LinearLayout.LayoutParams(0, dp(24), 1f))
        val value = TextView(pageContext).apply {
            setTextColor(color(R.color.text_value)); windowTextSize(20f); gravity = Gravity.END
        }
        line.addView(value, LinearLayout.LayoutParams(dp(160), -2))
        total.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        shareLines[u] = line
        Triple(u, bar, value)
    }
    val note = text(total, "", R.color.text_title).apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(8) }
    val unavailable = text(total, getString(R.string.du_unavailable), R.color.accent_heat).apply { visibility = View.GONE }

    // Day by day
    val daily = panel(right, getString(R.string.du_daily))
    val dailyDesc = text(daily, "", R.color.text_title)
    val chart = app.mg4dash.ui.DailyBars(pageContext)
    daily.addView(chart, LinearLayout.LayoutParams(-1, dp(230)).apply { topMargin = dp(8) })
    val legend = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    DataUsage.Use.values().forEach { u ->
        val useColor = color(u.colorRes)
        val dot = View(this).apply {
            background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(useColor) }
        }
        legend.addView(dot, LinearLayout.LayoutParams(dp(14), dp(14)).apply { rightMargin = dp(8) })
        val name = TextView(pageContext).apply {
            text = getString(u.label); setTextColor(color(R.color.text_sub)); windowTextSize(20f); maxLines = 1
        }
        legend.addView(name, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(18) })
        legendItems[u] = listOf(dot, name)
    }
    daily.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(legend) },
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

    // Alert
    val alert = panel(right, getString(R.string.du_alert_panel))
    val thresholds = DataUsage.THRESHOLDS
    dropdown(alert, getString(R.string.du_threshold), thresholds.map { DataUsage.formatRound(this, it) },
        { thresholds.indexOf(DataUsage.threshold(this)).let { if (it < 0) thresholds.indexOf(DataUsage.DEFAULT_THRESHOLD) else it } }) {
        DataUsage.setThreshold(this, thresholds[it]); quota.threshold = thresholds[it]
    }
    toggle(alert, R.string.du_popup, null, { DataUsage.popup(this) }) { DataUsage.setPopup(this, it) }
    toggle(alert, R.string.du_wifi_updates, R.string.du_wifi_updates_desc, { DataUsage.updatesWifiOnly(this) }) { DataUsage.setUpdatesWifiOnly(this, it) }
    row(alert, button(getString(R.string.du_reset)) {
        app.mg4dash.ui.Windows.confirm(this, getString(R.string.du_reset), getString(R.string.du_reset_confirm), getString(R.string.du_reset)) { DataUsage.reset(this) }
    })

    val dayFormat = SimpleDateFormat("EEEE d MMMM", Locale.getDefault())
    val shortFormat = SimpleDateFormat("d MMM", Locale.getDefault())
    var shown: DataUsage.Snapshot? = null
    chart.onDayTap = { i ->
        shown?.days?.getOrNull(i)?.let { day ->
            chart.selected = i
            val bytes = day.of(g, w)
            val lines = DataUsage.Use.values().filter { bytes[it.ordinal] > 0 }
                .joinToString("\n") { getString(R.string.du_day_line, getString(it.label), DataUsage.format(this, bytes[it.ordinal])) }
                .ifEmpty { getString(R.string.du_day_none) }
            app.mg4dash.ui.Windows.show(this, dayFormat.format(DataUsage.calendarOf(day.date).time).replaceFirstChar { it.uppercase() },
                app.mg4dash.ui.Windows.message(this, lines), sub = netName(g, w) + " · " + DataUsage.format(this, bytes.sum()), widthDp = 760) { chart.selected = -1 }
                .also { app.mg4dash.ui.Dialogs.hideBars(it) }
        }
    }
    render = { s ->
        shown = s
        amount.text = DataUsage.format(this, s.total)
        quota.used = s.total; quota.threshold = DataUsage.threshold(this)
        val max = DataUsage.Use.values().maxOf { s.of(it, g, w) }.coerceAtLeast(1L)
        for (u in DataUsage.Use.values()) {
            val v = if (DataUsage.shows(u, s.of(u, true, true), radioInstalled, prefs.abrpEnabled && prefs.abrpToken.isNotBlank())) View.VISIBLE else View.GONE
            shareLines[u]?.visibility = v; legendItems[u]?.forEach { it.visibility = v }
        }
        shares.forEach { (u, bar, value) ->
            val b = s.of(u, g, w)
            bar.fraction = b.toFloat() / max
            value.text = DataUsage.format(this, b)
        }
        val shownTotal = s.total(g, w)
        detailTotal.text = DataUsage.format(this, shownTotal)
        note.text = getString(if (w) R.string.du_note_wifi else R.string.du_note)
        unavailable.visibility = if (s.available) View.GONE else View.VISIBLE
        chart.net4g = g; chart.netWifi = w
        chart.days = s.days
        val biggest = s.days.maxByOrNull { it.sum(g, w) }
        dailyDesc.text = if (biggest == null || biggest.sum(g, w) <= 0) getString(R.string.du_daily_empty) else {
            val bytes = biggest.of(g, w)
            val use = DataUsage.Use.values().maxByOrNull { bytes[it.ordinal] }!!
            // The average over the days gone (all of a past month, up to today for the current one)
            val today = DataUsage.ymd(DataUsage.now())
            val gone = s.days.count { it.date <= today }.coerceAtLeast(1)
            getString(R.string.du_daily_desc, DataUsage.format(this, shownTotal / gone),
                getString(R.string.du_biggest, DataUsage.format(this, bytes.sum()), shortFormat.format(DataUsage.calendarOf(biggest.date).time), getString(use.label)))
        }
    }
    rerender = { shown?.let(render) }
    // Live readings: the current month only, not over a past month being looked at
    val live: (DataUsage.Snapshot) -> Unit = { s -> if (s.month == month || month == months.first()) render(s) }
    dataListener?.let { DataUsage.unlisten(it) }
    dataListener = live
    DataUsage.listen(live)
    DataUsage.refreshSoon(this)
    return live
}

/** "4G", "Wi-Fi" or "4G + Wi-Fi". */
internal fun SettingsActivity.netName(g: Boolean, w: Boolean): String = listOfNotNull(
    getString(R.string.du_net_4g).takeIf { g }, getString(R.string.du_net_wifi).takeIf { w }).joinToString(" + ")

/** The startup sound's window: its file, the test, its volume (its switch is on the row that opens it). */
internal fun SettingsActivity.soundSetting(parent: LinearLayout) {
    text(parent, getString(R.string.st_sound_trigger_desc), R.color.text_sub)

    // Select and import an audio file.
    val selectedPath = app.mg4dash.sound.SoundTriggerSettings.getSelectedSoundPath(this)
    val fileLabel = selectedPath?.let { File(it).name } ?: getString(R.string.st_sound_no_file)
    val curFileView = text(parent, fileLabel, R.color.text_sub)

    val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    val pickBtn = button(getString(R.string.st_sound_pick_file)) {
        val progress = android.app.ProgressDialog.show(this, "", getString(R.string.st_sound_scanning), true)
        Thread {
            val items = app.mg4dash.sound.SoundImporter.findAvailableAudioFiles(this)
            runOnUiThread {
                if (progress.isShowing) runCatching { progress.dismiss() }
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (items.isEmpty()) {
                    app.mg4dash.ui.Toasts.show(this, R.string.st_sound_none_found, long = true)
                    return@runOnUiThread
                }
                val titles = items.map { "${it.file.name} (${it.durationMs / 1000}s)" }.toTypedArray()
                app.mg4dash.ui.Windows.pick(this, getString(R.string.st_sound_pick_file), titles.toList()) { which ->
                        val chosen = items[which]
                        if (chosen.file.length() > app.mg4dash.sound.SoundImporter.MAX_FILE_SIZE_BYTES) {
                            app.mg4dash.ui.Toasts.show(this, R.string.st_sound_file_too_large)
                            return@pick
                        }
                        val imported = app.mg4dash.sound.SoundImporter.importSound(this, chosen.file)
                        if (imported != null) {
                            curFileView.text = imported.name
                            app.mg4dash.ui.Toasts.show(this, getString(R.string.st_sound_imported, imported.name))
                        } else {
                            app.mg4dash.ui.Toasts.show(this, R.string.st_sound_import_failed, long = true)
                        }
                }
            }
        }.start()
    }
    btnRow.addView(pickBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })

    var isTesting = false
    lateinit var testBtn: Button
    testBtn = button(getString(R.string.st_sound_test)) {
        if (isTesting) {
            app.mg4dash.sound.SoundTrigger.stop(this)
            isTesting = false
            testBtn.text = getString(R.string.st_sound_test)
        } else {
            val p = app.mg4dash.sound.SoundTriggerSettings.getSelectedSoundPath(this)
            if (p == null) {
                app.mg4dash.ui.Toasts.show(this, R.string.st_sound_no_file)
                return@button
            }
            isTesting = true
            testBtn.text = getString(R.string.st_sound_stop)
            app.mg4dash.sound.SoundTrigger.playSoundFile(this, File(p), isTest = true) {
                isTesting = false
                testBtn.text = getString(R.string.st_sound_test)
            }
        }
    }
    btnRow.addView(testBtn, LinearLayout.LayoutParams(-2, -2))
    parent.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

    // Absolute car media level (0..32), restored after playback.
    val savedVolume = app.mg4dash.sound.SoundTriggerSettings.getVolumeLevel(this)
    val volumeLine = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val volumeHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    volumeHeader.addView(LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(pageContext).apply { text = getString(R.string.st_sound_volume); windowTextSize(app.mg4dash.ui.Rows.TITLE_SP); setTextColor(color(R.color.text_value)) })
        addView(TextView(pageContext).apply { text = getString(R.string.st_sound_volume_desc); windowTextSize(app.mg4dash.ui.Rows.SUB_SP); setTextColor(color(R.color.text_sub)) })
    }, LinearLayout.LayoutParams(0, -2, 1f))
    val volumeValue = TextView(pageContext).apply {
        windowTextSize(app.mg4dash.ui.Rows.VALUE_SP)
        setTextColor(color(R.color.accent_action))
    }
    volumeHeader.addView(volumeValue)
    volumeLine.addView(volumeHeader)
    val volumeSlider = SeekBar(this).apply {
        max = app.mg4dash.car.CarMediaVolume.UI_MAX
        progress = savedVolume
        progressTintList = ColorStateList.valueOf(color(R.color.accent_action))
        thumbTintList = ColorStateList.valueOf(color(R.color.accent_action))
    }
    fun showVolume(value: Int) { volumeValue.text = getString(R.string.st_sound_volume_level, value) }
    showVolume(savedVolume)
    volumeSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
            showVolume(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
        override fun onStopTrackingTouch(seekBar: SeekBar) {
            app.mg4dash.sound.SoundTriggerSettings.setVolumeLevel(this@soundSetting, seekBar.progress)
        }
    })
    volumeLine.addView(volumeSlider, LinearLayout.LayoutParams(-1, dp(Rows.CONTROL_DP)))
    parent.addView(volumeLine, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
}

/** Log in a window, on demand. */
internal fun SettingsActivity.showLogDialogUi() {
    val view = TextView(this).apply {
        setTextColor(color(R.color.text_sub)); windowTextSize(20f)
        typeface = Typeface.MONOSPACE; setTextIsSelectable(true)
        text = Log.snapshot().joinToString("\n")
        setPadding(dp(20), dp(8), dp(20), dp(8))
    }
    // Under the log: the export's result, or why it cannot be done (#36)
    val status = TextView(this).apply {
        windowTextSize(20f); setPadding(dp(20), dp(10), dp(20), dp(4)); visibility = View.GONE
    }
    val title = getString(R.string.st_log) + " · MG4Dash ${BuildConfig.VERSION_NAME} · ${BuildConfig.FLAVOR}"
    val accent = app.mg4dash.ui.Themes.select(this)
    // Our own row of buttons (#36, #106): Refresh on the left, Export and Eject in the middle, Close on the right
    fun button(label: Int) = Button(this, null, android.R.attr.borderlessButtonStyle).apply {
        text = getString(label); isAllCaps = false; windowTextSize(Rows.BUTTON_SP); setTextColor(accent)
        minHeight = dp(Rows.CONTROL_DP)
        setPadding(dp(16), dp(8), dp(16), dp(8))
    }
    val refresh = button(R.string.st_refresh); val export = button(R.string.st_log_export)
    val eject = button(R.string.st_log_eject)
    fun space() = View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) }
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(8))
        addView(refresh); addView(space()); addView(export); addView(eject)
    }
    val d = app.mg4dash.ui.Windows.show(this, getString(R.string.st_log), LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(ScrollView(this@showLogDialogUi).apply { addView(view) }, LinearLayout.LayoutParams(-1, dp(430)))
        addView(status)
        addView(row, LinearLayout.LayoutParams(-1, -2))
    }, sub = "MG4Dash ${BuildConfig.VERSION_NAME} · ${BuildConfig.FLAVOR}", widthDp = 1500)
    logDialog = d
    var radioLines: List<Pair<Long, String>> = emptyList()
    // Radio Dash's lines among ours (#80): read from logcat, which takes a moment
    fun withRadio() = Thread {
        val radio = Log.radioLines()
        radioLines = radio
        if (radio.isNotEmpty()) runOnUiThread { if (d.isShowing) view.text = Log.snapshot(radio).joinToString("\n") }
    }.start()
    withRadio()
    var ejecting = false
    fun say(text: String, ok: Boolean) { status.visibility = View.VISIBLE; status.setTextColor(if (ok) accent else color(R.color.text_sub)); status.text = text }
    /** The buttons follow the stick: Export greyed with a line saying so, Eject hidden, without one. */
    fun paintStick() {
        val stick = !ejecting && app.mg4dash.system.UsbExport.stick(this) != null
        export.isEnabled = stick
        export.setTextColor(if (stick) accent else color(R.color.text_disabled))
        eject.visibility = if (stick || ejecting) View.VISIBLE else View.GONE
        eject.isEnabled = !ejecting
        eject.setTextColor(if (!ejecting) accent else color(R.color.text_disabled))
        val noUsb = getString(R.string.st_log_no_usb)
        if (!stick && !ejecting && status.text != getString(R.string.st_log_ejected)) say(noUsb, ok = false)
        else if (stick && status.text == noUsb) status.visibility = View.GONE
    }
    paintStick()
    val watch = object : Runnable { override fun run() { if (!d.isShowing) return; paintStick(); view.postDelayed(this, 2_000) } }
    view.postDelayed(watch, 2_000)
    refresh.setOnClickListener { view.text = Log.snapshot().joinToString("\n"); withRadio(); paintStick() }
    export.setOnClickListener {
        // The whole log kept (up to 20 MB, 03/12): written off the main thread, then copied to the stick
        export.isEnabled = false
        val report = Compat.report(this)
        val latest = Log.snapshot(radioLines)
        Thread {
            val w = try {
                Log.flush()
                val logs = Log.folder(this)
                val kept = Log.kept(logs)
                val crashes = Log.crashFolder(logs)
                val name = LogExport.fileName(System.currentTimeMillis())
                val tmp = File(cacheDir, name)
                tmp.bufferedWriter().use { LogExport.write(it, title, report, kept.filter { it.parentFile == crashes },
                    kept.filter { it.parentFile != crashes }, latest) }
                val (file, shown) = LogExport.packed(tmp, name)
                app.mg4dash.system.UsbExport.copy(this, shown, file).also { tmp.delete(); file.delete() }
            } catch (e: Throwable) { Log.e("Settings", "log export", e); null }
            runOnUiThread {
                // The car refused every place on the stick: saved in its own memory, and said so (#110, 21/11)
                if (w == null) paintStick()
                else if (w.internal) say(getString(R.string.usb_saved_internal, w.path), ok = false)
                else say(getString(R.string.st_log_exported, w.path), ok = true)
                if (w != null) paintStick()
            }
        }.start()
    }
    eject.setOnClickListener {
        ejecting = true; paintStick(); say(getString(R.string.st_log_ejecting), ok = false)
        Thread {
            val failed = app.mg4dash.system.UsbExport.eject(this)
            runOnUiThread {
                ejecting = false
                if (failed == null) say(getString(R.string.st_log_ejected), ok = true) else say(getString(R.string.st_log_eject_failed), ok = false)
                paintStick()
            }
        }.start()
    }
}
