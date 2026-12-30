package app.mg4dash.ui

import app.mg4dash.R
import app.mg4dash.system.Prefs

/**
 * Places of the home screen and what each one shows (#97): the climate, the media, or cards in turn,
 * chosen in the edit mode (pinch the home screen, or Settings › Home). A card is in one place at most;
 * the climate and the media only go to a medium place, once each, and can be left out. Every place
 * with cards keeps at least one. Kept apart for the Full and Map layouts; the defaults are the home
 * screen as it always was, and with nothing stored the choice made per widget before (wc_*) is kept.
 *
 * Storage: "slots_<layout>" = "tl=climate;tc=map,consumption;…" and "slot_now_<layout>_<place>" = card shown.
 */
object HomeSlots {
    /**
     * Sizes of the shared grid (#38): three equal columns, 60 / 40 % of the height or the full height. SMALL ≈ 594 × 274,
     * MEDIUM ≈ 594 × 410, TALL ≈ 595 × 696; LARGE (two columns, full height) ≈ 1189 × 696, WIDE (two columns, 60 %) ≈ 1197 × 410.
     *
     * Grand affichage's grid of two columns (screen of 1442 × 540 dp): QUARTER (2 × 2) ≈ 659 × 252, HALF (one column, full
     * height) ≈ 659 × 516, BAND (two columns, half the height) ≈ 1330 × 252.
     */
    enum class Size {
        SMALL, MEDIUM, TALL, LARGE, WIDE, PANORAMA, WIDE169, QUARTER, HALF, BAND;

        /** Columns it spans. */
        val span: Int get() = when (this) { PANORAMA -> 3; LARGE, WIDE, WIDE169, BAND -> 2; else -> 1 }

        /** A place of Grand affichage's grid. */
        val big: Boolean get() = this == QUARTER || this == HALF || this == BAND

        /** The normal place of the closest shape, whose form the cards take until they have their own (step 3). */
        val form: Size get() = when (this) { QUARTER -> SMALL; HALF -> TALL; BAND, PANORAMA -> WIDE; WIDE169 -> LARGE; else -> this }
    }

    /**
     * Cards, in the order they go by in a place: the list every card is declared in (identity). [label]: its name in the
     * menus; [icon]: on the button that changes card over a web page or an app; [big]: it fills a big place (two
     * columns): the others would look lost in it, they are greyed there in the edit mode; [manual]: only placed by the
     * driver, never put in an empty place by itself (new cards: true).
     */
    enum class Card(val id: String, val label: Int, val icon: Int, val big: Boolean = false, val manual: Boolean = false, val repeatable: Boolean = false) {
        /** The climate (pinch mode v2): a card like the others, swiped with the other cards of its place. */
        CLIMATE("climate", R.string.wc_kind_climate, R.drawable.ic_fan, manual = true),
        MAP("map", R.string.wc_map, R.drawable.ic_map, big = true),
        CONSUMPTION("consumption", R.string.wc_consumption, R.drawable.ic_bolt, big = true),
        SHORTCUTS("shortcuts", R.string.wc_shortcuts, R.drawable.ic_apps, big = true),
        WEB("web", R.string.wc_web, R.drawable.ic_web, big = true),
        ENERGY("energy", R.string.wc_energy, R.drawable.ic_battery),
        TRIP("trip", R.string.wc_trip, R.drawable.ic_car),
        POWER("power", R.string.wc_power, R.drawable.ic_bolt),
        PHONE("phone", R.string.wc_phone, R.drawable.ic_phone),
        HOURLY("hourly", R.string.wc_hourly, R.drawable.ic_sun),
        DAILY("daily", R.string.wc_daily, R.drawable.ic_cloud),
        /** The last trips (#102): only where the driver places it, never put in a place by itself. */
        TRIPS("trips", R.string.wc_trips, R.drawable.ic_car, manual = true),
        /** Driving settings (#38): only where the driver places it, as the last trips. */
        DRIVING("driving", R.string.wc_driving, R.drawable.ic_car, big = true, manual = true),
        /** Speed camera alerter (test, OpenStreetMap): only where the driver places it, in any size. */
        RADAR("radar", R.string.wc_radar, R.drawable.ic_radar, big = true, manual = true),
        /** The Android Auto guidance alone (19/11): only where the driver places it, in any size. */
        NAV("nav", R.string.wc_nav, R.drawable.ic_map, big = true, manual = true),
        /** 0-50 / 0-100 chrono (24/11): only where the driver places it, in any size. */
        CHRONO("chrono", R.string.wc_chrono, R.drawable.ic_chrono, big = true, manual = true),
        /** Synchronized lyrics: only placed by the driver, never used to fill an empty place automatically. */
        LYRICS("lyrics", R.string.wc_lyrics, R.drawable.ic_music, big = true, manual = true),
        /** Voice memos (24/11): only where the driver places it, in any size. */
        MEMO("memo", R.string.wc_memo, R.drawable.ic_mic, big = true, manual = true),
        /** Android Auto's picture, drawn by MG4Link on the card (MG4Link #82, 29/11): only placed by the driver, in any size. */
        AA("aa", R.string.wc_aa, R.drawable.ic_sc_aa, big = true, manual = true),
        /** The driver's car, its pressures, battery, padlock and windows, and the plug film (#171): placed by the driver. */
        CAR("car", R.string.wc_car, R.drawable.ic_car, manual = true),
        ENERGY_FLOW("energy_flow", R.string.wc_energy_flow, R.drawable.ic_bolt, big = true, manual = true),
        /** Empty frameless placeholder that can be placed in multiple slots and swiped like any card (#267). */
        EMPTY("empty", R.string.wc_empty, R.drawable.ic_empty, big = true, manual = true, repeatable = true);
    }

    /**
     * [card] may go in a place of [size] (owner's choice, 10 Nov 2026): the climate in a medium or tall place; the
     * cards that fill a big place everywhere; the others in a small, medium or tall place. The other ones are not even
     * offered there in the edit mode.
     */
    fun fits(card: Card, size: Size): Boolean = when {
        // The car card: laid out for a medium place, its content centred in a tall one (#171), whatever the grid
        card == Card.CAR -> size.form == Size.MEDIUM || size.form == Size.TALL
        // Grand affichage: every card in every place (the study, step 2)
        size.big -> true
        card == Card.CLIMATE -> size == Size.MEDIUM || size == Size.TALL
        card.big -> true
        else -> size.span == 1
    }

    /**
     * Cards switched off by the driver (Settings › Home › Cards offered): neither offered in the edit mode nor shown.
     * Their places are kept: ticked again, a card comes back where it was.
     */
    fun switchedOff(prefs: Prefs): Set<Card> = prefs.cardsOff.mapNotNull { id -> Card.entries.firstOrNull { it.id == id } }.toSet()

    /** The media in a medium or tall place, alone: it uses the swipes for its sources and tracks. */
    fun mediaFits(size: Size): Boolean = size == Size.MEDIUM || size == Size.TALL || size.big

    /** What a place shows. */
    sealed class Fill {
        /** The media, alone in its place. */
        data object Media : Fill()
        data class Cards(val cards: List<Card>) : Fill()
    }

    /** What a place holds: the media alone, or cards. */
    enum class Kind { MEDIA, CARDS }

    /** A place: its id, its size and its share of its line (the column's height; in a layout of rows, its share of the row is its span). */
    class Slot(val id: String, val size: Size, val weight: Float = 100f)

    /** A column (or a row of a layout of [Layout.rows]): its places, its share of the height for a row. */
    class Line(val slots: List<Slot>, val weight: Float = 100f) {
        /** Columns it spans (a column with the big square spans two). */
        val span: Int get() = slots.maxOf { it.size.span }
    }

    private fun col(vararg s: Slot) = Line(s.toList())
    private fun P(id: String) = Slot(id, Size.SMALL, 40f)
    private fun M(id: String) = Slot(id, Size.MEDIUM, 60f)
    private fun H(id: String) = Slot(id, Size.TALL)
    private fun G(id: String) = Slot(id, Size.LARGE)
    private fun W169(id: String) = Slot(id, Size.WIDE169)
    // Grand affichage: a quarter, half the column's height; a half, the column's full height; a band, two columns wide
    private fun Q(id: String) = Slot(id, Size.QUARTER, 50f)
    private fun Hf(id: String) = Slot(id, Size.HALF)
    private fun B(id: String) = Slot(id, Size.BAND, 2f)
    private fun row(vararg s: Slot) = Line(s.toList(), 50f)
    private fun quarters(vararg ids: String) = ids.map { Slot(it, Size.QUARTER, 1f) }.toTypedArray()

    /**
     * The eight layouts of the shared grid (#38, mockups v5). [lines]: columns from left to right, or rows from top to
     * bottom when [rows] (the bands, whose wide place spans two columns of the row). [label]: its name in the menus.
     *
     * The seven layouts of Grand affichage (study v4) are on a grid of two columns ([columns]), with 2 to 4 places; [big]
     * tells them apart, each mode has its own menu and its own layout remembered.
     */
    enum class Layout(val key: String, val label: Int, val lines: List<Line>, val defaults: String, val rows: Boolean = false, val columns: Int = 3) {
        FULL("full", R.string.ly_full, listOf(col(M("tl"), P("bl")), col(M("tc"), P("bc")), col(M("tr"), P("br"))),
            "tl=climate;tc=map,consumption,shortcuts;tr=media;bl=energy;bc=hourly,daily;br=trip,power,phone"),
        /** Small places on top, medium ones at the bottom, the map at full height on the right (#6). */
        MAP("map", R.string.ly_map_right, listOf(col(P("tl"), M("bl")), col(P("tc"), M("bc")), col(H("r"))),
            "tl=hourly,daily;tc=energy,trip,power,phone;r=map,consumption,shortcuts;bl=climate;bc=media"),
        MAP_LEFT("map_left", R.string.ly_map_left, listOf(col(H("l")), col(P("tc"), M("bc")), col(P("tr"), M("br"))),
            "l=map,consumption,shortcuts;tc=hourly,daily;tr=energy,trip,power,phone;bc=climate;br=media"),
        MAP_CENTER("map_center", R.string.ly_map_center, listOf(col(P("tl"), M("bl")), col(H("c")), col(M("tr"), P("br"))),
            "tl=hourly,daily;bl=climate;c=map,consumption,shortcuts;tr=media;br=energy,trip,power,phone"),
        SQUARE_LEFT("square_left", R.string.ly_square_left, listOf(col(G("g")), col(M("tr"), P("br"))),
            "g=map,consumption,shortcuts;tr=climate;br=energy,trip,power,phone,hourly,daily"),
        SQUARE_RIGHT("square_right", R.string.ly_square_right, listOf(col(M("tl"), P("bl")), col(G("g"))),
            "tl=climate;bl=energy,trip,power,phone,hourly,daily;g=map,consumption,shortcuts"),
        BAND_TOP("band_top", R.string.ly_band_top, listOf(
            Line(listOf(Slot("w", Size.WIDE, 2f), Slot("tr", Size.MEDIUM, 1f)), 60f),
            Line(listOf(Slot("bl", Size.SMALL, 1f), Slot("bc", Size.SMALL, 1f), Slot("br", Size.SMALL, 1f)), 40f),
        ), "w=map,consumption,shortcuts;tr=climate;bl=energy;bc=hourly,daily;br=trip,power,phone", rows = true),
        BAND_BOTTOM("band_bottom", R.string.ly_band_bottom, listOf(
            Line(listOf(Slot("tl", Size.SMALL, 1f), Slot("tc", Size.SMALL, 1f), Slot("tr", Size.SMALL, 1f)), 40f),
            Line(listOf(Slot("bl", Size.MEDIUM, 1f), Slot("w", Size.WIDE, 2f)), 60f),
        ), "tl=hourly,daily;tc=energy;tr=trip,power,phone;bl=climate;w=map,consumption,shortcuts", rows = true),
        /** Full-width band across all 3 columns on top, 3 small places on the bottom (#267). */
        PANORAMA_TOP("panorama_top", R.string.ly_panorama_top, listOf(
            Line(listOf(Slot("t", Size.PANORAMA, 3f)), 60f),
            Line(listOf(Slot("bl", Size.SMALL, 1f), Slot("bc", Size.SMALL, 1f), Slot("br", Size.SMALL, 1f)), 40f),
        ), "t=map,consumption,shortcuts;bl=energy;bc=hourly,daily;br=trip,power,phone", rows = true),
        /** 16:9 main card on the left with a medium card on top and a small card below on the right (#273). */
        WIDE169_LEFT("wide169_left", R.string.ly_wide169_left, listOf(col(W169("g")), col(M("tr"), P("br"))),
            "g=map,consumption,shortcuts;tr=climate;br=energy,trip,power,phone,hourly,daily"),
        /** Medium card on top and small card below on the left, 16:9 main card on the right (#273). */
        WIDE169_RIGHT("wide169_right", R.string.ly_wide169_right, listOf(col(M("tl"), P("bl")), col(W169("g"))),
            "tl=climate;bl=energy,trip,power,phone,hourly,daily;g=map,consumption,shortcuts"),

        // ── Grand affichage (study v4, 19/11): Four by default ──
        BIG_QUAD("big_quad", R.string.ly_big_quad, listOf(col(Q("tl"), Q("bl")), col(Q("tr"), Q("br"))),
            "tl=climate;tr=media;bl=energy,trip,power,phone;br=hourly,daily", columns = 2),
        /** The map (or the guidance) in a half on the left. */
        BIG_LEFT("big_left", R.string.ly_big_left, listOf(col(Hf("l")), col(Q("tr"), Q("br"))),
            "l=map,consumption,shortcuts;tr=climate,energy,hourly,daily;br=media", columns = 2),
        BIG_RIGHT("big_right", R.string.ly_big_right, listOf(col(Q("tl"), Q("bl")), col(Hf("r"))),
            "tl=climate,energy,hourly,daily;bl=media;r=map,consumption,shortcuts", columns = 2),
        BIG_BAND_BOTTOM("big_band_bottom", R.string.ly_band_bottom, listOf(row(*quarters("tl", "tr")), row(B("b"))),
            "tl=climate;tr=energy,trip,power,phone,hourly,daily;b=media", rows = true, columns = 2),
        BIG_BAND_TOP("big_band_top", R.string.ly_band_top, listOf(row(B("t")), row(*quarters("bl", "br"))),
            "t=map,consumption,shortcuts;bl=climate,energy,hourly,daily;br=media", rows = true, columns = 2),
        /** The calmest: two halves. */
        BIG_TWO("big_two", R.string.ly_big_two, listOf(col(Hf("l")), col(Hf("r"))),
            "l=climate,energy,hourly,daily;r=media", columns = 2),
        /** The climate on one line, the media like a car radio; nothing else. */
        BIG_TWO_BANDS("big_two_bands", R.string.ly_big_two_bands, listOf(row(B("t")), row(B("b"))),
            "t=climate;b=media", rows = true, columns = 2);

        /** A layout of Grand affichage (two columns). */
        val big: Boolean get() = columns == 2
        /** True when this layout sizes one full-height column to a 16:9 aspect ratio (#273). */
        val aspect169: Boolean get() = slots.any { it.size == Size.WIDE169 }

        val slots: List<Slot> get() = lines.flatMap { it.slots }
        fun slot(id: String): Slot? = slots.firstOrNull { it.id == id }

        /**
         * Each place in a 1 × 1 square ([gapX], [gapY]: the gap between places as a share of the width, the height):
         * the drawing of the layout, the same grid as the home screen.
         */
        fun cells(gapX: Float, gapY: Float): Map<String, android.graphics.RectF> {
            val out = LinkedHashMap<String, android.graphics.RectF>()
            if (aspect169) {
                val containerAspect = if (gapX > 0f && gapY > 0f) gapY / gapX else (1888f / 708f)
                val avail = (1f - gapX).coerceAtLeast(0f)
                val mainW = ((16f / 9f) / containerAspect).coerceIn(avail * 0.25f, avail * 0.78f)
                val sideW = (avail - mainW).coerceAtLeast(0f)
                var x = 0f
                lines.forEach { line ->
                    val w = if (line.slots.any { it.size == Size.WIDE169 }) mainW else sideW
                    val total = line.slots.sumOf { it.weight.toDouble() }.toFloat()
                    val room = 1f - gapY * (line.slots.size - 1)
                    var y = 0f
                    line.slots.forEach { s -> val h = room * s.weight / total; out[s.id] = android.graphics.RectF(x, y, x + w, y + h); y += h + gapY }
                    x += w + gapX
                }
                return out
            }
            val unit = (1f - (columns - 1) * gapX) / columns
            fun width(span: Int) = span * unit + (span - 1) * gapX
            if (!rows) {
                var x = 0f
                lines.forEach { line ->
                    val w = width(line.span)
                    val total = line.slots.sumOf { it.weight.toDouble() }.toFloat()
                    val room = 1f - gapY * (line.slots.size - 1)
                    var y = 0f
                    line.slots.forEach { s -> val h = room * s.weight / total; out[s.id] = android.graphics.RectF(x, y, x + w, y + h); y += h + gapY }
                    x += w + gapX
                }
            } else {
                val total = lines.sumOf { it.weight.toDouble() }.toFloat()
                val room = 1f - gapY * (lines.size - 1)
                var y = 0f
                lines.forEach { line ->
                    val h = room * line.weight / total
                    var x = 0f
                    line.slots.forEach { s -> val w = width(s.size.span); out[s.id] = android.graphics.RectF(x, y, x + w, y + h); x += w + gapX }
                    y += h + gapY
                }
            }
            return out
        }

        companion object {
            fun of(key: String?): Layout? = entries.firstOrNull { it.key == key }

            /** The layouts of a mode, in their menu's order. */
            fun of(big: Boolean): List<Layout> = entries.filter { it.big == big }
        }
    }

    /** What each place of [layout] shows. */
    class Config(val layout: Layout, val fills: Map<String, Fill>) {
        fun fill(slot: String): Fill = fills[slot] ?: Fill.Cards(emptyList())
        fun cards(slot: String): List<Card> = (fills[slot] as? Fill.Cards)?.cards ?: emptyList()
        fun slotOf(card: Card): String? = fills.entries.firstOrNull { (it.value as? Fill.Cards)?.cards?.contains(card) == true }?.key
        fun slotOf(fill: Fill): String? = fills.entries.firstOrNull { it.value == fill }?.key
        fun placed(): Set<Card> = fills.values.flatMap { (it as? Fill.Cards)?.cards ?: emptyList() }.toSet()
        fun with(slot: String, fill: Fill): Config = Config(layout, LinkedHashMap(fills).apply { put(slot, fill.ordered()) })
        fun encode(): String = layout.slots.joinToString(";") { s ->
            s.id + "=" + when (val f = fill(s.id)) {
                Fill.Media -> "media"
                is Fill.Cards -> f.cards.joinToString(",") { it.id }
            }
        }
        override fun equals(other: Any?) = other is Config && other.layout == layout && other.encode() == encode()
        override fun hashCode() = encode().hashCode()
        override fun toString() = encode()
    }

    /** Why a change was refused: the place would have no card left, here or where the card was. */
    enum class Refusal { KEEP_ONE, ONLY_CARD_THERE, NO_CARD, TOO_BIG, MEDIA_ALONE }

    class Change(val config: Config, val refused: Refusal? = null)

    /** Cards in the order they were ticked (the order they go by in their place), each once. */
    private fun Fill.ordered(): Fill = if (this is Fill.Cards) Fill.Cards(cards.distinct()) else this

    /**
     * The layout chosen for the current mode: one is remembered per mode (home_layout, home_layout_big), so going to
     * Grand affichage and back loses nothing. Before the eight layouts (#38), the Map home style was the Map layout.
     */
    fun layoutOf(prefs: Prefs): Layout = layoutOf(prefs, prefs.homeStyle == Prefs.STYLE_BIG)

    /** The layout remembered for Grand affichage ([big]) or for the Standard style, whichever style is in use. */
    fun layoutOf(prefs: Prefs, big: Boolean): Layout =
        if (big) Layout.of(prefs.homeLayoutBig)?.takeIf { it.big } ?: Layout.BIG_QUAD
        else Layout.of(prefs.homeLayout)?.takeIf { !it.big } ?: if (prefs.homeStyle == 2) Layout.MAP else Layout.FULL

    /**
     * The shortcuts menu's Grand affichage tile: into the mode, or back to the style used before it (Standard or
     * Simple); each style keeps its layout and cards.
     */
    fun toggleBig(prefs: Prefs) {
        if (prefs.homeStyle == Prefs.STYLE_BIG) { prefs.homeStyle = if (prefs.styleBeforeBig == 1) 1 else 0; return }
        prefs.styleBeforeBig = if (prefs.homeStyle == 1) 1 else 0
        prefs.homeStyle = Prefs.STYLE_BIG
    }

    /**
     * Chooses [layout] (Settings › Home, the edit mode), in its own mode: a layout of Grand affichage keeps that mode, any
     * other leaves the Simple style and Grand affichage.
     */
    fun choose(prefs: Prefs, layout: Layout) {
        if (layout.big) { prefs.homeLayoutBig = layout.key; prefs.homeStyle = Prefs.STYLE_BIG; return }
        prefs.homeLayout = layout.key
        prefs.homeStyle = 0
    }

    /** Mirror mapping of slot IDs between [Layout.WIDE169_LEFT] and [Layout.WIDE169_RIGHT] (#273). */
    fun mirrorWide169Slot(id: String): String = when (id) {
        "tr" -> "tl"; "tl" -> "tr"
        "br" -> "bl"; "bl" -> "br"
        else -> id
    }

    /**
     * Flips between [Layout.WIDE169_LEFT] and [Layout.WIDE169_RIGHT] (#273), carrying over the current cards,
     * active carousel selections, and connection-bar slot so the user's setup stays identical on the other side.
     * Returns the new layout, or null if the current layout is not a 16:9 layout.
     */
    fun flipWide169(prefs: Prefs, unavailable: Set<Card> = emptySet()): Layout? {
        val cur = layoutOf(prefs)
        val next = when (cur) {
            Layout.WIDE169_LEFT -> Layout.WIDE169_RIGHT
            Layout.WIDE169_RIGHT -> Layout.WIDE169_LEFT
            else -> return null
        }
        val curCfg = load(prefs, cur, unavailable)
        val mirroredFills = LinkedHashMap<String, Fill>()
        cur.slots.forEach { s -> mirroredFills[mirrorWide169Slot(s.id)] = curCfg.fill(s.id) }
        save(prefs, Config(next, mirroredFills))
        val ed = prefs.raw.edit()
        cur.slots.forEach { s ->
            val shown = prefs.raw.getString(nowKey(cur, s.id), null)
            val destKey = nowKey(next, mirrorWide169Slot(s.id))
            if (shown != null) ed.putString(destKey, shown) else ed.remove(destKey)
        }
        ed.apply()
        val conn = connectionsChoice(prefs, cur)
        setConnectionsChoice(prefs, next, when (conn) {
            null -> null
            CONN_NONE -> CONN_NONE
            else -> mirrorWide169Slot(conn)
        })
        choose(prefs, next)
        return next
    }

    private fun key(layout: Layout) = "slots_" + layout.key

    /** The layout's defaults: the home screen as it always was, the web app left out. */
    fun defaults(layout: Layout, prefs: Prefs? = null): Config = withoutTrip(decode(layout, layout.defaults), prefs)

    /** The trip card left out of a default home on a new install ([Prefs.tripByDefault]). */
    private fun withoutTrip(c: Config, prefs: Prefs?): Config {
        if (prefs == null || prefs.tripByDefault) return c
        var out = c
        c.layout.slots.forEach { s -> val f = c.fill(s.id); if (f is Fill.Cards && Card.TRIP in f.cards) out = out.with(s.id, Fill.Cards(f.cards - Card.TRIP)) }
        return out
    }

    /** Places of [layout], never a place of cards without one ([unavailable]: cards that cannot be shown now). */
    fun load(prefs: Prefs, layout: Layout, unavailable: Set<Card> = emptySet()): Config {
        val stored = prefs.raw.getString(key(layout), null)
        return fillEmpty(if (stored != null) decode(layout, stored) else legacy(prefs, layout), unavailable)
    }

    fun save(prefs: Prefs, config: Config) {
        prefs.raw.edit().putString(key(config.layout), config.encode()).apply()
    }

    /** Back to the defaults (edit mode's button); the cards shown start again from the first. */
    fun reset(prefs: Prefs, layout: Layout) {
        val e = prefs.raw.edit().putString(key(layout), defaults(layout, prefs).encode())
        layout.slots.forEach { e.remove(nowKey(layout, it.id)) }
        e.apply()
    }

    /** Reads a stored choice; unknown or repeated entries are left out, a missing place is empty. */
    fun decode(layout: Layout, s: String): Config {
        val parts = s.split(';').mapNotNull { p -> p.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
        val used = mutableSetOf<Card>()
        val misplaced = mutableListOf<Card>()
        var media = false
        val fills = LinkedHashMap<String, Fill>()
        layout.slots.forEach { slot ->
            val v = parts[slot.id] ?: ""
            fills[slot.id] = when {
                v == "media" && mediaFits(slot.size) && !media -> { media = true; Fill.Media }
                else -> {
                    val cards = v.split(',').mapNotNull { id -> Card.entries.firstOrNull { it.id == id } }.filter { it.repeatable || used.add(it) }
                    misplaced += cards.filter { !fits(it, slot.size) }
                    Fill.Cards(cards.filter { fits(it, slot.size) }).ordered()
                }
            }
        }
        // A card stored where it no longer fits (#38, a layout from before): to the first place of cards that takes
        // it, otherwise left out
        misplaced.forEach { card ->
            val to = layout.slots.firstOrNull { s -> fits(card, s.size) && fills[s.id] is Fill.Cards }
            if (to != null) fills[to.id] = Fill.Cards((fills[to.id] as Fill.Cards).cards + card)
            app.mg4dash.system.Log.i("Slots", "${card.id} does not fit its place in ${layout.key}: " + (to?.let { "moved to ${it.id}" } ?: "left out"))
        }
        return Config(layout, fills)
    }

    /**
     * Choice made per widget before the places (wc_*, Shortcuts page setting #38): the same cards where
     * they were; the Energy card stays alone at the bottom left of the Full layout.
     */
    private fun legacy(prefs: Prefs, layout: Layout): Config {
        // The six newer layouts (#38) came after: their defaults
        if (layout != Layout.FULL && layout != Layout.MAP) return defaults(layout, prefs)
        fun stored(widget: String, all: List<String>, def: List<String>): List<String> {
            val s = prefs.raw.getString("wc_$widget", null) ?: return def
            return all.filter { it in s.split(',') }.ifEmpty { listOf(all.first()) }
        }
        val mapCards = listOf("map", "consumption", "shortcuts", "web")
        val chosen = stored("map", mapCards, listOf("map", "consumption", "shortcuts"))
        // The shortcuts followed the Shortcuts page setting, which the edit mode changed too
        val map = mapCards.filter { if (it == "shortcuts") prefs.shortcutsPage else it in chosen }.ifEmpty { listOf("map") }
        val weather = stored("weather", listOf("hourly", "daily"), listOf("hourly", "daily"))
        val spec = if (layout == Layout.MAP) {
            val stack = stored("stack", listOf("energy", "trip", "power", "phone"), listOf("energy", "trip", "power", "phone"))
            "tl=${weather.joinToString(",")};tc=${stack.joinToString(",")};r=${map.joinToString(",")};bl=climate;bc=media"
        } else {
            val bottom = stored("bottom", listOf("trip", "power", "phone"), listOf("trip", "power", "phone"))
            "tl=climate;tc=${map.joinToString(",")};tr=media;bl=energy;bc=${weather.joinToString(",")};br=${bottom.joinToString(",")}"
        }
        return withoutTrip(decode(layout, spec), prefs)
    }

    /** Each place of cards gets one it can show, if it has none. */
    fun fillEmpty(config: Config, unavailable: Set<Card> = emptySet()): Config {
        var c = config
        c.layout.slots.forEach { slot ->
            val f = c.fill(slot.id)
            if (f is Fill.Cards && f.cards.none { it !in unavailable }) {
                val (next, card) = take(c, slot.id, unavailable) ?: return@forEach
                c = next.with(slot.id, Fill.Cards(next.cards(slot.id) + card))
            }
        }
        return c
    }

    /**
     * A card for [slot]: one left out (the web app last, it needs an address), otherwise the last
     * card of the place that has the most, taken from there.
     */
    private fun take(config: Config, slot: String, unavailable: Set<Card>): Pair<Config, Card>? {
        val placed = config.placed()
        val size = config.layout.slot(slot)?.size ?: Size.SMALL
        Card.entries.filter { it !in placed && it !in unavailable && !it.manual && fits(it, size) }.sortedBy { if (it == Card.WEB) 1 else 0 }.firstOrNull()?.let { return config to it }
        val from = config.layout.slots.map { it.id }.filter { it != slot }
            .maxByOrNull { id -> config.cards(id).count { it !in unavailable && fits(it, size) } } ?: return null
        val shown = config.cards(from).filter { it !in unavailable }
        if (shown.size < 2) return null
        val card = shown.lastOrNull { fits(it, size) } ?: return null
        return config.with(from, Fill.Cards(config.cards(from) - card)) to card
    }

    /**
     * Touch on a card in [slot]'s box: here, it leaves; elsewhere, it moves here (it leaves its old place).
     * Refused if a place would have no card left.
     */
    fun toggle(config: Config, slot: String, card: Card, unavailable: Set<Card> = emptySet()): Change {
        val here = config.fill(slot) as? Fill.Cards ?: return Change(config, Refusal.MEDIA_ALONE)
        if (card !in here.cards && !fits(card, config.layout.slot(slot)?.size ?: Size.SMALL)) return Change(config, Refusal.TOO_BIG)
        fun shown(cards: List<Card>) = cards.count { it !in unavailable }
        if (card in here.cards) {
            if (shown(here.cards - card) == 0) return Change(config, Refusal.KEEP_ONE)
            return Change(config.with(slot, Fill.Cards(here.cards - card)))
        }
        var c = config
        if (!card.repeatable) {
            val from = c.slotOf(card)
            if (from != null) {
                if (shown(c.cards(from) - card) == 0) return Change(config, Refusal.ONLY_CARD_THERE)
                c = c.with(from, Fill.Cards(c.cards(from) - card))
            }
        }
        return Change(c.with(slot, Fill.Cards(c.cards(slot) + card)))
    }

    /**
     * The media in [slot] ([Kind.MEDIA]), alone: the cards that were here go to the place the media leaves (left out
     * if it was nowhere). Taken off ([Kind.CARDS]): the place starts with one card (left out, or taken from the place
     * that has the most).
     */
    fun setKind(config: Config, slot: String, kind: Kind, unavailable: Set<Card> = emptySet()): Change {
        val size = config.layout.slot(slot)?.size ?: return Change(config)
        val old = config.fill(slot)
        if (kind == Kind.MEDIA) {
            if (!mediaFits(size) || old == Fill.Media) return Change(config)
            var c = config
            // The cards that were here go where the media was, those that fit there
            c.slotOf(Fill.Media)?.let { from ->
                val there = c.layout.slot(from)?.size ?: size
                c = c.with(from, Fill.Cards((old as? Fill.Cards)?.cards.orEmpty().filter { fits(it, there) }))
            }
            return Change(fillEmpty(c.with(slot, Fill.Media), unavailable))
        }
        if (old is Fill.Cards) return Change(config)
        val empty = config.with(slot, Fill.Cards(emptyList()))
        val (c, card) = take(empty, slot, unavailable) ?: return Change(config, Refusal.NO_CARD)
        return Change(c.with(slot, Fill.Cards(listOf(card))))
    }

    fun kindOf(fill: Fill): Kind = when (fill) { Fill.Media -> Kind.MEDIA; is Fill.Cards -> Kind.CARDS }

    private fun nowKey(layout: Layout, slot: String) = "slot_now_${layout.key}_$slot"

    // ── The connection bar (17/11): in the weather by default, or in the place chosen in the edit mode ──

    /** Stored for no bar at all. */
    const val CONN_NONE = "none"
    private fun connKey(layout: Layout) = "conn_slot_" + layout.key

    /** The place chosen for the connection bar in [layout]: null = the weather (default), [CONN_NONE] = hidden. */
    fun connectionsChoice(prefs: Prefs, layout: Layout): String? = prefs.raw.getString(connKey(layout), null)

    fun setConnectionsChoice(prefs: Prefs, layout: Layout, choice: String?) {
        prefs.raw.edit().apply { if (choice == null) remove(connKey(layout)) else putString(connKey(layout), choice) }.apply()
    }

    /**
     * The place that holds the connection bar in [config]: the one chosen if it still holds cards (not the media), else
     * the weather's place (as always); null when hidden or when no place qualifies.
     */
    fun connectionsSlot(choice: String?, config: Config): String? {
        if (choice == CONN_NONE) return null
        if (choice != null && canHoldConnections(config, choice)) return choice
        return config.slotOf(Card.HOURLY) ?: config.slotOf(Card.DAILY)
    }

    /**
     * Once: the old "connection icons" setting (off) becomes no bar in every layout; the bar is then placed or hidden
     * from the edit mode only, and the old setting stays on.
     */
    fun migrateConnections(prefs: Prefs) {
        if (prefs.raw.getBoolean("conn_migrated", false)) return
        val e = prefs.raw.edit()
        if (!prefs.connectionIcons) Layout.entries.forEach { e.putString(connKey(it), CONN_NONE) }
        e.putBoolean("connection_icons", true).putBoolean("conn_migrated", true).apply()
    }

    /**
     * Whether [slot] can hold the bar: any place of the layout, cards or the media (17/11: refused on the media
     * and the small places before); its content makes room below it.
     */
    fun canHoldConnections(config: Config, slot: String): Boolean = config.layout.slot(slot) != null

    /** Card shown in [slot] among [cards]: the last one shown there, otherwise the page its widget showed before. */
    fun current(prefs: Prefs, layout: Layout, slot: String, cards: List<Card>): Card? {
        if (cards.isEmpty()) return null
        val stored = prefs.raw.getString(nowKey(layout, slot), null)
        if (stored != null) return cards.firstOrNull { it.id == stored } ?: cards.first()
        return legacyPages(prefs, layout).firstOrNull { it in cards } ?: cards.first()
    }

    fun setCurrent(prefs: Prefs, layout: Layout, slot: String, card: Card) {
        prefs.raw.edit().putString(nowKey(layout, slot), card.id).apply()
    }

    /** Pages the widgets showed before the places (homeWidget, stackPage, secondaryWidget, weatherPage). */
    private fun legacyPages(prefs: Prefs, layout: Layout): List<Card> = listOfNotNull(
        when (prefs.homeWidget) { 1 -> Card.SHORTCUTS; 2 -> Card.CONSUMPTION; 3 -> Card.WEB; else -> Card.MAP },
        if (layout == Layout.MAP) when (prefs.stackPage) { 1 -> Card.TRIP; 2 -> Card.POWER; 3 -> Card.PHONE; else -> Card.ENERGY }
        else when (prefs.secondaryWidget) { 1 -> Card.POWER; 2 -> Card.PHONE; else -> Card.TRIP },
        if (prefs.weatherPage == 1) Card.DAILY else Card.HOURLY,
    )

    /** Card after [cur] in [cards], in direction [dir] (±1), going round, past the cards [skip] says (null if none is left). */
    fun next(cards: List<Card>, cur: Card?, dir: Int, skip: (Card) -> Boolean = { false }): Card? {
        if (cards.isEmpty()) return null
        val i = cards.indexOf(cur)
        if (i < 0) return cards.firstOrNull { !skip(it) }
        for (k in 1 until cards.size) {
            val c = cards[Math.floorMod(i + k * dir, cards.size)]
            if (!skip(c)) return c
        }
        return null
    }
}
