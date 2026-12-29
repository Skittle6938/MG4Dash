package app.mg4dash.radio

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.format.Formatter
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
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
import app.mg4dash.ui.Dialogs
import app.mg4dash.ui.Dock
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.Kit
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Soft
import app.mg4dash.ui.SourceMenu
import app.mg4dash.ui.SwitchView
import app.mg4dash.ui.Themes
import app.mg4dash.ui.caps
import app.mg4dash.ui.titleSpacing
import kotlin.math.roundToInt

/**
 * Full-area integrated Radio settings popup matching MG4Radio's `RdsPage.java`:
 * fills 100% of the radio content area (leaving MG4Dash's dock visible and clickable),
 * 90 dp header with 32 sp title + 26 sp underlined horizontal tabs + 56 dp round close button,
 * and 2-column 50%/50% panel layout (with 2-column sub-grid for all 11 DAB+ announcements)
 * so every settings tab fits on 1920×720 with zero scrolling.
 */
object RadioSettingsDialog {
    internal const val TAB_DAB = 0
    internal const val TAB_FM = 1
    internal const val TAB_STOCK = 2
    internal const val TAB_CLUSTER = 3
    internal const val INFO_BTN_TAG = "rd_info_btn"

    fun show(context: Context, onChanged: () -> Unit = {}) {
        val activity = context as? Activity ?: return
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * d).roundToInt()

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
        var dismissed = false

        val soft = Soft.on(activity)
        val bgCol = Themes.color(activity, R.color.bg_top) or 0xFF000000.toInt()
        val panelCol = Themes.color(activity, R.color.panel)
        val borderCol = Themes.color(activity, R.color.panel_border)
        val textCol = Themes.color(activity, R.color.text_value)
        val subCol = Themes.color(activity, R.color.text_sub)
        val idleCol = Themes.color(activity, R.color.button_idle)
        val lit = Soft.lit(activity, Themes.color(activity, R.color.accent_action))

        lateinit var dlg: Dialog
        var openInfoDialog: Dialog? = null

        val dm = activity.resources.displayMetrics
        val screenW = activity.window?.decorView?.width?.takeIf { it > 0 } ?: dm.widthPixels
        val screenH = activity.window?.decorView?.height?.takeIf { it > 0 } ?: dm.heightPixels

        val infoPanelCol = panelCol or 0xFF000000.toInt()
        fun showInfo(title: CharSequence, message: CharSequence) {
            if (dismissed || activity.isFinishing || activity.isDestroyed) return
            try { openInfoDialog?.dismiss() } catch (_: Throwable) {}
            val infoDlg = Dialog(activity)
            infoDlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
            infoDlg.setCancelable(true)
            infoDlg.setCanceledOnTouchOutside(true)

            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(infoPanelCol)
                    cornerRadius = dp(if (soft) 24 else 14).toFloat()
                    if (!soft) setStroke(dp(2).coerceAtLeast(1), borderCol)
                }
                setPadding(dp(32), dp(28), dp(32), dp(24))
            }
            box.addView(TextView(activity).apply {
                text = title
                typeface = Fonts.mediumBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
                setTextColor(textCol)
            }, LinearLayout.LayoutParams(-1, -2))
            val msgScroll = ScrollView(activity).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(TextView(activity).apply {
                    text = message
                    typeface = Fonts.regular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                    setTextColor(subCol)
                    setLineSpacing(0f, 1.15f)
                }, FrameLayout.LayoutParams(-1, -2))
            }
            box.addView(msgScroll, LinearLayout.LayoutParams(-1, -2, 1f).apply { topMargin = dp(12) })

            val okRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val okBtn = TextView(activity).apply {
                text = activity.getString(android.R.string.ok)
                gravity = Gravity.CENTER
                setSingleLine(true)
                minWidth = dp(150)
                setPadding(dp(24), 0, dp(24), 0)
                typeface = Fonts.mediumBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                if (soft) {
                    setTextColor(Soft.onLit(activity, infoPanelCol))
                    background = GradientDrawable().apply {
                        setColor(lit)
                        cornerRadius = dp(28).toFloat()
                    }
                } else {
                    setTextColor(lit)
                    background = GradientDrawable().apply {
                        setColor((lit and 0x00FFFFFF) or 0x24000000)
                        cornerRadius = dp(12).toFloat()
                        setStroke(dp(2).coerceAtLeast(1), lit)
                    }
                }
                isClickable = true
                setOnClickListener { try { infoDlg.dismiss() } catch (_: Throwable) {} }
            }
            okRow.addView(okBtn, LinearLayout.LayoutParams(-2, dp(56)))
            box.addView(okRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(28) })

            infoDlg.setContentView(box)
            infoDlg.setOnDismissListener {
                if (openInfoDialog === infoDlg) openInfoDialog = null
            }
            openInfoDialog = infoDlg
            Dialogs.show(infoDlg)
            val popupW = dp(620).coerceAtMost((screenW - dp(48)).coerceAtLeast(dp(360)))
            infoDlg.window?.let { w ->
                w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                w.setLayout(popupW, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
        }

        fun withInfo(label: TextView, title: CharSequence, info: CharSequence?, compactMargins: Boolean): View {
            if (info.isNullOrBlank()) return label
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            row.addView(label, LinearLayout.LayoutParams(-2, -2, 1f))
            val hit = FrameLayout(activity).apply {
                isClickable = true
                tag = INFO_BTN_TAG
                contentDescription = title
                setOnClickListener { showInfo(title, info) }
            }
            val dot = TextView(activity).apply {
                text = "i"
                typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                setTextColor(subCol)
                gravity = Gravity.CENTER
                includeFontPadding = false
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(2).coerceAtLeast(1), subCol)
                }
            }
            hit.addView(dot, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
            row.addView(hit, LinearLayout.LayoutParams(dp(64), dp(64)).apply {
                marginStart = dp(2)
                if (compactMargins) {
                    topMargin = -dp(8)
                    bottomMargin = -dp(8)
                }
            })
            return row
        }

        val vertical = Dock.vertical(activity)
        val rightDock = vertical && Dock.rightSide(activity)
        val fogSafeLeft = Dock.fogShown(activity) && !Dock.fogOnBar(vertical, Dock.rightSide(activity))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(bgCol)
                cornerRadius = dp(if (soft) 28 else 20).toFloat()
                if (!soft) setStroke(dp(1).coerceAtLeast(1), borderCol)
            }
            setPadding(dp(24), dp(8), dp(24), dp(10))
        }

        // ── Header (64 dp): Title 32 sp bold (fog-safe when bottom/right dock) + tabs 26 sp + Close 56×56 dp ──
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleView = TextView(activity).apply {
            text = activity.getString(R.string.rd_title)
            typeface = Fonts.mediumBold
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 32f)
            setTextColor(textCol)
        }
        val tabBar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val closeBtn = TextView(activity).apply {
            text = "✕"
            gravity = Gravity.CENTER
            typeface = Fonts.medium
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            setTextColor(textCol)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(idleCol)
                if (!soft) setStroke(dp(1).coerceAtLeast(1), borderCol)
            }
            isClickable = true
            contentDescription = activity.getString(R.string.sc_done)
            setOnClickListener { dlg.dismiss() }
        }
        header.addView(titleView, LinearLayout.LayoutParams(-2, -2).apply {
            if (fogSafeLeft) leftMargin = dp(Kit.fogSafeDp(activity))
            rightMargin = dp(28)
        })
        header.addView(tabBar, LinearLayout.LayoutParams(0, -1, 1f))
        header.addView(closeBtn, LinearLayout.LayoutParams(dp(56), dp(56)))
        root.addView(header, LinearLayout.LayoutParams(-1, dp(64)))

        val divider = View(activity).apply { setBackgroundColor(borderCol) }
        root.addView(divider, LinearLayout.LayoutParams(-1, dp(1).coerceAtLeast(1)).apply { bottomMargin = dp(8) })

        val contentHost = FrameLayout(activity)
        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            isScrollbarFadingEnabled = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(contentHost, FrameLayout.LayoutParams(-1, -2))
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        fun makePanel(sectionTitle: String, info: CharSequence? = null, tightSpacing: Boolean = false): LinearLayout {
            val box = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
                background = GradientDrawable().apply {
                    setColor(panelCol)
                    cornerRadius = dp(if (soft) 24 else 16).toFloat()
                    if (!soft) setStroke(dp(1).coerceAtLeast(1), borderCol)
                }
                setPadding(dp(20), dp(if (tightSpacing) 10 else 16), dp(20), dp(if (tightSpacing) 10 else 16))
            }
            val titleTv = TextView(activity).apply {
                text = sectionTitle.caps(activity)
                typeface = Fonts.mediumBold
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                setTextColor(subCol)
                titleSpacing = 0.05f
            }
            box.addView(
                withInfo(titleTv, sectionTitle, info, compactMargins = true),
                LinearLayout.LayoutParams(if (info != null) -2 else -1, -2).apply {
                    bottomMargin = dp(if (tightSpacing) 4 else 12)
                },
            )
            return box
        }

        fun addSep(parent: LinearLayout, tightSpacing: Boolean = false) {
            parent.addView(View(activity).apply {
                setBackgroundColor(borderCol)
                alpha = 0.45f
            }, LinearLayout.LayoutParams(-1, dp(1).coerceAtLeast(1)).apply {
                topMargin = dp(if (tightSpacing) 1 else 4)
                bottomMargin = dp(if (tightSpacing) 1 else 4)
            })
        }

        fun switchItem(
            title: CharSequence,
            sub: CharSequence?,
            initial: Boolean,
            info: CharSequence? = null,
            tightSpacing: Boolean = false,
            onToggle: (Boolean) -> Unit,
        ): LinearLayout {
            val sw = SwitchView(activity).apply { on = initial }
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
                minimumHeight = dp(if (tightSpacing) 52 else 64)
                isClickable = true
                setOnClickListener {
                    sw.on = !sw.on
                    onToggle(sw.on)
                }
            }
            val textColBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            val labelTv = TextView(activity).apply {
                text = title
                typeface = Fonts.medium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 25f)
                setTextColor(textCol)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            textColBox.addView(
                withInfo(labelTv, title, info, compactMargins = false),
                LinearLayout.LayoutParams(if (info != null) -2 else -1, -2),
            )
            if (!sub.isNullOrBlank()) {
                textColBox.addView(TextView(activity).apply {
                    text = sub
                    typeface = Fonts.regular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setTextColor(subCol)
                    maxLines = 4
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            }
            row.addView(textColBox, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(12) })
            row.addView(sw, LinearLayout.LayoutParams(dp(84), dp(48)))
            return row
        }

        fun valueItem(
            title: CharSequence,
            sub: CharSequence?,
            trailing: View?,
            onClick: (() -> Unit)? = null,
        ): LinearLayout {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(64)
                if (onClick != null) {
                    isClickable = true
                    setOnClickListener { onClick() }
                }
            }
            val textColBox = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_VERTICAL
            }
            textColBox.addView(TextView(activity).apply {
                text = title
                typeface = Fonts.medium
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 25f)
                setTextColor(textCol)
            })
            if (!sub.isNullOrBlank()) {
                textColBox.addView(TextView(activity).apply {
                    text = sub
                    typeface = Fonts.regular
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setTextColor(subCol)
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            }
            row.addView(textColBox, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(14) })
            if (trailing != null) row.addView(trailing)
            return row
        }

        fun twoColumns(left: View, right: View): LinearLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(18) })
            addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        }

        fun renderTab() {
            try { openInfoDialog?.dismiss() } catch (_: Throwable) {}
            openInfoDialog = null
            tabBar.removeAllViews()
            for ((id, label) in tabs) {
                val active = id == currentTab
                val tabBox = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
                    isClickable = true
                    setOnClickListener { currentTab = id; renderTab() }
                }
                val tv = TextView(activity).apply {
                    text = label
                    gravity = Gravity.CENTER
                    typeface = if (active) Fonts.mediumBold else Fonts.medium
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                    setTextColor(if (active) lit else subCol)
                    setPadding(dp(24), dp(8), dp(24), dp(10))
                    isClickable = true
                    setOnClickListener { currentTab = id; renderTab() }
                }
                val underline = View(activity).apply {
                    setBackgroundColor(if (active) lit else Color.TRANSPARENT)
                }
                tabBox.addView(tv, LinearLayout.LayoutParams(-2, 0, 1f))
                tabBox.addView(underline, LinearLayout.LayoutParams(-1, dp(3)))
                tabBar.addView(tabBox, LinearLayout.LayoutParams(-2, -1).apply { rightMargin = dp(8) })
            }

            contentHost.removeAllViews()
            scroll.scrollTo(0, 0)
            val snap = RadioEngine.state.value

            when (currentTab) {
                TAB_DAB -> {
                    val leftPanel = makePanel(activity.getString(R.string.rd_sec_reception))
                    leftPanel.addView(switchItem(
                        activity.getString(R.string.rd_auto_fm),
                        null,
                        snap.dabFallbackOn,
                        info = activity.getString(R.string.rd_info_auto_fm),
                    ) {
                        RadioEngine.setDabFallbackOn(it)
                    })
                    addSep(leftPanel)
                    leftPanel.addView(switchItem(
                        activity.getString(R.string.rd_service_follow),
                        null,
                        (snap.rdsConfig and RdsFlags.SERVICE_FOLLOW) != 0,
                        info = activity.getString(R.string.rd_info_service_follow),
                    ) {
                        RadioEngine.setRdsFlag(RdsFlags.SERVICE_FOLLOW, it)
                    })

                    val rightPanel = makePanel(
                        activity.getString(R.string.rd_sec_announcements),
                        info = activity.getString(R.string.rd_info_announcements),
                        tightSpacing = true,
                    )
                    val ann = snap.dabAnnouncements
                    val allAnn = listOf(
                        DabAnnouncementFlags.ALARM to R.string.rd_ann_alarm,
                        DabAnnouncementFlags.ROAD_TRAFFIC to R.string.rd_ann_traffic,
                        DabAnnouncementFlags.WARNING to R.string.rd_ann_warning,
                        DabAnnouncementFlags.NEWS to R.string.rd_ann_news,
                        DabAnnouncementFlags.WEATHER to R.string.rd_ann_weather,
                        DabAnnouncementFlags.TRANSPORT to R.string.rd_ann_transport,
                        DabAnnouncementFlags.SPORT to R.string.dm_sport,
                        DabAnnouncementFlags.EVENT to R.string.rd_ann_event,
                        DabAnnouncementFlags.SPECIAL_EVENT to R.string.rd_ann_special,
                        DabAnnouncementFlags.PROGRAMME_INFO to R.string.rd_ann_programme,
                        DabAnnouncementFlags.FINANCIAL to R.string.rd_ann_financial,
                    )
                    val half = (allAnn.size + 1) / 2
                    val subGrid = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        isBaselineAligned = false
                    }
                    val colA = kit.column()
                    val colB = kit.column()
                    allAnn.forEachIndexed { idx, (flag, labelRes) ->
                        val target = if (idx < half) colA else colB
                        if (target.childCount > 0) addSep(target, tightSpacing = true)
                        target.addView(switchItem(
                            activity.getString(labelRes),
                            null,
                            (ann and flag) != 0,
                            tightSpacing = true,
                        ) {
                            RadioEngine.setDabAnnouncementFlag(flag, it)
                        })
                    }
                    subGrid.addView(colA, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(20) })
                    subGrid.addView(colB, LinearLayout.LayoutParams(0, -2, 1f))
                    rightPanel.addView(subGrid, LinearLayout.LayoutParams(-1, -2))

                    // Give announcements panel slightly more horizontal room (38% / 62%) so 2-col labels breathe
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        isBaselineAligned = false
                        addView(leftPanel, LinearLayout.LayoutParams(0, -2, 0.38f).apply { rightMargin = dp(18) })
                        addView(rightPanel, LinearLayout.LayoutParams(0, -2, 0.62f))
                    }
                    contentHost.addView(row, FrameLayout.LayoutParams(-1, -2))
                }
                TAB_FM -> {
                    val leftPanel = makePanel(activity.getString(R.string.rd_sec_rds))
                    val rds = snap.rdsConfig
                    val rdsItems = listOf(
                        Triple(RdsFlags.AF, R.string.rd_rds_af, R.string.rd_info_rds_af),
                        Triple(RdsFlags.TA, R.string.rd_rds_ta, R.string.rd_info_rds_ta),
                        Triple(RdsFlags.REGION, R.string.rd_rds_reg, R.string.rd_info_rds_reg),
                        Triple(RdsFlags.DISTANT, R.string.rd_rds_distant, R.string.rd_info_rds_distant),
                    )
                    rdsItems.forEachIndexed { idx, (flag, labelRes, infoRes) ->
                        if (idx > 0) addSep(leftPanel)
                        leftPanel.addView(switchItem(
                            activity.getString(labelRes),
                            null,
                            (rds and flag) != 0,
                            info = activity.getString(infoRes),
                        ) {
                            RadioEngine.setRdsFlag(flag, it)
                        })
                    }

                    val rightPanel = makePanel(activity.getString(R.string.rd_sec_fm_logos))
                    rightPanel.addView(switchItem(
                        activity.getString(R.string.st_fm_logos_download),
                        activity.getString(R.string.st_fm_logos_download_desc),
                        prefs.fmLogosDownload,
                    ) {
                        FmLogos.setDownload(activity, it)
                        if (it) RadioEngine.refreshLogos()
                    })
                    addSep(rightPanel)
                    val countries = FmCountry.countries()
                    val autoLabel = FmCountry.name(FmCountry.current(activity) ?: FmCountry.detected(activity))
                        ?.let { activity.getString(R.string.st_fm_country_auto_found, it) }
                        ?: activity.getString(R.string.st_fm_country_auto)
                    val labels = listOf(autoLabel) + countries.map { it.second }
                    val curIdx = FmCountry.manual(activity).let { m ->
                        if (m.isEmpty()) 0 else (countries.indexOfFirst { it.first == m } + 1).coerceAtLeast(0)
                    }
                    val countryVal = TextView(activity).apply {
                        text = "${labels[curIdx]}  ▾"
                        typeface = Fonts.medium
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f)
                        setTextColor(lit)
                        setPadding(dp(16), dp(10), dp(16), dp(10))
                        background = GradientDrawable().apply {
                            setColor(idleCol)
                            cornerRadius = dp(if (soft) 20 else 12).toFloat()
                            if (!soft) setStroke(dp(1).coerceAtLeast(1), borderCol)
                        }
                    }
                    rightPanel.addView(valueItem(
                        activity.getString(R.string.st_fm_country),
                        activity.getString(R.string.st_fm_country_desc),
                        countryVal,
                    ) {
                        SourceMenu.choose(
                            activity,
                            countryVal,
                            labels,
                            curIdx,
                            title = activity.getString(R.string.st_fm_country),
                        ) { i ->
                            FmCountry.setManual(activity, if (i == 0) "" else countries[i - 1].first)
                            RadioEngine.refreshLogos()
                            renderTab()
                        }
                    })
                    addSep(rightPanel)
                    val (count, bytes) = FmLogoStore.get(activity).cacheStats()
                    val sizeText = Formatter.formatShortFileSize(activity, bytes)
                    val clearBtn = Rows.actionButton(activity, activity.getString(R.string.st_fm_logos_clear)) {
                        FmLogos.clear(activity)
                        renderTab()
                    }
                    rightPanel.addView(valueItem(
                        activity.getString(R.string.st_fm_logos_kept, count, sizeText),
                        null,
                        clearBtn,
                    ))

                    contentHost.addView(twoColumns(leftPanel, rightPanel), FrameLayout.LayoutParams(-1, -2))
                }
                TAB_STOCK -> {
                    val leftPanel = makePanel(activity.getString(R.string.rd_sec_bridge))
                    val bridgeOn = BridgeInstall.isOn(activity)
                    leftPanel.addView(switchItem(
                        activity.getString(R.string.rd_bridge),
                        null,
                        bridgeOn,
                        info = activity.getString(R.string.rd_info_bridge),
                    ) {
                        BridgeInstall.setOn(activity, it) {
                            if (dismissed) {
                                onChanged()
                            } else {
                                pendingRebuild = true
                                if (!activity.isFinishing && !activity.isDestroyed && dlg.isShowing) renderTab()
                            }
                        }
                    })
                    addSep(leftPanel)
                    val installed = BridgeInstall.installedPackages(activity).joinToString(", ").ifBlank { "—" }
                    leftPanel.addView(valueItem(activity.getString(R.string.rd_bridge_active), installed, null))
                    if (BridgeInstall.rebootPending(activity)) {
                        addSep(leftPanel)
                        leftPanel.addView(valueItem(
                            activity.getString(R.string.rd_soft_reset),
                            activity.getString(R.string.rd_recommended),
                            null,
                        ))
                    }

                    val rightPanel = makePanel(activity.getString(R.string.rd_sec_sources))
                    rightPanel.addView(switchItem(
                        activity.getString(R.string.st_radio_bands),
                        activity.getString(R.string.st_radio_bands_desc),
                        prefs.radioDashBands,
                    ) {
                        prefs.radioDashBands = it
                        MediaHub.radioDashUpdated()
                    })
                    if (Firmware.family != Firmware.Family.A9 || !RadioEngine.hasDabModule()) {
                        addSep(rightPanel)
                        rightPanel.addView(switchItem(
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

                    contentHost.addView(twoColumns(leftPanel, rightPanel), FrameLayout.LayoutParams(-1, -2))
                }
                TAB_CLUSTER -> {
                    val leftPanel = makePanel(activity.getString(R.string.rd_tab_cluster))
                    leftPanel.addView(switchItem(
                        activity.getString(R.string.rd_cluster_art),
                        null,
                        ClusterOverlay.isOn(activity),
                        info = activity.getString(R.string.rd_info_cluster_art),
                    ) {
                        ClusterOverlay.setOn(activity, it)
                    })
                    val rightPanel = makePanel(activity.getString(R.string.rd_cluster_fade))
                    rightPanel.addView(switchItem(
                        activity.getString(R.string.rd_cluster_fade),
                        null,
                        ClusterOverlay.isFadeOn(activity),
                        info = activity.getString(R.string.rd_info_cluster_fade),
                    ) {
                        ClusterOverlay.setFadeOn(activity, it)
                    })
                    contentHost.addView(twoColumns(leftPanel, rightPanel), FrameLayout.LayoutParams(-1, -2))
                }
            }
        }

        renderTab()

        dlg = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(root)
            setCancelable(true)
            setCanceledOnTouchOutside(true)
            setOnDismissListener {
                dismissed = true
                try { openInfoDialog?.dismiss() } catch (_: Throwable) {}
                openInfoDialog = null
                if (pendingRebuild) onChanged()
            }
        }

        // Compute exact radio content area leaving MG4Dash's dock visible and clickable
        val dockPx = dp(Dock.barDp(activity))
        val margin = dp(12)
        val popX: Int
        val popY: Int
        val popW: Int
        val popH: Int
        if (vertical) {
            popX = if (rightDock) margin else dockPx + margin
            popY = margin
            popW = (screenW - dockPx - 2 * margin).coerceAtLeast(dp(640))
            popH = (screenH - 2 * margin).coerceAtLeast(dp(400))
        } else {
            val bottomDockPx = dp(96)
            popX = margin
            popY = margin
            popW = (screenW - 2 * margin).coerceAtLeast(dp(640))
            popH = (screenH - bottomDockPx - 2 * margin).coerceAtLeast(dp(360))
        }

        dlg.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
            w.setGravity(Gravity.TOP or Gravity.START)
            val lp = w.attributes
            lp.x = popX
            lp.y = popY
            lp.width = popW
            lp.height = popH
            w.attributes = lp
        }

        Dialogs.show(dlg)
        // Re-apply exact bounds after Dialogs.show() in case Android reset layout to WRAP_CONTENT
        dlg.window?.let { w ->
            w.setLayout(popW, popH)
            val lp = w.attributes
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = popX
            lp.y = popY
            w.attributes = lp
        }
    }

    /** Dialog to rename an AM frequency station using the built-in CarKeyboard dialog. */
    fun editAmName(activity: Activity, khz: Int, currentName: String) {
        Ask.show(activity, "$khz kHz", currentName, secret = false, number = false) { typed ->
            RadioEngine.setAmName(khz, typed.trim().take(32))
        }
    }
}
