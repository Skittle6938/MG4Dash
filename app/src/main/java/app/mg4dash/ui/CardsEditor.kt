package app.mg4dash.ui

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeSlots.Card

/**
 * Edit mode of the home screen (#97), opened by pinching the home screen or from Settings › Home.
 * Over each place, what it shows: a medium place shows the climate, the media or cards; the cards it
 * goes through are turned on or off with a touch, and a card taken from another place leaves it (a
 * small map of the screen on the card tells where it is now). The home screen follows at once
 * underneath. The map card's place also sets its app, the web app's its address.
 * Over the bar: Default (the home screen as it always was) and Done.
 */
object CardsEditor {
    /** A place on screen: its model and its view. */
    class Target(val slot: HomeSlots.Slot, val view: View)

    /** The connection bar's place: the one holding it now (null: hidden) and how to move it (null: hide it). */
    class Connections(val host: () -> String?, val set: (String?) -> Unit)

    /** Map card's extra line: the map app's name and how to change it. */
    class MapApp(val name: () -> String, val pick: (() -> Unit) -> Unit)

    private const val TAG = "mg4dash_cards_editor"
    /** Text and icon on the accent (Done, the order numbers): dark in both themes. */
    private const val ON_ACCENT = 0xFF0B0F17.toInt()
    private val MEDIUM: android.graphics.Typeface = app.mg4dash.ui.Fonts.medium
    /** Home extra: open the edit mode (Settings › Home). */
    const val EXTRA_EDIT = "edit_cards"

    /** A layout chosen in the edit mode: home is rebuilt, then the edit mode opens again. */
    @Volatile var reopen = false

    fun isOpen(activity: Activity) = activity.findViewById<ViewGroup>(android.R.id.content).findViewWithTag<View>(TAG) != null

    /** [unavailable]: cards not offered now (the power, shown in the energy card); [dock]: the bar, where the buttons go. */
    fun show(activity: Activity, layout: HomeSlots.Layout, targets: List<Target>, unavailable: Set<Card>, dock: View?,
             mapApp: MapApp?, connections: Connections? = null, onChange: () -> Unit) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        root.findViewWithTag<View>(TAG)?.let { root.removeView(it) }
        root.addView(Overlay(activity, layout, targets, unavailable, dock, mapApp, connections, onChange).apply { tag = TAG }, FrameLayout.LayoutParams(-1, -1))
    }

    /** Closes it as Done does (the home key, 29/11): false when it was not open. */
    fun finish(activity: Activity): Boolean {
        val o = activity.findViewById<ViewGroup>(android.R.id.content).findViewWithTag<View>(TAG) as? Overlay ?: return false
        o.done(); return true
    }

    fun close(activity: Activity) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content)
        root.findViewWithTag<View>(TAG)?.let { root.removeView(it) }
    }

    private class Overlay(val activity: Activity, val layout: HomeSlots.Layout, val targets: List<Target>, val unavailable: Set<Card>,
                          val dock: View?, val mapApp: MapApp?, val connections: Connections?, val onChange: () -> Unit) : FrameLayout(activity) {
        private val prefs = Prefs(activity)
        private val d = resources.displayMetrics.density
        private fun dp(v: Int) = (v * d).toInt()
        // Theme colours (#38, mockups v4): neutral, light in the light theme
        private val ink = Themes.color(context, R.color.text_value)
        private val sub = Themes.color(context, R.color.text_sub)
        private val idle = Themes.color(context, R.color.button_idle)
        private val off = Themes.color(context, R.color.text_disabled)
        private val ground = Themes.color(context, R.color.bg_top)
        /** The places' ground and their options' (pinch menu v2), opaque. */
        private val panel = Themes.color(context, R.color.panel) or (0xFF shl 24)
        private val raised = mix(panel, idle)
        // The accent chosen in Settings › Look on the ticked widgets, the buttons and the frames; the rest neutral
        private val accent = Themes.select(context)
        /** A light touch of the accent (owner's choice): a tint, the outline and the text, as the Settings tabs. */
        private val tint = Soft.lit(context, accent and 0x00FFFFFF or (0x2E shl 24))
        /** What is written on [tint]; a filled button or number, and what is written on it. */
        private val onTint = Soft.onLit(context, accent)
        private val full = Soft.lit(context, accent)
        private val onFull = Soft.onLit(context, ON_ACCENT)
        /** The places' thin outline: the accent at about 35 %. */
        private val outline = accent and 0x00FFFFFF or (0x59 shl 24)
        private val line15 = maxOf(1, (1.5f * d).toInt())
        private val boxes = mutableListOf<Pair<Target, LinearLayout>>()
        /** Layout, Default and Done, over the bar: in a row at the bottom, in a column on the vertical bar. */
        private val vertical = dock != null && dock.height > dock.width
        private val controls = LinearLayout(context).apply {
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        private val config: HomeSlots.Config get() = HomeSlots.load(prefs, layout, unavailable)

        init {
            // Opaque (owner's request): the bar's buttons and the cards' icons showed through
            setBackgroundColor(ground or (0xFF shl 24))
            isClickable = true   // home underneath receives nothing while editing
            targets.forEach { t -> LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }.also { boxes += t to it; addView(it) } }
            buildControls()
            addView(controls, LayoutParams(-2, -2))
            render()
        }

        /** Edit mode buttons (pinch menu v2): Done filled with the accent, Default and Layout plain, the profile last. */
        /** Done: closed, home following what changed. */
        fun done() { close(activity); onChange() }

        private fun buildControls() {
            val small = vertical
            fun sized(dr: Drawable, w: Int, h: Int = w) = dr.apply { setBounds(0, 0, w, h) }
            fun button(icon: Drawable, label: Int, go: Boolean, onClick: (View) -> Unit) = TextView(context).apply {
                gravity = Gravity.CENTER
                val fg = if (go) onFull else ink
                setTextColor(fg); typeface = MEDIUM
                background = GradientDrawable().apply { corners(context, dp(16).toFloat()); setColor(if (go) full else idle) }
                text = context.getString(label)
                setCompoundDrawables(null, icon, null, null); compoundDrawablePadding = dp(if (small) 6 else 2)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (small) 17f else 20f)
                setPadding(dp(4), dp(if (small) 10 else 4), dp(4), dp(if (small) 10 else 4))
                if (small) {
                    // A long word (Predefinito, Por defecto) is smaller rather than cut by the narrow bar
                    val room = (dock?.width ?: dp(72)) - dp(12) - dp(12)
                    val word = paint.measureText(context.getString(label))
                    if (word > room) setTextSize(TypedValue.COMPLEX_UNIT_PX, maxOf(textSize * room / word, 9 * resources.displayMetrics.scaledDensity))
                }
                setOnClickListener { onClick(it) }
            }
            fun vector(res: Int, tint: Int) = sized(context.getDrawable(res)!!.mutate().apply { setTint(tint) }, dp(26))
            val done = button(vector(R.drawable.ic_check, onFull), R.string.wc_done, true) { done() }
            val reset = button(vector(R.drawable.ic_reset, ink), R.string.wc_reset, false) { v ->
                SourceMenu.confirm(activity, v, context.getString(R.string.wc_reset_confirm), context.getString(R.string.wc_reset)) {
                    HomeSlots.reset(prefs, layout); render(); onChange()
                }
            }
            val glyph = LayoutPicker.glyph(context, layout, if (vertical) 34 else 38, if (vertical) 22 else 24)
            val pick = button(sized(glyph, glyph.intrinsicWidth, glyph.intrinsicHeight), R.string.ly_title, false) { v ->
                LayoutPicker.show(activity, v, layout, side = vertical) { chosen ->
                    if (chosen == layout) return@show
                    // Another grid of places: home is rebuilt with it, the edit mode opens again over it
                    HomeSlots.choose(prefs, chosen)
                    Themes.publish(activity)
                    reopen = true
                    close(activity)
                    Themes.recreateSmooth(activity)
                }
            }
            val owner = app.mg4dash.system.Profiles.dashboardOwner(activity)
            val profile = if (app.mg4dash.system.Profiles.list(activity).size > 1) LinearLayout(context).apply {
                orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(TextView(context).apply {
                    text = owner.name.trim().take(2).uppercase(); setTextColor(ink); typeface = MEDIUM
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); gravity = Gravity.CENTER
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(idle) }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(TextView(context).apply {
                    text = owner.name; setTextColor(sub); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(if (vertical) -1 else -2, -2).apply { if (vertical) topMargin = dp(6) else leftMargin = dp(10) })
            } else null
            if (vertical) {
                val w = (dock?.width ?: dp(72)) - dp(12)
                controls.gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
                controls.setPadding(0, dp(14), 0, dp(14))
                listOf(done, reset, pick).forEachIndexed { i, b ->
                    b.minHeight = w
                    controls.addView(b, LinearLayout.LayoutParams(w, -2).apply { if (i > 0) topMargin = dp(12) })
                }
                controls.addView(View(context), LinearLayout.LayoutParams(1, 0, 1f))
                profile?.let { controls.addView(it, LinearLayout.LayoutParams(w + dp(8), -2)) }
            } else {
                // Over the bar's own buttons, in a row in the same order
                controls.background = GradientDrawable().apply { corners(context, resources.getDimension(R.dimen.radius_panel), Soft.PANEL); setColor(ground or (0xFF shl 24)) }
                controls.setPadding(dp(16), dp(4), dp(16), dp(4))
                listOf(done, reset, pick).forEachIndexed { i, b ->
                    controls.addView(b, LinearLayout.LayoutParams(dp(130), -1).apply { if (i > 0) leftMargin = dp(12); topMargin = dp(2); bottomMargin = dp(2) })
                }
                profile?.let { controls.addView(it, LinearLayout.LayoutParams(-2, -1).apply { leftMargin = dp(24) }) }
            }
        }

        /** Each box over its place, the buttons over the bar: the home screen underneath is already laid out. */
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val origin = IntArray(2).also { getLocationInWindow(it) }
            boxes.forEach { (target, box) ->
                val at = IntArray(2).also { target.view.getLocationInWindow(it) }
                (box.layoutParams as LayoutParams).apply {
                    gravity = Gravity.TOP or Gravity.START
                    leftMargin = at[0] - origin[0]; topMargin = at[1] - origin[1]
                    width = target.view.width; height = target.view.height
                }
            }
            (controls.layoutParams as LayoutParams).apply {
                val bar = dock?.takeIf { it.isShown && it.width > 0 }
                if (bar == null) {
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; bottomMargin = dp(20); width = -2; height = -2
                } else {
                    val at = IntArray(2).also { bar.getLocationInWindow(it) }
                    gravity = Gravity.TOP or Gravity.START
                    leftMargin = at[0] - origin[0]; topMargin = at[1] - origin[1]
                    width = bar.width; height = bar.height
                }
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        private fun render() {
            val c = config
            boxes.forEach { (t, box) -> fill(c, t, box) }
        }

        private fun change(ch: HomeSlots.Change) {
            when (ch.refused) {
                HomeSlots.Refusal.KEEP_ONE, HomeSlots.Refusal.NO_CARD -> Toasts.show(context, R.string.wc_keep_one)
                HomeSlots.Refusal.ONLY_CARD_THERE -> Toasts.show(context, R.string.wc_keep_one_there, long = true)
                HomeSlots.Refusal.TOO_BIG -> Toasts.show(context, R.string.wc_too_big, long = true)
                HomeSlots.Refusal.MEDIA_ALONE -> Toasts.show(context, R.string.wc_media_alone)
                HomeSlots.Refusal.EMPTY_SLOT -> Toasts.show(context, R.string.wc_place_empty)
                HomeSlots.Refusal.KEEP_ONE_SLOT -> Toasts.show(context, R.string.wc_keep_one_slot)
                null -> {
                    // The Speed cameras card put in a place: useless with its alerter off
                    if (Card.RADAR in ch.config.placed() && Card.RADAR !in config.placed()) app.mg4dash.radar.RadarWarner.set(context, true)
                    HomeSlots.save(prefs, ch.config); render(); onChange() }
            }
        }

        /** A large place: its cards as tiles with the icon above the name, six to a row. */
        private fun large(size: HomeSlots.Size) = size.span == 2 || size == HomeSlots.Size.TALL || size == HomeSlots.Size.HALF

        private fun placeTitle(size: HomeSlots.Size) = when {
            large(size) -> R.string.wc_place_big
            size == HomeSlots.Size.SMALL -> R.string.wc_place_small
            else -> R.string.wc_place_medium
        }

        /** Halfway between two opaque colours. */
        private fun mix(a: Int, b: Int) = android.graphics.Color.rgb(
            (android.graphics.Color.red(a) + android.graphics.Color.red(b)) / 2,
            (android.graphics.Color.green(a) + android.graphics.Color.green(b)) / 2,
            (android.graphics.Color.blue(a) + android.graphics.Color.blue(b)) / 2)

        private fun rounded(radius: Int, fill: Int, stroke: Int? = null) = GradientDrawable().apply {
            corners(context, dp(radius).toFloat(), if (radius < 12) 24 else Soft.TILE); setColor(fill)
            stroke?.let { edge(context, line15, it) }
        }

        /**
         * One place (pinch menu v2): a header (its size, what to do, Cards | Media where the media fits), the cards as
         * tiles of one size (the number: the order they go by), then the options of the cards ticked side by side.
         */
        private fun fill(c: HomeSlots.Config, t: Target, box: LinearLayout) {
            box.removeAllViews()
            box.setPadding(dp(16), dp(12), dp(16), dp(12))
            box.background = GradientDrawable().apply {
                corners(context, resources.getDimension(R.dimen.radius_panel), Soft.PANEL)
                setColor(panel); edge(context, line15, outline)
            }
            val id = t.slot.id
            val size = t.slot.size
            val here = c.fill(id)
            val media = here == HomeSlots.Fill.Media
            val empty = here == HomeSlots.Fill.Empty
            val cards = (here as? HomeSlots.Fill.Cards)?.cards.orEmpty()
            val wide = large(size)
            val inner = ((t.view.width - dp(32)) / d).toInt()

            // Header: the place's size and what to do there; Cards | Media, or where it is on the screen
            val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val titles = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            titles.addView(TextView(context).apply {
                text = context.getString(placeTitle(size)); setTextColor(ink); typeface = MEDIUM
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 23f); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            })
            titles.addView(TextView(context).apply {
                text = when {
                    media -> context.getString(R.string.wc_place_media)
                    empty -> context.getString(R.string.wc_place_empty)
                    wide -> context.getString(R.string.wc_place_hint)
                    cards.size <= 1 -> context.getString(R.string.wc_place_one)
                    else -> context.getString(R.string.wc_place_n, cards.size)
                }
                setTextColor(sub); setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f); maxLines = 3; ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            header.addView(titles, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(12) })
            if (HomeSlots.mediaFits(size)) {
                val labels = listOf(context.getString(R.string.wc_kind_cards), context.getString(R.string.wc_kind_media), context.getString(R.string.wc_kind_empty))
                val kinds = listOf(HomeSlots.Kind.CARDS, HomeSlots.Kind.MEDIA, HomeSlots.Kind.EMPTY)
                val selected = when { media -> 1; empty -> 2; else -> 0 }
                header.addView(segmented(labels, selected, fill = false) { i ->
                    if (i != selected) change(HomeSlots.setKind(config, id, kinds[i], unavailable))
                }, LinearLayout.LayoutParams(-2, dp(50)))
            } else {
                val labels = listOf(context.getString(R.string.wc_kind_cards), context.getString(R.string.wc_kind_empty))
                val kinds = listOf(HomeSlots.Kind.CARDS, HomeSlots.Kind.EMPTY)
                val selected = if (empty) 1 else 0
                header.addView(segmented(labels, selected, fill = false) { i ->
                    if (i != selected) change(HomeSlots.setKind(config, id, kinds[i], unavailable))
                }, LinearLayout.LayoutParams(-2, dp(50)))
            }
            box.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

            val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            if (media) column.addView(mediaBlock(), LinearLayout.LayoutParams(-1, dp(140)))
            else if (empty) column.addView(emptyBlock(), LinearLayout.LayoutParams(-1, -2))
            else {
                // Only the cards that suit this place (owner's choice): the list stays short
                val offered = Card.entries.filter { it !in unavailable && HomeSlots.fits(it, size) }
                // About four to a third of the screen, more only in a clearly wider place (29/11)
                val third = resources.displayMetrics.widthPixels / 3f
                val cols = maxOf(4, (t.view.width / third * 4).toInt())
                val grid = Grid(context, cols, dp(if (wide) 76 else 58), dp(if (wide) 8 else 6))
                offered.forEach { card ->
                    grid.addView(tile(card, cards.indexOf(card) + 1, c.slotOf(card)?.takeIf { it != id }, wide) {
                        change(HomeSlots.toggle(config, id, card, unavailable))
                    })
                }
                column.addView(grid, LinearLayout.LayoutParams(-1, -2))
            }

            // Options of the cards ticked, side by side under the tiles
            val options = mutableListOf<View>()
            val map = Card.MAP in cards
            val web = Card.WEB in cards
            if (map) mapApp?.let { m -> options += option(context.getString(R.string.wc_map), valueRow(m.name()), onClick = { m.pick { render(); onChange() } }) }
            if (web) options += option(context.getString(R.string.wc_web_address), valueRow(webSummary()), onClick = { editUrls() })
            // The web app and the map card (#98): fixed full screen or a window over home
            val alone = cards.size == 1
            val directActive = alone && ((map && prefs.mapDirectTouch) || (web && prefs.webDirectTouch))
            fun doubleTap(forMap: Boolean): View {
                val dimmed = alone && (if (forMap) prefs.mapDirectTouch else prefs.webDirectTouch)
                val control = segmented(listOf(context.getString(R.string.wc_dt_full_short), context.getString(R.string.wc_dt_float_short)),
                    if (if (forMap) prefs.mapFloat else prefs.webFloat) 1 else 0, fill = true) { i ->
                    if (dimmed) return@segmented
                    if (forMap) prefs.mapFloat = i == 1 else prefs.webFloat = i == 1
                    render(); onChange()
                }.apply { alpha = if (dimmed) 0.4f else 1f }
                return option(context.getString(when {
                    !(map && web) -> R.string.wc_double_tap_short
                    forMap -> R.string.wc_double_tap_app
                    else -> R.string.wc_double_tap
                }), control)
            }
            if (web) options += doubleTap(forMap = false)
            if (map) options += doubleTap(forMap = true)
            // How long a web page or the map's app stays awake after a touch (#98)
            if ((web || map && prefs.mapApp != null) && !directActive) options += option(context.getString(R.string.wc_wake_label), stepper())
            // Direct touches without waking first, when alone in this place (#259, off by default)
            if (map || web) {
                val on = alone && (if (map) prefs.mapDirectTouch else prefs.webDirectTouch)
                val sw = SwitchView(context).apply { this.on = on; alpha = if (alone) 1f else 0.4f }
                val row = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    addView(sw, LinearLayout.LayoutParams(dp(70), dp(36)))
                }
                options += option(context.getString(R.string.wc_direct_touch), row, onClick = {
                    if (!alone) Toasts.show(context, R.string.wc_direct_touch_alone)
                    else {
                        if (map) prefs.mapDirectTouch = !on else prefs.webDirectTouch = !on
                        render(); onChange()
                    }
                })
            }
            // The connection bar: here (one place at a time); switched off where it is, hidden
            if (!empty) connections?.let { conn ->
                val on = conn.host() == id
                val fits = HomeSlots.canHoldConnections(c, id)
                val sw = SwitchView(context).apply { this.on = on; alpha = if (fits) 1f else 0.4f }
                val row = LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    addView(sw, LinearLayout.LayoutParams(dp(70), dp(36)))
                }
                options += option(context.getString(R.string.wc_conn), row, onClick = {
                    when {
                        !fits -> Toasts.show(context, R.string.wc_conn_small)
                        on -> { conn.set(null); Toasts.show(context, R.string.wc_conn_hidden); render(); onChange() }
                        else -> { conn.set(id); render(); onChange() }
                    }
                })
            }
            if (options.isNotEmpty()) {
                val per = (inner / 260).coerceIn(1, 4)
                val grid = Grid(context, per, dp(104), dp(8))
                options.forEach { grid.addView(it) }
                column.addView(grid, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            }
            // More than the place holds: it scrolls, the bar says so (no faded edge over the tiles, 02/12)
            box.addView(ScrollView(context).apply {
                isVerticalScrollBarEnabled = true; isScrollbarFadingEnabled = false; isVerticalFadingEdgeEnabled = false
                addView(column)
            }, LinearLayout.LayoutParams(-1, 0, 1f))
        }

        /**
         * A card: [order] > 0 ticked here (its number in the order they go by); [elsewhere]: in another place, shown on a
         * small map of the screen; [wide]: a larger icon.
         */
        private fun tile(card: Card, order: Int, elsewhere: String?, wide: Boolean, onClick: () -> Unit) = FrameLayout(context).apply {
            val on = order > 0
            val fg = when { on -> onTint; elsewhere != null -> sub; else -> ink }
            background = if (on) rounded(14, tint, accent) else rounded(14, idle)
            val icon = context.getDrawable(card.icon)!!.mutate().apply { setTint(fg); val s = dp(if (wide) 26 else 22); setBounds(0, 0, s, s) }
            // Every size (29/11): the icon above, the name below over the tile's whole width, on one or two lines;
            // the number and the small map in the corner, beside the icon, never over the name
            addView(WordFit(context, 18f, if (wide) 2 else 1).apply {
                text = context.getString(card.label); setTextColor(fg); typeface = MEDIUM
                ellipsize = TextUtils.TruncateAt.END; hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
                gravity = Gravity.CENTER; setLineSpacing(0f, 0.95f)
                setCompoundDrawables(null, icon, null, null); compoundDrawablePadding = dp(2)
                setPadding(dp(4), dp(3), dp(4), dp(3))
            }, LayoutParams(-1, -1))
            val corner = Gravity.TOP or Gravity.END
            if (on) addView(TextView(context).apply {
                text = order.toString(); setTextColor(ON_ACCENT); typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); gravity = Gravity.CENTER; includeFontPadding = false
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
            }, LayoutParams(dp(22), dp(22), corner).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
            else if (elsewhere != null) addView(View(context).apply { background = glyph(elsewhere, sub, off) },
                LayoutParams(dp(22), dp(12), corner).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            contentDescription = context.getString(card.label)
            setOnClickListener { onClick() }
        }

        /** The media chosen: no cards, what it plays and how it is used. */
        private fun mediaBlock() = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(14, raised); setPadding(dp(20), dp(8), dp(20), dp(8))
            addView(FrameLayout(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(tint); edge(context, line15, accent) }
                addView(android.widget.ImageView(context).apply { setImageResource(R.drawable.ic_play); setColorFilter(onTint) },
                    LayoutParams(dp(36), dp(36), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(78), dp(78)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply { text = context.getString(R.string.wc_media_sources); setTextColor(ink); typeface = MEDIUM; setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f) })
                addView(TextView(context).apply {
                    text = context.getString(R.string.wc_media_help); setTextColor(sub); setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                    maxLines = 3; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(18) })
        }

        /** Empty place chosen: no card shown, leaving the background visible. */
        private fun emptyBlock() = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = rounded(14, raised); setPadding(dp(20), dp(12), dp(20), dp(12))
            minimumHeight = dp(96)
            addView(FrameLayout(context).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(tint); edge(context, line15, accent) }
                addView(View(context).apply { background = DashedBox(onTint, d) }, LayoutParams(dp(38), dp(26), Gravity.CENTER))
            }, LinearLayout.LayoutParams(dp(64), dp(64)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply { text = context.getString(R.string.wc_empty_title); setTextColor(ink); typeface = MEDIUM; setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f) })
                addView(TextView(context).apply {
                    text = context.getString(R.string.wc_empty_help); setTextColor(sub); setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    maxLines = 3; ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(18) })
        }

        /** An option: its name small above, its control below; touched anywhere when [onClick] is given. */
        private fun option(label: String, control: View, onClick: (() -> Unit)? = null) = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(14, raised); setPadding(dp(12), dp(9), dp(12), dp(9))
            addView(TextView(context).apply {
                text = label; setTextColor(sub); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            })
            addView(control, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
            onClick?.let { go -> setOnClickListener { go() } }
        }

        /** A value and a chevron: the option opens its menu. */
        private fun valueRow(value: String) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = value; setTextColor(ink); typeface = MEDIUM; setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(context).apply { text = "›"; setTextColor(sub); setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f); includeFontPadding = false })
            isDuplicateParentStateEnabled = true
        }

        /** Two or more choices in one rounded bar, [selected] in the accent; [fill]: as wide as its parent. */
        private fun segmented(labels: List<String>, selected: Int, fill: Boolean, onPick: (Int) -> Unit) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(12, idle); setPadding(dp(3), dp(3), dp(3), dp(3))
            labels.forEachIndexed { i, l ->
                val on = i == selected
                addView(TextView(context).apply {
                    text = l; setTextColor(if (on) onTint else sub); typeface = MEDIUM
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f); gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(if (labels.size > 2) 10 else 12), 0, dp(if (labels.size > 2) 10 else 12), 0)
                    if (on) background = rounded(9, tint, accent)
                    setOnClickListener { onPick(i) }
                }, LinearLayout.LayoutParams(if (fill) 0 else -2, -1, if (fill) 1f else 0f).apply { if (i > 0) leftMargin = dp(2) })
            }
        }

        /** "− 10 s +": the page awake one second less or more (1 to 120 s). */
        private fun stepper() = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            val value = TextView(context).apply {
                setTextColor(ink); typeface = MEDIUM; setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f); gravity = Gravity.CENTER
                text = context.getString(R.string.wc_wake_s, prefs.webWakeSeconds)
            }
            fun round(glyph: String, step: Int) = TextView(context).apply {
                text = glyph; setTextColor(ink); setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f); gravity = Gravity.CENTER; includeFontPadding = false
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(idle) }
                setOnClickListener {
                    prefs.webWakeSeconds = (prefs.webWakeSeconds + step).coerceIn(1, 120)
                    value.text = context.getString(R.string.wc_wake_s, prefs.webWakeSeconds)
                }
            }
            addView(round("−", -1), LinearLayout.LayoutParams(dp(46), dp(46)))
            addView(value, LinearLayout.LayoutParams(0, -2, 1f))
            addView(round("+", 1), LinearLayout.LayoutParams(dp(46), dp(46)))
        }

        /** The layout's places in miniature, [slot] filled with [fill], the others outlined with [line]. */
        private fun glyph(slot: String, fill: Int, line: Int): Drawable {
            val rects = targets.map { t -> IntArray(2).also { t.view.getLocationInWindow(it) }.let { RectF(it[0].toFloat(), it[1].toFloat(), it[0] + t.view.width.toFloat(), it[1] + t.view.height.toFloat()) } }
            val all = RectF(rects.minOf { it.left }, rects.minOf { it.top }, rects.maxOf { it.right }, rects.maxOf { it.bottom })
            val cells = rects.map { r ->
                if (all.width() <= 0f || all.height() <= 0f) RectF(0f, 0f, 1f, 1f)
                else RectF((r.left - all.left) / all.width(), (r.top - all.top) / all.height(), (r.right - all.left) / all.width(), (r.bottom - all.top) / all.height())
            }
            return Glyph(cells, targets.indexOfFirst { it.slot.id == slot }, line, fill, d)
        }

        /** The address shown, and how many there are. */
        private fun webSummary(): String {
            val n = prefs.webUrls.size
            val shown = prefs.webUrl.ifBlank { return context.getString(R.string.wc_web_set) }
            return if (n > 1) WebCard.name(shown) + " · " + context.getString(R.string.wc_web_count, n) else shown
        }

        /** The web app's addresses (#98): the same menu as the card's long press, without Add this page. */
        private fun editUrls() {
            WebAddresses.show(activity, onShow = { url -> prefs.webUrl = url; render(); onChange() }, onChange = { render(); onChange() })
        }

    }

    /** An address of the web app, with MG4Dash's keyboard; [done] gets it ("" when left empty). Also the web app's Other address… (#98). */
    fun askUrl(activity: Activity, initial: String, done: (String) -> Unit) {
            val context: android.content.Context = activity
            fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()
            val input = android.widget.EditText(context).apply {
                setText(initial.ifBlank { "http://" }); setSingleLine()
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
                setSelection(text.length)
            }
            val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0); addView(input) }
            box.setPadding(0, 0, 0, 0)
            lateinit var dlg: android.app.AlertDialog
            fun ok() {
                val v = input.text.toString().trim()
                dlg.dismiss()
                done(if (v == "http://" || v == "https://") "" else if (v.isNotEmpty() && !v.contains("://")) "http://$v" else v)
            }
            dlg = Windows.show(activity, activity.getString(R.string.wc_web_address), box, widthDp = 900,
                buttons = listOf(Rows.actionButton(activity, activity.getString(android.R.string.ok)) { ok() }))
            CarKeyboard.attachInDialog(input, dlg, box, onDone = { ok() })
    }

    /** Dashed rounded rectangle drawn inside the Empty place badge. */
    private class DashedBox(color: Int, private val d: Float) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * d
            this.color = color
            pathEffect = android.graphics.DashPathEffect(floatArrayOf(5f * d, 4f * d), 0f)
        }
        private val r = RectF()
        override fun draw(c: Canvas) {
            val h = p.strokeWidth
            r.set(bounds.left + h, bounds.top + h, bounds.right - h, bounds.bottom - h)
            c.drawRoundRect(r, 4f * d, 4f * d, p)
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** The layout's places in miniature ([cells] from 0 to 1), the one at [at] filled: where a card is now. */
    private class Glyph(private val cells: List<RectF>, private val at: Int, private val line: Int, private val fill: Int, private val d: Float) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f * d }
        private val r = RectF()

        override fun draw(c: Canvas) {
            val b = bounds
            val gap = 1.5f * d
            cells.forEachIndexed { i, f ->
                r.set(b.left + f.left * b.width() + gap, b.top + f.top * b.height() + gap, b.left + f.right * b.width() - gap, b.top + f.bottom * b.height() - gap)
                if (i == at) { p.style = Paint.Style.FILL; p.color = fill } else { p.style = Paint.Style.STROKE; p.color = line }
                c.drawRoundRect(r, 2 * d, 2 * d, p)
            }
        }

        override fun getIntrinsicWidth() = (36 * d).toInt()
        override fun getIntrinsicHeight() = (16 * d).toInt()
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /**
     * A name on at most [lines] lines that never breaks inside a word: smaller (down to 11 sp) when its longest word is
     * too wide, or on one line when the whole name is.
     */
    @android.annotation.SuppressLint("AppCompatCustomView")   // MG4Dash uses no AppCompat
    private class WordFit(context: android.content.Context, private val sp: Float, private val lines: Int) : TextView(context) {
        init { maxLines = lines }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val room = MeasureSpec.getSize(widthMeasureSpec) - totalPaddingLeft - totalPaddingRight
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            if (room > 0) {
                val widest = if (lines == 1) paint.measureText(text.toString()) else text.split(' ').maxOfOrNull { paint.measureText(it) } ?: 0f
                if (widest > room) setTextSize(TypedValue.COMPLEX_UNIT_PX, maxOf(textSize * room / widest * 0.97f, 11 * resources.displayMetrics.scaledDensity))
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    /** Children of one size, [cols] to a row of [rowH]: the cards and the options of a place. */
    private class Grid(context: android.content.Context, private val cols: Int, private val rowH: Int, private val gap: Int) : ViewGroup(context) {
        private fun cell(width: Int) = (width - gap * (cols - 1)) / cols

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val w = cell(width)
            for (i in 0 until childCount) getChildAt(i).measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rowH, MeasureSpec.EXACTLY))
            val rows = (childCount + cols - 1) / cols
            setMeasuredDimension(width, if (rows == 0) 0 else rows * rowH + (rows - 1) * gap)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = cell(r - l)
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            for (i in 0 until childCount) {
                val col = i % cols; val row = i / cols
                val x = if (rtl) (r - l) - (col + 1) * w - col * gap else col * (w + gap)
                val y = row * (rowH + gap)
                getChildAt(i).layout(x, y, x + w, y + rowH)
            }
        }
    }
}
