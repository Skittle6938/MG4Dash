package app.mg4dash.shortcuts

import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.windowTextSize
import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import app.mg4dash.R
import app.mg4dash.pages.PhoneActivity
import app.mg4dash.system.Prefs
import kotlin.concurrent.thread

/**
 * Favourite contacts of the Phone widget (2, 3, 4, 6 or 8; 3 by default), chosen from the phone's
 * phone book. Slots beyond the displayed number keep their contact for when it is raised again.
 * Name and number are kept in the preferences: they stay callable even when the
 * phone is disconnected (PBAP then erases the car's phone book). The last
 * phone book read is also kept, to be able to choose a contact without waiting for the sync.
 */
object PhoneFavorites {
    /** Offered numbers: 2 and 3 on one line, 4, 6 and 8 on two lines. */
    val COUNTS = listOf(2, 3, 4, 6, 8)

    fun count(prefs: Prefs): Int = prefs.raw.getInt("fav_phone_count", 3).takeIf { it in COUNTS } ?: 3

    /** Grid columns for [n] shortcuts (one line up to 3, two lines beyond). */
    fun columns(n: Int): Int = if (n <= 3) n else n / 2
    private const val SEP = '\u001F'
    private const val CACHE = "phone_book_cache"
    private const val BOOK_PREFS = "mg4dash_phone_book"
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var bookCtx: android.content.Context? = null

    private fun bookSp(prefs: Prefs): android.content.SharedPreferences? {
        val c = bookCtx ?: return null
        return c.getSharedPreferences(BOOK_PREFS, android.content.Context.MODE_PRIVATE)
    }

    /** Optional context binding so the cache is kept in its own SharedPreferences instead of mg4launcher.xml. */
    fun bind(context: android.content.Context) {
        bookCtx = context.applicationContext
    }

    data class Fav(val name: String, val number: String)

    fun get(prefs: Prefs, i: Int): Fav? =
        prefs.raw.getString("fav_phone_$i", null)?.split(SEP)?.takeIf { it.size == 2 }?.let { Fav(it[0], it[1]) }

    /** Every favourite kept, those beyond the number shown included. */
    fun all(prefs: Prefs): List<Fav> = (0 until COUNTS.last()).mapNotNull { get(prefs, it) }

    internal fun set(prefs: Prefs, i: Int, f: Fav?) {
        prefs.raw.edit().apply { if (f == null) remove("fav_phone_$i") else putString("fav_phone_$i", f.name + SEP + f.number) }.apply()
    }

    /** Remembers the phone book read (called as soon as a non-empty phone book is read). */
    fun remember(prefs: Prefs, book: List<PhoneActivity.Entry>, context: android.content.Context? = null) {
        if (context != null) bind(context)
        if (book.isEmpty()) return
        val encoded = book.joinToString("\n") { it.name + SEP + it.number + SEP + it.detail }
        val dedicated = bookSp(prefs)
        if (dedicated != null) {
            if (dedicated.getString(CACHE, null) != encoded) dedicated.edit().putString(CACHE, encoded).apply()
            if (prefs.raw.contains(CACHE)) prefs.raw.edit().remove(CACHE).apply()
        } else {
            if (prefs.raw.getString(CACHE, null) != encoded) prefs.raw.edit().putString(CACHE, encoded).apply()
        }
    }

    private fun remembered(prefs: Prefs, context: android.content.Context? = null): List<PhoneActivity.Entry> {
        if (context != null) bind(context)
        val raw = bookSp(prefs)?.getString(CACHE, null) ?: prefs.raw.getString(CACHE, null)
        return raw?.lines()?.mapNotNull { l ->
            l.split(SEP).takeIf { it.size == 3 }?.let { PhoneActivity.Entry(it[0], it[1], it[2]) }
        } ?: emptyList()
    }

    /** Choice for a slot: a contact from the phone book, or empty the slot. */
    fun edit(activity: Activity, i: Int, refresh: () -> Unit) {
        val prefs = Prefs(activity)
        val choices = arrayOf(activity.getString(R.string.sw_fav_pick), activity.getString(R.string.sc_clear),
            activity.getString(R.string.sw_fav_count))
        app.mg4dash.ui.Windows.pick(activity, activity.getString(R.string.sw_phone), choices.toList()) { w ->
            when (w) {
                0 -> pick(activity) { e -> set(prefs, i, Fav(e.name, e.number)); refresh() }
                1 -> { set(prefs, i, null); refresh() }
                2 -> chooseCount(activity, refresh)
            }
        }
    }

    /**
     * Number of shortcuts: a preview of each layout (miniature slots) with its number;
     * touching a layout applies it. Contacts already chosen are kept.
     */
    fun chooseCount(activity: Activity, refresh: () -> Unit) {
        val prefs = Prefs(activity)
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val current = count(prefs)
        var dialog: AlertDialog? = null
        val row = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER
            setPadding(dp(16), dp(16), dp(16), dp(8))
        }
        val accent = app.mg4dash.ui.Themes.color(activity, R.color.accent_action)
        val dim = app.mg4dash.ui.Themes.color(activity, R.color.text_title)
        for (n in COUNTS) {
            val sel = n == current
            val tile = android.widget.LinearLayout(activity).apply {
                orientation = android.widget.LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER
                setPadding(dp(12), dp(12), dp(12), dp(10))
                background = android.graphics.drawable.GradientDrawable().apply {
                    corners(activity, dp(14).toFloat()); if (Soft.on(activity)) setColor(app.mg4dash.ui.Themes.color(activity, if (sel) R.color.lit else R.color.button_idle)); edge(activity, dp(if (sel) 3 else 1), if (sel) accent else dim and 0x55FFFFFF)
                }
                isClickable = true
                setOnClickListener {
                    prefs.raw.edit().putInt("fav_phone_count", n).apply()
                    app.mg4dash.system.Log.i("Phone", "phone shortcuts: $n")
                    dialog?.dismiss(); refresh()
                }
            }
            // Preview: the layout's grid, rounded slots
            val cols = columns(n); val rows = if (n <= 3) 1 else 2
            val grid = android.widget.LinearLayout(activity).apply { orientation = android.widget.LinearLayout.VERTICAL }
            for (r in 0 until rows) {
                val line = android.widget.LinearLayout(activity).apply { orientation = android.widget.LinearLayout.HORIZONTAL }
                for (c in 0 until cols) line.addView(android.view.View(activity).apply {
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(4).toFloat(); setColor(if (sel) Soft.onLit(activity, accent) else dim)
                    }
                }, android.widget.LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(2), dp(2), dp(2), dp(2)) })
                grid.addView(line, android.widget.LinearLayout.LayoutParams(-1, 0, 1f))
            }
            tile.addView(grid, android.widget.LinearLayout.LayoutParams(dp(112), dp(56)))
            tile.addView(android.widget.TextView(activity).apply {
                text = n.toString(); gravity = android.view.Gravity.CENTER
                windowTextSize(26f)
                setTextColor(if (sel) accent else app.mg4dash.ui.Themes.color(activity, R.color.text_value))
            }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            row.addView(tile, android.widget.LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), 0, dp(8), 0) })
        }
        dialog = app.mg4dash.ui.Windows.show(activity, activity.getString(R.string.sw_fav_count), row, widthDp = 1000)
    }

    /**
     * Restarts the phone book sync, then shows the list with search: the car's phone book
     * if filled, otherwise the last one remembered; if both are empty,
     * wait for the sync (up to 15 s).
     */
    internal fun pick(activity: Activity, onPick: (PhoneActivity.Entry) -> Unit) {
        bind(activity)
        val prefs = Prefs(activity)
        PhoneActivity.sync(activity, manual = false)
        thread {
            var book = PhoneActivity.contacts(activity)
            if (book.isEmpty()) book = remembered(prefs, activity)
            if (book.isEmpty()) {
                main.post { app.mg4dash.ui.Toasts.show(activity, R.string.ph_sync_started, long = true) }
                for (n in 0 until 15) {
                    Thread.sleep(1000)
                    book = PhoneActivity.contacts(activity)
                    if (book.isNotEmpty()) break
                }
            }
            remember(prefs, book, activity)
            val labels = book.map { "${it.name}  ·  ${app.mg4dash.system.PhoneNumbers.show(activity, it.number)}" }
            // Found by its digits too, typed without the spaces shown
            val digits = book.map { it.number.filter(Char::isDigit) }
            main.post {
                if (activity.isFinishing) return@post
                if (book.isEmpty()) { app.mg4dash.ui.Toasts.show(activity, R.string.ph_no_contacts, long = true); return@post }
                Shortcuts.searchList(activity, activity.getString(R.string.ph_contacts), labels, digits) { w -> onPick(book[w]) }
            }
        }
    }
}
