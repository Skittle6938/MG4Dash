package app.mg4dash.settings

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputFilter
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.system.*
import app.mg4dash.ui.*
import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Two independently scrollable columns, with the activation action always in reach. */
internal class ProfileManager(private val a: Activity, private val switched: () -> Unit) {
    private val left = column()
    private val right = column()
    private val header = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
    private val details = scroll(right)
    private val footer = LinearLayout(a).apply { gravity = Gravity.END }
    private val keyboard = FrameLayout(a)
    private var nameField: EditText? = null
    private lateinit var dialog: Dialog
    private var selected = Profiles.current(a).id
    private fun dp(n: Int) = (a.resources.displayMetrics.density * n + 0.5f).toInt()
    private fun column() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private fun weighted() = LinearLayout.LayoutParams(0, -2, 1f)
    private fun label(id: Int) = a.getString(id)
    private fun scroll(box: View) = ScrollView(a).apply { addView(box); isFillViewport = false }
    private fun title(value: String) = TextView(a).apply {
        text = value; windowTextSize(Rows.WINDOW_TITLE_SP); setTextColor(Themes.color(a, R.color.text_value))
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun show(onDismiss: () -> Unit = {}) {
        val root = column().apply { background = Rows.windowBackground(a); setPadding(dp(20), dp(8), dp(20), dp(14)) }
        root.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title(label(R.string.pf_title)), weighted())
            addView(Rows.closeButton(a) { dialog.dismiss() })
        }, LinearLayout.LayoutParams(-1, dp(68)))
        val panes = LinearLayout(a)
        val sidebar = column().apply { setPadding(0, 0, dp(20), 0) }
        sidebar.addView(scroll(left), LinearLayout.LayoutParams(-1, 0, 1f))
        sidebar.addView(Rows.ghostButton(a, "+  " + label(R.string.pf_new)) {
            if (Profiles.list(a).size >= Profiles.MAX) Toasts.show(a, R.string.pf_refused_full)
            else ProfileWindow.create(a) { select(it.id) }
        })
        // The profile applied at the car's start (#169): its name and its value on one line
        sidebar.addView(startRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val detail = column().apply { setPadding(dp(22), 0, 0, 0) }
        detail.addView(header)
        detail.addView(details, LinearLayout.LayoutParams(-1, 0, 1f))
        detail.addView(footer)
        panes.addView(sidebar, LinearLayout.LayoutParams(0, -1, 0.28f))
        panes.addView(Rows.divider(a), LinearLayout.LayoutParams(dp(1), -1))
        panes.addView(detail, LinearLayout.LayoutParams(0, -1, 0.72f))
        root.addView(panes, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(keyboard)
        render()
        dialog = Windows.fullscreen(a, root, shown = {
            it.window?.setBackgroundDrawableResource(android.R.color.transparent)
            it.window?.setLayout(-1, -1)
        }, onDismiss = { endRename(); onDismiss() })
    }

    private fun select(id: String) {
        selected = id
        render()
        details.scrollTo(0, 0)
    }

    /** "Start profile" and its value, under the profiles' list. */
    private val startRow by lazy { LinearLayout(a).apply { orientation = LinearLayout.VERTICAL } }

    private fun startName(choice: String): String = when (choice) {
        Profiles.START_LAST -> label(R.string.pf_boot_last)
        Profiles.START_NONE -> label(R.string.pf_boot_none)
        else -> Profiles.list(a).firstOrNull { it.id == choice }?.name ?: label(R.string.pf_boot_last)
    }

    private fun renderStart() {
        startRow.removeAllViews()
        val choice = Profiles.startChoice(a)
        val row = Rows.row(a, label(R.string.pf_boot), null, Rows.value(a, startName(choice))) {
            val ids = listOf(Profiles.START_LAST, Profiles.START_NONE) + Profiles.list(a).map { it.id }
            Windows.pick(a, label(R.string.pf_boot), ids.map { startName(it) }, selected = ids.indexOf(choice),
                sub = label(R.string.pf_boot_desc)) { i -> Profiles.setStartChoice(a, ids[i]); renderStart() }
        }
        row.background = Rows.groupBackground(a); row.setPadding(dp(16), dp(5), dp(10), dp(5))
        startRow.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun render() {
        endRename()
        renderStart()
        left.removeAllViews(); header.removeAllViews(); right.removeAllViews(); footer.removeAllViews()
        val list = Profiles.list(a)
        val active = Profiles.current(a)
        val profile = list.find { it.id == selected } ?: active
        selected = profile.id
        list.forEach { p ->
            val row = Rows.row(a, p.name, if (p.id == active.id) label(R.string.active) else null, null) {
                select(p.id)
            }
            val accent = Themes.select(a)
            row.background = if (p.id == selected) GradientDrawable().apply {
                corners(a, dp(12).toFloat()); setColor(Soft.lit(a, (accent and 0x00ffffff) or 0x33000000)); edge(a, dp(2), accent)
            } else Rows.groupBackground(a)
            row.setPadding(dp(16), dp(5), dp(10), dp(5))
            left.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        val name = title(profile.name).apply {
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(Rows.CONTROL_DP); compoundDrawablePadding = dp(12)
            val pencil = a.getDrawable(R.drawable.ic_rename)!!.mutate().apply { setTint(Themes.select(a)) }
            setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, pencil, null)
            contentDescription = a.getString(R.string.pf_rename, profile.name)
            Rows.touchable(this); setOnClickListener { editName(profile) }
        }
        header.addView(FrameLayout(a).apply { addView(name, FrameLayout.LayoutParams(-2, -2)) }, weighted())
        if (list.size > 1) header.addView(Rows.actionButton(a, label(R.string.pf_copy_from)) { copyFrom(profile) })
        header.addView(Rows.ghostButton(a, "⋯") { options(profile) }.apply { contentDescription = label(R.string.pf_edit) })
        right.addView(Rows.header(a, label(R.string.pf_on_apply)))
        ProfileCategory.values().forEach { category ->
            val owner = Profiles.dashboardOwner(a)
            val summary = if (category == ProfileCategory.DASHBOARD) {
                if (owner.id != active.id) a.getString(R.string.pf_visible, owner.name) else null
            } else Profiles.values(a, selected, category).entries.take(2)
                .joinToString(" · ") { (f, v) -> label(f.title) + " " + f.label(a, v) }.ifEmpty { null }
            val icon = when (category) {
                ProfileCategory.DASHBOARD -> R.drawable.ic_home
                ProfileCategory.DRIVING -> R.drawable.ic_car
                ProfileCategory.AIDS -> R.drawable.ic_sc_adas
                ProfileCategory.COMFORT -> R.drawable.ic_seat_heat_0
            }
            settingRow(category.title, icon, summary, Profiles.enabled(a, profile.id, category),
                toggle = { Profiles.enable(a, profile.id, category, it); render() },
                open = { category(profile, category) })
        }
        right.addView(Rows.header(a, label(R.string.pf_auto_select)))
        val phones = ProfileWindow.pairedPhones()
        val phoneName = phones.firstOrNull { it.first.equals(profile.phone, ignoreCase = true) }?.second
        settingRow(R.string.pf_phone, R.drawable.ic_bluetooth, phoneName ?: profile.phone ?: label(R.string.pf_phone_none),
            profile.phoneEnabled, toggle = { enable ->
                if (enable && profile.phone == null) pickPhone(profile)
                else { Profiles.setPhone(a, profile.id, profile.phone, enable); render() }
            }, open = { pickPhone(profile) })
        footer.addView(Rows.actionButton(a, label(if (active.id == selected) R.string.pf_reapply else R.string.pf_activate)) {
            dialog.dismiss()
            val changed = Profiles.switchTo(a, selected, "manager") { if (!a.isFinishing && !a.isDestroyed) switched() }
            if (!changed) Toasts.show(a, a.getString(R.string.pf_switched, profile.name))
        }.apply {
            val accent = Themes.select(a)
            background = GradientDrawable().apply { corners(a, dp(14).toFloat()); setColor(accent) }
            setTextColor(if (androidx.core.graphics.ColorUtils.calculateLuminance(accent) > 0.18)
                android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        })
    }

    private fun settingRow(title: Int, icon: Int, summary: String?, enabled: Boolean, toggle: (Boolean) -> Unit, open: () -> Unit) {
        val controls = LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(SwitchView(a).apply {
                on = enabled
                isFocusable = true
                val action = if (title == R.string.pf_phone) label(R.string.pf_auto_select) else a.getString(R.string.pf_toggle, label(title))
                contentDescription = action + " · " + label(if (on) R.string.st_on else R.string.st_off)
                setOnClickListener { toggle(!enabled) }
            })
            addView(Rows.chevron(a), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(22) })
        }
        val row = Rows.row(a, label(title), summary, controls, open)
        row.addView(ImageView(a).apply { setImageResource(icon); setColorFilter(Themes.color(a, R.color.text_title)) },
            0, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(18) })
        row.background = Rows.groupBackground(a)
        row.setPadding(dp(16), dp(5), dp(16), dp(5))
        right.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
    }

    private fun editName(p: Profiles.Profile) {
        header.removeAllViews()
        val ownKeyboard = Prefs(a).ownKeyboard
        val field = EditText(a).apply {
            setSingleLine(); imeOptions = EditorInfo.IME_ACTION_DONE
            filters = arrayOf(InputFilter.LengthFilter(Profiles.NAME_MAX))
            setTextSize(Rows.WINDOW_TITLE_SP); setTextColor(Themes.color(a, R.color.text_value))
            contentDescription = label(R.string.pf_name); setText(p.name); selectAll()
            showSoftInputOnFocus = !ownKeyboard
        }
        nameField = field
        fun save() {
            val refused = Profiles.rename(a, p.id, field.text.toString())
            if (refused == null) render() else field.error = label(ProfileWindow.refusalText(refused))
        }
        header.addView(field, weighted())
        header.addView(Rows.ghostButton(a, label(R.string.cancel)) { render() })
        header.addView(Rows.actionButton(a, label(R.string.pf_save)) { save() })
        details.visibility = View.INVISIBLE
        footer.visibility = View.INVISIBLE
        field.setOnEditorActionListener { _, action, event ->
            val enter = event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN
            if (action == EditorInfo.IME_ACTION_DONE || enter) { save(); true } else false
        }
        field.requestFocus()
        if (ownKeyboard) {
            val side = if (Dock.rightSide(a)) Gravity.RIGHT else Gravity.LEFT
            keyboard.addView(CarKeyboard.forField(field, ::save), FrameLayout.LayoutParams(
                (a.resources.displayMetrics.widthPixels * 2 / 3), -2, side))
        } else field.post {
            if (nameField == field) (a.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun endRename() {
        val field = nameField ?: return
        if (field.showSoftInputOnFocus) field.windowToken?.let { token ->
            (a.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(token, 0)
        }
        nameField = null
        keyboard.removeAllViews()
        details.visibility = View.VISIBLE
        footer.visibility = View.VISIBLE
    }

    private fun pickPhone(p: Profiles.Profile) {
        val phones = ProfileWindow.pairedPhones().toMutableList()
        if (p.phone != null && phones.none { it.first.equals(p.phone, ignoreCase = true) }) phones.add(p.phone to p.phone)
        if (phones.isEmpty()) {
            Windows.show(a, label(R.string.pf_phone), Windows.message(a, label(R.string.pf_phone_empty)))
            return
        }
        val labels = listOf(label(R.string.pf_phone_none)) + phones.map { it.second }
        Windows.pick(a, label(R.string.pf_phone), labels, selected = phones.indexOfFirst { it.first.equals(p.phone, ignoreCase = true) } + 1,
            sub = label(R.string.pf_phone_desc)) { index ->
            val address = phones.getOrNull(index - 1)?.first
            Profiles.setPhone(a, p.id, address, p.phoneEnabled || p.phone == null)
            render()
        }
    }

    private fun options(p: Profiles.Profile) {
        val ids = listOf(R.string.pf_duplicate, R.string.pf_delete)
        Windows.pick(a, p.name, ids.map(::label)) { index -> when (index) {
            0 -> if (Profiles.list(a).size >= Profiles.MAX) Toasts.show(a, R.string.pf_refused_full)
                 else ProfileWindow.create(a, duplicate = p) { select(it.id) }
            1 -> if (Profiles.list(a).size == 1) Toasts.show(a, R.string.pf_refused_last)
                 else Windows.confirm(a, label(R.string.pf_delete), a.getString(R.string.pf_delete_confirm, p.name), label(R.string.pf_delete)) {
                     val active = Profiles.current(a).id == p.id
                     Profiles.delete(a, p.id)
                     if (active) { dialog.dismiss(); switched() } else render()
                 }
        } }
    }

    private fun category(p: Profiles.Profile, category: ProfileCategory) {
        if (category != ProfileCategory.DASHBOARD) {
            editPreset(p, category)
            return
        }
        val actions = listOf(R.string.ly_edit, R.string.dock_settings)
        Windows.pick(a, a.getString(R.string.pf_owner, p.name), actions.map(::label)) { i ->
            dialog.dismiss()
            Profiles.displayDashboard(a, p.id)
            if (i == 0 && Prefs(a).homeStyle != 1) {
                a.startActivity(Intent(a, MainActivity::class.java).putExtra(CardsEditor.EXTRA_EDIT, true)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                a.finish()
            } else {
                Prefs(a).raw.edit().putInt("settings_tab", 0).apply()
                a.recreate()
            }
        }
    }

    private fun copyFrom(target: Profiles.Profile) {
        val sources = Profiles.list(a).filter { it.id != target.id }
        Windows.pick(a, label(R.string.pf_copy_from), sources.map { it.name }) { i ->
            val from = sources[i]
            val categories = ProfileCategory.values().toList()
            selectMany(a.getString(R.string.pf_copy_to, from.name, target.name), categories.map { label(it.title) }, label(R.string.pf_copy)) { indexes ->
                Profiles.copyCategories(a, from.id, target.id, indexes.map { categories[it] }.toSet()); render()
            }
        }
    }

    private fun selectMany(title: String, labels: List<String>, button: String, apply: (Set<Int>) -> Unit) {
        val group = Rows.group(a)
        val selected = mutableSetOf<Int>()
        lateinit var d: Dialog
        val ok = Rows.actionButton(a, button) { d.dismiss(); apply(selected) }
        fun update() { ok.isEnabled = selected.isNotEmpty(); ok.alpha = if (ok.isEnabled) 1f else 0.45f }
        labels.forEachIndexed { i, name ->
            val check = CheckView(a)
            val row = Rows.row(a, name, null, check) {
                if (!selected.add(i)) selected.remove(i)
                check.on = i in selected
                check.contentDescription = label(if (check.on) R.string.yes else R.string.no)
                update()
            }
            Rows.add(group, row)
        }
        update()
        d = Windows.show(a, title, group, buttons = listOf(ok))
    }

    private fun editPreset(p: Profiles.Profile, category: ProfileCategory) {
        val draft = Profiles.values(a, p.id, category).toMutableMap()
        val fields = PresetField.forCategory(category)
        val group = Rows.group(a)
        fun paint() {
            group.removeAllViews()
            val state = CarBridge.state.value
            // Only what can apply with the profile's own choices (28/11): steering and pedal in Custom, climate
            // settings with the climate on…; shown again as soon as a choice makes them possible
            fields.filter { (it.availableIn(state) || it in draft) && app.mg4dash.system.ProfileVehicle.appliesWith(a, it, draft, state) }.forEach { f ->
                // A lane mode this car does not offer shows its equivalent; the profile keeps its value until saved
                val choice = draft[f]?.let { if (f == PresetField.LANE) app.mg4dash.car.LaneModes.equivalent(it) else it }
                val available = f.availableIn(state)
                val options = if (available) (f.optionsFor(state) + listOfNotNull(choice)).distinct() else emptyList()
                val note = when (f) {
                    PresetField.STEERING, PresetField.PEDAL -> label(R.string.dv_custom_only)
                    PresetField.ECONOMY -> if (!app.mg4dash.car.DriveSettings.enduranceSettable) label(R.string.dv_unavailable) else null
                    else -> if (!available || (state.connected && f.read(state) == null && !app.mg4dash.system.ProfileVehicle.carUnknown(f, state)))
                        label(R.string.dv_unavailable) else null
                }
                Rows.add(group, Rows.row(a, label(f.title), note, Rows.value(a, choice?.let { f.label(a, it) } ?: label(R.string.pf_keep))) {
                    val labels = listOf(label(R.string.pf_keep)) + options.map { f.label(a, it) }
                    val selected = if (choice == null) 0 else options.indexOf(choice).let { if (it >= 0) it + 1 else -1 }
                    Windows.pick(a, label(f.title), labels, selected = selected) { i ->
                        if (i == 0) draft.remove(f) else draft[f] = options[i - 1]
                        paint()
                    }
                })
            }
        }
        paint()
        lateinit var d: Dialog
        val read = Rows.ghostButton(a, label(R.string.pf_read)) {
            val now = android.os.SystemClock.uptimeMillis()
            val available = fields.mapNotNull { f ->
                val state = f.observation()?.takeIf { now - it.time < 15_000 }?.state ?: return@mapNotNull null
                f.read(state)?.takeIf { f.permitted(a, state, it) }?.let { f to it }
            }
            if (available.isEmpty()) Toasts.show(a, R.string.dv_unavailable)
            else selectMany(label(R.string.pf_read), available.map { (f, v) -> label(f.title) + " · " + f.label(a, v) }, label(R.string.pf_copy)) { indexes ->
                indexes.forEach { i -> val (f, v) = available[i]; draft[f] = v }
                paint()
            }
        }
        val save = Rows.actionButton(a, label(R.string.pf_save)) {
            Profiles.saveValues(a, p.id, category, draft); d.dismiss(); render()
        }
        // The head unit supplies its own AlertDialog frame. Give the list exactly the space
        // between our title and buttons so a drag can reach the last row on every screen size.
        val body = column().apply {
            background = Rows.windowBackground(a)
            setPadding(dp(24), 0, dp(24), dp(12))
            addView(Rows.titleBar(a, null, p.name + " · " + label(category.title)) { d.dismiss() })
            addView(scroll(group).apply {
                isScrollbarFadingEnabled = false
                // No faded edge over the last rows (02/12): the scroll bar says there is more
                isVerticalFadingEdgeEnabled = false
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(LinearLayout(a).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                addView(read)
                addView(save, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(14) })
            }, LinearLayout.LayoutParams(-1, dp(68)))
        }
        val watch = if (category == ProfileCategory.AIDS) MainScope() else null
        d = Windows.fullscreen(a, body, shown = {
            it.window?.setBackgroundDrawableResource(android.R.color.transparent)
            it.window?.setLayout(minOf(dp(1000), a.resources.displayMetrics.widthPixels - dp(32)), -1)
        }, onDismiss = { watch?.cancel() })
        watch?.launch {
            CarBridge.state.map { it.assist.keys }.distinctUntilChanged().collect { paint() }
        }
    }
}
