package app.mg4dash.radio

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.media.MediaHub
import app.mg4dash.radio.bridge.BridgeInstall
import app.mg4dash.radio.core.ClusterOverlay
import app.mg4dash.radio.core.FmLogoStore
import app.mg4dash.radio.model.DabAnnouncementFlags
import app.mg4dash.radio.model.RdsFlags
import app.mg4dash.system.Firmware
import app.mg4dash.system.FmCountry
import app.mg4dash.system.FmLogos
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Ask
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.Kit
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Soft
import app.mg4dash.ui.SourceMenu
import app.mg4dash.ui.SwitchView
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Windows
import app.mg4dash.ui.corners
import app.mg4dash.ui.windowTextSize

/**
 * Integrated Radio settings dialog (4 Radio-specific tabs; appearance & Simple/Full layout
 * live solely in MG4Dash Settings › Appearance):
 * DAB+ (Auto FM, Service Following, Announcements), FM / RDS (RDS flags + FM logos + country),
 * Radio (bridge + DAB/FM sources + AM band on non-A9), and Cluster artwork (when available).
 */
object RadioSettingsDialog {
    internal const val TAB_DAB = 0
    internal const val TAB_FM = 1
    internal const val TAB_STOCK = 2
    internal const val TAB_CLUSTER = 3

    private fun switchRow(
        context: Context,
        title: CharSequence,
        sub: CharSequence?,
        initial: Boolean,
        onToggle: (Boolean) -> Unit,
    ): View {
        val sw = SwitchView(context).apply { on = initial }
        return Rows.row(context, title, sub, sw) {
            sw.on = !sw.on
            onToggle(sw.on)
        }
    }

    fun show(context: Context, onChanged: () -> Unit = {}) {
        val activity = context as? Activity ?: return
        val kit = Kit(activity)
        val prefs = Prefs(activity)
        val hasCluster = ClusterOverlay.hasClusterDisplay(activity)
        val tabs = ArrayList<Pair<Int, String>>().apply {
            if (RadioEngine.hasDabModule()) add(TAB_DAB to activity.getString(R.string.rd_tab_dab))
            add(TAB_FM to activity.getString(R.string.rd_tab_fm))
            add(TAB_STOCK to activity.getString(R.string.rd_title))
            if (hasCluster) add(TAB_CLUSTER to activity.getString(R.string.rd_tab_cluster))
        }
        var currentTab = tabs.first().first
        var pendingRebuild = false

        val root = kit.column()
        val tabBar = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        val contentHost = FrameLayout(activity)
        root.addView(tabBar, kit.lp(-1, -2, b = 12))
        root.addView(contentHost, kit.lp(-1, -2))

        val soft = Soft.on(activity)
        val lit = Soft.lit(activity, Themes.color(activity, R.color.accent_action))
        val onLit = if (soft) Soft.onLit(activity, Themes.color(activity, R.color.on_action)) else Themes.color(activity, R.color.text_value)
        val activeFill = if (soft) lit else ColorUtils.blendARGB(Themes.color(activity, R.color.panel), lit, 0.22f)
        val textCol = Themes.color(activity, R.color.text_value)
        val idleCol = Soft.idleOnPage(activity)
        val borderCol = Themes.color(activity, R.color.panel_border)

        fun renderTab() {
            tabBar.removeAllViews()
            for ((id, label) in tabs) {
                val active = id == currentTab
                val b = TextView(activity).apply {
                    text = label
                    gravity = Gravity.CENTER
                    typeface = Fonts.medium
                    windowTextSize(Rows.BUTTON_SP)
                    setTextColor(if (active) onLit else textCol)
                    background = GradientDrawable().apply {
                        setColor(if (active) activeFill else idleCol)
                        corners(activity, kit.dp(14).toFloat(), Soft.BUTTON)
                        if (!soft) setStroke(kit.dp(1).coerceAtLeast(1), if (active) lit else borderCol)
                    }
                    setPadding(kit.dp(18), kit.dp(10), kit.dp(18), kit.dp(10))
                    isClickable = true
                    setOnClickListener { currentTab = id; renderTab() }
                }
                tabBar.addView(b, kit.lp(0, kit.dp(52), 1f, r = 6))
            }

            contentHost.removeAllViews()
            val group = Rows.group(activity)
            val snap = RadioEngine.state.value

            when (currentTab) {
                TAB_DAB -> {
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_auto_fm), null, snap.dabFallbackOn) {
                        RadioEngine.setDabFallbackOn(it)
                    })
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_service_follow), null, (snap.rdsConfig and RdsFlags.SERVICE_FOLLOW) != 0) {
                        RadioEngine.setRdsFlag(RdsFlags.SERVICE_FOLLOW, it)
                    })
                    val ann = snap.dabAnnouncements
                    for ((flag, labelRes) in listOf(
                        DabAnnouncementFlags.ALARM to R.string.rd_ann_alarm,
                        DabAnnouncementFlags.ROAD_TRAFFIC to R.string.rd_ann_traffic,
                        DabAnnouncementFlags.WARNING to R.string.rd_ann_warning,
                        DabAnnouncementFlags.NEWS to R.string.rd_ann_news,
                        DabAnnouncementFlags.WEATHER to R.string.rd_ann_weather,
                        DabAnnouncementFlags.TRANSPORT to R.string.rd_ann_transport,
                        DabAnnouncementFlags.SPORT to R.string.dm_sport,
                        DabAnnouncementFlags.EVENT to R.string.rd_ann_event,
                    )) {
                        Rows.add(group, switchRow(activity, activity.getString(labelRes), null, (ann and flag) != 0) {
                            RadioEngine.setDabAnnouncementFlag(flag, it)
                        })
                    }
                }
                TAB_FM -> {
                    val rds = snap.rdsConfig
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_rds_af), null, (rds and RdsFlags.AF) != 0) {
                        RadioEngine.setRdsFlag(RdsFlags.AF, it)
                    })
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_rds_ta), null, (rds and RdsFlags.TA) != 0) {
                        RadioEngine.setRdsFlag(RdsFlags.TA, it)
                    })
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_rds_reg), null, (rds and RdsFlags.REGION) != 0) {
                        RadioEngine.setRdsFlag(RdsFlags.REGION, it)
                    })
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_rds_distant), null, (rds and RdsFlags.DISTANT) != 0) {
                        RadioEngine.setRdsFlag(RdsFlags.DISTANT, it)
                    })
                    Rows.add(group, switchRow(
                        activity,
                        activity.getString(R.string.st_fm_logos_download),
                        activity.getString(R.string.st_fm_logos_download_desc),
                        prefs.fmLogosDownload,
                    ) {
                        FmLogos.setDownload(activity, it)
                    })
                    val countries = FmCountry.countries()
                    val autoLabel = FmCountry.name(FmCountry.current(activity) ?: FmCountry.detected(activity))
                        ?.let { activity.getString(R.string.st_fm_country_auto_found, it) }
                        ?: activity.getString(R.string.st_fm_country_auto)
                    val labels = listOf(autoLabel) + countries.map { it.second }
                    val curIdx = FmCountry.manual(activity).let { m ->
                        if (m.isEmpty()) 0 else (countries.indexOfFirst { it.first == m } + 1).coerceAtLeast(0)
                    }
                    val countryVal = Rows.value(activity, labels[curIdx])
                    Rows.add(group, Rows.row(
                        activity,
                        activity.getString(R.string.st_fm_country),
                        activity.getString(R.string.st_fm_country_desc),
                        countryVal,
                    ) {
                        SourceMenu.choose(activity, countryVal, labels, curIdx) { i ->
                            FmCountry.setManual(activity, if (i == 0) "" else countries[i - 1].first)
                            renderTab()
                        }
                    })
                    val (count, bytes) = FmLogoStore.get(activity).cacheStats()
                    val sizeText = Formatter.formatShortFileSize(activity, bytes)
                    val clearBtn = Rows.actionButton(activity, activity.getString(R.string.st_fm_logos_clear)) {
                        FmLogos.clear(activity)
                        renderTab()
                    }
                    Rows.add(group, Rows.row(
                        activity,
                        activity.getString(R.string.st_fm_logos_kept, count, sizeText),
                        null,
                        clearBtn,
                        null,
                    ))
                }
                TAB_STOCK -> {
                    val bridgeOn = BridgeInstall.isOn(activity)
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_bridge), null, bridgeOn) {
                        BridgeInstall.setOn(activity, it) {
                            if (!activity.isFinishing && !activity.isDestroyed) renderTab()
                            pendingRebuild = true
                        }
                    })
                    val installed = BridgeInstall.installedPackages(activity).joinToString(", ").ifBlank { "—" }
                    Rows.add(group, Rows.row(activity, activity.getString(R.string.rd_bridge_active), installed, null, null))
                    if (BridgeInstall.rebootPending(activity)) {
                        Rows.add(group, Rows.row(activity, activity.getString(R.string.rd_soft_reset), activity.getString(R.string.rd_recommended), null, null))
                    }
                    Rows.add(group, switchRow(
                        activity,
                        activity.getString(R.string.st_radio_bands),
                        activity.getString(R.string.st_radio_bands_desc),
                        prefs.radioDashBands,
                    ) {
                        prefs.radioDashBands = it
                        MediaHub.radioDashUpdated()
                    })
                    if (Firmware.family != Firmware.Family.A9) {
                        Rows.add(group, switchRow(
                            activity,
                            activity.getString(R.string.st_radio_am),
                            activity.getString(R.string.st_radio_am_desc),
                            prefs.radioDashAm,
                        ) {
                            prefs.radioDashAm = it
                            Themes.publish(activity)
                            RadioEngine.refreshBands()
                            pendingRebuild = true
                        })
                    }
                }
                TAB_CLUSTER -> {
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_cluster_art), null, ClusterOverlay.isOn(activity)) {
                        ClusterOverlay.setOn(activity, it)
                    })
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_cluster_fade), null, ClusterOverlay.isFadeOn(activity)) {
                        ClusterOverlay.setFadeOn(activity, it)
                    })
                }
            }
            contentHost.addView(group, FrameLayout.LayoutParams(-1, -2))
        }

        renderTab()
        var dlg: AlertDialog? = null
        dlg = Windows.show(
            activity,
            activity.getString(R.string.rd_title),
            root,
            widthDp = 920,
            buttons = listOf(Rows.ghostButton(activity, activity.getString(R.string.sc_done)) { dlg?.dismiss() }),
            onDismiss = { if (pendingRebuild) onChanged() },
        )
    }

    /** Dialog to rename an AM frequency station using the built-in CarKeyboard dialog. */
    fun editAmName(activity: Activity, khz: Int, currentName: String) {
        Ask.show(activity, "$khz kHz", currentName, secret = false, number = false) { typed ->
            RadioEngine.setAmName(khz, typed.trim().take(32))
        }
    }
}
