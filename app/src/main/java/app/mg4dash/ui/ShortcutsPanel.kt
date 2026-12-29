package app.mg4dash.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.VisibleForTesting
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.radar.RadarPage
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.Apps
import app.mg4dash.system.Firmware
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.Radios
import app.mg4dash.system.Zorst
import app.mg4dash.ui.ShortcutTiles.Tile
import app.mg4dash.ui.shortcuts.GlobalTopStripOverlay
import app.mg4dash.ui.shortcuts.ShortcutTileView
import app.mg4dash.ui.shortcuts.ShortcutsBrightness
import app.mg4dash.ui.shortcuts.ShortcutsBrightnessBar
import app.mg4dash.ui.shortcuts.ShortcutsModalDialogs

/**
 * Shortcuts menu (setting, on by default): a finger slid down from the top edge of an MG4Dash screen pulls a panel of
 * tiles (icon, name, state read from the car) that follows the finger; let go past a third it opens, otherwise it goes
 * back. It closes when slid back up or touched beside it, and as soon as the screen goes (another app, the car's
 * camera). A long press on it chooses the tiles shown; by default only the first row.
 */
@SuppressLint("StaticFieldLeak")
object ShortcutsPanel : Application.ActivityLifecycleCallbacks {
    private const val TAG = "Shortcuts"
    /** Height of the top band where the gesture must start, in px (the strip's, everywhere: widgets start below). */
    internal const val EDGE_PX = 12
    /** On MG4Dash's own screens the band is taller (#38, "capricious" pull). Over other apps only the strip's 12 px. */
    internal const val SCREEN_EDGE_PX = 48
    /** A pull: at least this far down (dp), and mostly vertical (sideways less than 0.7 of it). */
    private const val PULL_DP = 24
    private const val COLS = 6
    private const val REFRESH_MS = 1_000L

    /** Is this move from the touch down a pull of the menu? One finger, mostly down. */
    internal fun isPull(dx: Float, dy: Float, density: Float, pointers: Int): Boolean =
        pointers == 1 && dy > PULL_DP * density && Math.abs(dx) < dy * 0.7f

    /** A touch from the top band starting to go down, not yet a pull: kept from the widget under it (no swipe of its own). */
    internal fun headingDown(dx: Float, dy: Float, slop: Int): Boolean = dy > slop && Math.abs(dx) < dy

    internal const val AUTO_ADJ = ShortcutsBrightness.AUTO_ADJ
    internal fun adjStepped(current: Float, dir: Int): Float = ShortcutsBrightness.adjStepped(current, dir)
    internal fun adjLabel(adj: Float, word: String = app.mg4dash.Tr.s(R.string.chip_auto)): String = ShortcutsBrightness.adjLabel(adj, word)
    internal fun handStepped(current: Int, dir: Int): Int = ShortcutsBrightness.handStepped(current, dir)

    /** Screens without the menu (black screens, start). */
    private val EXCLUDED = setOf("ScreenOffActivity", "BootSplashActivity")

    internal var panel: Panel? = null
    private val main = Handler(Looper.getMainLooper())
    /** Last states read, to show the panel at once (the car is read again in the background). */
    private val lastShown = HashMap<Tile, ShortcutTiles.Shown>()

    fun init(application: Application) {
        application.registerActivityLifecycleCallbacks(this)
        // The car's Home key closes the menu, wherever it was pulled (over MG4Dash or another app).
        try {
            application.registerReceiver(object : android.content.BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (closesOn(i.getStringExtra("reason")) && panel != null) {
                        Log.i(TAG, "menu closed: ${i.getStringExtra("reason")}")
                        closeAll()
                    }
                }
            }, android.content.IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
        } catch (e: Exception) { Log.w(TAG, "home key: ${e.message}") }
    }

    /** System dialogs closed for this [reason]: Home key, recent apps or the assistant close the menu; the others not. */
    internal fun closesOn(reason: String?): Boolean = reason == "homekey" || reason == "recentapps" || reason == "assist"

    private fun enabled(context: Context) = Prefs(context).shortcutsMenu

    override fun onActivityStarted(activity: Activity) {
        if (activity.javaClass.simpleName in EXCLUDED) return
        val w = activity.window ?: return
        val base = w.callback ?: return
        if (base !is Hook) w.callback = Hook(activity, base)
    }

    override fun onActivityStopped(activity: Activity) { if (panel?.activity === activity) close(now = true) }
    override fun onActivityDestroyed(activity: Activity) { if (panel?.activity === activity) close(now = true) }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    /** Closes the menu wherever it is (the car's camera came, the setting went off). */
    fun closeAll() = main.post { close(now = true) }

    internal fun covers(activity: Activity): Boolean = panel?.activity === activity

    internal fun close(now: Boolean) {
        val p = panel ?: return
        if (now) { p.remove(); panel = null } else p.animateTo(0f) { p.remove(); if (panel === p) panel = null }
    }

    /** A touch on [tile] outside the menu (the Simple home's shortcuts, #243), reusing the same modal boxes. */
    fun touch(activity: Activity, tile: Tile, shown: ShortcutTiles.Shown?, onNow: (ShortcutTiles.Shown) -> Unit) {
        if (panel != null || shown?.available != true) return
        val cuts = ShortcutTiles.radio(tile)?.takeIf { shown.inverted }?.let { Radios.cuts(activity, it) }.orEmpty()
        when {
            tile == Tile.POWER -> powerOff(activity) { sent -> if (!sent) Toasts.show(activity, R.string.power_off_driving) }
            tile == Tile.AIDS || tile == Tile.CHARGE_LIMIT || cuts.isNotEmpty() -> {
                lastShown[tile] = shown
                panel = Panel(activity, activity, activity.window.decorView as ViewGroup, boxOnly = true).also { it.openBox(tile, cuts, onNow) }
            }
            else -> ShortcutTiles.act(activity, tile, shown)?.let(onNow)
        }
    }

    /** The car switched off (refused while driving); [done] on the main thread: it was sent or not. */
    private var powerOffPending = false
    private fun powerOff(context: Context, done: (Boolean) -> Unit) {
        if (powerOffPending) return
        powerOffPending = true
        Log.i(TAG, "switch off asked")
        Thread {
            val sent = try { CarBridge.powerOffCar() } catch (e: Exception) { Log.w(TAG, "switch off: ${e.message}"); false }
            main.post { powerOffPending = false; done(sent) }
        }.start()
    }

    /** Watches the touches of an MG4Dash screen: a slide down from the top edge pulls the menu. */
    private class Hook(val activity: Activity, val base: Window.Callback) : Window.Callback by base {
        private val slop = ViewConfiguration.get(activity).scaledTouchSlop
        private val density = activity.resources.displayMetrics.density
        private var downX = 0f
        private var downY = 0f
        private var candidate = false
        private var withheld = false
        private var dragging: Panel? = null
        private var startProgress = 0f

        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            val open = panel?.takeIf { it.activity === activity }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY; dragging = null; withheld = false
                    candidate = (open == null && e.y <= SCREEN_EDGE_PX && e.pointerCount == 1 && enabled(activity)) ||
                        (open != null && !open.editMode && !open.dialogShown && open.inSheet(e.rawX, e.rawY) && !open.scrollsAt(e.rawX, e.rawY))
                }
                MotionEvent.ACTION_POINTER_DOWN -> if (dragging == null) candidate = false
                MotionEvent.ACTION_MOVE -> {
                    val d = dragging
                    if (d != null) { d.setProgress(startProgress + (e.rawY - downY) / d.sheetHeight()); return true }
                    if (candidate) {
                        val dy = e.rawY - downY; val dx = e.rawX - downX
                        val pulling = open == null && isPull(dx, dy, density, e.pointerCount)
                        val pushing = open != null && dy < -slop * 2 && -dy > Math.abs(dx) * 1.5f
                        if (pulling || pushing) {
                            base.dispatchTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL })
                            val p = open ?: Panel(activity, activity, activity.window.decorView as ViewGroup).also { panel = it; Log.i(TAG, "menu pulled") }
                            dragging = p; startProgress = p.progress; downY = e.rawY
                            return true
                        }
                        if (open == null && headingDown(dx, dy, slop)) { withheld = true; return true }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val d = dragging
                    if (d != null) {
                        dragging = null; candidate = false
                        val keep = if (startProgress < 0.5f) d.progress > 0.33f else d.progress > 0.67f
                        if (keep) d.animateTo(1f) {} else close(now = false)
                        return true
                    }
                    candidate = false
                    if (withheld) {
                        withheld = false
                        return base.dispatchTouchEvent(MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL })
                    }
                }
            }
            return base.dispatchTouchEvent(e)
        }
    }

    /** The menu: a shade, the panel of tiles, and modal boxes. Hosted in an Activity window or [GlobalStrip]. */
    internal class Panel(
        val ctx: Context,
        val activity: Activity?,
        private val decor: ViewGroup,
        private val boxOnly: Boolean = false,
        private val onRemoved: () -> Unit = {},
    ) : GlobalTopStripOverlay.PanelHandle {
        private val kit = Kit(ctx)
        private val prefs = Prefs(ctx)
        private val panelBg = ColorUtils.compositeColors(
            Themes.color(ctx, R.color.panel), Themes.color(ctx, R.color.bg_top) or 0xFF000000.toInt(),
        ) or 0xFF000000.toInt()
        private fun c(r: Int): Int = when (r) {
            R.color.panel -> panelBg
            R.color.button_idle -> ColorUtils.compositeColors(Themes.color(ctx, R.color.button_idle), panelBg)
            else -> Themes.color(ctx, r)
        }
        private val light = Themes.isLight(ctx)
        private val accent = Themes.color(ctx, R.color.accent_action)
        private val accentText = Soft.onLit(ctx, if (light) accent else Themes.select(ctx))
        private val accentBorder = Themes.attr(ctx, R.attr.mgActionBorder, accent)
        private val accentTint = if (light) ColorUtils.blendARGB(panelBg, accent, 0.13f)
            else Themes.attr(ctx, R.attr.mgActionDeeper, ColorUtils.blendARGB(panelBg, accent, 0.3f))
        private val root = FrameLayout(ctx)
        private val shade = View(ctx).apply { setBackgroundColor(0x73000000); alpha = 0f }
        private val sheet = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; isClickable = true }
        private val grid = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        private val scroll = object : ScrollView(ctx) {
            private var from = 0f
            private fun past(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) from = e.rawY
                return !editing && e.actionMasked == MotionEvent.ACTION_MOVE && e.rawY < from && !canScrollVertically(1)
            }
            override fun onInterceptTouchEvent(e: MotionEvent) = !past(e) && super.onInterceptTouchEvent(e)
            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: MotionEvent) = (canScrollVertically(1) || canScrollVertically(-1)) && (past(e) || super.onTouchEvent(e))
        }.apply { isScrollbarFadingEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(grid, FrameLayout.LayoutParams(-1, -2)) }
        private val headTitle = TextView(ctx)
        private val headRight = TextView(ctx)
        private lateinit var headRow: View
        private var box: View? = null
        override val dialogShown get() = box != null
        override var progress = 0f; private set
        private var editing = false
        override val editMode get() = editing
        private val tileViews = HashMap<Tile, ShortcutTileView>()
        private var zorstListening = false
        private var zorstControls: ZorstControls? = null
        private var zorstState: TextView? = null
        private var zorstIcon: ImageView? = null
        private var aidsRefresh: (() -> Unit)? = null
        private var onNow: ((ShortcutTiles.Shown) -> Unit)? = null

        private val modalHost = ShortcutsModalDialogs.Host(
            ctx = ctx, main = main, c = ::c, accent = accent, accentText = accentText,
            accentBorder = accentBorder, accentTint = accentTint,
            showBox = ::showBox, closeBox = ::closeBox, closeMenu = { close(now = false) },
            onLimitChosen = ::limitChosen, onRadioConfirmed = ::actNow,
            onAidsChanged = ::aidsChanged, setAidsRefresh = { aidsRefresh = it },
            onZorstOpened = { controls, state, icon ->
                zorstControls = controls; zorstState = state; zorstIcon = icon
                syncZorst(); zorstChanged()
            },
        )

        init {
            val vertical = Dock.vertical(ctx); val right = Dock.rightSide(ctx)
            val side = kit.dp(Dock.keyboardMarginDp(ctx))
            sheet.background = GradientDrawable().apply {
                setColor(c(R.color.panel)); edge(ctx, 1, c(R.color.panel_border))
                cornerRadii = kit.dp(if (Soft.on(ctx)) Soft.PANEL else 28).toFloat().let { r -> floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r) }
            }
            sheet.elevation = kit.dp(10).toFloat()
            sheet.setPadding(kit.dp(28), kit.dp(22), kit.dp(28), kit.dp(30))
            val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            headTitle.apply { setTextColor(c(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); titleSpacing = 0.06f; isAllCaps = !Soft.on(ctx) }
            headRight.apply {
                setTextColor(c(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f); gravity = Gravity.CENTER
                setPadding(kit.dp(26), 0, kit.dp(26), 0)
                background = GradientDrawable().apply { setColor(c(R.color.button_idle)); corners(ctx, kit.dp(16).toFloat()) }
                setOnClickListener { edit(false) }
            }
            head.addView(headTitle, LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(headRight, LinearLayout.LayoutParams(-2, kit.dp(52)))
            sheet.addView(head, LinearLayout.LayoutParams(-1, kit.dp(52)).apply { bottomMargin = kit.dp(10); leftMargin = kit.dp(6) })
            headRow = head
            sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2, 1f))
            val handle = View(ctx).apply { background = GradientDrawable().apply { setColor(c(R.color.text_disabled)); cornerRadius = kit.dp(4).toFloat() } }
            sheet.addView(handle, LinearLayout.LayoutParams(kit.dp(90), kit.dp(7)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = kit.dp(4) })
            sheet.setOnLongClickListener { edit(true); true }
            shade.setOnClickListener { if (box != null) closeBox() else close(now = false) }
            root.addView(shade, FrameLayout.LayoutParams(-1, -1))
            root.addView(sheet, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
                leftMargin = if (vertical && !right) side else kit.dp(16)
                rightMargin = if (vertical && right) side else kit.dp(16)
            })
            decor.addView(root, ViewGroup.LayoutParams(-1, -1))
            render()
            setProgress(0f)
            if (boxOnly) { sheet.visibility = View.GONE; shade.alpha = 1f }
            root.post { refresh() }
        }

        override fun sheetHeight(): Float {
            if (sheet.height > 0) return sheet.height.toFloat()
            val w = decor.width - (sheet.layoutParams as ViewGroup.MarginLayoutParams).let { it.leftMargin + it.rightMargin }
            sheet.measure(View.MeasureSpec.makeMeasureSpec(maxOf(w, 1), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            return maxOf(sheet.measuredHeight, 1).toFloat()
        }

        override fun inSheet(x: Float, y: Float): Boolean {
            val at = IntArray(2).also { sheet.getLocationOnScreen(it) }
            return x >= at[0] && x <= at[0] + sheet.width && y >= at[1] && y <= at[1] + sheet.height
        }

        override fun scrollsAt(x: Float, y: Float): Boolean {
            val at = IntArray(2).also { scroll.getLocationOnScreen(it) }
            return scroll.canScrollVertically(1) && y >= at[1] && y <= at[1] + scroll.height && x >= at[0] && x <= at[0] + scroll.width
        }

        override fun setProgress(p: Float) {
            progress = p.coerceIn(0f, 1f)
            sheet.translationY = -sheetHeight() * (1f - progress)
            shade.alpha = progress
        }

        /** Frame by frame (no animator: the animation scale can be 0 on the car). */
        override fun animateTo(target: Float, done: () -> Unit) {
            val from = progress; val t0 = SystemClock.uptimeMillis(); val ms = 180f
            root.post(object : Runnable {
                override fun run() {
                    val k = ((SystemClock.uptimeMillis() - t0) / ms).coerceIn(0f, 1f)
                    setProgress(from + (target - from) * (1 - (1 - k) * (1 - k)))
                    if (k < 1f) root.postOnAnimation(this) else done()
                }
            })
        }

        fun remove() {
            main.removeCallbacks(tick)
            if (zorstListening) { zorstListening = false; Zorst.unlisten(this) }
            try { decor.removeView(root) } catch (_: Exception) {}
            onRemoved()
        }

        private fun shownTiles(): List<Tile> {
            val chosen = ShortcutTiles.chosen(prefs)
            val all = if (editing) chosen + Tile.values().filter { it !in chosen } else chosen
            return all.filter { lastShown[it]?.available != false }
        }

        private fun render() {
            headTitle.text = ctx.getString(if (editing) R.string.sc_edit_title else R.string.sc_title)
            headRight.text = ctx.getString(R.string.sc_done)
            headRight.visibility = if (editing) View.VISIBLE else View.GONE
            headRow.visibility = if (editing) View.VISIBLE else View.GONE
            grid.removeAllViews(); tileViews.clear()
            val chosen = ShortcutTiles.chosen(prefs)
            val entries = shownTiles().map { tile ->
                newTile(tile).also { tv ->
                    tileViews[tile] = tv; tv.show(lastShown[tile])
                    if (editing) tv.alpha = if (tile in chosen) 1f else 0.35f
                }
            }.toMutableList()
            if (editing) entries.add(0, newTile(null).apply { alpha = if (prefs.shortcutsBrightness) 1f else 0.35f })
            entries.chunked(COLS).forEach { rowTiles ->
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                for (i in 0 until COLS) {
                    val v = rowTiles.getOrNull(i) ?: View(ctx)
                    row.addView(v, LinearLayout.LayoutParams(0, kit.dp(138), 1f).apply { if (i > 0) leftMargin = kit.dp(16) })
                }
                grid.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = kit.dp(16) })
            }
            if (prefs.shortcutsBrightness && !editing) {
                grid.addView(
                    ShortcutsBrightnessBar(ctx, main, TAG, ::c, accent, accentText, accentBorder, accentTint) { edit(true) },
                    LinearLayout.LayoutParams(-1, kit.dp(84)).apply { bottomMargin = kit.dp(16) },
                )
            }
            if (editing) grid.addView(TextView(ctx).apply {
                text = ctx.getString(R.string.sc_edit_hint); setTextColor(c(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            })
            if (progress > 0f) root.post { setProgress(progress) }
            syncZorst()
        }

        private fun edit(on: Boolean) {
            if (editing == on) return
            editing = on; Log.i(TAG, "edit mode $on"); render(); scroll.scrollTo(0, 0)
        }

        private fun touched(tile: Tile) {
            if (editing) {
                ShortcutTiles.choose(prefs, ShortcutTiles.toggled(ShortcutTiles.chosen(prefs), tile)); render(); return
            }
            when (tile) {
                Tile.POWER -> requestPowerOff()
                Tile.AIDS -> ShortcutsModalDialogs.aidsBox(modalHost)
                Tile.CHARGE_LIMIT -> if (lastShown[tile]?.available == true) ShortcutsModalDialogs.limitBox(modalHost, lastShown[Tile.CHARGE_LIMIT]?.level)
                Tile.WIFI, Tile.BLUETOOTH -> {
                    val kind = ShortcutTiles.radio(tile)!!
                    val cuts = if (lastShown[tile]?.inverted == true) Radios.cuts(ctx, kind) else emptyList()
                    if (cuts.isEmpty()) actNow(tile) else ShortcutsModalDialogs.radioBox(modalHost, tile, cuts)
                }
                else -> actNow(tile)
            }
        }

        @VisibleForTesting internal fun touchForTest(tile: Tile, shown: ShortcutTiles.Shown) { lastShown[tile] = shown; touched(tile) }

        fun openBox(tile: Tile, cuts: List<String>, onNow: (ShortcutTiles.Shown) -> Unit) {
            this.onNow = onNow
            when (tile) {
                Tile.AIDS -> ShortcutsModalDialogs.aidsBox(modalHost)
                Tile.CHARGE_LIMIT -> ShortcutsModalDialogs.limitBox(modalHost, lastShown[Tile.CHARGE_LIMIT]?.level)
                else -> ShortcutsModalDialogs.radioBox(modalHost, tile, cuts)
            }
        }

        private fun limitChosen(percent: Int) {
            val now = ShortcutTiles.setLimit(ctx, percent)
            lastShown[Tile.CHARGE_LIMIT] = now; tileViews[Tile.CHARGE_LIMIT]?.show(now); onNow?.invoke(now)
        }

        private fun actNow(tile: Tile) {
            ShortcutTiles.act(ctx, tile, lastShown[tile])?.let { now -> lastShown[tile] = now; tileViews[tile]?.show(now); onNow?.invoke(now) }
            if (tile == Tile.SCREEN) close(now = false)
            else { main.postDelayed({ refresh() }, 700); main.postDelayed({ refresh() }, 1_800) }
        }

        private fun longPressed(tile: Tile) {
            if (tile == Tile.ZORST) { ShortcutsModalDialogs.zorstBox(modalHost); return }
            if (tile == Tile.RADAR) {
                close(now = false)
                if (activity != null) RadarPage.show(activity)
                else ctx.startActivity(Intent(ctx, SettingsActivity::class.java)
                    .putExtra(SettingsActivity.EXTRA_OPEN, SettingsActivity.OPEN_RADAR)
                    .putExtra(SettingsActivity.EXTRA_FINISH_ONLY, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                return
            }
            ShortcutTiles.settingsAction(tile)?.let { action ->
                val opened = try { ctx.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }
                    catch (e: Exception) { Log.w(TAG, "settings page: ${e.message}"); false }
                        || Apps.open(ctx, Apps.stock(ctx, Apps.SETTINGS, Apps.SETTINGS_HMI), ctx.getString(R.string.dock_settings))
                if (opened) close(now = false)
                return
            }
            edit(true)
        }

        private fun syncZorst() {
            val wanted = (Tile.ZORST in ShortcutTiles.chosen(prefs) || zorstControls != null) && Zorst.offered(ctx)
            if (wanted && !zorstListening) { zorstListening = true; Zorst.listen(ctx, this) { zorstChanged() } }
            else if (!wanted && zorstListening) { zorstListening = false; Zorst.unlisten(this) }
        }

        private fun zorstChanged() {
            if (panel !== this) return
            val now = ShortcutTiles.zorst(ctx)
            if (now.available) { lastShown[Tile.ZORST] = now; tileViews[Tile.ZORST]?.show(now) }
            zorstControls?.show()
            zorstState?.text = now.state
            zorstIcon?.let { it.setImageResource(ShortcutTiles.icon(Tile.ZORST, now)); it.setColorFilter(if (ShortcutTiles.lit(Tile.ZORST, now)) accent else c(R.color.text_value)) }
        }

        private fun requestPowerOff() = powerOff(ctx) { sent ->
            if (panel === this) { if (sent) close(now = false) else Toasts.show(ctx, R.string.power_off_driving) }
        }

        private fun newTile(tile: Tile?) = ShortcutTileView(
            ctx = ctx, prefs = prefs, tile = tile, c = ::c,
            accentText = accentText, accentBorder = accentBorder, accentTint = accentTint,
            isEditing = { editing }, onTouchTile = ::touched, onLongPressTile = ::longPressed,
            onToggleBrightness = { prefs.shortcutsBrightness = !prefs.shortcutsBrightness; render() },
            onReordered = { render() },
        )

        private val tick = Runnable { refresh() }

        fun refresh() {
            main.removeCallbacks(tick)
            if (panel !== this) return
            val tiles = (ShortcutTiles.chosen(prefs) + Tile.values()).distinct()
            Thread {
                val readCar = tiles.associateWith { t ->
                    try { ShortcutTiles.read(ctx, t) }
                    catch (e: Exception) { Log.w(TAG, "${t.id}: ${e.message}"); ShortcutTiles.Shown("", false, false) }
                }
                main.post {
                    val read = readCar.mapValues { (t, s) -> ShortcutTiles.shown(t, s) }
                    if (panel !== this) return@post
                    val availabilityChanged = read.any { (t, s) -> lastShown[t]?.available != s.available }
                    lastShown.putAll(read)
                    if (availabilityChanged) render() else tileViews.forEach { (t, v) -> v.show(read[t]) }
                    aidsRefresh?.invoke()
                    main.postDelayed(tick, REFRESH_MS)
                }
            }.start()
        }

        private fun aidsChanged(a: ShortcutTiles.Aids) {
            val now = ShortcutTiles.aidsShown(ctx, a)
            lastShown[Tile.AIDS] = now; tileViews[Tile.AIDS]?.show(now); onNow?.invoke(now)
        }

        private fun showBox(content: LinearLayout, width: Int) {
            closeBox()
            content.background = GradientDrawable().apply { setColor(c(R.color.panel)); edge(ctx, 1, c(R.color.panel_border)); corners(ctx, kit.dp(28).toFloat(), Soft.PANEL) }
            content.elevation = kit.dp(14).toFloat()
            content.isClickable = true
            content.setPadding(kit.dp(36), kit.dp(30), kit.dp(36), kit.dp(28))
            root.addView(content, FrameLayout.LayoutParams(kit.dp(width), -2, Gravity.CENTER))
            box = content
        }

        private fun closeBox() {
            val open = box
            open?.let { root.removeView(it) }; box = null; aidsRefresh = null
            if (zorstControls != null) { zorstControls = null; zorstState = null; zorstIcon = null; syncZorst() }
            if (boxOnly && open != null) close(now = true)
        }
    }

    /** Thin forwarding facade preserving [ShortcutsPanel.GlobalStrip]'s API for callers and tests. */
    object GlobalStrip {
        const val ACTION_PULL = GlobalTopStripOverlay.ACTION_PULL
        const val ACTION_LINK_IMMERSIVE = GlobalTopStripOverlay.ACTION_LINK_IMMERSIVE
        const val EXTRA_IMMERSIVE = GlobalTopStripOverlay.EXTRA_IMMERSIVE

        var linkImmersive: Boolean?
            get() = GlobalTopStripOverlay.linkImmersive
            set(value) { GlobalTopStripOverlay.linkImmersive = value }

        private val host = object : GlobalTopStripOverlay.Host {
            override val main: Handler get() = ShortcutsPanel.main
            override val tag: String get() = TAG
            override val edgePx: Int get() = EDGE_PX
            override fun currentPanel(): GlobalTopStripOverlay.PanelHandle? = panel
            override fun setCurrentPanel(p: GlobalTopStripOverlay.PanelHandle?) { panel = p as? Panel }
            override fun createPanel(themed: Context, decor: ViewGroup, onRemoved: () -> Unit): GlobalTopStripOverlay.PanelHandle =
                Panel(themed, null, decor, onRemoved = onRemoved)
            override fun close(now: Boolean) = ShortcutsPanel.close(now)
        }

        fun wanted(context: Context): Boolean = GlobalTopStripOverlay.wanted(context)
        fun update(context: Context) = GlobalTopStripOverlay.update(context, host)
        internal fun stripHeight(underBar: Boolean, barPx: Int): Int = GlobalTopStripOverlay.stripHeight(underBar, barPx, EDGE_PX)
        internal fun barHeight(c: Context): Int = GlobalTopStripOverlay.barHeight(c)
        internal fun linkTakesTop(immersive: Boolean?, gen: Firmware.Gen): Boolean = GlobalTopStripOverlay.linkTakesTop(immersive, gen)
    }
}

/** An icon drawn in the text, centred on the line, followed by [gap]: it stays with the word when the text is centred. */
internal class CenteredIconSpan(private val d: android.graphics.drawable.Drawable, private val gap: Int) : android.text.style.ReplacementSpan() {
    override fun getSize(paint: android.graphics.Paint, text: CharSequence?, start: Int, end: Int, fm: android.graphics.Paint.FontMetricsInt?): Int =
        d.bounds.width() + gap

    override fun draw(canvas: android.graphics.Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: android.graphics.Paint) {
        val fm = paint.fontMetricsInt
        val mid = y + (fm.ascent + fm.descent) / 2f
        canvas.save(); canvas.translate(x, mid - d.bounds.height() / 2f); d.draw(canvas); canvas.restore()
    }
}
