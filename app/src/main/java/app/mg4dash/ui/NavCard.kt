package app.mg4dash.ui

import kotlinx.coroutines.launch
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.map.NavRepo
import java.util.Locale

/**
 * The guidance card (19/11): the Android Auto guidance alone, as MG4Link sends it, big enough to be read while
 * driving. Every place shows everything: the manoeuvre, its distance, the exit, the street, the battery on arrival,
 * the time and km left and the arrival time; only the "then" line (when MG4Link sends one) stays out of the small
 * place. Sizes in sp, none under 22 for a useful text: what does not fit is cut (the street) rather than shrunk.
 */
class NavCard(context: Context) : FrameLayout(context), app.mg4dash.cards.HomeCard {
    override val card = HomeSlots.Card.NAV
    override val view: View get() = this

    override fun place(p: app.mg4dash.cards.CardPlace) { form = formFor(p.size) }

    /** Shown: Android Auto's guidance followed, with MG4Link's battery on arrival (MG4Link #92: Dash estimates nothing). */
    private val follow = app.mg4dash.cards.CardScope()
    override fun shown(on: Boolean) = follow.set(on) {
        launch { NavRepo.nav.collect { n -> show(n, n?.arrivalBattery, n?.stops.orEmpty()) } }
    }

    enum class Form { SMALL, MEDIUM, TALL, WIDE }

    var form: Form = Form.MEDIUM
        set(v) { if (field != v) { field = v; built = null; render() } }

    private var nav: NavRepo.Nav? = null
    private var battery: Int? = null
    /** What is built now: the form, guided or not. */
    private var built: Pair<Form, Boolean>? = null

    private val leftTraffic = Locale.getDefault().country.uppercase() in NavArrowView.LEFT_TRAFFIC

    // The views of the guided layout (filled by [build])
    private var arrow: NavArrowView? = null
    private var distance: TextView? = null
    private var exit: TextView? = null
    private var road: TextView? = null
    private var thenRow: View? = null
    private var thenArrow: NavArrowView? = null
    private var thenText: TextView? = null
    private var batteryText: TextView? = null
    private var batteryLabel: TextView? = null
    private var trip: TextView? = null
    private var time: TextView? = null
    private var km: TextView? = null
    private var eta: TextView? = null

    fun show(n: NavRepo.Nav?, batteryOnArrival: Int?, routeStops: List<NavRepo.Stop> = emptyList()) {
        nav = n; battery = batteryOnArrival; stops = routeStops
        render()
    }

    /** Maps' stops (MG4Link "route_stops"), the destination last; empty: the card as before. */
    private var stops: List<NavRepo.Stop> = emptyList()
    private var stopsBox: LinearLayout? = null
    /** Stops shown in [stopsBox]: [NEXT_ONLY], [ALL], or that many with the destination last. */
    private var stopsLimit = ALL
    private var builtStops = false

    private fun render() {
        val n = nav
        val want = form to (n != null)
        // The stops' layout, in every place but the wide one, built again when they come or go
        if (builtStops != (n != null && stops.isNotEmpty() && form != Form.WIDE)) built = null
        if (built != want) build(want.first, want.second)
        if (n == null) return
        arrow?.set(n)
        distance?.text = n.distanceMeters?.takeIf { it >= 0 }?.let { app.mg4dash.system.Units.navDistance(context, it) } ?: ""
        val ex = exitText(n)
        // A street name, else Android Auto's own words
        val street = n.road.ifBlank { n.actionText }
        if (form == Form.SMALL) { exit?.text = listOf(ex, street).filter { it.isNotBlank() }.joinToString(" · "); road?.visibility = GONE }
        else { exit?.text = ex.ifBlank { n.actionText.takeIf { it != street }.orEmpty() }; road?.text = street }
        exit?.visibility = if (exit?.text.isNullOrEmpty()) GONE else VISIBLE
        val t = n.then
        thenRow?.visibility = if (t != null) VISIBLE else GONE
        if (t != null) {
            thenArrow?.setShape(NavGlyph.shape(t.eventType, t.side, t.exitNumber, t.angle, leftTraffic))
            thenText?.text = listOf(context.getString(R.string.nav_then), t.road).filter { it.isNotBlank() }.joinToString(" · ")
        }
        val b = battery
        batteryText?.apply {
            visibility = if (b != null) VISIBLE else GONE
            if (b != null) {
                text = context.getString(if (form == Form.WIDE) R.string.nav_battery_short else R.string.nav_battery, b)
                setTextColor(Themes.color(context, batteryColor(b)))
            }
        }
        batteryLabel?.visibility = if (b != null) VISIBLE else GONE
        val minutes = n.totalSeconds?.takeIf { it > 0 }?.let { minutesText(it) }
        val left = n.totalMeters?.takeIf { it > 0 }?.let { app.mg4dash.system.Units.navDistance(context, it) }
        val at = n.arrival.takeIf { it.isNotBlank() }
        trip?.text = listOfNotNull(minutes, left, at).joinToString(" · ")
        time?.text = minutes.orEmpty(); km?.text = left.orEmpty()
        eta?.text = at?.let { context.getString(R.string.nav_arrival_at, it) }.orEmpty()
        renderStops()
    }

    private fun renderStops() { stopsBox?.let { fillStops(it, stopsLimit) } }

    /** Each stop with its arrival time: now + the legs and the charges before it. */
    private fun timed(): List<Pair<NavRepo.Stop, Long>> {
        var at = clock(); val out = ArrayList<Pair<NavRepo.Stop, Long>>()
        for (s in stops) { at += (s.legSeconds ?: 0L) * 1000L; out += s to at; at += (s.charge?.chargeSeconds ?: 0L) * 1000L }
        return out
    }

    /** One row per stop shown, a line saying how many are left out before the destination. */
    private fun fillStops(box: LinearLayout, limit: Int) {
        box.removeAllViews()
        box.visibility = if (stops.isEmpty()) GONE else VISIBLE
        val all = timed()
        val shown = pick(all, limit) { it.first.destination }
        val hidden = all.size - shown.size
        val fmt = android.text.format.DateFormat.getTimeFormat(context)
        for ((i, p) in shown.withIndex()) {
            val (s, at) = p
            if (i > 0 && i == shown.lastIndex && hidden > 0) box.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4f), 0, dp(4f))
                addView(text(26f, true, color = R.color.text_sub).apply {
                    text = "⋯"; gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(40f), LinearLayout.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(14f) }
                })
                addView(text(22f, color = R.color.text_sub).apply {
                    text = if (hidden == 1) context.getString(R.string.nav_more_stop) else context.getString(R.string.nav_more_stops, hidden)
                })
            }) else if (i > 0) box.addView(View(context).apply {
                setBackgroundColor(Themes.color(context, R.color.panel_border))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f)).apply { topMargin = dp(9f); bottomMargin = dp(9f) }
            })
            box.addView(stopRow(s, fmt.format(java.util.Date(at))))
        }
    }

    /** A stop: its icon, name, leg (time · km · arrival time); on the right the % on arrival → at departure, the charge. */
    private fun stopRow(s: NavRepo.Stop, arrival: String): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        addView(ImageView(context).apply {
            setImageResource(if (s.destination) R.drawable.ic_map else R.drawable.ic_bolt)
            setColorFilter(Themes.color(context, if (s.destination) R.color.text_value else R.color.accent_action))
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { rightMargin = dp(14f) }
        })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(24f, true).apply {
                text = s.name ?: context.getString(if (s.destination) R.string.nav_stop_destination else R.string.nav_stop_charge)
            })
            addView(text(22f, color = R.color.text_sub).apply {
                text = listOfNotNull(s.legSeconds?.takeIf { it > 0 }?.let { minutesText(it) },
                    s.legMeters?.takeIf { it > 0 }?.let { app.mg4dash.system.Units.navDistance(context, it.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) },
                    arrival).joinToString(" · ")
            })
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.END; setPadding(dp(10f), 0, 0, 0)
            val pct = percents(s)
            if (pct.isNotEmpty()) addView(text(26f, true).apply { text = pct; gravity = Gravity.END })
            s.charge?.chargeSeconds?.takeIf { it > 0 }?.let { cs ->
                addView(text(22f, color = R.color.text_sub).apply { text = context.getString(R.string.nav_stop_charging, minutesText(cs)); gravity = Gravity.END })
            }
        })
    }

    /** "18 %  →  70 %": only the % on arrival takes the warning colour. */
    private fun percents(s: NavRepo.Stop): CharSequence {
        val a = s.arrivalPercent
        val head = a?.let { "$it %" }.orEmpty()
        val full = listOf(head, s.charge?.departurePercent?.let { "$it %" }.orEmpty()).filter { it.isNotEmpty() }.joinToString("  →  ")
        return android.text.SpannableString(full).apply {
            if (a != null) setSpan(android.text.style.ForegroundColorSpan(Themes.color(context, batteryColor(a))), 0, head.length, 0)
        }
    }

    /** The whole route in a window (a touch on the small and medium places): every stop, the destination last. */
    private fun openRoute() {
        val a = context as? android.app.Activity ?: return
        if (stops.isEmpty()) return
        lateinit var dialog: android.app.AlertDialog
        val n = nav
        val sub = listOfNotNull(n?.totalSeconds?.takeIf { it > 0 }?.let { minutesText(it) },
            n?.totalMeters?.takeIf { it > 0 }?.let { app.mg4dash.system.Units.navDistance(context, it) },
            n?.arrival?.takeIf { it.isNotBlank() }?.let { context.getString(R.string.nav_arrival_at, it) }).joinToString(" · ")
        val body = routeWindow(a, sub.ifEmpty { null }) { dialog.dismiss() }
        dialog = android.app.AlertDialog.Builder(a).setView(body).create()
        dialog.setCanceledOnTouchOutside(true)
        Dialogs.show(dialog)
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.window?.setLayout(minOf(dp(900f), a.resources.displayMetrics.widthPixels - dp(80f)), android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /** The route window's content, in the options windows' frame. */
    internal fun routeWindow(a: android.app.Activity, sub: String?, onClose: () -> Unit): View = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL; background = Rows.windowBackground(a); setPadding(dp(32f), 0, dp(32f), dp(28f))
        addView(Rows.titleBar(a, R.drawable.ic_map, a.getString(R.string.nav_route), sub = sub) { onClose() })
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fillStops(list, ALL)
        addView(Rows.scrolling(a, list, Rows.contentRoom(a)), LinearLayout.LayoutParams(-1, -2))
    }

    private fun exitText(n: NavRepo.Nav): String {
        val e = n.exitNumber?.takeIf { it > 0 } ?: return ""
        if (n.eventType !in ROUNDABOUTS) return ""
        return if (e == 1) context.getString(R.string.nav_exit_first) else context.getString(R.string.nav_exit_n, e)
    }

    private fun minutesText(s: Long): String = if (s >= 3600) context.getString(R.string.cc_dur_hm, (s / 3600).toInt(), ((s % 3600) / 60).toInt()) else context.getString(R.string.cc_min, ((s + 59) / 60).toInt())

    // ── Layouts ──

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()

    private fun text(size: Float, bold: Boolean = false, color: Int = R.color.text_value, center: Boolean = false) = TextView(context).apply {
        setTextColor(Themes.color(context, color)); setTextSize(TypedValue.COMPLEX_UNIT_SP, size); maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END; includeFontPadding = false
        if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        if (center) gravity = Gravity.CENTER_HORIZONTAL
    }

    private fun gap(h: Float) = View(context).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) }
    private fun rule(vertical: Boolean, len: Int = 0) = View(context).apply {
        setBackgroundColor(Themes.color(context, R.color.panel_border))
        layoutParams = if (vertical) LinearLayout.LayoutParams(dp(2f), len) else LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(2f)).apply { topMargin = dp(12f); bottomMargin = dp(10f) }
    }
    private fun glyph(px: Float) = NavArrowView(context).apply { layoutParams = LinearLayout.LayoutParams(dp(px), dp(px)) }
    private fun then(size: Float, px: Float): View {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(10f), 0, 0) }
        thenArrow = glyph(px).also { row.addView(it) }
        thenText = text(size).apply { setPadding(dp(10f), 0, 0, 0) }.also { row.addView(it) }
        return row.also { thenRow = it }
    }

    private fun clear() {
        removeAllViews()
        arrow = null; distance = null; exit = null; road = null; thenRow = null; thenArrow = null; thenText = null
        batteryText = null; batteryLabel = null; trip = null; time = null; km = null; eta = null; stopsBox = null
    }

    private fun build(f: Form, guided: Boolean) {
        clear()
        built = f to guided
        val content: View = if (!guided) idle(f) else if (stops.isNotEmpty() && f == Form.SMALL) smallStops() else if (stops.isNotEmpty() && f == Form.MEDIUM) mediumStops() else when (f) {
            Form.SMALL -> LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14f), dp(10f), dp(18f), dp(10f))
                arrow = glyph(176f).also { addView(it) }
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(14f), 0, 0, 0)
                    distance = text(58f, true).also { addView(it) }
                    addView(gap(4f)); exit = text(23f).also { addView(it) }
                    road = text(23f).also { it.visibility = GONE; addView(it) }
                    addView(gap(10f)); batteryText = text(24f, true).also { addView(it) }
                    addView(gap(4f)); trip = text(23f).also { addView(it) }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            Form.MEDIUM -> LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14f), dp(14f), dp(18f), dp(14f))
                arrow = glyph(220f).also { addView(it) }
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(16f), 0, 0, 0)
                    distance = text(68f, true).also { addView(it) }
                    addView(gap(4f)); exit = text(30f, true).also { addView(it) }
                    addView(gap(4f)); road = text(24f).also { addView(it) }
                    addView(then(24f, 56f))
                    addView(rule(false))
                    batteryText = text(26f, true).also { addView(it) }
                    addView(gap(4f)); trip = text(24f).also { addView(it) }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            Form.TALL -> if (stops.isNotEmpty()) tallStops() else LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; setPadding(dp(20f), dp(22f), dp(20f), dp(22f))
                arrow = glyph(280f).also { addView(it) }
                addView(gap(8f)); distance = text(80f, true, center = true).also { addView(it) }
                exit = text(32f, true, center = true).also { addView(it) }
                addView(gap(4f)); road = text(26f, center = true).also { addView(it) }
                addView(then(26f, 60f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(rule(false))
                batteryText = text(28f, true, center = true).also { addView(it) }
                addView(gap(6f)); trip = text(26f, center = true).also { addView(it) }
            }
            Form.WIDE -> LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(24f), dp(20f), dp(32f), dp(20f))
                arrow = glyph(300f).also { addView(it) }
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(24f), 0, dp(24f), 0)
                    distance = text(84f, true).also { addView(it) }
                    addView(gap(4f)); exit = text(34f, true).also { addView(it) }
                    addView(gap(4f)); road = text(28f).also { addView(it) }
                    addView(then(28f, 64f))
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(rule(true, dp(300f)))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(32f), 0, 0, 0)
                    batteryText = text(52f, true).also { addView(it) }
                    batteryLabel = text(24f).apply { setText(R.string.nav_on_arrival) }.also { addView(it) }
                    addView(gap(18f)); time = text(30f, true).also { addView(it) }
                    addView(gap(4f)); km = text(28f).also { addView(it) }
                    addView(gap(4f)); eta = text(28f).also { addView(it) }
                }, LinearLayout.LayoutParams(dp(330f), LinearLayout.LayoutParams.WRAP_CONTENT))
            }
        }
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        builtStops = guided && stops.isNotEmpty() && f != Form.WIDE
        // Small and medium places show some stops: a touch opens the whole route
        if (builtStops && f != Form.TALL) setOnClickListener { openRoute() } else { setOnClickListener(null); isClickable = false }
    }

    /**
     * Tall place with Maps' stops (#216): the stops that fit at the bottom, the guidance above them taking all the
     * height they leave, bigger as it grows ([tall]: the size and the number of stops, from the place's height).
     */
    private fun tallStops(): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(20f), dp(18f), dp(22f), dp(18f))
        val (tier, limit) = tall
        val top: View = when (tier) {
            Tier.BIG -> LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                arrow = glyph(220f).also { addView(it) }
                addView(gap(6f)); distance = text(80f, true, center = true).also { addView(it) }
                exit = text(32f, true, center = true).also { addView(it) }
                addView(gap(2f)); road = text(28f, center = true).also { addView(it) }
                addView(then(26f, 60f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(gap(12f)); trip = text(28f, color = R.color.text_sub, center = true).also { addView(it) }
            }
            Tier.LARGE -> LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    arrow = glyph(190f).also { addView(it) }
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(18f), 0, 0, 0)
                        distance = text(72f, true).also { addView(it) }
                        addView(gap(2f)); exit = text(30f, true).also { addView(it) }
                        addView(gap(2f)); road = text(26f).also { addView(it) }
                        addView(then(24f, 56f))
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                })
                addView(gap(12f)); trip = text(26f, color = R.color.text_sub).also { addView(it) }
            }
            Tier.COMPACT -> LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    arrow = glyph(150f).also { addView(it) }
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL; setPadding(dp(16f), 0, 0, 0)
                        distance = text(60f, true).also { addView(it) }
                        addView(gap(2f)); exit = text(26f, true).also { addView(it) }
                        addView(gap(2f)); road = text(24f).also { addView(it) }
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                })
                addView(gap(8f)); trip = text(23f, color = R.color.text_sub).also { addView(it) }
            }
        }
        addView(top, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        addView(rule(false))
        addView(stopsBoxOf(limit))
    }

    enum class Tier { COMPACT, LARGE, BIG }
    /** The tall place's guidance size and stops shown, for its height (set in [onMeasure]). */
    private var tall: Pair<Tier, Int> = Tier.COMPACT to ALL

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = MeasureSpec.getSize(heightMeasureSpec)
        if (form == Form.TALL && nav != null && stops.isNotEmpty() && h > 0) {
            val t = tallFor(h / resources.displayMetrics.density, stops.size)
            if (t != tall) { tall = t; built = null; render() }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Compact guidance row: arrow [px], distance [big], street. */
    private fun guidanceRow(px: Float, big: Float, small: Float, withExit: Boolean) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        arrow = glyph(px).also { addView(it) }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14f), 0, 0, 0)
            distance = text(big, true).also { addView(it) }
            exit = text(small + 2f, true).also { addView(it); if (!withExit) it.visibility = GONE }
            road = text(small).also { addView(it) }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun stopsBoxOf(limit: Int) = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        .also { stopsBox = it; stopsLimit = limit }

    private fun stopsRule() = rule(false).apply { (layoutParams as LinearLayout.LayoutParams).apply { topMargin = dp(8f); bottomMargin = dp(8f) } }

    /** Small place with stops: the guidance and the next stop only (a touch opens the whole route). */
    private fun smallStops(): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(16f), dp(10f), dp(18f), dp(10f))
        addView(guidanceRow(120f, 52f, 23f, false))
        addView(stopsRule())
        addView(stopsBoxOf(NEXT_ONLY))
    }

    /** Medium place with stops: the guidance, the next charger in full, "⋯ N more stops", the destination. */
    private fun mediumStops(): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(18f), dp(14f), dp(20f), dp(14f))
        addView(guidanceRow(140f, 58f, 24f, true))
        addView(stopsRule())
        addView(stopsBoxOf(2))
    }

    private fun idle(f: Form): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        val big = when (f) { Form.SMALL -> 26f; Form.WIDE -> 32f; else -> 30f }
        addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_map); setColorFilter(Themes.color(context, R.color.text_disabled))
            layoutParams = LinearLayout.LayoutParams(dp(big * 3), dp(big * 3))
        })
        addView(text(big, true, center = true).apply { setText(R.string.nav_idle) })
        addView(text(22f, color = R.color.text_sub, center = true).apply { setText(R.string.nav_idle_sub) })
    }

    companion object {
        /** Now, for the stops' arrival times (tests replace it). */
        internal var clock: () -> Long = { System.currentTimeMillis() }
        private const val ALL = Int.MAX_VALUE
        private const val NEXT_ONLY = 0

        /** The stops shown out of [all] for [limit]: the next one only, all, or the first ones and the destination. */
        internal fun <T> pick(all: List<T>, limit: Int, destination: (T) -> Boolean = { false }): List<T> = when {
            all.isEmpty() -> all
            limit == NEXT_ONLY -> listOf(all.firstOrNull { !destination(it) } ?: all.last())
            all.size <= limit -> all
            else -> all.take(limit - 1) + all.last()
        }

        private val ROUNDABOUTS = setOf(NavRepo.Turn.ROUNDABOUT, NavRepo.Turn.ROUNDABOUT_ENTER, NavRepo.Turn.ROUNDABOUT_EXIT)

        /** A stop's row and its separator, dp; the padding and rule around the list; each guidance size's height. */
        private const val ROW_DP = 74f
        private const val FRAME_DP = 62f
        private const val COMPACT_DP = 190f
        private const val LARGE_DP = 290f
        private const val BIG_DP = 430f

        /**
         * Tall place of [heightDp] with [count] stops: the guidance's size and the stops shown. As many stops as fit
         * under the compact guidance (the rest as "⋯ N more stops" before the destination), then the biggest guidance
         * the height left allows.
         */
        internal fun tallFor(heightDp: Float, count: Int): Pair<Tier, Int> {
            val fit = ((heightDp - FRAME_DP - COMPACT_DP) / ROW_DP).toInt().coerceAtLeast(1)
            val limit = if (count <= fit) ALL else (fit - 1).coerceAtLeast(1)
            val rows = if (count <= fit) count else fit
            val left = heightDp - FRAME_DP - rows * ROW_DP
            return (if (left >= BIG_DP) Tier.BIG else if (left >= LARGE_DP) Tier.LARGE else Tier.COMPACT) to limit
        }

        /** The layout for a place of [size]: the large place as the wide one (its height adds nothing to read). */
        fun formFor(size: HomeSlots.Size?): Form = when (size?.form) {
            HomeSlots.Size.SMALL -> Form.SMALL
            HomeSlots.Size.TALL -> Form.TALL
            HomeSlots.Size.WIDE, HomeSlots.Size.LARGE -> Form.WIDE
            else -> Form.MEDIUM
        }

        /** The battery on arrival in the text colour, orange under 20 %, red under 10 % (the owner's mockups, 19/11). */
        fun batteryColor(p: Int): Int = when { p < 10 -> R.color.accent_danger; p < 20 -> R.color.accent_heat; else -> R.color.text_value }
    }
}
