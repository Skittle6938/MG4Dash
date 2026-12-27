package app.mg4dash.radar

import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.windowTextSize
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.system.DataUsage
import app.mg4dash.system.Prefs
import app.mg4dash.system.Units
import app.mg4dash.ui.OptionsPopup
import app.mg4dash.ui.Rows
import app.mg4dash.ui.SourceMenu
import app.mg4dash.ui.SwitchView
import app.mg4dash.ui.Themes
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The whole alerter in the cards' options window (24/11, once a page with two tabs): Alertes on the left
 * (thresholds, display, each alert's sound), Données on the right (usual trips, while driving, storage) and the
 * OpenStreetMap licence. Same rows as the settings ([Rows]); the window scrolls when it is taller than the screen.
 */
class RadarPage(private val a: Activity, private val prefs: Prefs) {
    private val d = a.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private fun col(res: Int) = Themes.color(a, res)
    private val sel get() = Themes.select(a)
    private val medium = app.mg4dash.ui.Fonts.medium
    private var correction: TextView? = null
    /** Repaints done by the preparation's progress and the storage figures. */
    private val refreshers = ArrayList<() -> Unit>()

    /** The content of the window: two columns in a scrolling area no taller than the screen. */
    fun window(): View {
        val cols = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        cols.addView(alerts(), LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(14) })
        cols.addView(data(), LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14) })
        val screen = a.resources.displayMetrics.heightPixels
        refresh()
        return object : ScrollView(a) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(screen - dp(150), View.MeasureSpec.AT_MOST))
        }.apply { isVerticalScrollBarEnabled = true; addView(cols) }
    }

    /** The preparation's progress and the storage figures, again (live). */
    fun refresh() {
        refreshers.forEach { it() }
        refreshSpeedCorrection()
    }

    fun refreshSpeedCorrection() {
        correction?.text = RadarRepo.speedCorrection(a)?.let { value ->
            val format = java.text.NumberFormat.getPercentInstance(a.resources.configuration.locales[0]).apply { maximumFractionDigits = 1 }
            when {
                value <= -0.05f -> "−" + format.format(-value / 100f)
                value >= 0.05f -> "+" + format.format(value / 100f)
                else -> format.format(0f)
            }
        } ?: "—"
    }

    companion object {
        const val WIDTH_DP = 1800

        /** The alerter's window, from its card, its shortcut tile and Settings › Car. */
        fun show(a: Activity, closed: () -> Unit = {}): OptionsPopup =
            OptionsPopup(a, a.getString(R.string.st_rad_title), R.drawable.ic_radar).content(live(a), WIDTH_DP).also { it.show(closed) }

        /** The window's content, following the preparation while it is on screen. */
        fun live(a: Activity): View {
            val page = RadarPage(a, Prefs(a))
            return page.window().apply {
                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    private var scope: kotlinx.coroutines.CoroutineScope? = null
                    override fun onViewAttachedToWindow(v: View) {
                        scope?.cancel()
                        scope = kotlinx.coroutines.MainScope().also { s ->
                            s.launch { RadarRepo.prepare.collect { page.refresh() } }
                            s.launch { while (true) { kotlinx.coroutines.delay(1_000); page.refresh() } }
                        }
                    }
                    override fun onViewDetachedFromWindow(v: View) { scope?.cancel(); scope = null }
                })
            }
        }
    }

    // ── Building blocks ──

    private fun text(s: String, sp: Float, color: Int, face: Typeface = Typeface.DEFAULT) = TextView(a).apply {
        text = s; windowTextSize(sp.coerceAtLeast(Rows.SUB_SP)); setTextColor(col(color)); typeface = face
    }

    private fun section(parent: LinearLayout, title: String, help: Rows.Help? = null): LinearLayout {
        val heading = Rows.header(a, title)
        parent.addView(help?.heading(heading) ?: heading)
        return Rows.group(a).also { parent.addView(it, LinearLayout.LayoutParams(-1, -2)) }
    }

    private fun toggleRow(group: LinearLayout, title: String, sub: String?, get: () -> Boolean, set: (Boolean) -> Unit) {
        val sw = SwitchView(a).apply { on = get() }
        Rows.add(group, Rows.rowWithHelp(a, title, sub, sw) { set(!get()); sw.on = get() })
    }

    private fun infoRow(group: LinearLayout, title: String, sub: String?, value: TextView) {
        value.apply { windowTextSize(20f); setTextColor(col(R.color.text_value)); gravity = Gravity.END }
        Rows.add(group, Rows.row(a, title, sub, value, null))
    }

    private fun repLabel(sec: Int) = if (sec == 0) a.getString(R.string.st_rad_rep_never) else app.mg4dash.ui.Stepper.duration(sec)

    // ── Alertes ──

    private fun alerts(): LinearLayout {
        val column = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val unit = Units.speedUnit(a)
        val modes = ThresholdMode.entries
        // Thresholds: the unit, then the light and strong margins (both bands in mixed mode)
        val th = section(column, a.getString(R.string.rp_thresholds))
        val seg = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; background = Rows.groupBackground(a).apply { setColor(col(R.color.button_idle)) }; setPadding(dp(4), dp(4), dp(4), dp(4)) }
        val segChips = listOf(unit, "%", a.getString(R.string.rp_mixed)).map { l ->
            TextView(a).apply { text = l; gravity = Gravity.CENTER; windowTextSize(Rows.BUTTON_SP); setPadding(dp(16), 0, dp(16), 0) }
        }
        val margins = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun paintSeg() = segChips.forEachIndexed { i, c ->
            val on = i == prefs.radarThresholdMode.ordinal
            c.setTextColor(if (on) Soft.onLit(a, sel) else col(R.color.text_sub))
            c.background = if (on) GradientDrawable().apply { corners(a, dp(12).toFloat(), 24); setColor(Soft.lit(a, (sel and 0x00FFFFFF) or 0x24000000)); edge(a, dp(2), sel) } else null
        }
        fun showMargins() {
            margins.removeAllViews()
            val mixed = prefs.radarThresholdMode == ThresholdMode.MIXED
            val bands = if (mixed) listOf(false, true) else listOf(prefs.radarThresholdMode == ThresholdMode.PERCENT)
            for (percent in bands) for (strong in listOf(false, true)) {
                val suffix = if (percent) "%" else if (mixed) "km/h" else unit
                val title = a.getString(if (strong) R.string.rp_strong_over else R.string.rp_light_over)
                val band = if (mixed) a.getString(if (percent) R.string.rp_from_100 else R.string.rp_under_100) else null
                // Any value (24/11, once a list): − and +, or typed
                val st = app.mg4dash.ui.Stepper(a, 0, if (percent) 30 else 30, label = { "+$it $suffix" }, typedTitle = title,
                    get = { kotlin.math.round(prefs.radarMargin(strong, percent, mixed)).toInt() }) { prefs.setRadarMargin(strong, percent, mixed, it.toFloat()) }
                Rows.add(margins, Rows.row(a, title, band, st.view, null))
            }
            // The margins' rows move into the group, after the unit's row
            while (th.childCount > 1) th.removeViewAt(th.childCount - 1)
            (0 until margins.childCount).map { margins.getChildAt(it) }.also { margins.removeAllViews() }.filter { it.tag == Rows.TAG_ROW }.forEach { Rows.add(th, it) }
            correctionRow(th)
        }
        segChips.forEachIndexed { i, c ->
            c.setOnClickListener { prefs.radarThresholdMode = modes[i]; paintSeg(); showMargins() }
            seg.addView(c, LinearLayout.LayoutParams(-2, dp(Rows.CONTROL_DP)).apply { if (i > 0) leftMargin = dp(4) })
        }
        paintSeg()
        Rows.add(th, Rows.row(a, a.getString(R.string.rp_threshold_unit), null, seg, null))
        showMargins()
        // Display
        val show = section(column, a.getString(R.string.rp_display))
        toggleRow(show, a.getString(R.string.rp_visual), a.getString(R.string.rp_visual_sub), { prefs.radarVisual }) { prefs.radarVisual = it }
        val mapSeg = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Rows.groupBackground(a).apply { setColor(col(R.color.button_idle)) }
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val mapModes = listOf(SpeedBubble.MODE_OFF, SpeedBubble.MODE_FULL, SpeedBubble.MODE_RADAR_ONLY)
        val mapChips = listOf(R.string.rp_on_map_off, R.string.rp_on_map_full, R.string.rp_on_map_radar_only).map { res ->
            TextView(a).apply {
                text = a.getString(res); gravity = Gravity.CENTER; maxLines = 1
                isFocusable = true; windowTextSize(Rows.BUTTON_SP); setPadding(dp(14), 0, dp(14), 0)
            }
        }
        fun paintMapSeg() = mapChips.forEachIndexed { i, c ->
            val on = mapModes[i] == prefs.radarOnMapMode
            c.setTextColor(if (on) Soft.onLit(a, sel) else col(R.color.text_sub))
            c.background = if (on) GradientDrawable().apply {
                corners(a, dp(12).toFloat(), 24)
                setColor(Soft.lit(a, (sel and 0x00FFFFFF) or 0x24000000))
                edge(a, dp(2), sel)
            } else null
        }
        mapChips.forEachIndexed { i, c ->
            c.setOnClickListener { prefs.radarOnMapMode = mapModes[i]; paintMapSeg() }
            mapSeg.addView(c, LinearLayout.LayoutParams(-2, dp(Rows.CONTROL_DP)).apply { if (i > 0) leftMargin = dp(4) })
        }
        paintMapSeg()
        Rows.add(show, Rows.rowWithHelp(a, a.getString(R.string.rp_on_map), a.getString(R.string.rp_on_map_sub), mapSeg, null))
        toggleRow(show, a.getString(R.string.rp_banner), a.getString(R.string.rp_banner_sub), { prefs.radarBanner }) { prefs.radarBanner = it }
        // Each alert's sound: the sound on the row, its volume and repeat by touching the row
        val soundTitle = a.getString(R.string.rp_sounds)
        val soundHelp = Rows.Help(a, soundTitle, a.getString(R.string.rp_sounds_note))
        val snd = section(column, soundTitle, soundHelp)
        val sounds = RadarAlert.Sound.values().toList()
        val soundNames = sounds.map { a.getString(it.label) }
        listOf(
            Triple(RadarAlert.Kind.APPROACH, R.string.rp_kind_approach to R.string.rp_kind_approach_sub, col(R.color.accent_action)),
            Triple(RadarAlert.Kind.LIGHT, R.string.rp_kind_light to R.string.rp_kind_light_sub, col(R.color.accent_heat)),
            Triple(RadarAlert.Kind.STRONG, R.string.rp_kind_strong to R.string.rp_kind_strong_sub, col(R.color.accent_danger)),
            Triple(RadarAlert.Kind.ZONE, R.string.rp_kind_zone to R.string.rp_kind_zone_sub, 0xFFFF1744.toInt()),
        ).forEach { (k, names, color) ->
            val soundValue = Rows.value(a, soundNames[sounds.indexOf(prefs.radarSoundOf(k))])
            val vol = text("", 17f, R.color.text_sub).apply { gravity = Gravity.END }
            fun paint() {
                soundValue.text = soundNames[sounds.indexOf(prefs.radarSoundOf(k))] + "  ▾"
                val on = prefs.radarSoundOf(k) != RadarAlert.Sound.NONE
                vol.text = if (on) "${prefs.radarVolume(k)} %" + (if (k != RadarAlert.Kind.APPROACH) "\n" + repLabel(prefs.radarRepeat(k)) else "") else ""
            }
            val right = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            soundValue.setOnClickListener { v -> SourceMenu.choose(a, v, soundNames, sounds.indexOf(prefs.radarSoundOf(k))) { prefs.setRadarSoundOf(k, sounds[it]); paint() } }
            right.addView(soundValue)
            right.addView(vol, LinearLayout.LayoutParams(dp(150), -2).apply { leftMargin = dp(14) })
            right.addView(TextView(a).apply {
                text = "▶"; gravity = Gravity.CENTER; windowTextSize(20f); setTextColor(sel)
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; if (Soft.on(a)) setColor(col(R.color.button_pressed)); edge(a, dp(2), sel) }
                contentDescription = a.getString(R.string.rp_play)
                setOnClickListener { RadarAlert.play(a, k) }
            }, LinearLayout.LayoutParams(dp(Rows.CONTROL_DP), dp(Rows.CONTROL_DP)).apply { leftMargin = dp(14) })
            val row = Rows.row(a, a.getString(names.first), a.getString(names.second), right) {
                // Its volume (and how often it repeats), in a small window over this one
                val w = OptionsPopup(a, a.getString(names.first))
                    .slider(a.getString(R.string.rp_col_volume), 100, { prefs.radarVolume(k) }, { "$it %" }, { prefs.radarSoundOf(k) != RadarAlert.Sound.NONE }) {
                        prefs.setRadarVolume(k, it); RadarAlert.play(a, k)
                    }
                // Every so many seconds while the alert lasts, 0: once (24/11, any value)
                if (k != RadarAlert.Kind.APPROACH) w.stepper(a.getString(R.string.rp_col_repeat), a.getString(R.string.rp_repeat_sub),
                    app.mg4dash.ui.Stepper(a, 0, 600, step = app.mg4dash.ui.Stepper::durationStep, label = { repLabel(it) },
                        typedTitle = a.getString(R.string.rp_col_repeat), parse = app.mg4dash.ui.Stepper::parseDuration,
                        get = { prefs.radarRepeat(k) }) { prefs.setRadarRepeat(k, it) })
                w.show { paint() }
            }
            row.addView(View(a).apply { background = GradientDrawable().apply { cornerRadius = dp(4).toFloat(); setColor(color) } },
                0, LinearLayout.LayoutParams(dp(16), dp(16)).apply { rightMargin = dp(14) })
            paint()
            Rows.add(snd, row)
        }
        column.addView(soundHelp.caption(topDp = 10))
        return column
    }

    private fun correctionRow(group: LinearLayout) {
        correction = TextView(a)
        infoRow(group, a.getString(R.string.rp_gps_correction), a.getString(R.string.rp_gps_correction_sub), correction!!)
        refreshSpeedCorrection()
    }

    // ── Données ──

    private fun data(): LinearLayout {
        val column = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        // Usual trips: the radius (and what it costs), the preparation's progress and its button
        val trips = section(column, a.getString(R.string.rp_trips))
        fun estimate(): String = RadarRepo.prepareEstimate(prefs.radarPrepareKm).let { e ->
            a.getString(R.string.st_rad_estimate, e.boxes, DataUsage.format(a, e.download), DataUsage.format(a, e.kept), e.minutes)
        }
        lateinit var radiusRow: LinearLayout
        val radius = app.mg4dash.ui.Stepper(a, RadarRepo.PREPARE_MIN_KM, RadarRepo.PREPARE_MAX_KM, step = { _, _ -> 5 }, label = { "$it km" },
            typedTitle = a.getString(R.string.rp_radius), get = { prefs.radarPrepareKm }) { prefs.radarPrepareKm = it; refresh() }
        radiusRow = Rows.row(a, a.getString(R.string.rp_radius), estimate(), radius.view, null).also { Rows.add(trips, it) }
        refreshers += { ((radiusRow.getChildAt(0) as LinearLayout).getChildAt(1) as? TextView)?.text = estimate() }
        val state = text("", 19f, R.color.text_value, medium)
        val detail = text("", 14f, R.color.text_sub)
        val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = ColorStateList.valueOf(sel); progressBackgroundTintList = ColorStateList.valueOf(col(R.color.button_idle))
        }
        val texts = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(state); texts.addView(bar, LinearLayout.LayoutParams(-1, dp(10)).apply { topMargin = dp(8) })
        texts.addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        lateinit var main: TextView
        main = Rows.actionButton(a, a.getString(R.string.st_rad_prepare)) {
            if (RadarRepo.prepare.value?.running == true) RadarRepo.cancelPrepare()
            else if (!RadarRepo.prepareTrips(a)) app.mg4dash.ui.Toasts.show(a, R.string.st_rad_prepare_no)
            refresh()
        }
        val prep = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; tag = Rows.TAG_ROW; minimumHeight = dp(Rows.ROW_DP); setPadding(0, dp(12), 0, dp(12)) }
        prep.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        prep.addView(main, LinearLayout.LayoutParams(-2, dp(56)).apply { leftMargin = dp(20) })
        Rows.add(trips, prep)
        refreshers += {
            val p = RadarRepo.prepare.value
            val running = p?.running == true
            val busyLeft = p?.retryLeftS(System.currentTimeMillis())
            state.text = (if (busyLeft != null) a.getString(R.string.rp_busy,
                if (busyLeft >= 60) a.getString(R.string.rp_rep_min, ((busyLeft + 30) / 60).toInt()) else a.getString(R.string.rp_rep_s, busyLeft.toInt()))
            else a.getString(when (p?.phase) {
                RadarRepo.PrepPhase.RUNNING, RadarRepo.PrepPhase.RETRY -> R.string.rp_prep_running
                RadarRepo.PrepPhase.WAIT_WIFI -> R.string.rp_prep_wait
                RadarRepo.PrepPhase.DONE -> R.string.rp_prep_done
                RadarRepo.PrepPhase.NO_WIFI, RadarRepo.PrepPhase.CANCELLED -> R.string.rp_prep_stopped
                null -> R.string.rp_prep_none
            })) + (p?.takeIf { it.total > 0 }?.let { "   ${it.done} / ${it.total}" } ?: "")
            // Nothing run in this session: what is stored (zones, and when they were prepared)
            if (p == null) state.text = RadarRepo.storedPreparation(a, RadarRepo.cacheSize(a).first, RadarRepo.preparedAt(a))
            bar.progress = p?.takeIf { it.total > 0 }?.let { it.done * 1000 / it.total } ?: 0
            detail.text = listOfNotNull(
                p?.let { a.getString(R.string.rp_prep_detail, DataUsage.format(a, it.bytes)) },
                p?.minutesLeft?.takeIf { running }?.let { m -> a.getString(R.string.rp_prep_left, Math.max(1, m)) },
                p?.takeIf { it.failed > 0 }?.let { a.getString(R.string.rp_prep_failed, it.failed) }).joinToString(" · ")
            detail.visibility = if (detail.text.isEmpty()) View.GONE else View.VISIBLE
            // One button: Stop while it runs, Prepare otherwise (preparing again goes on where it stopped)
            main.text = a.getString(if (running) R.string.rp_stop else R.string.st_rad_prepare)
        }
        // Camera sources: OpenStreetMap and/or the official French list, merged without counting one twice
        val sources = section(column, a.getString(R.string.rp_sources))
        toggleRow(sources, a.getString(R.string.rp_src_osm), a.getString(R.string.rp_src_osm_sub), { prefs.radarSourceOsm }) {
            prefs.radarSourceOsm = it; RadarRepo.sourcesChanged(a)
        }
        toggleRow(sources, a.getString(R.string.rp_src_fr), a.getString(R.string.rp_src_fr_sub), { prefs.radarSourceFrance }) {
            prefs.radarSourceFrance = it; RadarRepo.sourcesChanged(a)
        }
        // While driving
        val driving = section(column, a.getString(R.string.rp_driving))
        toggleRow(driving, a.getString(R.string.st_rad_wifi), a.getString(R.string.rp_wifi_sub), { prefs.radarWifiOnly }) { prefs.radarWifiOnly = it }
        val day = a.getString(R.string.unit_day_short)
        val age = app.mg4dash.ui.Stepper(a, 1, 720, step = app.mg4dash.ui.Stepper::hoursStep, label = { app.mg4dash.ui.Stepper.hours(it, day) },
            typedTitle = a.getString(R.string.rp_refresh), get = { prefs.radarRefreshHours }) { prefs.radarRefreshHours = it }
        Rows.add(driving, Rows.row(a, a.getString(R.string.rp_refresh), a.getString(R.string.rp_refresh_sub), age.view, null))
        // Storage
        val storage = section(column, a.getString(R.string.rp_storage))
        val space = TextView(a); val month = TextView(a)
        infoRow(storage, a.getString(R.string.rp_space), a.getString(R.string.rp_space_sub), space)
        infoRow(storage, a.getString(R.string.rp_month), a.getString(R.string.rp_month_sub), month)
        refreshers += {
            val (n, bytes) = RadarRepo.cacheSize(a)
            space.text = a.getString(R.string.rp_space_val, DataUsage.format(a, bytes), n)
            val s = DataUsage.last
            month.text = a.getString(R.string.rp_month_val, DataUsage.format(a, s?.of(DataUsage.Use.RADARS, true, false) ?: 0L),
                DataUsage.format(a, s?.of(DataUsage.Use.RADARS, false, true) ?: 0L))
        }
        val clear = Rows.actionButton(a, a.getString(R.string.opt_clear), danger = true) {
            app.mg4dash.ui.Windows.confirm(a, a.getString(R.string.st_rad_clear), a.getString(R.string.st_rad_clear_msg, DataUsage.format(a, RadarRepo.cacheSize(a).second)),
                a.getString(R.string.st_rad_clear_btn)) { RadarRepo.clearCache(a); space.postDelayed({ refresh() }, 500) }
        }
        Rows.add(storage, Rows.row(a, a.getString(R.string.st_rad_clear), null, clear, null))
        column.addView(text(a.getString(R.string.rp_osm_box), 14f, R.color.text_sub).apply { setPadding(dp(4), dp(12), dp(4), 0) })
        column.addView(text(a.getString(R.string.rp_fr_box), 14f, R.color.text_sub).apply { setPadding(dp(4), dp(6), dp(4), 0) })
        return column
    }
}
