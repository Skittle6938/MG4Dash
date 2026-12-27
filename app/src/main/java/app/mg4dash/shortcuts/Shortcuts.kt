package app.mg4dash.shortcuts

import app.mg4dash.ui.windowTextSize
import app.mg4dash.ui.Toasts as ToastsUi
import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Kit
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.ShortcutsPanel
import org.json.JSONArray
import org.json.JSONObject
import java.net.URL
import kotlin.concurrent.thread

/**
 * Home shortcuts: 4 × 2 slots, each empty, an app or an action
 * Home Assistant. Toucher = lancer ; appui long = modifier.
 * Storage: "sc_<n>" = "app|<component>", "ha|<entity_id>|<label>", "adb", "call|<number>|<name>" or "menu|<tile id>".
 */
object Shortcuts {
    const val COLS = 4
    private const val TAG = "Shortcuts"
    private val main = Handler(Looper.getMainLooper())

    sealed class Slot {
        object Empty : Slot()
        data class App(val component: ComponentName) : Slot()
        /**
         * [ask]: asked first or not, this shortcut's own choice (18/12: the same command may ask on a star and not on the
         * screen); null: kept before that, it follows the old list by command ([asksFirst]). Written after the label, so
         * that an older version still runs the command.
         */
        data class Ha(val entityId: String, val label: String, val ask: Boolean? = null) : Slot() {
            fun encode() = "ha|$entityId|$label" + when (ask) { null -> ""; true -> "${ASK}1"; false -> "${ASK}0" }

            companion object {
                fun decode(value: String?): Ha? {
                    if (value?.startsWith("ha|") != true) return null
                    val parts = value.split('|', limit = 3)
                    if (parts.size != 3 || parts[1].isBlank()) return null
                    val mark = parts[2].lastIndexOf(ASK)
                    if (mark < 0) return Ha(parts[1], parts[2])
                    return Ha(parts[1], parts[2].substring(0, mark), parts[2].substring(mark + 1) == "1")
                }
                private const val ASK = '\u001f'
            }
        }
        /** Turns ADB on, as the adbutil app (instead of launching it), with its state. */
        object Adb : Slot()
        /** Calls a contact (18/12), kept with its name: callable with the phone's book not read yet. Never logged. */
        data class Call(val number: String, val name: String) : Slot()
        /** A tile of the shortcuts menu pulled from the top (#243), offered on the Simple home. */
        data class Menu(val tile: ShortcutTiles.Tile) : Slot()
    }

    fun get(prefs: Prefs, i: Int): Slot {
        val v = prefs.raw.getString("sc_$i", null) ?: return Slot.Empty
        val p = v.split('|')
        return when (p[0]) {
            "app" -> ComponentName.unflattenFromString(p.getOrElse(1) { "" })?.let { Slot.App(it) } ?: Slot.Empty
            "ha" -> Slot.Ha.decode(v) ?: Slot.Empty
            "adb" -> Slot.Adb
            "call" -> v.split('|', limit = 3).let { c -> if (c.size == 3 && c[1].isNotBlank()) Slot.Call(c[1], c[2]) else Slot.Empty }
            "menu" -> ShortcutTiles.Tile.values().firstOrNull { it.id == p.getOrNull(1) }?.let { Slot.Menu(it) } ?: Slot.Empty
            else -> Slot.Empty
        }
    }

    fun set(prefs: Prefs, i: Int, s: Slot) {
        val v = when (s) {
            Slot.Empty -> null
            is Slot.App -> "app|" + s.component.flattenToString()
            is Slot.Ha -> s.encode()
            Slot.Adb -> "adb"
            is Slot.Call -> "call|${s.number.replace("|", "")}|${s.name}"
            is Slot.Menu -> "menu|${s.tile.id}"
        }
        // A new action starts with the automatic state (#97)
        prefs.raw.edit().putString("sc_$i", v).remove("sc_state_$i").apply()
    }

    // ─── Vue ───

    /** Builds (or rebuilds) the grid in [holder]; [page] = displayed page. */
    /** Shortcuts' size steps: today's grid, more, dense (15/11). */
    val DENSITIES = 0..2

    /**
     * Columns × rows of the card in a place of [size] at [density]: a row first, then a column, so the tiles stay
     * close to square (the places' sizes, 15/11): small 4×1, 4×2, 5×2; medium 4×2, 4×3, 5×3; tall 4×3, 4×4, 5×4.
     * The slots are numbered along the rows, so a change of grid only moves them along, nothing is lost.
     */
    fun grid(size: app.mg4dash.ui.HomeSlots.Size?, density: Int): Pair<Int, Int> {
        val d = density.coerceIn(DENSITIES)
        // Grand affichage (study v4): a quarter, a half, a band
        when (size) {
            app.mg4dash.ui.HomeSlots.Size.PANORAMA -> return listOf(6 to 2, 10 to 2, 12 to 3)[d]
            app.mg4dash.ui.HomeSlots.Size.QUARTER -> return listOf(3 to 1, 3 to 2, 4 to 2)[d]
            app.mg4dash.ui.HomeSlots.Size.HALF -> return listOf(3 to 3, 3 to 4, 4 to 4)[d]
            app.mg4dash.ui.HomeSlots.Size.BAND -> return listOf(6 to 1, 6 to 2, 8 to 2)[d]
            else -> {}
        }
        return when (size?.form) {
            app.mg4dash.ui.HomeSlots.Size.SMALL -> listOf(4 to 1, 4 to 2, 5 to 2)[d]
            app.mg4dash.ui.HomeSlots.Size.TALL -> listOf(4 to 3, 4 to 4, 5 to 4)[d]
            // Two columns wide: more columns rather than rows (tiles over 280 dp wide with 4)
            app.mg4dash.ui.HomeSlots.Size.WIDE -> listOf(4 to 2, 8 to 2, 8 to 3)[d]
            app.mg4dash.ui.HomeSlots.Size.LARGE -> listOf(4 to 3, 8 to 3, 8 to 4)[d]
            else -> listOf(4 to 2, 4 to 3, 5 to 3)[d]
        }
    }

    /** Size of the place the card was last drawn in, for the size choice of its long press menu. */
    private var shownSize: app.mg4dash.ui.HomeSlots.Size? = null

    /**
     * The card in a place of [size], at the size step chosen for that place. The card's title is hidden (option
     * always on): no band is kept for it, the tiles take the whole height.
     */
    fun render(activity: Activity, holder: LinearLayout, page: Int, size: app.mg4dash.ui.HomeSlots.Size?, onPage: (Int) -> Unit) {
        val kit = Kit(activity)
        val prefs = Prefs(activity)
        shownSize = size
        val density = prefs.shortcutsDensity(size)
        val (cols, rows) = grid(size, density)
        // Icon size known before the first drawing (15/11: on Home they showed small, then grew): from the
        // card's size when it is laid out, else the last one found for this place and step
        val d = activity.resources.displayMetrics.density
        val key = "$size/$density"
        val initial = if (holder.width > 0 && holder.height > 0)
            tileIcon(holder.width / d, holder.height / d, cols, rows).also { lastIcon[key] = it }
        else lastIcon[key] ?: 64
        holder.removeAllViews()
        val grid = kit.column()
        for (r in 0 until rows) {
            val row = kit.row()
            for (c in 0 until cols) {
                val i = page * cols * rows + r * cols + c
                row.addView(cell(activity, kit, prefs, i, initial, key) { render(activity, holder, page, size, onPage) },
                    kit.lp(0, -1, 1f, l = if (c > 0) 10 else 0))
            }
            grid.addView(row, kit.lp(-1, 0, 1f, t = if (r > 0) 10 else 0))
        }
        holder.addView(grid, kit.lp(-1, 0, 1f, t = 4))
    }

    /** Icon side (dp) for a tile of [w] × [h] dp: it fills big tiles, and stays readable in small ones. */
    internal fun iconDp(w: Float, h: Float): Int = minOf(w * 0.55f, h * 0.48f).toInt().coerceIn(48, 88)

    /** Icon side (dp) of the tiles of a [cols] × [rows] grid in a card of [w] × [h] dp (10 dp gaps, 4 dp on top). */
    internal fun tileIcon(w: Float, h: Float, cols: Int, rows: Int): Int =
        iconDp((w - 10f * (cols - 1)) / cols, (h - 4f - 10f * (rows - 1)) / rows)

    /** Last icon side found for a place size and step, for a card drawn before it is laid out. */
    private val lastIcon = HashMap<String, Int>()

    private fun labelSp(side: Int) = (14f + (side - 48) * 0.2f).coerceIn(15f, 22f)
    private fun stateSp(side: Int) = (12f + (side - 48) * 0.15f).coerceIn(13f, 18f)

    private fun cell(activity: Activity, kit: Kit, prefs: Prefs, i: Int, initial: Int, key: String, refresh: () -> Unit): View {
        val slot = get(prefs, i)
        val cell = kit.column().apply {
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_dock_item)
            isClickable = true; isFocusable = true
        }
        val icon = ImageView(activity)
        val label = kit.text("", 20f, R.color.text_value).apply { gravity = Gravity.CENTER; maxLines = 1 }
        // State line kept on every tile, empty if there is none: icons and names stay level along a row
        val state = kit.text("", 17f, R.color.text_sub).apply { gravity = Gravity.CENTER; maxLines = 1; visibility = View.INVISIBLE }
        when (slot) {
            Slot.Empty -> {
                icon.setImageResource(R.drawable.ic_plus); icon.setColorFilter(kit.color(R.color.text_title))
                label.text = ""
            }
            is Slot.App -> {
                val d = appIcon(activity, slot.component)
                if (d != null) icon.setImageDrawable(d) else { icon.setImageResource(R.drawable.ic_apps); icon.setColorFilter(kit.color(R.color.text_sub)) }
                label.text = appLabel(activity, slot.component)
            }
            is Slot.Ha -> {
                // Marked when it asks first (28/11)
                label.text = if (asksFirst(prefs, slot)) "${slot.label} · ${activity.getString(R.string.ha_confirm_short)}" else slot.label
                bindHaState(activity, prefs, i, slot, icon, state)
            }
            Slot.Adb -> {
                icon.setImageResource(R.drawable.ic_sc_adb); icon.setColorFilter(kit.color(R.color.text_value))
                label.text = activity.getString(R.string.sc_adb)
                showAdb(activity, state, null)
            }
            is Slot.Call -> {
                icon.setImageDrawable(InitialDrawable(activity, slot.name)); label.text = app.mg4dash.system.PhoneNumbers.name(activity, slot.name, slot.number)
            }
            is Slot.Menu -> {
                icon.setImageResource(slot.tile.icon); icon.setColorFilter(kit.color(R.color.text_value))
                label.text = activity.getString(slot.tile.label)
            }
        }
        cell.addView(icon, LinearLayout.LayoutParams(kit.dp(initial), kit.dp(initial)))
        label.textSize = labelSp(initial); state.textSize = stateSp(initial)
        cell.addView(label, kit.lp(-1, -2, t = 6))
        cell.addView(state, kit.lp(-1, -2))
        // Icon and texts follow the tile's size: bigger in big tiles, smaller in a dense grid
        // Corrected only if the real tile differs (first start, card moved): before the frame is drawn
        cell.addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or_, ob ->
            if (r - l == or_ - ol && b - t == ob - ot) return@addOnLayoutChangeListener
            val d = v.resources.displayMetrics.density
            val side = iconDp((r - l) / d, (b - t) / d)
            lastIcon[key] = side
            if (icon.layoutParams.width == kit.dp(side)) return@addOnLayoutChangeListener
            v.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    v.viewTreeObserver.removeOnPreDrawListener(this)
                    icon.layoutParams = LinearLayout.LayoutParams(kit.dp(side), kit.dp(side))
                    label.textSize = labelSp(side); state.textSize = stateSp(side)
                    return false   // this frame is skipped, the next one has the right size
                }
            })
        }
        cell.setOnClickListener {
            when (slot) {
                Slot.Empty -> edit(activity, i, refresh = refresh)
                is Slot.App -> launch(activity, slot.component)
                is Slot.Ha -> runHa(activity, slot)
                // Same as the shortcuts menu's tile: on at once on screen, the reading confirms it
                Slot.Adb -> app.mg4dash.ui.ShortcutTiles.act(activity, app.mg4dash.ui.ShortcutTiles.Tile.ADB, adbShown(activity))
                    ?.let { showAdb(activity, state, it) }
                is Slot.Call -> app.mg4dash.pages.PhoneActivity.placeCall(activity, slot.number)
                // Its state is not followed on the card: read first
                is Slot.Menu -> thread {
                    val s = readTile(activity, slot.tile)
                    main.post { if (!activity.isFinishing) ShortcutsPanel.touch(activity, slot.tile, s) {} }
                }
            }
        }
        cell.setOnLongClickListener { edit(activity, i, refresh = refresh); true }
        return cell
    }

    /**
     * Icon of a Home Assistant tile, and the state under its label when it has one (#97): [state] stays
     * invisible without a state, and until the first answer, so that the tile does not jump.
     */
    fun bindHaState(activity: Activity, prefs: Prefs, i: Int, slot: Slot.Ha, icon: ImageView, state: TextView) {
        val entity = HaLive.entityFor(prefs, i, slot)
        HaLive.style(activity, slot, null, icon, state)
        if (entity == null) return
        HaLive.watch(activity, entity, icon) { s -> HaLive.style(activity, slot, s, icon, state) }
    }

    fun haIcon(entity: String, label: String): Int {
        val s = (entity + " " + label).lowercase()
        return when {
            "garage" in s -> R.drawable.ic_garage
            "gate" in s || "portail" in s || "portal" in s || "cancello" in s || "poort" in s -> R.drawable.ic_gate
            else -> R.drawable.ic_ha
        }
    }

    /** A contact: its initial on a round, in the theme's colours. */
    class InitialDrawable(context: Context, name: String) : Drawable() {
        private val initial = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?"
        private val round = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = app.mg4dash.ui.Themes.color(context, R.color.lit) or 0xFF000000.toInt() }
        private val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = app.mg4dash.ui.Soft.onLit(context, app.mg4dash.ui.Themes.color(context, R.color.panel) or 0xFF000000.toInt()); textAlign = android.graphics.Paint.Align.CENTER
            typeface = app.mg4dash.ui.Fonts.medium
        }
        override fun draw(c: android.graphics.Canvas) {
            val b = bounds; val r = minOf(b.width(), b.height()) / 2f
            c.drawCircle(b.exactCenterX(), b.exactCenterY(), r, round)
            ink.textSize = r * 1.05f
            c.drawText(initial, b.exactCenterX(), b.exactCenterY() - (ink.ascent() + ink.descent()) / 2, ink)
        }
        override fun setAlpha(a: Int) { round.alpha = a; ink.alpha = a }
        override fun setColorFilter(f: android.graphics.ColorFilter?) { round.colorFilter = f; ink.colorFilter = f }
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /** A contact to call: one of the Phone's favourites, or the phone's book when there is none. */
    private fun pickCall(activity: Activity, onPick: (Slot.Call) -> Unit) {
        val favs = PhoneFavorites.all(Prefs(activity))
        if (favs.isEmpty()) { PhoneFavorites.pick(activity) { e -> onPick(Slot.Call(e.number, e.name)) }; return }
        app.mg4dash.ui.Windows.pick(activity, activity.getString(R.string.sc_call), favs.map { app.mg4dash.system.PhoneNumbers.name(activity, it.name, it.number) },
            favs.map { InitialDrawable(activity, it.name) }) { w -> onPick(Slot.Call(favs[w].number, favs[w].name)) }
    }

    /** A menu tile's state read from the car (off the main thread); unavailable if the reading fails. */
    internal fun readTile(c: Context, tile: ShortcutTiles.Tile): ShortcutTiles.Shown =
        try { ShortcutTiles.read(c, tile) } catch (e: Exception) { Log.w(TAG, "${tile.id}: ${e.message}"); ShortcutTiles.Shown("", false, false) }

    /** The shortcuts menu's tiles this car answers for, as the menu offers them; ADB has its own line in the choice. */
    private fun pickTile(activity: Activity, onPick: (Slot.Menu) -> Unit) = thread {
        val tiles = (ShortcutTiles.Tile.values().toList() - ShortcutTiles.Tile.ADB).filter { readTile(activity, it).available }
        main.post {
            if (activity.isFinishing || activity.isDestroyed) return@post
            val tint = app.mg4dash.ui.Themes.color(activity, R.color.text_value)
            app.mg4dash.ui.Windows.pick(activity, activity.getString(R.string.sc_menu_tile), tiles.map { activity.getString(it.label) },
                tiles.map { activity.getDrawable(it.icon) }, iconTint = tiles.map { tint }) { w -> onPick(Slot.Menu(tiles[w])) }
        }
    }

    // ─── Applis ───

    fun appIcon(c: Context, cn: ComponentName): Drawable? =
        try { c.packageManager.getActivityIcon(cn) } catch (_: Exception) { null }

    fun appLabel(c: Context, cn: ComponentName): String = try {
        c.packageManager.getActivityInfo(cn, 0).loadLabel(c.packageManager).toString()
    } catch (_: Exception) { cn.packageName.substringAfterLast('.') }

    fun launch(activity: Activity, cn: ComponentName) {
        // The 360 camera: not by its icon's screen on every firmware (#33)
        if (app.mg4dash.system.Camera360.its(cn.packageName) && app.mg4dash.system.Camera360.open(activity, cn.packageName)) return
        app.mg4dash.system.CallScreenGuard.openedOnPurpose(cn.packageName)
        try {
            activity.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(cn)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        } catch (e: Exception) {
            Log.w(TAG, "opening ${cn.flattenToShortString()}: ${e.message}")
            app.mg4dash.ui.Toasts.show(activity, activity.getString(R.string.app_unavailable, appLabel(activity, cn)))
        }
    }

    /** List of launchable apps, with icons; [extraFirst] = entry added at the top (e.g. "Stock Android Auto"). */
    fun pickApp(activity: Activity, title: String, extraFirst: String? = null, onPick: (ComponentName?) -> Unit) {
        val pm = activity.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .filter { it.activityInfo.packageName != activity.packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }
        // The settings' list window (24/11): a row per app, the round close button instead of Cancel
        val labels = (listOfNotNull(extraFirst) + apps.map { it.loadLabel(pm).toString() })
        val icons = (if (extraFirst != null) listOf(activity.getDrawable(R.drawable.ic_navigation)) else emptyList()) + apps.map { it.loadIcon(pm) }
        val tint = (if (extraFirst != null) listOf(app.mg4dash.ui.Themes.color(activity, R.color.accent_action)) else emptyList()) + apps.map { null }
        app.mg4dash.ui.Windows.pick(activity, title, labels, icons, iconTint = tint) { p ->
            if (extraFirst != null && p == 0) onPick(null)
            else apps[p - (if (extraFirst != null) 1 else 0)].activityInfo.let { onPick(ComponentName(it.packageName, it.name)) }
        }
    }

    /** ADB state under the tile: [now] shown at once, otherwise the reading (then again after a few seconds). */
    fun showAdb(activity: Activity, state: TextView, now: app.mg4dash.ui.ShortcutTiles.Shown?) {
        fun put(s: app.mg4dash.ui.ShortcutTiles.Shown) { state.text = s.state; state.visibility = View.VISIBLE }
        if (now != null) put(now)
        listOf(if (now == null) 0L else 1_500L, 4_000L).forEach { delay ->
            state.postDelayed({
                if (!state.isAttachedToWindow) return@postDelayed
                thread {
                    val s = app.mg4dash.ui.ShortcutTiles.shown(app.mg4dash.ui.ShortcutTiles.Tile.ADB,
                        app.mg4dash.ui.ShortcutTiles.read(activity, app.mg4dash.ui.ShortcutTiles.Tile.ADB))
                    main.post { if (state.isAttachedToWindow) put(s) }
                }
            }, delay)
        }
    }

    fun adbShown(activity: Activity) = app.mg4dash.ui.ShortcutTiles.shown(app.mg4dash.ui.ShortcutTiles.Tile.ADB,
        app.mg4dash.ui.ShortcutTiles.Shown(activity.getString(if (app.mg4dash.system.AdbSwitch.on(activity)) R.string.sc_on else R.string.sc_off),
            app.mg4dash.system.AdbSwitch.on(activity)))

    // ─── Editing a slot ───

    /**
     * [density]: the number of shortcuts can be chosen (the card). Without it, the Simple home's three, which also take
     * the menu's tiles (#243).
     */
    fun edit(activity: Activity, i: Int, density: Boolean = true, refresh: () -> Unit) {
        val prefs = Prefs(activity)
        val ha = get(prefs, i) as? Slot.Ha
        val choices = listOfNotNull(
            activity.getString(R.string.sc_app),
            activity.getString(R.string.sc_ha),
            activity.getString(R.string.sc_adb),
            activity.getString(R.string.sc_call),
            if (density) null else activity.getString(R.string.sc_menu_tile),
            ha?.let { activity.getString(R.string.sc_state) },
            activity.getString(R.string.sc_clear),
            if (density) activity.getString(R.string.sw_fav_count) else null,
            activity.getString(R.string.st_ha_settings),
        ).toTypedArray()
        app.mg4dash.ui.Windows.pick(activity, activity.getString(R.string.sc_edit), choices.toList()) { w ->
                when (choices[w]) {
                    choices[0] -> pickApp(activity, choices[0]) { cn -> if (cn != null) { set(prefs, i, Slot.App(cn)); refresh() } }
                    choices[1] -> pickHa(activity, get(prefs, i) as? Slot.Ha) { set(prefs, i, it); refresh() }
                    activity.getString(R.string.sc_clear) -> { set(prefs, i, Slot.Empty); refresh() }
                    activity.getString(R.string.sc_adb) -> { set(prefs, i, Slot.Adb); refresh() }
                    activity.getString(R.string.sc_call) -> pickCall(activity) { set(prefs, i, it); refresh() }
                    activity.getString(R.string.sc_menu_tile) -> pickTile(activity) { set(prefs, i, it); refresh() }
                    activity.getString(R.string.sw_fav_count) -> pickDensity(activity, refresh)
                    activity.getString(R.string.st_ha_settings) -> app.mg4dash.settings.SettingsActivity.openHa(activity)
                    else -> if (ha != null) pickState(activity, i, ha, refresh)
                }
        }
    }

    /** Number of shortcuts in this place: the three steps of [grid], shown as their counts. */
    private fun pickDensity(activity: Activity, refresh: () -> Unit) {
        val prefs = Prefs(activity)
        val size = shownSize
        val counts = DENSITIES.map { grid(size, it).let { (c, r) -> c * r } }
        app.mg4dash.ui.Windows.pick(activity, activity.getString(R.string.sw_fav_count), counts.map { it.toString() }, selected = prefs.shortcutsDensity(size)) { w ->
            prefs.setShortcutsDensity(size, w); refresh()
        }
    }

    // ─── Home Assistant ───

    /** "Displayed state" of a Home Assistant shortcut (#97): automatic, none, or any entity with a state. */
    private fun pickState(activity: Activity, i: Int, slot: Slot.Ha, refresh: () -> Unit) {
        val prefs = Prefs(activity)
        thread {
            var noWifi = false
            val result = try {
                val arr = JSONArray(request(prefs, "GET", "/api/states", null))
                (0 until arr.length()).map { arr.getJSONObject(it) }
                    .map { it.getString("entity_id") to (it.optJSONObject("attributes")?.optString("friendly_name") ?: "") }
                    .filter { it.first.substringBefore('.') in HaLive.STATE_DOMAINS }
                    .sortedWith(compareBy({ HaLive.STATE_DOMAINS.indexOf(it.first.substringBefore('.')) }, { it.second.lowercase() }))
            } catch (e: Exception) {
                noWifi = e is app.mg4dash.system.WifiFirst.NoWifi
                Log.w(TAG, "Home Assistant: ${e.message}"); null
            }
            main.post {
                if (activity.isFinishing) return@post
                if (result == null) { app.mg4dash.ui.Toasts.show(activity, if (noWifi) R.string.ha_no_wifi else R.string.ha_error, long = true); return@post }
                val auto = activity.getString(R.string.sc_state_auto)
                val none = activity.getString(R.string.sc_state_none)
                val labels = listOf(auto, none) + result.map { (id, name) -> if (name.isNotBlank()) "$name  ·  $id" else id }
                searchList(activity, activity.getString(R.string.sc_state) + " · " + slot.label, labels) { w ->
                    when (w) {
                        0 -> HaLive.setChoice(prefs, i, null)
                        1 -> HaLive.setNone(prefs, i)
                        else -> HaLive.setChoice(prefs, i, result[w - 2].first)
                    }
                    refresh()
                }
            }
        }
    }

    private val HA_DOMAINS = listOf("script", "automation", "scene", "button", "input_button", "cover", "switch", "light", "lock", "input_boolean")

    /** Lists Home Assistant's actionable entities and lets the user choose; [current]: what the shortcut runs now. */
    internal fun pickHa(activity: Activity, current: Slot.Ha? = null, onPick: (Slot.Ha) -> Unit) {
        val prefs = Prefs(activity)
        if (!prefs.haConfigured) {
            app.mg4dash.ui.Toasts.show(activity, R.string.ha_not_configured, long = true); return
        }
        thread {
            var noWifi = false
            val result = try {
                val arr = JSONArray(request(prefs, "GET", "/api/states", null))
                (0 until arr.length()).map { arr.getJSONObject(it) }
                    .map { it.getString("entity_id") to (it.optJSONObject("attributes")?.optString("friendly_name") ?: "") }
                    .filter { it.first.substringBefore('.') in HA_DOMAINS }
                    .sortedWith(compareBy({ HA_DOMAINS.indexOf(it.first.substringBefore('.')) }, { it.second.lowercase() }))
            } catch (e: Exception) {
                noWifi = e is app.mg4dash.system.WifiFirst.NoWifi
                Log.w(TAG, "Home Assistant: ${e.message}"); null
            }
            main.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                if (result == null) { app.mg4dash.ui.Toasts.show(activity, if (noWifi) R.string.ha_no_wifi else R.string.ha_error, long = true); return@post }
                val labels = result.map { (id, name) -> if (name.isNotBlank()) "$name  ·  $id" else id }
                searchList(activity, activity.getString(R.string.sc_ha), labels) { w ->
                    result[w].let { (id, name) ->
                        val slot = Slot.Ha(id, name.ifBlank { id.substringAfter('.') })
                        confirmChoice(activity, prefs, slot, current, onPick)
                    }
                }
            }
        }
    }

    /**
     * The chosen HA command's last step (28/11): a box "Ask for confirmation first" (for a garage door, a gate…),
     * the shortcut kept only with the usual OK button.
     */
    private fun confirmChoice(activity: Activity, prefs: Prefs, slot: Slot.Ha, current: Slot.Ha?, onPick: (Slot.Ha) -> Unit) {
        var ask = asksFirst(prefs, current?.takeIf { it.entityId == slot.entityId } ?: slot)
        val sw = app.mg4dash.ui.SwitchView(activity).apply { on = ask }
        val group = app.mg4dash.ui.Rows.group(activity)
        app.mg4dash.ui.Rows.add(group, app.mg4dash.ui.Rows.row(activity, activity.getString(R.string.ha_send_ask),
            activity.getString(R.string.ha_send_ask_desc), sw) { ask = !ask; sw.on = ask })
        lateinit var d: android.app.AlertDialog
        val ok = app.mg4dash.ui.Rows.actionButton(activity, activity.getString(R.string.sc_done)) {
            d.dismiss(); onPick(slot.copy(ask = ask))
        }
        d = app.mg4dash.ui.Windows.show(activity, slot.label, group, buttons = listOf(ok))
    }

    /** Kept under [searchList]'s list inside the window's content area (its own bottom room). */
    private const val SEARCH_LIST_MARGIN_DP = 24

    /**
     * List with a search field filtering as you type (ignoring accents
     * and case; several words = all must appear), [also]: what each line is found by besides its label. Returns the
     * original index.
     */
    fun searchList(activity: Activity, title: String, labels: List<String>, also: List<String>? = null, onPick: (Int) -> Unit) {
        val kit = Kit(activity)
        fun norm(t: String) = app.mg4dash.system.SearchText.key(t)
        val keys = labels.mapIndexed { i, l -> norm(if (also == null) l else "$l ${also[i]}") }
        var shown = labels.indices.toList()
        // Close lines: as many as possible stay visible above the keyboard (#93)
        val adapter = object : android.widget.ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1, labels.toMutableList()) {
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View =
                (super.getView(position, convertView, parent) as android.widget.TextView).apply {
                    minimumHeight = 0; minHeight = 0
                    windowTextSize(20f)
                    setPadding(kit.dp(8), kit.dp(7), kit.dp(8), kit.dp(7))
                }
        }
        val list = android.widget.ListView(activity).apply { this.adapter = adapter }
        val search = android.widget.EditText(activity).apply {
            hint = activity.getString(R.string.sc_search)
            setTextColor(kit.color(R.color.text_value)); setHintTextColor(kit.color(R.color.text_title))
            setSingleLine()
            windowTextSize(20f)
            setPadding(kit.dp(8), kit.dp(4), kit.dp(8), kit.dp(8))
        }
        val box = kit.column().apply {
            setPadding(kit.dp(20), 0, kit.dp(20), 0)
            addView(search, LinearLayout.LayoutParams(-1, -2))
            // An explicit height: the head unit's dialog layout does not give a weight the free space. Exactly the
            // window's room under the search field (02/12: the list was taller, and the window's scrolling area
            // drew its faded edge over the last rows)
            search.measure(android.view.View.MeasureSpec.UNSPECIFIED, android.view.View.MeasureSpec.UNSPECIFIED)
            val room = app.mg4dash.ui.Rows.contentRoom(activity) - search.measuredHeight - kit.dp(SEARCH_LIST_MARGIN_DP)
            addView(list, LinearLayout.LayoutParams(-1, room.coerceAtLeast(kit.dp(120))))
        }
        box.setPadding(0, 0, 0, 0)
        lateinit var dialog: android.app.AlertDialog
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                val words = norm(e?.toString() ?: "").split(' ').filter { it.isNotBlank() }
                shown = labels.indices.filter { i -> words.all { it in keys[i] } }
                adapter.clear(); adapter.addAll(shown.map { labels[it] })
            }
        })
        list.setOnItemClickListener { _, _, pos, _ -> dialog.dismiss(); onPick(shown[pos]) }
        // In a scroll of its own without faded edges: the window only bounds it, the list scrolls by itself
        val holder = android.widget.ScrollView(activity).apply {
            isVerticalFadingEdgeEnabled = false; isVerticalScrollBarEnabled = false; overScrollMode = android.view.View.OVER_SCROLL_NEVER
            addView(box, android.widget.FrameLayout.LayoutParams(-1, -2))
        }
        dialog = app.mg4dash.ui.Windows.show(activity, title, holder, widthDp = 1800)
        app.mg4dash.ui.Dialogs.hideBars(dialog)
        app.mg4dash.ui.CarKeyboard.attachInDialog(search, dialog, box)
    }

    /** Service called according to the entity's domain. */
    private fun service(entity: String): String = when (entity.substringBefore('.')) {
        "script" -> "script/turn_on"
        "automation" -> "automation/trigger"
        "scene" -> "scene/turn_on"
        "button" -> "button/press"
        "input_button" -> "input_button/press"
        "cover" -> "cover/toggle"
        "lock" -> "lock/unlock"
        else -> "homeassistant/toggle"
    }

    /** Commands sent only after a big confirmation window (28/11: a garage door, a gate), for the shortcuts kept before 18/12; no longer written. */
    private const val KEY_CONFIRM = "ha_confirm"

    /** This shortcut asks first: its own choice, else the old list's for its command. */
    fun asksFirst(prefs: Prefs, slot: Slot.Ha) = slot.ask ?: (slot.entityId in (prefs.raw.getStringSet(KEY_CONFIRM, null) ?: emptySet()))

    /** Runs an HA command, or first asks with a big window when it is marked so ([asksFirst]). */
    fun runHa(context: Context, slot: Slot.Ha) {
        val app = context.applicationContext
        val prefs = Prefs(app)
        if (!prefs.haConfigured) {
            ToastsUi.show(app, R.string.ha_not_configured, long = true)
            return
        }
        if (asksFirst(prefs, slot)) {
            app.startActivity(android.content.Intent(app, HaConfirmActivity::class.java)
                .putExtra(HaConfirmActivity.EXTRA_ENTITY, slot.entityId).putExtra(HaConfirmActivity.EXTRA_LABEL, slot.label)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        sendHa(app, slot)
    }

    /** Sends an HA command at once. */
    fun sendHa(context: Context, slot: Slot.Ha) {
        val app = context.applicationContext
        val prefs = Prefs(app)
        thread {
            var noWifi = false
            val ok = try {
                request(prefs, "POST", "/api/services/" + service(slot.entityId), JSONObject().put("entity_id", slot.entityId).toString())
                true
            } catch (e: Exception) {
                noWifi = e is app.mg4dash.system.WifiFirst.NoWifi
                Log.w(TAG, "action ${slot.entityId}: ${e.message}"); false
            }
            main.post {
                ToastsUi.show(app, if (noWifi) app.getString(R.string.ha_no_wifi) else app.getString(if (ok) R.string.ha_sent else R.string.ha_error_action, slot.label))
                if (ok) HaLive.refreshSoon()
            }
        }
    }

    /** Checks the address and token (settings). */
    fun testHa(context: Context, onResult: (Boolean) -> Unit) {
        val prefs = Prefs(context)
        thread {
            val ok = try { request(prefs, "GET", "/api/", null); true } catch (e: Exception) { Log.w(TAG, "test: ${e.message}"); false }
            main.post { onResult(ok) }
        }
    }

    internal fun request(prefs: Prefs, method: String, path: String, body: String?): String =
        app.mg4dash.system.DataUsage.tag(app.mg4dash.system.DataUsage.Use.HA) { requestUntagged(prefs, method, path, body) }
    private fun requestUntagged(prefs: Prefs, method: String, path: String, body: String?): String {
        // A Home Assistant at home only through the Wi-Fi; a public one through the network MG4Dash uses (the Wi-Fi first)
        val url = URL(prefs.haUrl.trimEnd('/') + path)
        val c = app.mg4dash.system.WifiFirst.open(url)
        try {
            c.requestMethod = method
            c.connectTimeout = 6000; c.readTimeout = 10000
            c.setRequestProperty("Authorization", "Bearer " + prefs.haToken)
            c.setRequestProperty("Content-Type", "application/json")
            if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
            val code = c.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            return c.inputStream.bufferedReader().use { it.readText() }
        } catch (e: java.io.IOException) {
            // Out of reach: the Wi-Fi is checked again (back to the 4G if it no longer gets through)
            if (!app.mg4dash.system.WifiFirst.isLocal(url.host)) app.mg4dash.system.WifiFirst.recheck()
            throw e
        } finally { c.disconnect() }
    }
}
