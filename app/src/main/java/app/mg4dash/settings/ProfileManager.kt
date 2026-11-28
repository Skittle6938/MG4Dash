package app.mg4dash.settings

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.system.*
import app.mg4dash.ui.*

/** Two independently scrollable columns, with the activation action always in reach. */
internal class ProfileManager(private val a: Activity, private val switched: () -> Unit) {
    private val left = column()
    private val right = column()
    private val footer = LinearLayout(a).apply { gravity = Gravity.END }
    private lateinit var dialog: Dialog
    private var selected = Profiles.current(a).id
    private fun dp(n: Int) = (a.resources.displayMetrics.density * n + 0.5f).toInt()
    private fun column() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private fun weighted() = LinearLayout.LayoutParams(0, -2, 1f)
    private fun label(id: Int) = a.getString(id)
    private fun scroll(box: View) = ScrollView(a).apply { addView(box); isFillViewport = false }
    private fun title(value: String) = TextView(a).apply {
        text = value; textSize = 34f; setTextColor(Themes.color(a, R.color.text_value))
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun show() {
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
            else ProfileWindow.edit(a, null) { selected = it.id; render() }
        })
        val detail = column().apply { setPadding(dp(22), 0, 0, 0) }
        detail.addView(scroll(right), LinearLayout.LayoutParams(-1, 0, 1f))
        detail.addView(footer)
        panes.addView(sidebar, LinearLayout.LayoutParams(0, -1, 0.28f))
        panes.addView(Rows.divider(a), LinearLayout.LayoutParams(dp(1), -1))
        panes.addView(detail, LinearLayout.LayoutParams(0, -1, 0.72f))
        root.addView(panes, LinearLayout.LayoutParams(-1, 0, 1f))
        render()
        dialog = Windows.fullscreen(a, root, shown = {
            it.window?.setBackgroundDrawableResource(android.R.color.transparent)
            it.window?.setLayout(-1, -1)
        })
    }

    private fun render() {
        left.removeAllViews(); right.removeAllViews(); footer.removeAllViews()
        val list = Profiles.list(a)
        val active = Profiles.current(a)
        val profile = list.find { it.id == selected } ?: active
        selected = profile.id
        list.forEach { p ->
            val row = Rows.row(a, p.name, if (p.id == active.id) label(R.string.active) else null, null, 26f) {
                selected = p.id; render()
            }
            val accent = Themes.select(a)
            row.background = if (p.id == selected) GradientDrawable().apply {
                cornerRadius = dp(12).toFloat(); setColor((accent and 0x00ffffff) or 0x33000000); setStroke(dp(2), accent)
            } else Rows.groupBackground(a)
            row.setPadding(dp(16), dp(5), dp(10), dp(5))
            left.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        val top = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(title(profile.name), weighted())
        if (list.size > 1) top.addView(Rows.actionButton(a, label(R.string.pf_copy_from)) { copyFrom(profile) })
        top.addView(Rows.ghostButton(a, "⋯") { options(profile) }.apply { contentDescription = label(R.string.pf_edit) })
        right.addView(top)
        right.addView(Rows.header(a, label(R.string.pf_on_apply)))
        ProfileCategory.values().forEach { category ->
            val sw = SwitchView(a).apply {
                on = Profiles.enabled(a, selected, category)
                fun describe() { contentDescription = a.getString(R.string.pf_toggle, label(category.title)) + " · " + label(if (on) R.string.st_on else R.string.st_off) }
                describe()
                setOnClickListener { on = !on; Profiles.enable(a, selected, category, on); describe() }
            }
            val controls = LinearLayout(a).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(sw)
                addView(Rows.chevron(a), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(22) })
            }
            val owner = Profiles.dashboardOwner(a)
            val summary = if (category == ProfileCategory.DASHBOARD) {
                if (owner.id != active.id) a.getString(R.string.pf_visible, owner.name) else null
            } else Profiles.values(a, selected, category).entries.take(2)
                .joinToString(" · ") { (f, v) -> label(f.title) + " " + f.label(a, v) }.ifEmpty { null }
            val row = Rows.row(a, label(category.title), summary, controls, 26f) { category(profile, category) }
            val icon = when (category) {
                ProfileCategory.DASHBOARD -> R.drawable.ic_home
                ProfileCategory.DRIVING -> R.drawable.ic_car
                ProfileCategory.AIDS -> R.drawable.ic_sc_adas
                ProfileCategory.COMFORT -> R.drawable.ic_seat_heat_0
            }
            row.addView(ImageView(a).apply { setImageResource(icon); setColorFilter(Themes.color(a, R.color.text_title)) },
                0, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(18) })
            row.background = Rows.groupBackground(a)
            row.setPadding(dp(16), dp(5), dp(16), dp(5))
            right.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        footer.addView(Rows.actionButton(a, label(if (active.id == selected) R.string.pf_reapply else R.string.pf_activate)) {
            dialog.dismiss()
            if (Profiles.switchTo(a, selected, "manager")) switched()
            Toasts.show(a, a.getString(R.string.pf_switched, profile.name))
        }.apply {
            val accent = Themes.select(a)
            textSize = 22f
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(accent) }
            setTextColor(if (androidx.core.graphics.ColorUtils.calculateLuminance(accent) > 0.18)
                android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        })
    }

    private fun options(p: Profiles.Profile) {
        val ids = listOf(R.string.pf_edit, R.string.pf_duplicate, R.string.pf_delete)
        Windows.pick(a, p.name, ids.map(::label)) { index -> when (index) {
            0 -> ProfileWindow.edit(a, p) { render() }
            1 -> if (Profiles.list(a).size >= Profiles.MAX) Toasts.show(a, R.string.pf_refused_full)
                 else ProfileWindow.edit(a, null, duplicate = p) { selected = it.id; render() }
            2 -> if (Profiles.list(a).size == 1) Toasts.show(a, R.string.pf_refused_last)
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
            fields.forEach { f ->
                val state = CarBridge.state.value
                val choice = draft[f]
                val options = (f.optionsFor(state) + listOfNotNull(choice)).distinct()
                val note = when (f) {
                    PresetField.STEERING, PresetField.PEDAL -> label(R.string.dv_custom_only)
                    PresetField.ECONOMY -> if (!app.mg4dash.car.DriveSettings.enduranceSettable) label(R.string.dv_unavailable) else null
                    else -> if (state.connected && f.read(state) == null) label(R.string.dv_unavailable) else null
                }
                Rows.add(group, Rows.row(a, label(f.title), note, Rows.value(a, choice?.let { f.label(a, it) } ?: label(R.string.pf_keep))) {
                    val labels = listOf(label(R.string.pf_keep)) + options.map { f.label(a, it) }
                    Windows.pick(a, label(f.title), labels, selected = choice?.let { options.indexOf(it) + 1 } ?: 0) { i ->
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
        d = Windows.show(a, p.name + " · " + label(category.title), group, buttons = listOf(read, save))
    }
}
