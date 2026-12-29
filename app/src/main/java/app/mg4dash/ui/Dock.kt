package app.mg4dash.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import app.mg4dash.R
import app.mg4dash.apps.AppsActivity
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Apps
import app.mg4dash.system.Prefs
import java.text.SimpleDateFormat
import java.util.Date

/**
 * Bottom dock common to all screens: clock + Home, Vehicle, Energy, Climate, Phone,
 * Android Auto, Settings. Move from one page to another without going back through home.
 * Same rule on the vertical bar (#38): a tap opens the MG4Dash page, a long press the car's own screen
 * ([stockScreens]); Home: long press = list of apps; Android Auto: long press = choose its app. No double tap.
 */
object Dock {
    enum class Page { HOME, VEHICLE, CLIMATE, ENERGY, PHONE, RADIO, SETTINGS, APPS }

    private data class Item(val icon: Int, val label: Int, val page: Page?, val accent: Boolean = false)

    private class DockCell(val view: android.view.View, val icon: ImageView, val label: TextView?, val isCustomIcon: Boolean)
    private class DockState(var selected: Page, val cells: Map<Page, DockCell>)

    private val dockStates = java.util.WeakHashMap<Activity, DockState>()

    internal val INLINE_PAGES: Set<Page> = setOf(Page.VEHICLE, Page.ENERGY, Page.CLIMATE, Page.PHONE, Page.RADIO)

    /** Updates the selected dock item in place without rebuilding the bar. */
    fun select(activity: Activity, page: Page) {
        val state = dockStates[activity] ?: return
        if (state.selected == page) return
        state.selected = page
        fun color(r: Int) = app.mg4dash.ui.Themes.color(activity, r)
        state.cells.forEach { (p, cell) ->
            val sel = p == page
            if (cell.view.isSelected != sel) cell.view.isSelected = sel
            if (!cell.isCustomIcon && !(p == Page.VEHICLE && lastEsc == false)) {
                cell.icon.putTint(color(if (sel) R.color.bar_icon else R.color.bar_idle))
            }
            cell.label?.putColor(color(if (sel) R.color.text_value else R.color.text_sub))
        }
    }

    private val TOP_PAGES: Set<Class<out Activity>> = setOf(
        VehicleActivity::class.java,
        EnergyActivity::class.java,
        ClimateActivity::class.java,
        app.mg4dash.pages.PhoneActivity::class.java,
        SettingsActivity::class.java,
    )
    internal fun isTopPage(activity: Activity): Boolean = activity.javaClass in TOP_PAGES

    private val ITEMS = listOf(
        Item(R.drawable.ic_home, R.string.dock_home, Page.HOME),
        Item(R.drawable.ic_car, R.string.dock_vehicle, Page.VEHICLE),
        Item(R.drawable.ic_bolt, R.string.dock_energy, Page.ENERGY),
        Item(R.drawable.ic_fan, R.string.dock_climate, Page.CLIMATE),
        Item(R.drawable.ic_phone, R.string.dock_phone, Page.PHONE),
        Item(R.drawable.ic_projection, R.string.dock_aa, null, accent = true),
        Item(R.drawable.ic_settings, R.string.dock_settings, Page.SETTINGS),
    )

    fun build(activity: Activity, dock: LinearLayout, current: Page) {
        val kit = Kit(activity)
        fun color(r: Int) = app.mg4dash.ui.Themes.color(activity, r)
        dock.removeAllViews()
        // The dock sets its own appearance: identical on home and on all pages.
        dock.orientation = LinearLayout.HORIZONTAL
        dock.setBackgroundResource(R.drawable.bg_bar)
        if (Soft.on(activity)) dock.setTag(R.id.card_radius, 48f)
        dock.setPadding(kit.dp(8), kit.dp(6), kit.dp(8), kit.dp(6))
        dock.elevation = kit.dp(6).toFloat()

        val clockCell = kit.column().apply { gravity = Gravity.CENTER; setPadding(kit.dp(12), 0, kit.dp(20), 0) }
        // Left slot: clock or Wi-Fi shortcut, chosen by long press
        val wifi = app.mg4dash.system.Prefs(activity).dockSlot == 1
        clockCell.setOnLongClickListener {
            Windows.pick(activity, activity.getString(R.string.dock_slot_pick),
                listOf(activity.getString(R.string.dock_slot_clock), activity.getString(R.string.dock_slot_wifi)), selected = app.mg4dash.system.Prefs(activity).dockSlot) { w ->
                app.mg4dash.system.Prefs(activity).dockSlot = w
                build(activity, dock, (activity as? MainActivity)?.currentPage ?: current)
            }
            true
        }
        if (wifi) {
            clockCell.setBackgroundResource(R.drawable.bg_dock_item)
            clockCell.setOnClickListener { openWifi(activity) }
            clockCell.addView(android.widget.ImageView(activity).apply {
                setImageResource(R.drawable.ic_wifi); setColorFilter(color(R.color.accent_action))
            }, LinearLayout.LayoutParams(kit.dp(30), kit.dp(30)))
            clockCell.minimumWidth = kit.dp(96)
            clockCell.addView(TextView(activity).apply {
                setText(R.string.dock_slot_wifi_short); setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); maxLines = 1
            })
            dock.addView(clockCell, LinearLayout.LayoutParams(-2, -1))
        }
        val clock = TextView(activity).apply {
            setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            typeface = app.mg4dash.ui.Fonts.medium; includeFontPadding = false
        }
        val date = TextView(activity).apply { setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f) }
        if (!wifi) { clockCell.addView(clock); clockCell.addView(date); dock.addView(clockCell, LinearLayout.LayoutParams(-2, -1)) }
        fun paintClock() {
            val now = Date()
            clock.text = app.mg4dash.system.Clock.hm(activity, now)
            val locale = activity.resources.configuration.locales[0]
            date.text = SimpleDateFormat("EEE d MMM", locale).format(now).trimEnd('.')
        }
        paintClock()
        if (activity is LifecycleOwner) {
            var job: Job? = null
            fun startClock() {
                if (job?.isActive == true) return
                job = activity.lifecycleScope.launch {
                    activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        while (isActive) {
                            paintClock()
                            delay(60_000L - System.currentTimeMillis() % 60_000L)
                        }
                    }
                }
            }
            if (clock.isAttachedToWindow) startClock()
            clock.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: android.view.View) { startClock() }
                override fun onViewDetachedFromWindow(v: android.view.View) { job?.cancel(); job = null }
            })
        } else {
            val tick = object : Runnable {
                override fun run() {
                    paintClock()
                    clock.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L)
                }
            }
            if (clock.isAttachedToWindow) { clock.removeCallbacks(tick); tick.run() }
            clock.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: android.view.View) { clock.removeCallbacks(tick); tick.run() }
                override fun onViewDetachedFromWindow(v: android.view.View) { clock.removeCallbacks(tick) }
            })
        }

        val cells = LinkedHashMap<Page, DockCell>()
        ITEMS.forEachIndexed { index, item ->
            val selected = item.page == current
            val cell = kit.row().apply {
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.bg_dock_item)
                isClickable = true; isFocusable = true
                isSelected = selected
                setOnClickListener { open(activity, item, current) }
            }
            // Android Auto button: replaceable by another app (long press)
            val custom = if (item.label == R.string.dock_aa) customAa(activity) else null
            val iconView = ImageView(activity)
            // Android Auto and CarPlay: a single neutral pictogram, as on the vertical bar and in MG4Radio; another app keeps its icon (grey)
            val projection = item.label == R.string.dock_aa && (custom == null || custom.packageName == Apps.CARPLAY.packageName ||
                custom.packageName.startsWith("com.allgo.app.androidauto"))
            val appIcon = if (projection) null else custom?.let { Shortcuts.appIcon(activity, it) }
            cell.addView(iconView.apply {
                if (appIcon != null) {
                    setImageDrawable(appIcon.mutate().apply {
                        colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
                    })
                } else {
                    setImageResource(if (projection) R.drawable.ic_projection else item.icon)
                    setColorFilter(color(if (selected) R.color.bar_icon else R.color.bar_idle))   // only the open tab in blue (27/11)
                }
                if (item.label == R.string.dock_aa) markOff(activity, this)
            }, LinearLayout.LayoutParams(kit.dp(30), kit.dp(30)))
            val labelView = TextView(activity).apply {
                if (custom == Apps.CARPLAY) setText(R.string.dock_cp)
                else if (custom != null) text = Shortcuts.appLabel(activity, custom) else setText(item.label)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(color(if (selected) R.color.text_value else R.color.text_sub))
                setPadding(kit.dp(12), 0, 0, 0)
            }
            cell.addView(labelView)
            item.page?.let { p -> cells[p] = DockCell(cell, iconView, labelView, isCustomIcon = appIcon != null) }
            if (item.label == R.string.dock_vehicle) watchEsc(activity, cell, iconView, selected)
            val longPress = Prefs(activity).dockLongPress
            when (item.label) {
                R.string.dock_home -> bindNavButton(activity, cell, item, current, longPress) {
                    if (current != Page.APPS) activity.startActivity(Intent(activity, AppsActivity::class.java)); true
                }
                R.string.dock_aa -> bindNavButton(activity, cell, item, current, longPress) {
                    pickAaTarget(activity) { build(activity, dock, (activity as? MainActivity)?.currentPage ?: current) }; true
                }
                else -> pageGestures(activity, cell, item, current, longPress)
            }
            dock.addView(cell, LinearLayout.LayoutParams(0, -1, 1f).apply { if (index >= 0) leftMargin = kit.dp(6) })
        }
        dockStates[activity] = DockState(current, cells)
    }

    /** MG's fog light button falls on MG4Dash's bar (no room to keep on the cards): the vertical bar on the left only (#108). */
    internal fun fogOnBar(vertical: Boolean, rightSide: Boolean) = vertical && !rightSide

    /** The fog light button's corner is kept free (the button is there: shortcuts menu off, or an overlay that does not fit, #113). */
    fun fogShown(context: android.content.Context): Boolean =
        keepFogRoom(app.mg4dash.system.FogOverlay.hasButton(context), app.mg4dash.system.FogOverlay.hides(context))

    /** Room kept for MG's fog light button: only when this SystemUI has one (#118) and it is not hidden by the overlay. */
    internal fun keepFogRoom(hasButton: Boolean, hidden: Boolean) = hasButton && !hidden

    /**
     * Vertical bar chosen in the settings (all screens); always in Grand affichage, where a bottom bar ate a quarter of
     * each place (study v4, A), and with the Simple home, whose three columns take the whole height (18/12).
     */
    fun vertical(context: android.content.Context): Boolean = (context as? PageActivity)?.simple == true || Prefs(context).let { it.verticalDock || it.homeStyle == 1 } || BigDisplay.on(context)

    /**
     * Right-hand drive: vertical bar on the right, at full height (the fog light button
     * stays on the left, handled by the car). Enabled when the reading of CAL_DRIVE_HDL_TYPE has been
     * confirmed on a right-hand drive car; "force_rhd" is used for screenshots.
     */
    private const val RHD_ENABLED = true
    fun rightSide(context: android.content.Context): Boolean {
        val sp = Prefs(context).raw
        if (sp.getBoolean("force_rhd", false)) return true
        when (Prefs(context).barSide) { 1 -> return false; 2 -> return true }   // side forced in the settings (#75)
        if (!RHD_ENABLED) return false
        // In cold start on the main thread, return cached side immediately (avoids up to 300 ms CarService stall)
        // and refresh asynchronously in the background.
        if (!app.mg4dash.BuildConfig.MOCK && android.os.Looper.myLooper() == android.os.Looper.getMainLooper() && sp.contains("rhd_cached")) {
            val cached = sp.getBoolean("rhd_cached", false)
            if (rhdRefreshRunning.compareAndSet(false, true)) {
                rhdExecutor.execute {
                    try {
                        val rhd = app.mg4dash.car.CarProps.rightHandDrive()
                        if (rhd != null && rhd != cached) sp.edit().putBoolean("rhd_cached", rhd).apply()
                    } finally {
                        rhdRefreshRunning.set(false)
                    }
                }
            }
            return cached
        }
        val rhd = app.mg4dash.car.CarProps.rightHandDrive()
        if (rhd != null) { if (sp.getBoolean("rhd_cached", false) != rhd || !sp.contains("rhd_cached")) sp.edit().putBoolean("rhd_cached", rhd).apply(); return rhd }
        return sp.getBoolean("rhd_cached", false)
    }

    private val rhdRefreshRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private val rhdExecutor by lazy { java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "dock-rhd").apply { isDaemon = true } } }

    /**
     * Places a screen's dock: at the bottom (horizontal dock) or, if the option is chosen, as a vertical
     * bar on the left. [root] is the screen's column, [dock] its last child.
     * When vertical, all other children move to a column to the right of the bar, [gapDp] away.
     */
    fun mount(activity: Activity, root: LinearLayout, dock: LinearLayout, current: Page, gapDp: Int = 12) {
        if (!vertical(activity)) { build(activity, dock, current); return }
        val sized = sized(activity); val kit = Kit(sized)
        val children = (0 until root.childCount).map { root.getChildAt(it) }.filter { it !== dock }
        root.removeAllViews()
        root.orientation = LinearLayout.HORIZONTAL
        root.clipToPadding = false   // the bar overlaps the screen margin a little (#38)
        // The dock's id: the gesture tour points at the bar in use (the bottom dock leaves the screen)
        val bar = LinearLayout(activity).apply { id = R.id.dock }
        val right = rightSide(activity)
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        children.forEach { content.addView(it) }   // each child keeps its parameters (weight, margins)
        // 72 dp, overlapping the screen margin by 4 dp: centred under MG's fog light
        // button (x 20 → 76 dp, y ≈ 14 → 70 dp), with 8 dp on the left, right and above (#38)
        val barDp = barDp(sized)   // "wide bar" setting (#67)
        // Fog light button hidden (shortcuts menu): the bar's top lines up with the cards' top, as on the right
        if (!right) root.addView(bar, LinearLayout.LayoutParams(kit.dp(barDp), LinearLayout.LayoutParams.MATCH_PARENT).apply { leftMargin = -kit.dp(4); topMargin = if (fogShown(activity)) -kit.dp(BigDisplay.unscaled(sized, 6)) else 0 })
        root.addView(content, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
            if (right) rightMargin = kit.dp(gapDp) else leftMargin = kit.dp(gapDp)
        })
        if (right) root.addView(bar, LinearLayout.LayoutParams(kit.dp(barDp), LinearLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = -kit.dp(4) })
        buildVertical(activity, bar, current)
        // During a call, the car's call bar against the right edge: the bar leaves a gap where it is (#161)
        CallBarRoom.watch(bar)
    }

    /**
     * Vertical bar on the left (option; issue #6): icons only, under MG's fog light
     * button which overlays the top left and so seems to be part of it.
     * Order: Settings, Android Auto / CarPlay (grey), Phone, Energy, Vehicle, Home.
     * Settings: touch = launcher settings, long press = car settings.
     */
    private const val BAR_DP = 72
    /** The wide bar's, the only one of the Simple pages. */
    internal const val WIDE_BAR_DP = BAR_DP * BigDisplay.DPI / 160 + 1

    /** [v]'s background, in each of its states, with corners of [r] px. */
    private fun round(v: android.view.View, r: Float) {
        when (val b = v.background?.mutate()) {
            is android.graphics.drawable.GradientDrawable -> b.cornerRadius = r
            is android.graphics.drawable.DrawableContainer -> (b.constantState as? android.graphics.drawable.DrawableContainer.DrawableContainerState)
                ?.children?.forEach { (it as? android.graphics.drawable.GradientDrawable)?.cornerRadius = r }
        }
    }

    /**
     * The height the bottom dock takes from a page. The Vehicle and Energy cars are sized as with it whatever the bar
     * (#141, the owner 27/11: the smaller car looks better and leaves room around it), centred in what is left otherwise.
     */
    /** A little smaller again than what fits (27/11). */
    const val CAR_SCALE = .88f

    fun bottomRoomPx(context: android.content.Context): Int = if (vertical(context)) (96 * context.resources.displayMetrics.density).toInt() else 0

    /**
     * The "wide bar" setting (#67) gives exactly Grand affichage's bar, for who keeps the standard home and only wants
     * bigger menu buttons (28/11). In Grand affichage it adds nothing: the bar is already enlarged there.
     */
    fun barDp(context: android.content.Context): Int = Math.round(BAR_DP * wideFactor(context))

    /** How much the wide bar enlarges the bar and its icons: Grand affichage's own factor, 1 when that mode is on. */
    internal fun wideFactor(context: android.content.Context): Float =
        if (!wide(context) || BigDisplay.factor(context) > 1f) 1f else BigDisplay.DPI / 160f

    /** The wide bar: its setting, or the Simple home (on every page, so that the bar does not change size). */
    internal fun wide(context: android.content.Context): Boolean = (context as? PageActivity)?.simple == true || Prefs(context).let { it.wideBar || it.homeStyle == 1 }

    /**
     * The context the vertical bar is sized with: in Grand affichage, the enlarged one even on a screen kept at its normal
     * size (Settings, 20/11), so that the bar is the same as on home and does not jump when Settings opens.
     */
    internal fun sized(activity: Activity): android.content.Context =
        if (BigDisplay.on(activity) && BigDisplay.factor(activity) <= 1f) BigDisplay.wrap(activity, big = true) else activity

    /** Left free for the bar by a full width overlay: the bar and its margins, or the screen margin with the dock. */
    fun keyboardMarginDp(context: android.content.Context): Int =
        if (vertical(context)) barDp(context) + 24 else 16

    /**
     * Discreet Wi-Fi indicator next to the Vehicle icon (#67): shown when the head unit is linked to an
     * access point (phone hotspot…), reread every 5 s while the bar is shown.
     */
    private fun wifiBadge(activity: Activity, cell: android.widget.FrameLayout, iconDp: Int) {
        val d = activity.resources.displayMetrics.density
        val badge = ImageView(activity).apply {
            setImageResource(R.drawable.ic_wifi); setColorFilter(Themes.color(activity, R.color.accent_action)); visibility = android.view.View.GONE
        }
        val s = (iconDp * 0.5f * d).toInt()
        cell.addView(badge, android.widget.FrameLayout.LayoutParams(s, s, android.view.Gravity.CENTER).apply {
            // Offset from the slot's centre: 0.75 × icon overflowed the slot on the right and cropped the Wi-Fi (#38)
            leftMargin = (iconDp * 0.55f * d).toInt(); topMargin = -(iconDp * 0.5f * d).toInt()
        })
        if (!app.mg4dash.BuildConfig.MOCK && activity is LifecycleOwner) {
            var job: Job? = null
            fun startWifi() {
                if (job?.isActive == true) return
                val appCtx = activity.applicationContext
                job = activity.lifecycleScope.launch {
                    activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        while (isActive) {
                            val on = withContext(Dispatchers.IO) {
                                try { app.mg4dash.system.StatusMonitor.read(appCtx).wifiConnected } catch (_: Exception) { false }
                            }
                            if (isActive && badge.isAttachedToWindow) {
                                badge.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
                            }
                            delay(5_000)
                        }
                    }
                }
            }
            if (badge.isAttachedToWindow) startWifi()
            badge.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: android.view.View) { startWifi() }
                override fun onViewDetachedFromWindow(v: android.view.View) { job?.cancel(); job = null }
            })
            return
        }
        val tick = object : Runnable {
            override fun run() {
                if (!badge.isAttachedToWindow) return
                val on = try { app.mg4dash.system.StatusMonitor.read(activity).wifiConnected } catch (_: Exception) { false }
                badge.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
                badge.postDelayed(this, 5_000)
            }
        }
        if (badge.isAttachedToWindow) { badge.removeCallbacks(tick); badge.post(tick) }
        badge.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) { badge.removeCallbacks(tick); badge.post(tick) }
            override fun onViewDetachedFromWindow(v: android.view.View) { badge.removeCallbacks(tick) }
        })
    }

    /**
     * Vertical bar (driver's side, left or right): the same buttons and rules as the bottom dock (#38), a tap for the
     * MG4Dash page, a long press for the car's own screen ([stockScreens]), Home's long press for the apps, Android
     * Auto's for its app; no double tap.
     */
    fun buildVertical(activity: Activity, bar: LinearLayout, current: Page) {
        val sized = sized(activity); val kit = Kit(sized)
        fun color(r: Int) = app.mg4dash.ui.Themes.color(activity, r)
        bar.removeAllViews()
        bar.orientation = LinearLayout.VERTICAL
        bar.setBackgroundResource(R.drawable.bg_bar)
        if (Soft.on(activity)) bar.setTag(R.id.card_radius, 48f)
        // With the Simple home (18/12): the corners of its blocks around the bar, of its tabs and shortcuts on the lit item
        val corner = if (Prefs(activity).homeStyle == 1 || (activity as? PageActivity)?.simple == true) FadeOutline.radius(activity) else null
        if (corner != null) { bar.setTag(R.id.card_radius, FadeOutline.radiusDp(activity)); round(bar, corner) }
        bar.elevation = kit.dp(6).toFloat()
        bar.setPadding(kit.dp(4), kit.dp(4), kit.dp(4), kit.dp(6))
        // Place of the fog light button (overlaid by MG, it cannot be drawn by us);
        // on the right (right-hand drive), it stays on the left: the bar takes the full height
        // (the shortcuts menu hides the button: full height, as on the right)
        if (!rightSide(activity) && fogShown(activity)) bar.addView(android.view.View(activity), LinearLayout.LayoutParams(-1, kit.dp(BigDisplay.unscaled(sized, 68))))   // under MG's fog button: its pixels
        val order = listOfNotNull(
            ITEMS.first { it.label == R.string.dock_settings },
            ITEMS.first { it.label == R.string.dock_aa },
            ITEMS.first { it.label == R.string.dock_phone },
            ITEMS.first { it.label == R.string.dock_climate },
            ITEMS.first { it.label == R.string.dock_energy },
            ITEMS.first { it.label == R.string.dock_vehicle },
            ITEMS.first { it.label == R.string.dock_home },
        )
        val cells = LinkedHashMap<Page, DockCell>()
        order.forEach { item ->
            val selected = item.page == current
            val cell = android.widget.FrameLayout(activity).apply {
                setBackgroundResource(R.drawable.bg_dock_item); if (corner != null) round(this, corner); isSelected = selected
                isClickable = true; isFocusable = true
                contentDescription = activity.getString(item.label)   // an icon alone: its name for TalkBack (and the tests)
            }
            val icon = ImageView(activity)
            val custom = if (item.label == R.string.dock_aa) customAa(activity) else null
            // Android Auto and CarPlay: a single neutral pictogram; another app keeps its icon (grey)
            val projection = item.label == R.string.dock_aa && (custom == null || custom.packageName == Apps.CARPLAY.packageName ||
                custom.packageName.startsWith("com.allgo.app.androidauto"))
            val appIcon = if (projection) null else custom?.let { Shortcuts.appIcon(activity, it) }
            if (projection) {
                icon.setImageResource(R.drawable.ic_projection)
                icon.setColorFilter(color(if (selected) R.color.bar_icon else R.color.bar_idle))
            } else if (appIcon != null) {
                // App icon in greyscale, to match the bar's other icons
                icon.setImageDrawable(appIcon.mutate().apply {
                    colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
                })
            } else {
                icon.setImageResource(item.icon)
                icon.setColorFilter(color(if (selected) R.color.bar_icon else R.color.bar_idle))
            }
            // Vehicle and Home are flatter drawings than the others (and Android Auto taller): resized for
            // an equal visual gap between icons, and recentred (car drawn from y=5 to 21, house from 3 to 20
            // in their 24 frame) so the drawing, not only its frame, is in the centre.
            val size = when { item.label == R.string.dock_vehicle -> 38; item.label == R.string.dock_home -> 37; projection -> 32; else -> 34 }
                .let { Math.round(it * wideFactor(sized)) }
            icon.translationY = when (item.label) {
                R.string.dock_vehicle -> -kit.dp(size) / 24f
                R.string.dock_home -> kit.dp(size) / 48f
                else -> 0f
            }
            if (item.label == R.string.dock_aa) markOff(activity, icon)
            cell.addView(icon, android.widget.FrameLayout.LayoutParams(kit.dp(size), kit.dp(size), android.view.Gravity.CENTER))
            item.page?.let { p -> cells[p] = DockCell(cell, icon, label = null, isCustomIcon = appIcon != null) }
            // Replaced by the connection icons, over the weather or at the top of the Simple home (#86)
            val prefs = app.mg4dash.system.Prefs(activity)
            if (item.label == R.string.dock_vehicle && !prefs.connectionIcons && prefs.homeStyle != 1 && (activity as? PageActivity)?.simple != true) wifiBadge(activity, cell, size)
            if (item.label == R.string.dock_vehicle) watchEsc(activity, cell, icon, selected)
            val longPress = prefs.dockLongPress
            if (!pageGestures(activity, cell, item, current, longPress)) {
                when (item.label) {
                    R.string.dock_home -> bindNavButton(activity, cell, item, current, longPress) {
                        if (current != Page.APPS) activity.startActivity(Intent(activity, AppsActivity::class.java)); true
                    }
                    R.string.dock_aa -> bindNavButton(activity, cell, item, current, longPress) {
                        pickAaTarget(activity) { buildVertical(activity, bar, (activity as? MainActivity)?.currentPage ?: current) }; true
                    }
                    else -> bindNavButton(activity, cell, item, current, longPress)
                }
            }
            bar.addView(cell, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = kit.dp(4) })
        }
        dockStates[activity] = DockState(current, cells)
    }

    @Volatile private var lastEsc: Boolean? = null
    @Volatile private var escNullStreak = 0
    private val escInFlight = AtomicBoolean(false)
    private val escReader = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "dock-esc").apply { isDaemon = true } }

    /** Vehicle icon: red, skidding, while ESC is off. */
    private fun paintVehicle(activity: Activity, icon: ImageView, selected: Boolean, esc: Boolean?) {
        fun color(r: Int) = app.mg4dash.ui.Themes.color(activity, r)
        val escOff = esc == false
        icon.putTint(color(when { escOff -> R.color.accent_danger; selected -> R.color.bar_icon; else -> R.color.bar_idle }))
        val res = if (escOff) R.drawable.ic_car_drift else R.drawable.ic_car
        icon.putImage(res)
        icon.tag = res
    }

    /** ESC state reread regularly: it can also change from the MG menu. */
    private fun watchEsc(activity: Activity, cell: android.view.View, icon: ImageView, selected: Boolean) {
        fun isSelectedNow() = dockStates[activity]?.let { it.selected == Page.VEHICLE } ?: selected
        if (app.mg4dash.BuildConfig.MOCK) {
            val esc = app.mg4dash.car.CarBridge.escActive()
            lastEsc = esc
            paintVehicle(activity, icon, isSelectedNow(), esc)
            val refresh = object : Runnable {
                override fun run() {
                    if (!cell.isAttachedToWindow) return
                    val v = app.mg4dash.car.CarBridge.escActive()
                    if (v != null || !app.mg4dash.car.CarBridge.escUnanswered()) { lastEsc = v; paintVehicle(activity, icon, isSelectedNow(), v) }
                    cell.postDelayed(this, 3000)
                }
            }
            cell.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: android.view.View) { cell.removeCallbacks(refresh); cell.postDelayed(refresh, 3000) }
                override fun onViewDetachedFromWindow(v: android.view.View) { cell.removeCallbacks(refresh) }
            })
            if (cell.isAttachedToWindow) cell.postDelayed(refresh, 3000)
            return
        }
        paintVehicle(activity, icon, isSelectedNow(), lastEsc)
        val actRef = java.lang.ref.WeakReference(activity)
        val cellRef = java.lang.ref.WeakReference(cell)
        val iconRef = java.lang.ref.WeakReference(icon)
        fun poll() {
            if (!escInFlight.compareAndSet(false, true)) return
            val taskState = java.util.concurrent.atomic.AtomicInteger(0) // 0=NEW, 1=RUNNING, 2=CANCELLED
            val fut = try {
                escReader.submit {
                    if (!taskState.compareAndSet(0, 1)) return@submit
                    try {
                        if (cellRef.get() == null) return@submit
                        val v = app.mg4dash.car.CarBridge.escActive()
                        if (v != null) {
                            escNullStreak = 0
                            lastEsc = v
                        } else {
                            escNullStreak++
                            if (escNullStreak >= 3) lastEsc = null
                        }
                        val paintVal = v ?: lastEsc
                        cellRef.get()?.post {
                            val a = actRef.get() ?: return@post
                            val cv = cellRef.get() ?: return@post
                            val iv = iconRef.get() ?: return@post
                            if (!cv.isAttachedToWindow) return@post
                            val selNow = dockStates[a]?.let { it.selected == Page.VEHICLE } ?: selected
                            paintVehicle(a, iv, selNow, paintVal)
                        }
                    } finally {
                        escInFlight.set(false)
                    }
                }
            } catch (_: Exception) {
                escInFlight.set(false)
                return
            }
            try {
                fut.get(1_500L, java.util.concurrent.TimeUnit.MILLISECONDS)
            } catch (_: java.util.concurrent.TimeoutException) {
                fut.cancel(true)
                if (taskState.compareAndSet(0, 2)) escInFlight.set(false)
            } catch (_: InterruptedException) {
                fut.cancel(true)
                if (taskState.compareAndSet(0, 2)) escInFlight.set(false)
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
                // task ran and finally cleared escInFlight
            }
        }
        if (activity is LifecycleOwner) {
            var job: Job? = null
            fun startEsc() {
                if (job?.isActive == true) return
                job = activity.lifecycleScope.launch {
                    activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        while (isActive) {
                            kotlinx.coroutines.runInterruptible(Dispatchers.IO) { poll() }
                            delay(3000)
                        }
                    }
                }
            }
            if (cell.isAttachedToWindow) startEsc()
            cell.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: android.view.View) { startEsc() }
                override fun onViewDetachedFromWindow(v: android.view.View) { job?.cancel(); job = null }
            })
            return
        }
        fun pollAsync() { Thread({ poll() }, "dock-esc-wait").apply { isDaemon = true }.start() }
        val refresh = object : Runnable {
            override fun run() {
                if (!cell.isAttachedToWindow) return
                if (cell.isShown) pollAsync()
                cell.postDelayed(this, 3000)
            }
        }
        if (cell.isAttachedToWindow) { cell.removeCallbacks(refresh); pollAsync(); cell.postDelayed(refresh, 3000) }
        cell.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) { cell.removeCallbacks(refresh); pollAsync(); cell.postDelayed(refresh, 3000) }
            override fun onViewDetachedFromWindow(v: android.view.View) { cell.removeCallbacks(refresh) }
        })
    }

    /**
     * The car's own screens a long press opens (#38), the first installed one: the stock app of the page the
     * button opens with a tap, A9 names first, then the old SDK ones (SWI68, #116). Empty: the button has no long press of this kind.
     */
    internal fun stockScreens(page: Page?): List<android.content.ComponentName> = when (page) {
        Page.VEHICLE -> listOf(Apps.VEHICLE, Apps.VEHICLE_HMI)
        Page.CLIMATE -> listOf(Apps.HVAC, Apps.HVAC_HMI)
        // Stock Energy app, or its charging page on SWI165 (#60), as the Energy page's button
        Page.ENERGY -> listOf(Apps.ENERGY, Apps.ENERGY_SWI165)
        // As the Phone page's button
        Page.PHONE -> listOf(Apps.BT_PHONE, Apps.BT_CALL)
        Page.SETTINGS -> listOf(Apps.SETTINGS, Apps.SETTINGS_HMI)
        else -> emptyList()
    }

    /**
     * Binds navigation tap / touch / optional long press for a dock or vertical-bar button.
     * When [longPress] is false, navigation fires immediately on ACTION_DOWN for zero-latency switching.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun bindNavButton(
        activity: Activity,
        cell: android.view.View,
        item: Item,
        current: Page,
        longPress: Boolean,
        onLongClick: (() -> Boolean)? = null,
    ) {
        cell.setOnClickListener { open(activity, item, current) }
        if (longPress) {
            cell.setOnTouchListener(null)
            if (onLongClick != null) {
                cell.isLongClickable = true
                cell.setOnLongClickListener { onLongClick() }
            } else {
                cell.setOnLongClickListener(null)
                cell.isLongClickable = false
            }
        } else {
            cell.setOnLongClickListener(null)
            cell.isLongClickable = false
            var deferredToUp = false
            cell.setOnTouchListener { v, ev ->
                if (!v.isEnabled) return@setOnTouchListener false
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        val edgePx = EdgeSwipe.EDGE_DP * v.resources.displayMetrics.density
                        val w = activity.window.decorView.width
                        val inEdge = w > 0 && (ev.rawX <= edgePx || ev.rawX >= w - edgePx)
                        deferredToUp = inEdge && app.mg4dash.media.MediaHub.phoneProjecting
                        v.isPressed = true
                        if (!deferredToUp) open(activity, item, current)
                        true
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        if (ev.x < 0f || ev.x > v.width || ev.y < 0f || ev.y > v.height) {
                            deferredToUp = false
                            v.isPressed = false
                        }
                        true
                    }
                    android.view.MotionEvent.ACTION_POINTER_DOWN -> {
                        deferredToUp = false
                        v.isPressed = false
                        true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        val shouldOpen = deferredToUp && ev.x >= 0f && ev.x <= v.width && ev.y >= 0f && ev.y <= v.height
                        deferredToUp = false
                        v.isPressed = false
                        if (shouldOpen) open(activity, item, current)
                        true
                    }
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        deferredToUp = false
                        v.isPressed = false
                        true
                    }
                    else -> false
                }
            }
        }
    }

    /**
     * Vehicle, Climate, Energy, Phone and Settings, the same on both bars (#79, #38): a tap opens the MG4Dash page,
     * a long press the car's own screen (when [longPress] is enabled). No double tap: the special functions are in the shortcuts menu.
     * Returns false if this button has none: it then keeps its simple touch.
     */
    private fun pageGestures(activity: Activity, cell: android.view.View, item: Item, current: Page, longPress: Boolean): Boolean {
        val stock = stockScreens(item.page)
        if (stock.isEmpty()) return false
        bindNavButton(activity, cell, item, current, longPress) {
            val target = Apps.stock(activity, *stock.toTypedArray())
            Apps.open(activity, target, "SAIC"); true
        }
        return true
    }

    /** Android Wi-Fi settings, otherwise the car's settings. */
    fun openWifi(activity: Activity) {
        try {
            activity.startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Apps.open(activity, Apps.stock(activity, Apps.SETTINGS, Apps.SETTINGS_HMI), activity.getString(R.string.dock_settings))
        }
    }

    /** Android Auto button: tap = open, long press = choose Android Auto, CarPlay or another app (no double tap, #38). */
    private fun aaGestures(activity: Activity, cell: android.view.View, open: () -> Unit, rebuild: () -> Unit) {
        cell.setOnTouchListener(null)
        cell.setOnClickListener { open() }
        cell.setOnLongClickListener { pickAaTarget(activity, rebuild); true }
    }

    /** Like the stock launcher: the button opens Android Auto, CarPlay or any app. */
    private fun pickAaTarget(activity: Activity, onDone: () -> Unit) {
        val choices = arrayOf(activity.getString(R.string.dock_aa_stock), activity.getString(R.string.dock_cp_stock), activity.getString(R.string.dock_other_app))
        // App change: the one that was cut is first re-enabled
        fun choose(target: String?) {
            app.mg4dash.system.ConnectionToggle.restore(activity); Prefs(activity).dockAaTarget = target
            Themes.publish(activity)   // Radio Dash's bars follow the choice (MG4Radio #5)
            onDone()
        }
        Windows.pick(activity, activity.getString(R.string.dock_aa_pick), choices.toList()) { w ->
            when (w) {
                0 -> choose(null)
                1 -> choose(Apps.CARPLAY.flattenToString())
                else -> Shortcuts.pickApp(activity, activity.getString(R.string.dock_aa_pick)) { cn -> if (cn != null) choose(cn.flattenToString()) }
            }
        }.setOnDismissListener { Fullscreen.apply(activity) }
    }

    private fun connectionName(activity: Activity): String = customAa(activity)?.let {
        if (it.packageName == Apps.CARPLAY.packageName) activity.getString(R.string.dock_cp) else Shortcuts.appLabel(activity, it)
    } ?: activity.getString(R.string.dock_aa)

    /** Connection cut: red icon, crossed out. */
    private fun markOff(activity: Activity, icon: ImageView) {
        // Cut by an older version: being switched on again (at the start, or by the button itself)
        if (Prefs(activity).connectionOff != null || !app.mg4dash.system.ConnectionToggle.isOff(activity)) return
        val red = ContextCompat.getColor(activity, R.color.accent_danger)
        icon.setColorFilter(red)
        icon.foreground = StrikeDrawable(red, activity.resources.displayMetrics.density * 3f)
    }

    /** Diagonal line over an icon. */
    private class StrikeDrawable(color: Int, width: Float) : android.graphics.drawable.Drawable() {
        private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color; strokeWidth = width; strokeCap = android.graphics.Paint.Cap.ROUND
        }
        override fun draw(c: android.graphics.Canvas) {
            val b = bounds; val i = b.width() * 0.08f
            c.drawLine(b.left + i, b.top + i, b.right - i, b.bottom - i, p)
        }
        override fun setAlpha(alpha: Int) { p.alpha = alpha }
        override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
        @Suppress("OverridingDeprecatedMember")
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    private fun customAa(activity: Activity): android.content.ComponentName? {
        val p = Prefs(activity)
        val cn = p.dockAaTarget?.let { android.content.ComponentName.unflattenFromString(it) } ?: return null
        // DiAuto (com.drivehub.diauto.mg4) once had another name (app.mg4aa): the button follows whichever
        // of the two is installed if the other was uninstalled
        val twin = mapOf("com.drivehub.diauto.mg4" to "app.mg4aa", "app.mg4aa" to "com.drivehub.diauto.mg4")[cn.packageName]
        if (twin != null && activity.packageManager.getLaunchIntentForPackage(cn.packageName) == null) {
            activity.packageManager.getLaunchIntentForPackage(twin)?.component?.let { p.dockAaTarget = it.flattenToString(); return it }
        }
        return cn
    }

    /** Opens the app of the Android Auto button (also one finger in from a side edge, EdgeSwipe). */
    fun openProjection(activity: Activity, done: () -> Unit = {}) {
        val custom = customAa(activity)
        if (custom != null && custom != Apps.CARPLAY) { Shortcuts.launch(activity, custom); done(); return }
        // Stock Android Auto / CarPlay: with no phone connected, the screen stays black (#41).
        // Open the projection of the phone in session, or warn there is none.
        val fallback = custom ?: Apps.ANDROID_AUTO
        Thread {
            val s = app.mg4dash.system.Projection.session(activity)
            activity.runOnUiThread {
                val noPhone = s is app.mg4dash.system.Projection.Session.Read && s.target == null
                when {
                    // MG4Link may be set not to connect at start: its own screen opens and, when it says it can,
                    // starts connecting the phone as its Connect button does (extra mg4dash.connect)
                    noPhone && openLinkWithoutPhone(custom == Apps.CARPLAY, isMg4Link(activity)) -> {
                        val launch = activity.packageManager.getLaunchIntentForPackage(Apps.ANDROID_AUTO.packageName)
                        if (launch != null) {
                            launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            if (linkConnects(activity)) launch.putExtra(EXTRA_CONNECT, true)
                            app.mg4dash.system.Log.i("Dock", "no phone: MG4Link opened${if (launch.hasExtra(EXTRA_CONNECT)) ", asked to connect" else ""}")
                            activity.startActivity(launch)
                        } else app.mg4dash.ui.Toasts.show(activity, R.string.projection_no_phone)
                    }
                    noPhone -> app.mg4dash.ui.Toasts.show(activity, R.string.projection_no_phone)
                    else -> {
                        val target = (s as? app.mg4dash.system.Projection.Session.Read)?.target ?: fallback
                        Apps.open(activity, target, activity.getString(if (target == Apps.CARPLAY) R.string.dock_cp else R.string.dock_aa))
                    }
                }
                done()
            }
        }.start()
    }

    /**
     * The Android Auto button pressed elsewhere (Radio Dash's bars, MG4Radio #5): restores any app cut by an older
     * version, otherwise opens the chosen app or the phone's projection.
     */
    fun pressProjection(activity: Activity, done: () -> Unit = {}) {
        if (Prefs(activity).connectionOff != null) app.mg4dash.system.ConnectionToggle.restore(activity)
        openProjection(activity, done)
    }

    /** Extra on MG4Link's launch intent asking it to connect the phone, as its Connect button does. */
    const val EXTRA_CONNECT = "mg4dash.connect"

    /** MG4Link handles [EXTRA_CONNECT]: it says so with the meta-data of the same name set to true. */
    fun linkConnects(context: android.content.Context): Boolean = try {
        context.packageManager.getApplicationInfo(Apps.ANDROID_AUTO.packageName, android.content.pm.PackageManager.GET_META_DATA)
            .metaData?.getBoolean(EXTRA_CONNECT, false) == true
    } catch (_: Exception) { false }

    /** No phone connected: MG4Link (not the stock AllGo app, nor CarPlay) opens its own screen instead of a message. */
    internal fun openLinkWithoutPhone(carPlay: Boolean, mg4Link: Boolean) = !carPlay && mg4Link

    /**
     * MG4Link installed in place of the stock Android Auto app (same package): told apart by its meta-data
     * mg4dash.shortcuts_pull, which the stock app does not have.
     */
    fun isMg4Link(context: android.content.Context): Boolean = try {
        context.packageManager.getApplicationInfo(Apps.ANDROID_AUTO.packageName, android.content.pm.PackageManager.GET_META_DATA)
            .metaData?.containsKey("mg4dash.shortcuts_pull") == true
    } catch (_: Exception) { false }

    /** Choice of the Android Auto button for Radio Dash: 0 Android Auto, 1 CarPlay, 2 another app ([aaTargetApp]). */
    internal fun aaChoice(target: String?): Int = when {
        target == null -> 0
        target == Apps.CARPLAY.flattenToString() -> 1
        else -> 2
    }

    private fun open(activity: Activity, item: Item, current: Page) {
        // Full screen map (issue #4): any bar button brings it back to its widget size
        (activity as? app.mg4dash.MainActivity)?.exitMapFullscreen()
        if (item.label == R.string.dock_aa) {
            if (Prefs(activity).connectionOff != null) app.mg4dash.system.ConnectionToggle.restore(activity)
            openProjection(activity)
            return
        }
        val page = item.page ?: return
        val activePage = (activity as? MainActivity)?.currentPage ?: current
        if (activity is MainActivity) {
            if (page == Page.HOME) {
                activity.showPage(Page.HOME)
                return
            }
            if (page in INLINE_PAGES) {
                if (activePage == page) return
                if (activity.showPage(page)) return
            }
        } else if (activity is SettingsActivity && page in INLINE_PAGES && MainActivity.canRouteInline(page)) {
            val intent = Intent(activity, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(MainActivity.EXTRA_PAGE, page.name)
            activity.startActivity(intent)
            activity.finish()
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
            return
        }
        val target = when (page) {
            Page.HOME -> MainActivity::class.java
            Page.VEHICLE -> VehicleActivity::class.java
            Page.CLIMATE -> ClimateActivity::class.java
            Page.ENERGY -> EnergyActivity::class.java
            Page.PHONE -> app.mg4dash.pages.PhoneActivity::class.java
            Page.SETTINGS -> SettingsActivity::class.java
            Page.RADIO, Page.APPS -> return
        }
        // A screen under a page (the charge pages under Energy): its button goes back to the page itself (01/12/2026)
        val under = page == activePage && !target.isInstance(activity)
        if (page == activePage && !under) return
        // Home (singleTask) closes the pages above it; between top-level pages, reorder the existing
        // instance to front for instant warm switching.
        val intent = Intent(activity, target).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION).apply {
            if (under) addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            else if (page != Page.HOME) addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            else putExtra(MainActivity.EXTRA_PAGE, Page.HOME.name)
        }
        activity.startActivity(intent)
        if (page == Page.HOME) {
            if (activePage != Page.HOME) activity.finish()
        } else if (activity !is MainActivity && (under || (!isTopPage(activity) && activePage != Page.HOME))) {
            activity.finish()
        }
        @Suppress("DEPRECATION")
        activity.overridePendingTransition(0, 0)
    }
}
