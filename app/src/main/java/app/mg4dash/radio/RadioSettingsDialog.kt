package app.mg4dash.radio

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.radio.bridge.BridgeInstall
import app.mg4dash.radio.core.ClusterOverlay
import app.mg4dash.radio.core.FmLogoStore
import app.mg4dash.radio.model.DabAnnouncementFlags
import app.mg4dash.radio.model.RdsFlags
import app.mg4dash.system.FmCountry
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.Kit
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Soft
import app.mg4dash.ui.SwitchView
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Windows
import app.mg4dash.ui.corners

/**
 * Integrated Radio settings dialog (MG4Radio RdsPage parity, 5 tabs):
 * DAB+ (Auto FM, Service Following, Announcements), FM (RDS AF/TA/REG/Distant-Local),
 * Stock radio bridge (A9 / SWI68 / SWI133), Cluster artwork (SWI68/SWI133), and Appearance.
 */
object RadioSettingsDialog {
    private const val TAB_DAB = 0
    private const val TAB_FM = 1
    private const val TAB_STOCK = 2
    private const val TAB_CLUSTER = 3
    private const val TAB_APPEARANCE = 4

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
            if (hasCluster) add(TAB_CLUSTER to activity.getString(R.string.st_tab_car))
            add(TAB_APPEARANCE to activity.getString(R.string.st_tab_look))
        }
        var currentTab = tabs.first().first

        val root = kit.column()
        val tabBar = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        val contentHost = FrameLayout(activity)
        val scroll = ScrollView(activity).apply { addView(contentHost) }
        root.addView(tabBar, kit.lp(-1, -2, b = 12))
        root.addView(scroll, kit.lp(-1, kit.dp(420)))

        val accent = Themes.color(activity, R.color.accent_action)
        val onAccent = Themes.color(activity, R.color.on_action)
        val textCol = Themes.color(activity, R.color.text_value)
        val subCol = Themes.color(activity, R.color.text_sub)
        val panelCol = Themes.color(activity, R.color.panel)

        fun renderTab() {
            tabBar.removeAllViews()
            for ((id, label) in tabs) {
                val active = id == currentTab
                val b = TextView(activity).apply {
                    text = label
                    gravity = Gravity.CENTER
                    typeface = Fonts.medium
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                    setTextColor(if (active) onAccent else textCol)
                    background = GradientDrawable().apply {
                        setColor(if (active) accent else panelCol)
                        corners(activity, kit.dp(14).toFloat())
                    }
                    setPadding(kit.dp(18), kit.dp(10), kit.dp(18), kit.dp(10))
                    isClickable = true
                    setOnClickListener { currentTab = id; renderTab() }
                }
                tabBar.addView(b, kit.lp(0, kit.dp(48), 1f, r = 6))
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
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_fm_logos), null, prefs.fmLogosDownload) {
                        prefs.fmLogosDownload = it
                    })
                    val (count, bytes) = FmLogoStore.get(activity).cacheStats()
                    val clearBtn = Rows.actionButton(activity, activity.getString(R.string.rd_clear)) {
                        FmLogoStore.get(activity).clearCache()
                        renderTab()
                    }
                    Rows.add(group, Rows.row(activity, activity.getString(R.string.rd_cache), "$count (${bytes / 1024} KB)", clearBtn, null))
                    val cc = FmCountry.current(activity).orEmpty().ifBlank { activity.getString(R.string.rd_country_auto) }
                    Rows.add(group, Rows.row(activity, activity.getString(R.string.rd_fm_country), cc, TextView(activity).apply { setTextColor(subCol); text = cc }, null))
                }
                TAB_STOCK -> {
                    val bridgeOn = BridgeInstall.isOn(activity)
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_bridge), null, bridgeOn) {
                        BridgeInstall.setOn(activity, it) { onChanged() }
                    })
                    val installed = BridgeInstall.installedPackages(activity).joinToString(", ").ifBlank { "—" }
                    Rows.add(group, Rows.row(activity, activity.getString(R.string.rd_bridge_active), installed, null, null))
                    if (BridgeInstall.rebootPending(activity)) {
                        Rows.add(group, Rows.row(activity, activity.getString(R.string.rd_soft_reset), activity.getString(R.string.rd_recommended), null, null))
                    }
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_tab_fm).replace(" / RDS", "").replace("FM", "AM").replace("UKW", "AM"), null, prefs.radioDashAm) {
                        prefs.radioDashAm = it
                        onChanged()
                    })
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_dab_fm_sources), null, prefs.radioDashBands) {
                        prefs.radioDashBands = it
                        onChanged()
                    })
                }
                TAB_CLUSTER -> {
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_cluster_art), null, ClusterOverlay.isOn(activity)) {
                        ClusterOverlay.setOn(activity, it)
                    })
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_cluster_fade), null, ClusterOverlay.isFadeOn(activity)) {
                        ClusterOverlay.setFadeOn(activity, it)
                    })
                }
                TAB_APPEARANCE -> {
                    val isSimple = prefs.radioLayout == 0
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_layout_simple), null, isSimple) {
                        prefs.radioLayout = if (it) 0 else 1
                        onChanged()
                    })
                    val softOn = Soft.on(activity)
                    Rows.add(group, switchRow(activity, activity.getString(R.string.rd_style_soft), null, softOn) {
                        prefs.themeStyle = if (it) 2 else 1
                        onChanged()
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
        )
    }

    /** Dialog to rename an AM frequency station. */
    fun editAmName(activity: Activity, khz: Int, currentName: String) {
        val input = EditText(activity).apply {
            setText(currentName)
            inputType = InputType.TYPE_CLASS_TEXT
            setTextColor(Themes.color(activity, R.color.text_value))
            setHintTextColor(Themes.color(activity, R.color.text_sub))
            hint = "$khz kHz"
            setPadding(24, 16, 24, 16)
        }
        var dlg: AlertDialog? = null
        dlg = Windows.show(
            activity,
            "$khz kHz",
            input,
            widthDp = 620,
            buttons = listOf(
                Rows.ghostButton(activity, activity.getString(R.string.cancel)) { dlg?.dismiss() },
                Rows.actionButton(activity, activity.getString(R.string.sc_done)) {
                    RadioEngine.setAmName(khz, input.text?.toString().orEmpty())
                    dlg?.dismiss()
                },
            ),
        )
    }
}
