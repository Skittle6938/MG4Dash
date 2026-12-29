package app.mg4dash.pages.energy

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargeSession
import app.mg4dash.pages.ChargeHistoryActivity
import app.mg4dash.system.TrueSocStore
import app.mg4dash.ui.ChargeCard
import app.mg4dash.ui.ChargeChart
import app.mg4dash.ui.ChargeText
import app.mg4dash.ui.FitText
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.PageHost
import app.mg4dash.ui.SimpleBoard
import app.mg4dash.ui.caps
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.titleSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Charges history tab (live session card + recent sessions list) inside EnergyPage.
 */
internal class EnergyChargesSection(
    private val host: PageHost,
    private val board: () -> SimpleBoard,
) {
    private val activity get() = host.activity
    private val kit get() = host.kit
    private val simple get() = host.simple

    var consViews: List<View> = emptyList()
    lateinit var chargesBox: LinearLayout
    var charges = false
        private set

    private lateinit var liveBox: LinearLayout
    private lateinit var liveTitle: TextView
    private lateinit var liveKw: TextView
    private lateinit var liveSub: TextView
    private lateinit var liveChart: ChargeChart
    private lateinit var recentList: LinearLayout

    fun showCharges(on: Boolean) {
        charges = on
        consViews.forEach { it.visibility = if (on) View.GONE else View.VISIBLE }
        if (::chargesBox.isInitialized) chargesBox.visibility = if (on) View.VISIBLE else View.GONE
        if (on) renderCharges()
    }

    fun buildCharges(): LinearLayout {
        val box = kit.column().apply { visibility = View.GONE }
        liveBox = kit.row().apply {
            setPadding(kit.dp(14), kit.dp(10), kit.dp(10), kit.dp(10))
            setOnClickListener { ChargeCard.open(activity) }
        }
        val txt = kit.column()
        liveTitle = kit.text("", 16f).apply { titleSpacing = .12f; typeface = Fonts.medium }
        liveKw = kit.text("", 30f)
        liveSub = kit.text("", 18f, R.color.text_sub)
        txt.addView(liveTitle)
        txt.addView(liveKw, kit.lp(-2, -2, t = 4))
        txt.addView(liveSub, kit.lp(-2, -2, t = 2))
        if (simple) {
            FitText.apply(liveTitle, 25f, 20f)
            FitText.apply(liveSub, 25f, 20f)
            liveTitle.titleSpacing = 0f
        }
        liveBox.addView(txt, kit.lp(if (simple) kit.dp(329) else -2, -2))
        liveChart = ChargeChart(activity, mini = true)
        liveBox.addView(liveChart, kit.lp(0, kit.dp(84), 1f, l = 12))
        box.addView(liveBox, kit.lp(-1, -2, b = 12))
        if (!simple) box.addView(kit.title(activity.getString(R.string.chg_recent).caps(activity)), kit.lp(-1, -2))
        recentList = kit.column()
        box.addView(recentList, kit.lp(-1, 0, 1f, t = 6))
        box.addView(
            kit.toggleTile(activity.getString(R.string.chg_all_history) + " ›") {
                activity.startActivity(Intent(activity, ChargeHistoryActivity::class.java))
            }.apply { textSize = if (simple) 27f else 16f; titleSpacing = if (simple) 0f else .06f },
            kit.lp(-1, kit.dp(if (simple) 80 else 54), t = 8),
        )
        return box
    }

    fun renderCharges() {
        if (!::recentList.isInitialized || !charges) return
        val live = ChargeLog.live.value
        liveBox.visibility = if (live != null) View.VISIBLE else View.GONE
        if (live != null) {
            val c = ChargeChart.color(activity, live.kind)
            liveBox.background = android.graphics.drawable.GradientDrawable().apply {
                corners(activity, kit.dp(14).toFloat())
                setColor((c and 0x00FFFFFF) or (0x1E shl 24))
                edge(activity, 1, (c and 0x00FFFFFF) or (0x70 shl 24))
            }
            liveTitle.setTextColor(c)
            val car = CarBridge.state.value
            liveTitle.text = if (ChargeLog.flowing(live, car)) activity.getString(R.string.chg_now_kind, ChargeText.badge(live.kind))
            else ChargeText.badge(live.kind) + " · " + VehicleState.chargeStatusLabel(car.chargeStatus)
            liveKw.text = ChargeText.kw(live.points.lastOrNull()?.kw) + " kW"
            liveSub.text = ChargeText.soc((ChargeLog.socOf(car) ?: live.socEnd)?.let { TrueSocStore.shown(it) }) + " · " + ChargeText.kwhSigned(live)
            liveChart.session = live
            liveChart.live = true
        }
        val done = ChargeLog.history.value.take(if (simple) { if (live != null) 2 else 3 } else if (live != null) 4 else 5)
        recentList.removeAllViews()
        if (done.isEmpty()) {
            if (simple) recentList.addView(board().label(R.string.chg_none_yet, 29f, R.color.text_sub, 3).apply { gravity = Gravity.CENTER }, kit.lp(-1, -1))
            else recentList.addView(kit.text(activity.getString(R.string.chg_none_yet), 17f, R.color.text_sub), kit.lp(-1, -2, t = 10))
        }
        done.forEach { s -> recentList.addView(recentRow(s), kit.lp(-1, kit.dp(if (simple) 94 else 64), t = if (simple) 6 else 0)) }
    }

    private fun recentRow(s: ChargeSession): View {
        val c = ChargeChart.color(activity, s.kind)
        val r = kit.row().apply { setOnClickListener { ChargeCard.open(activity, s.id) } }
        r.addView(kit.text(ChargeText.badge(s.kind), 14f).apply {
            setTextColor(c); typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = kit.dp(7).toFloat()
                setColor((c and 0x00FFFFFF) or (0x22 shl 24))
                edge(activity, 1, (c and 0x00FFFFFF) or (0x66 shl 24))
            }
        }, kit.lp(kit.dp(40), kit.dp(24)))
        val t = kit.column()
        t.addView(kit.text(ChargeText.title(activity, s), 17f).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        t.addView(kit.text(SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(s.start)), 16f, R.color.text_sub))
        r.addView(t, kit.lp(0, -2, 1f, l = 12))
        val ch = ChargeChart(activity, mini = true).apply { whole = true }
        r.addView(ch, kit.lp(kit.dp(90), kit.dp(34), l = 8))
        host.pageLifecycle.lifecycleScope.launch { ch.session = withContext(Dispatchers.IO) { ChargeLog.load(activity, s.id) } }
        val k = kit.column().apply { gravity = Gravity.END }
        k.addView(kit.text((if (s.kind == ChargeKind.V2L) "−" else "+") + ChargeText.f1(s.kwh), 18f))
        k.addView(kit.text("kWh", 15f, R.color.text_sub))
        r.addView(k, kit.lp(kit.dp(64), -2, l = 8))
        if (simple) {
            r.setBackgroundResource(R.drawable.bg_button)
            r.setPadding(kit.dp(12), 0, kit.dp(12), 0)
            r.getChildAt(0).layoutParams = kit.lp(kit.dp(68), kit.dp(44))
            k.layoutParams = kit.lp(kit.dp(94), -2, l = 8)
            for (i in 0..1) {
                FitText.apply(t.getChildAt(i) as TextView, if (i == 0) 28f else 24f, 20f)
                FitText.apply(k.getChildAt(i) as TextView, 24f, 20f)
            }
        }
        return r
    }
}
