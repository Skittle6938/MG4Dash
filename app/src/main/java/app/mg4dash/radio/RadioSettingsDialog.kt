package app.mg4dash.radio

import android.app.Dialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import app.mg4dash.R
import app.mg4dash.ui.Dialogs
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.Kit
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Toasts
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Radio RDS / DAB settings dialog hosted inside MG4Dash, backed by BridgeService's `rdsGet` / `rdsSet`.
 * Also offers a button to open standalone Radio Dash (`rd_standalone = true`) for advanced bridge/cluster settings.
 */
internal object RadioSettingsDialog {

    fun show(activity: AppCompatActivity, hasDab: Boolean) {
        val kit = Kit(activity)
        val d = activity.resources.displayMetrics.density
        val colBg = Themes.color(activity, R.color.bg_top)
        val colPanel = Themes.color(activity, R.color.panel)
        val colBorder = Themes.color(activity, R.color.panel_border)
        val colText = Themes.color(activity, R.color.text_value)
        val colSub = Themes.color(activity, R.color.text_sub)
        val colAccent = Themes.color(activity, R.color.accent_action)
        val colOnAction = Themes.color(activity, R.color.on_action)

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(kit.dp(24), kit.dp(20), kit.dp(24), kit.dp(20))
            background = GradientDrawable().apply {
                setColor(colBg)
                cornerRadius = 20f * d
                setStroke((1.5f * d).roundToInt().coerceAtLeast(1), colBorder)
            }
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(activity).apply {
            text = "Réglages Radio"
            textSize = 24f
            typeface = Fonts.medium
            setTextColor(colText)
        }
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val dialog = Dialog(activity).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setCanceledOnTouchOutside(true)
        }

        val closeBtn = TextView(activity).apply {
            text = "✕"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(colText)
            background = GradientDrawable().apply { setColor(colPanel); cornerRadius = 24f * d }
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(closeBtn, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48)))
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(14) })

        val listCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val switches = LinkedHashMap<String, Switch>()
        var syncing = false

        fun addToggle(key: String, label: String, subtitle: String) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
                background = GradientDrawable().apply {
                    setColor(colPanel); cornerRadius = 14f * d; setStroke(kit.dp(1), colBorder)
                }
            }
            val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(activity).apply {
                text = label; textSize = 19f; typeface = Fonts.medium; setTextColor(colText)
            })
            texts.addView(TextView(activity).apply {
                text = subtitle; textSize = 15f; setTextColor(colSub)
            })
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = kit.dp(12) })
            val sw = Switch(activity).apply {
                isEnabled = false
                setOnCheckedChangeListener { _, checked ->
                    if (syncing) return@setOnCheckedChangeListener
                    activity.lifecycleScope.launch {
                        val ok = RadioBridgeClient.rdsSet(key, checked)
                        if (!ok && dialog.isShowing) {
                            syncing = true
                            isChecked = !checked
                            syncing = false
                            Toasts.show(activity, "Réglage indisponible")
                        }
                    }
                }
            }
            row.setOnClickListener {
                if (sw.isEnabled) sw.toggle()
            }
            row.addView(sw, LinearLayout.LayoutParams(-2, -2))
            switches[key] = sw
            listCol.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(10) })
        }

        if (hasDab) {
            addToggle("dabFallback", "Bascule auto DAB+ → FM", "Passe en FM si le signal DAB+ est perdu")
            addToggle("dabFollow", "Suivi de service DAB+", "Suit la station sur un autre émetteur")
        }
        addToggle("af", "Fréquences alternatives (AF)", "Suit la meilleure fréquence FM")
        addToggle("ta", "Infos trafic (TA)", "Bascule automatiquement sur les annonces trafic")
        addToggle("reg", "Programmes régionaux (REG)", "Garde le décrochage local en FM")
        addToggle("fmLogos", "Logos des stations FM", "Affiche les logos téléchargés en FM")

        val scroll = ScrollView(activity).apply {
            isFillViewport = true
            overScrollMode = ScrollView.OVER_SCROLL_NEVER
            addView(listCol, LinearLayout.LayoutParams(-1, -2))
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val standaloneBtn = TextView(activity).apply {
            text = "Ouvrir Radio Dash complet"
            textSize = 18f
            typeface = Fonts.medium
            gravity = Gravity.CENTER
            setTextColor(colOnAction)
            setPadding(kit.dp(20), kit.dp(12), kit.dp(20), kit.dp(12))
            background = GradientDrawable().apply { setColor(colAccent); cornerRadius = 14f * d }
            setOnClickListener {
                dialog.dismiss()
                try {
                    val i = Intent(Intent.ACTION_MAIN).apply {
                        component = ComponentName(RadioBridgeClient.RADIO_PACKAGE, RadioBridgeClient.MAIN_ACTIVITY)
                        putExtra("rd_standalone", true)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    activity.startActivity(i)
                } catch (_: Throwable) {
                    Toasts.show(activity, "Radio Dash introuvable")
                }
            }
        }
        root.addView(standaloneBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(10) })

        dialog.setContentView(root, ViewGroup.LayoutParams(kit.dp(640), ViewGroup.LayoutParams.WRAP_CONTENT))
        Dialogs.show(dialog)

        activity.lifecycleScope.launch {
            val rds = RadioBridgeClient.rdsGet() ?: return@launch
            if (!dialog.isShowing) return@launch
            syncing = true
            try {
                switches.forEach { (key, sw) ->
                    if (rds.containsKey(key)) {
                        sw.isChecked = rds.getBoolean(key, false)
                        sw.isEnabled = true
                    }
                }
            } finally {
                syncing = false
            }
        }
    }
}
