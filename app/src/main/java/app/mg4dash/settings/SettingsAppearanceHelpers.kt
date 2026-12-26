package app.mg4dash.settings

import android.app.AlertDialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import app.mg4dash.R
import app.mg4dash.ui.Rows
import app.mg4dash.ui.windowTextSize

/** "Français · km · bar · 24 h": what is shown now, the language marked Auto when it follows the car. */
internal fun SettingsActivity.formatsSummary(): String {
    val lang = app.mg4dash.system.AppLanguage.shownName(this) +
        if (app.mg4dash.system.AppLanguage.chosen(this).isEmpty()) " (" + getString(R.string.st_mode_auto_short) + ")" else ""
    val miles = app.mg4dash.system.Units.miles(this)
    val pressure = listOf("bar", "psi", "kPa")[(prefs.pressureUnit.let { if (it == 0) (if (miles) 2 else 1) else it } - 1).coerceIn(0, 2)]
    return listOf(lang, app.mg4dash.system.Units.distUnit(this), pressure, if (prefs.clock12) "12 h" else "24 h").joinToString(" · ")
}

/** The Language and formats window; a new language: MG4Dash shown again in it (home rebuilt, Settings reopened). */
internal fun SettingsActivity.languageAndFormats(refresh: () -> Unit) {
    val before = app.mg4dash.system.AppLanguage.chosen(this)
    val codes = listOf("") + app.mg4dash.system.AppLanguage.CODES
    val popup = app.mg4dash.ui.OptionsPopup(this, getString(R.string.st_lang_formats), R.drawable.ic_web)
    popup.choice(getString(R.string.st_language), getString(R.string.st_language_desc),
        listOf(getString(R.string.st_language_auto)) + app.mg4dash.system.AppLanguage.NAMES,
        { codes.indexOf(prefs.appLanguage).coerceAtLeast(0) }) { prefs.appLanguage = codes[it] }
    popup.choice(getString(R.string.st_units), null, listOf(getString(R.string.st_units_car), "km · kWh/100 km", "miles · mi/kWh"), { prefs.units }) { prefs.units = it }
    popup.choice(getString(R.string.st_pressure), null, listOf(getString(R.string.st_mode_auto_short), "bar", "psi", "kPa"), { prefs.pressureUnit }) { prefs.pressureUnit = it }
    popup.choice(getString(R.string.st_clock), null, listOf(R.string.st_clock_24, R.string.st_clock_12).map { getString(it) }, { if (prefs.clock12) 1 else 0 }) { prefs.clock12 = it == 1 }
    popup.show {
        if (app.mg4dash.system.AppLanguage.chosen(this) == before) { refresh(); return@show }
        app.mg4dash.system.AppLanguage.applyToApp(applicationContext)
        app.mg4dash.weather.WeatherRepo.refreshNow(applicationContext)
        // Home and Settings built again in the new language, Settings on top as it was
        startActivities(arrayOf(
            Intent(this, app.mg4dash.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            Intent(this, SettingsActivity::class.java)))
        overridePendingTransition(0, 0)
    }
}

/**
 * The driver's own pictures (images-fond): home's in the dark and light looks, and the widgets' background opacity
 * over them. The screen's size is in the window where they are picked.
 */
internal fun SettingsActivity.picturesSetting(parent: LinearLayout) {
    val B = app.mg4dash.system.Backgrounds
    pictureRow(parent, app.mg4dash.system.Backgrounds.Kind.HOME_DARK, R.string.bg_home_dark)
    pictureRow(parent, app.mg4dash.system.Backgrounds.Kind.HOME_LIGHT, R.string.bg_home_light)
    val pcts = B.OPACITIES
    val op = dropdown(parent, getString(R.string.bg_opacity), pcts.map { "$it %" }, { pcts.indexOf(B.opacity(this)).coerceAtLeast(0) }) {
        B.setOpacity(this, pcts[it]); onThemeChanged()
    }
    // Only over a home picture: greyed with the plain colours
    val any = B.home(this, false) != null || B.home(this, true) != null
    (op.parent as? View)?.let { it.alpha = if (any) 1f else 0.4f; it.isEnabled = any }
}

/** One picture: what is used now, its window on a touch. */
internal fun SettingsActivity.pictureRow(parent: LinearLayout, kind: app.mg4dash.system.Backgrounds.Kind, label: Int) {
    val now = getString(when {
        app.mg4dash.system.Backgrounds.file(this, kind) != null -> R.string.bg_own
        kind == app.mg4dash.system.Backgrounds.Kind.SPLASH -> R.string.bg_logo
        else -> R.string.bg_plain
    })
    Rows.add(parent, Rows.row(pageContext, getString(label), null, Rows.value(pageContext, now)) { pickPicture(kind, getString(label)) })
}

/** The pictures of the stick, as thumbnails, and MG4Dash's own first: the one touched becomes [kind]'s. */
internal fun SettingsActivity.pickPicture(kind: app.mg4dash.system.Backgrounds.Kind, title: String) {
    val B = app.mg4dash.system.Backgrounds
    val files = B.onStick(this)
    val available = Rows.windowWidth(this, 1000) - dp(64)
    val columns = (available / dp(190)).coerceIn(1, 4)
    val grid = GridLayout(this).apply { columnCount = columns }
    lateinit var d: AlertDialog
    val (sw, sh) = B.screen(this)
    val tw = (available / columns - dp(30)).coerceAtMost(dp(200))
    val th = tw * sh / sw
    fun tile(label: String, thumb: ImageView.() -> Unit, onPick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)); isClickable = true
        setBackgroundResource(R.drawable.bg_button)
        addView(ImageView(this@pickPicture).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(color(R.color.text_disabled)); thumb()
        }, LinearLayout.LayoutParams(tw, th))
        addView(TextView(this@pickPicture).apply {
            text = label; setTextColor(color(R.color.text_value)); windowTextSize(20f)
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, dp(6), 0, 0)
        }, LinearLayout.LayoutParams(tw, -2))
        setOnClickListener { d.dismiss(); onPick() }
        grid.addView(this, GridLayout.LayoutParams().apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
    }
    tile(getString(if (kind == app.mg4dash.system.Backgrounds.Kind.SPLASH) R.string.bg_logo else R.string.bg_plain), {
        setImageDrawable(ContextCompat.getDrawable(this@pickPicture, R.drawable.bg_root))
    }) { Thread { B.clear(this, kind); runOnUiThread { onThemeChanged() } }.start() }
    for (f in files) tile(f.name, {
        val iv = this
        Thread {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.absolutePath, o)
            var s = 1; while (o.outWidth / (s * 2) >= tw && o.outHeight / (s * 2) >= th) s *= 2
            val bmp = try { BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = s }) } catch (_: Throwable) { null }
            if (bmp != null) iv.post { iv.setImageBitmap(bmp) }
        }.start()
    }) {
        app.mg4dash.ui.Toasts.show(this, getString(R.string.bg_copying))
        Thread {
            val ok = try { B.choose(this, kind, f) } catch (e: Throwable) { app.mg4dash.system.Log.e("Backgrounds", "choose ${f.name}", e); false }
            runOnUiThread { if (ok) onThemeChanged() else app.mg4dash.ui.Toasts.show(this, getString(R.string.bg_failed)) }
        }.start()
    }
    val content = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        if (files.isEmpty()) addView(TextView(this@pickPicture).apply {
            text = getString(R.string.bg_none); setTextColor(color(R.color.text_sub)); windowTextSize(20f)
            setPadding(dp(6), dp(4), dp(6), dp(10))
        })
        addView(grid, LinearLayout.LayoutParams(-2, -2))
    }
    d = app.mg4dash.ui.Windows.show(this, title, content, sub = getString(R.string.bg_screen, sw, sh), widthDp = 1000)
}

/**
 * Row of colour dots (the first five, and the chosen one when it comes from the grid), circled in white when
 * chosen; "More colours…" opens the grid of all 24 (24/11).
 */
internal fun SettingsActivity.swatches(parent: LinearLayout, colors: IntArray, selected: Int, title: String, onPick: (Int) -> Unit) {
    val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    val shown = (0 until app.mg4dash.ui.Themes.FIRST_SWATCHES) + listOfNotNull(selected.takeIf { it >= app.mg4dash.ui.Themes.FIRST_SWATCHES })
    shown.forEachIndexed { k, i ->
        r.addView(dot(colors[i], i == selected) { if (i != selected) onPick(i) }, LinearLayout.LayoutParams(dp(56), dp(56)).apply { if (k > 0) leftMargin = dp(14) })
    }
    parent.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    parent.addView(TextView(pageContext).apply {
        text = getString(R.string.st_more_colors) + "  ›"; setTextColor(app.mg4dash.ui.Themes.select(this@swatches)); windowTextSize(20f)
        minHeight = dp(Rows.CONTROL_DP); gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, dp(14), 0); app.mg4dash.ui.Rows.touchable(this)
        setOnClickListener { colorGridUi(colors, selected, title, onPick) }
    }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4); bottomMargin = dp(6) })
}

internal fun SettingsActivity.dot(c: Int, chosen: Boolean, onClick: () -> Unit) = View(this).apply {
    background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(c)
        setStroke(dp(if (chosen) 4 else 1), if (chosen) color(R.color.text_value) else 0xFF4A5366.toInt())
    }
    contentDescription = String.format("#%06X", c and 0xFFFFFF)
    isClickable = true
    setOnClickListener { onClick() }
}

/** All 24 colours in the settings' window, six by row: a touch picks one and closes it. */
internal fun SettingsActivity.colorGridUi(colors: IntArray, selected: Int, title: String, onPick: (Int) -> Unit) {
    lateinit var d: AlertDialog
    val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
    colors.toList().chunked(6).forEachIndexed { rowIndex, line ->
        val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        line.forEachIndexed { k, c ->
            val i = rowIndex * 6 + k
            r.addView(dot(c, i == selected) { d.dismiss(); if (i != selected) onPick(i) }, LinearLayout.LayoutParams(dp(72), dp(72)).apply { setMargins(dp(14), dp(10), dp(14), dp(10)) })
        }
        grid.addView(r, LinearLayout.LayoutParams(-1, -2))
    }
    val group = app.mg4dash.ui.Rows.group(this).apply { addView(grid, LinearLayout.LayoutParams(-1, -2)) }
    d = app.mg4dash.ui.Windows.show(this, title, group, widthDp = 820)
}

/**
 * Recent web engine (#98): the car's WebView or Chromium 138 for the web app card, downloaded from the
 * MG4Dash-WebView repository; the way back to the car's own. Only on head units that can take it.
 */
internal fun SettingsActivity.webEngine(parent: LinearLayout): Boolean {
    val we = app.mg4dash.system.WebEngine
    if (!we.installed(this) && !we.possible(this)) return false
    // Built again after an install or a revert, from the engine then in use
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    parent.addView(box, LinearLayout.LayoutParams(-1, -2))
    webEngineRows(box, null)
    return true
}

/** One line like MG4Dash's and Radio Dash's: name and state on the left, one button on the right. */
internal fun SettingsActivity.webEngineRows(box: LinearLayout, message: String?) {
    val we = app.mg4dash.system.WebEngine
    box.removeAllViews()
    val on = we.installed(this)
    fun major(v: String?) = v?.substringBefore('.') ?: "?"
    val row = updateLine(box, getString(R.string.st_web_engine_name), message ?: if (on)
        getString(R.string.st_web_engine_state_on, major(we.current(this)))
    else getString(R.string.st_web_engine_state_orig, major(we.current(this)), major(we.VERSION), we.SIZE / 1_000_000), null)
    val state = row.state
    val b = row.button
    val bar = row.bar
    b.text = if (on) getString(R.string.st_web_engine_revert) else getString(R.string.st_upd_install_ver, major(we.VERSION))
    b.tag = SettingsActivity.ALWAYS; b.visibility = View.VISIBLE
    var busy = false
    fun finished(ok: Boolean) {
        busy = false
        bar.visibility = View.GONE
        if (!ok) { state.text = getString(R.string.st_update_error); return }
        // Installed: says so; taken off: the line shows the car's own engine again
        webEngineRows(box, if (we.installed(this)) getString(R.string.st_web_engine_done) else null)
    }
    /** The install's end: done, or its real reason on the line (#180). */
    fun installed(why: app.mg4dash.system.WebEngine.Failure?) {
        if (why == null) { finished(true); return }
        // No answer yet: the install may still end, so no second one is started meanwhile
        busy = why == app.mg4dash.system.WebEngine.Failure.NoAnswer
        bar.visibility = if (busy) View.VISIBLE else View.GONE
        if (busy) bar.isIndeterminate = true
        state.text = when (why) {
            is app.mg4dash.system.WebEngine.Failure.Space -> getString(R.string.st_web_engine_space, why.needMb, why.freeMb)
            is app.mg4dash.system.WebEngine.Failure.Refused -> getString(R.string.st_web_engine_refused, why.message)
            app.mg4dash.system.WebEngine.Failure.Download -> getString(R.string.st_update_error)
            app.mg4dash.system.WebEngine.Failure.NoAnswer -> getString(R.string.st_web_engine_no_answer)
            app.mg4dash.system.WebEngine.Failure.Busy -> getString(R.string.st_update_busy)
        }
    }
    b.setOnClickListener {
        if (busy) return@setOnClickListener
        if (on) {
            app.mg4dash.ui.Windows.confirm(this, getString(R.string.st_web_engine_revert_ok), getString(R.string.st_web_engine_revert_confirm), getString(R.string.st_web_engine_revert_ok), danger = false) {
                busy = true; bar.visibility = View.VISIBLE; bar.isIndeterminate = true; we.revert(this) { finished(it) }
            }
            return@setOnClickListener
        }
        if (app.mg4dash.system.DataUsage.updatesBlocked(this)) { state.text = getString(R.string.du_updates_wait); return@setOnClickListener }
        app.mg4dash.ui.Windows.confirm(this, getString(R.string.st_update_install), getString(R.string.st_web_engine_confirm, we.VERSION, we.SIZE / 1_000_000), getString(R.string.st_update_install), danger = false) {
                busy = true
                we.install(this, { step, pct ->
                    runOnUiThread {
                        state.text = when (step) {
                            app.mg4dash.system.WebEngine.Step.DOWNLOAD -> {
                                bar.visibility = View.VISIBLE
                                bar.isIndeterminate = false
                                bar.progress = pct
                                withVersion(major(we.VERSION), getString(R.string.st_update_downloading, pct))
                            }
                            app.mg4dash.system.WebEngine.Step.INSTALL -> {
                                bar.visibility = View.VISIBLE
                                bar.isIndeterminate = true
                                withVersion(major(we.VERSION), getString(R.string.st_update_installing))
                            }
                        }
                    }
                }) { installed(it) }
            }
    }
}

/**
 * Smart brightness (20/11, mockup v3): compact lines, the text on the left and small buttons on the right.
 * The automatic mode, Android's own (default) or the smart one; the learnt curve, shown on demand for the dark or
 * the light look and edited by hand; a long press on the graph erases this curve or both of this profile.
 */
internal fun SettingsActivity.brightnessSetting(p: LinearLayout) {
    val smart = app.mg4dash.brightness.SmartBrightness
    // The same buttons as everywhere (24/11: they were smaller here)
    fun small(v: TextView) = v.apply {
        windowTextSize(app.mg4dash.ui.Rows.BUTTON_SP); minWidth = 0; minimumWidth = 0
        setPadding(dp(20), 0, dp(20), 0)
    }
    /** A line: [title] and [sub] on the left, [views] on the right; returns the sub text. */
    fun line(parent: LinearLayout, title: String, sub: String?, vararg views: View, help: Rows.Help? = null): TextView {
        val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(app.mg4dash.ui.Rows.ROW_DP); setPadding(0, dp(12), 0, dp(12)) }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val label = TextView(pageContext).apply {
            text = title; windowTextSize(Rows.TITLE_SP); setTextColor(color(R.color.text_value))
        }
        texts.addView(help?.heading(label) ?: label)
        val s = TextView(pageContext).apply {
            text = sub ?: ""; windowTextSize(app.mg4dash.ui.Rows.SUB_SP); setTextColor(color(R.color.text_sub))
            visibility = if (sub == null) View.GONE else View.VISIBLE
        }
        texts.addView(s)
        l.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(12) })
        views.forEach { v -> l.addView(v, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }) }
        parent.addView(l, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        return s
    }
    // The mode
    val modeBtns = choiceButtons(listOf(getString(R.string.br_original), getString(R.string.br_smart)), { if (smart.enabled(this)) 1 else 0 }) { i ->
        smart.setEnabled(this, i == 1)
    }.onEach { small(it) }
    ContextCompat.getDrawable(this, R.drawable.ic_smart)?.mutate()?.let { star ->
        star.setTint(color(R.color.text_value)); star.setBounds(0, 0, dp(18), dp(18))
        modeBtns[1].text = SpannableString("*" + getString(R.string.br_smart)).apply {
            setSpan(app.mg4dash.ui.CenteredIconSpan(star, dp(6)), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    val autoTitle = getString(R.string.br_auto)
    val autoHelp = Rows.Help(this, autoTitle, getString(R.string.br_auto_desc), pageContext)
    line(p, autoTitle, null, *modeBtns, help = autoHelp)
    p.addView(autoHelp.caption(topDp = 6, bottomDp = 2))
    // The learnt curve: the current look's at first, the other one by Sombre | Clair (its own curve, edited too)
    val activeLight = smart.isLight(this)
    var shownLight = activeLight
    fun countText() = getString(R.string.br_curve_counts, smart.curve(this, false).points.size, smart.curve(this, true).points.size)
    lateinit var deleteBtn: View
    lateinit var view: app.mg4dash.brightness.CurveView
    val looks = choiceButtons(listOf(getString(R.string.br_look_dark), getString(R.string.br_look_light)).mapIndexed { i, s ->
        if ((i == 1) == activeLight) "$s  •" else s   // the active look's mark
    }, { if (shownLight) 1 else 0 }) { i -> shownLight = i == 1; view.set(smart.curve(this, shownLight)) }.onEach { small(it) }
    val seg = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
    looks.forEachIndexed { i, b -> seg.addView(b, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = dp(4) }) }
    lateinit var showBtn: Button
    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    showBtn = small(button(getString(R.string.br_curve_show)) {
        val open = box.visibility != View.VISIBLE
        box.visibility = if (open) View.VISIBLE else View.GONE
        seg.visibility = box.visibility
        showBtn.text = getString(if (open) R.string.br_curve_hide else R.string.br_curve_show)
        if (open) view.set(smart.curve(this, shownLight))
    }) as Button
    val curveTitle = getString(R.string.br_curve)
    val curveHelp = Rows.Help(this, curveTitle, getString(R.string.br_curve_hint), pageContext)
    val learnt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val count = line(learnt, curveTitle, countText(), seg, showBtn, help = curveHelp)
    view = app.mg4dash.brightness.CurveView(pageContext, smart.curve(this, shownLight), { smart.levelNow(this) },
        onChange = { c -> smart.save(this, c, shownLight); count.text = countText() },
        onSelect = { on -> deleteBtn.isEnabled = on; deleteBtn.alpha = if (on) 1f else 0.4f })
    view.onLongPress = {
        app.mg4dash.ui.SourceMenu.ask(this, view, getString(R.string.br_erase_title), getString(R.string.br_erase_msg),
            listOf(getString(R.string.br_erase_this), getString(R.string.br_erase_all))) { i ->
            if (i == 0) smart.resetLook(this, shownLight) else smart.reset(this, all = true)
            view.set(smart.curve(this, shownLight)); count.text = countText()
        }
    }
    box.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    deleteBtn = small(button(getString(R.string.br_point_delete)) { view.deleteSelected() }).apply { isEnabled = false; alpha = 0.4f }
    box.addView(LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(12), 0, dp(12))
        addView(curveHelp.caption(),
            LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) })
        addView(deleteBtn)
    }, LinearLayout.LayoutParams(-1, -2))
    learnt.addView(box, LinearLayout.LayoutParams(-1, -2))
    // Last: shown in Advanced only
    p.addView(learnt, LinearLayout.LayoutParams(-1, -2))
}
