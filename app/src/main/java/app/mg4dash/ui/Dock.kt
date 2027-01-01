package app.mg4dash.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.drawable.DrawableContainer
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.apps.AppsActivity
import app.mg4dash.media.MediaHub
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.PhoneActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Apps
import app.mg4dash.system.Clock
import app.mg4dash.system.ConnectionToggle
import app.mg4dash.system.Prefs
import app.mg4dash.ui.dock.DockPolicy
import app.mg4dash.ui.dock.DockWifiBadge
import app.mg4dash.ui.dock.EscIndicatorWatcher
import app.mg4dash.ui.dock.ProjectionLauncher
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.WeakHashMap

/**
 * Bottom dock and vertical bar common to all screens: clock + Home, Vehicle, Energy, Climate, Phone,
 * Android Auto, Settings. Tap opens the MG4Dash page; long press opens the car's own screen ([stockScreens]),
 * the list of apps (Home), or the projection app picker (Android Auto).
 */
object Dock {
    enum class Page { HOME, VEHICLE, CLIMATE, ENERGY, PHONE, RADIO, SETTINGS, APPS }

    private data class Item(val icon: Int, val label: Int, val page: Page?, val accent: Boolean = false)
    private class DockCell(val view: View, val icon: ImageView, val label: TextView?, val isCustomIcon: Boolean)
    private class DockState(var selected: Page, val cells: Map<Page, DockCell>)

    // Values are WeakReferences while the dock bar View holds the strong reference via R.id.dock_state,
    // breaking the WeakHashMap value -> View -> Activity key cycle that otherwise leaks every destroyed Activity.
    private val dockStates = WeakHashMap<Activity, WeakReference<DockState>>()

    internal val INLINE_PAGES: Set<Page> = setOf(Page.VEHICLE, Page.ENERGY, Page.CLIMATE, Page.PHONE, Page.RADIO)
    private val TOP_PAGES: Set<Class<out Activity>> = setOf(
        VehicleActivity::class.java,
        EnergyActivity::class.java,
        ClimateActivity::class.java,
        PhoneActivity::class.java,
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

    internal const val WIDE_BAR_DP = DockPolicy.WIDE_BAR_DP
    const val CAR_SCALE = DockPolicy.CAR_SCALE
    const val EXTRA_CONNECT = ProjectionLauncher.EXTRA_CONNECT

    /** Updates the selected dock item in place without rebuilding the bar. */
    fun select(activity: Activity, page: Page) {
        val state = dockStates[activity]?.get() ?: return
        if (state.selected == page) return
        state.selected = page
        fun color(r: Int) = Themes.color(activity, r)
        state.cells.forEach { (p, cell) ->
            val sel = p == page
            if (cell.view.isSelected != sel) cell.view.isSelected = sel
            if (!cell.isCustomIcon && !(p == Page.VEHICLE && EscIndicatorWatcher.lastEsc == false)) {
                cell.icon.putTint(color(if (sel) R.color.bar_icon else R.color.bar_idle))
            }
            cell.label?.putColor(color(if (sel) R.color.text_value else R.color.text_sub))
        }
    }

    fun build(activity: Activity, dock: LinearLayout, current: Page) {
        val kit = Kit(activity)
        fun color(r: Int) = Themes.color(activity, r)
        dock.removeAllViews()
        dock.orientation = LinearLayout.HORIZONTAL
        dock.setBackgroundResource(R.drawable.bg_bar)
        if (Soft.on(activity)) dock.setTag(R.id.card_radius, 48f)
        dock.setPadding(kit.dp(8), kit.dp(6), kit.dp(8), kit.dp(6))
        dock.elevation = kit.dp(6).toFloat()

        val clockCell = kit.column().apply { gravity = Gravity.CENTER; setPadding(kit.dp(12), 0, kit.dp(20), 0) }
        val wifi = Prefs(activity).dockSlot == 1
        clockCell.setOnLongClickListener {
            Windows.pick(
                activity, activity.getString(R.string.dock_slot_pick),
                listOf(activity.getString(R.string.dock_slot_clock), activity.getString(R.string.dock_slot_wifi)),
                selected = Prefs(activity).dockSlot,
            ) { w ->
                Prefs(activity).dockSlot = w
                build(activity, dock, (activity as? MainActivity)?.currentPage ?: current)
            }
            true
        }
        if (wifi) {
            clockCell.setBackgroundResource(R.drawable.bg_dock_item)
            clockCell.setOnClickListener { openWifi(activity) }
            clockCell.addView(ImageView(activity).apply {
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
            typeface = Fonts.medium; includeFontPadding = false
        }
        val date = TextView(activity).apply { setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f) }
        if (!wifi) { clockCell.addView(clock); clockCell.addView(date); dock.addView(clockCell, LinearLayout.LayoutParams(-2, -1)) }
        fun paintClock() {
            val now = Date()
            clock.text = Clock.hm(activity, now)
            date.text = SimpleDateFormat("EEE d MMM", activity.resources.configuration.locales[0]).format(now).trimEnd('.')
        }
        paintClock()
        if (activity is LifecycleOwner) {
            var job: Job? = null
            fun startClock() {
                if (job?.isActive == true) return
                job = activity.lifecycleScope.launch {
                    activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        while (isActive) { paintClock(); delay(60_000L - System.currentTimeMillis() % 60_000L) }
                    }
                }
            }
            if (clock.isAttachedToWindow) startClock()
            clock.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { startClock() }
                override fun onViewDetachedFromWindow(v: View) { job?.cancel(); job = null }
            })
        } else {
            val tick = object : Runnable {
                override fun run() { paintClock(); clock.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L) }
            }
            if (clock.isAttachedToWindow) { clock.removeCallbacks(tick); tick.run() }
            clock.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { clock.removeCallbacks(tick); tick.run() }
                override fun onViewDetachedFromWindow(v: View) { clock.removeCallbacks(tick) }
            })
        }

        val cells = LinkedHashMap<Page, DockCell>()
        ITEMS.forEachIndexed { index, item ->
            val selected = item.page == current
            val cell = kit.row().apply {
                gravity = Gravity.CENTER; setBackgroundResource(R.drawable.bg_dock_item)
                isClickable = true; isFocusable = true; isSelected = selected
                setOnClickListener { open(activity, item, current) }
            }
            val custom = if (item.label == R.string.dock_aa) ProjectionLauncher.customAa(activity) else null
            val iconView = ImageView(activity)
            val projection = isProjectionItem(item, custom)
            val appIcon = if (projection) null else custom?.let { Shortcuts.appIcon(activity, it) }
            cell.addView(iconView.apply {
                applyIcon(activity, this, item, selected, projection, appIcon)
                if (item.label == R.string.dock_aa) ProjectionLauncher.markOff(activity, this)
            }, LinearLayout.LayoutParams(kit.dp(30), kit.dp(30)))
            val labelView = TextView(activity).apply {
                if (custom == Apps.CARPLAY) setText(R.string.dock_cp)
                else if (custom != null) text = Shortcuts.appLabel(activity, custom) else setText(item.label)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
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
                    ProjectionLauncher.pickAaTarget(activity) { build(activity, dock, (activity as? MainActivity)?.currentPage ?: current) }; true
                }
                else -> pageGestures(activity, cell, item, current, longPress)
            }
            dock.addView(cell, LinearLayout.LayoutParams(0, -1, 1f).apply { if (index >= 0) leftMargin = kit.dp(6) })
        }
        val state = DockState(current, cells)
        dock.setTag(R.id.dock_state, state)
        dockStates[activity] = WeakReference(state)
    }

    /** Places a screen's dock: at the bottom or as a vertical bar on the driver's side. */
    fun mount(activity: Activity, root: LinearLayout, dock: LinearLayout, current: Page, gapDp: Int = 12) {
        if (!vertical(activity)) { build(activity, dock, current); return }
        val sized = sized(activity); val kit = Kit(sized)
        val children = (0 until root.childCount).map { root.getChildAt(it) }.filter { it !== dock }
        root.removeAllViews()
        root.orientation = LinearLayout.HORIZONTAL
        root.clipToPadding = false
        val bar = LinearLayout(activity).apply { id = R.id.dock }
        val right = rightSide(activity)
        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        children.forEach { content.addView(it) }
        val widthDp = barDp(sized)
        if (!right) root.addView(bar, LinearLayout.LayoutParams(kit.dp(widthDp), LinearLayout.LayoutParams.MATCH_PARENT).apply {
            leftMargin = -kit.dp(4); topMargin = if (fogShown(activity)) -kit.dp(BigDisplay.unscaled(sized, 6)) else 0
        })
        root.addView(content, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
            if (right) rightMargin = kit.dp(gapDp) else leftMargin = kit.dp(gapDp)
        })
        if (right) root.addView(bar, LinearLayout.LayoutParams(kit.dp(widthDp), LinearLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = -kit.dp(4) })
        buildVertical(activity, bar, current)
        CallBarRoom.watch(bar)
    }

    fun buildVertical(activity: Activity, bar: LinearLayout, current: Page) {
        val sized = sized(activity); val kit = Kit(sized)
        bar.removeAllViews()
        bar.orientation = LinearLayout.VERTICAL
        bar.setBackgroundResource(R.drawable.bg_bar)
        if (Soft.on(activity)) bar.setTag(R.id.card_radius, 48f)
        val corner = if (Prefs(activity).homeStyle == 1 || (activity as? PageActivity)?.simple == true) FadeOutline.radius(activity) else null
        if (corner != null) { bar.setTag(R.id.card_radius, FadeOutline.radiusDp(activity)); round(bar, corner) }
        bar.elevation = kit.dp(6).toFloat()
        bar.setPadding(kit.dp(4), kit.dp(4), kit.dp(4), kit.dp(6))
        if (!rightSide(activity) && fogShown(activity)) bar.addView(View(activity), LinearLayout.LayoutParams(-1, kit.dp(BigDisplay.unscaled(sized, 68))))
        val order = listOf(R.string.dock_settings, R.string.dock_aa, R.string.dock_phone, R.string.dock_climate, R.string.dock_energy, R.string.dock_vehicle, R.string.dock_home)
            .map { res -> ITEMS.first { it.label == res } }
        val cells = LinkedHashMap<Page, DockCell>()
        order.forEach { item ->
            val selected = item.page == current
            val cell = FrameLayout(activity).apply {
                setBackgroundResource(R.drawable.bg_dock_item); if (corner != null) round(this, corner); isSelected = selected
                isClickable = true; isFocusable = true; contentDescription = activity.getString(item.label)
            }
            val icon = ImageView(activity)
            val custom = if (item.label == R.string.dock_aa) ProjectionLauncher.customAa(activity) else null
            val projection = isProjectionItem(item, custom)
            val appIcon = if (projection) null else custom?.let { Shortcuts.appIcon(activity, it) }
            applyIcon(activity, icon, item, selected, projection, appIcon)
            val size = when { item.label == R.string.dock_vehicle -> 38; item.label == R.string.dock_home -> 37; projection -> 32; else -> 34 }
                .let { Math.round(it * wideFactor(sized)) }
            icon.translationY = when (item.label) {
                R.string.dock_vehicle -> -kit.dp(size) / 24f
                R.string.dock_home -> kit.dp(size) / 48f
                else -> 0f
            }
            if (item.label == R.string.dock_aa) ProjectionLauncher.markOff(activity, icon)
            cell.addView(icon, FrameLayout.LayoutParams(kit.dp(size), kit.dp(size), Gravity.CENTER))
            item.page?.let { p -> cells[p] = DockCell(cell, icon, label = null, isCustomIcon = appIcon != null) }
            val prefs = Prefs(activity)
            if (item.label == R.string.dock_vehicle && !prefs.connectionIcons && prefs.homeStyle != 1 && (activity as? PageActivity)?.simple != true) DockWifiBadge.attach(activity, cell, size)
            if (item.label == R.string.dock_vehicle) watchEsc(activity, cell, icon, selected)
            val longPress = prefs.dockLongPress
            if (!pageGestures(activity, cell, item, current, longPress)) {
                when (item.label) {
                    R.string.dock_home -> bindNavButton(activity, cell, item, current, longPress) {
                        if (current != Page.APPS) activity.startActivity(Intent(activity, AppsActivity::class.java)); true
                    }
                    R.string.dock_aa -> bindNavButton(activity, cell, item, current, longPress) {
                        ProjectionLauncher.pickAaTarget(activity) { buildVertical(activity, bar, (activity as? MainActivity)?.currentPage ?: current) }; true
                    }
                    else -> bindNavButton(activity, cell, item, current, longPress)
                }
            }
            bar.addView(cell, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = kit.dp(4) })
        }
        val state = DockState(current, cells)
        bar.setTag(R.id.dock_state, state)
        dockStates[activity] = WeakReference(state)
    }

    private fun isProjectionItem(item: Item, custom: ComponentName?): Boolean =
        item.label == R.string.dock_aa && (custom == null || custom.packageName == Apps.CARPLAY.packageName ||
            custom.packageName.startsWith("com.allgo.app.androidauto"))

    private fun applyIcon(activity: Activity, icon: ImageView, item: Item, selected: Boolean, projection: Boolean, appIcon: android.graphics.drawable.Drawable?) {
        if (appIcon != null) {
            icon.setImageDrawable(appIcon.mutate().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) })
        } else {
            icon.setImageResource(if (projection) R.drawable.ic_projection else item.icon)
            icon.setColorFilter(Themes.color(activity, if (selected) R.color.bar_icon else R.color.bar_idle))
        }
    }

    private fun round(v: View, r: Float) {
        when (val b = v.background?.mutate()) {
            is GradientDrawable -> b.cornerRadius = r
            is DrawableContainer -> (b.constantState as? DrawableContainer.DrawableContainerState)
                ?.children?.forEach { (it as? GradientDrawable)?.cornerRadius = r }
        }
    }

    private fun watchEsc(activity: Activity, cell: View, icon: ImageView, selected: Boolean) =
        EscIndicatorWatcher.watchEsc(activity, cell, icon, selected) { a -> dockStates[a]?.get()?.let { it.selected == Page.VEHICLE } }

    // ── Policy & projection facades (preserved for callers and tests) ──

    internal fun fogOnBar(vertical: Boolean, rightSide: Boolean) = DockPolicy.fogOnBar(vertical, rightSide)
    fun fogShown(context: Context): Boolean = DockPolicy.fogShown(context)
    internal fun keepFogRoom(hasButton: Boolean, hidden: Boolean) = DockPolicy.keepFogRoom(hasButton, hidden)
    fun vertical(context: Context): Boolean = DockPolicy.vertical(context)
    fun rightSide(context: Context): Boolean = DockPolicy.rightSide(context)
    fun bottomRoomPx(context: Context): Int = DockPolicy.bottomRoomPx(context)
    fun barDp(context: Context): Int = DockPolicy.barDp(context)
    internal fun wideFactor(context: Context): Float = DockPolicy.wideFactor(context)
    internal fun wide(context: Context): Boolean = DockPolicy.wide(context)
    internal fun sized(activity: Activity): Context = DockPolicy.sized(activity)
    fun keyboardMarginDp(context: Context): Int = DockPolicy.keyboardMarginDp(context)

    fun openProjection(activity: Activity, done: () -> Unit = {}) = ProjectionLauncher.openProjection(activity, done)
    internal fun openProjection(activity: Activity, preferred: ComponentName?, done: () -> Unit = {}) =
        ProjectionLauncher.openProjection(activity, preferred, done)
    fun pressProjection(activity: Activity, done: () -> Unit = {}) = ProjectionLauncher.pressProjection(activity, done)
    fun linkConnects(context: Context): Boolean = ProjectionLauncher.linkConnects(context)
    fun carPlayConnects(context: Context): Boolean = ProjectionLauncher.carPlayConnects(context)
    internal fun openLinkWithoutPhone(carPlay: Boolean, mg4Link: Boolean) = ProjectionLauncher.openLinkWithoutPhone(carPlay, mg4Link)
    internal fun openCarPlayWithoutPhone(carPlay: Boolean, mg4Play: Boolean) = ProjectionLauncher.openCarPlayWithoutPhone(carPlay, mg4Play)
    internal fun openProjectionWithoutPhone(carPlay: Boolean, mg4Link: Boolean, mg4Play: Boolean) =
        ProjectionLauncher.openProjectionWithoutPhone(carPlay, mg4Link, mg4Play)
    fun isMg4Link(context: Context): Boolean = ProjectionLauncher.isMg4Link(context)
    fun isMg4Play(context: Context): Boolean = ProjectionLauncher.isMg4Play(context)
    internal fun aaChoice(target: String?): Int = ProjectionLauncher.aaChoice(target)

    /** The car's own screens a long press opens (#38), A9 names first then SWI68 SDK names. */
    internal fun stockScreens(page: Page?): List<ComponentName> = when (page) {
        Page.VEHICLE -> listOf(Apps.VEHICLE, Apps.VEHICLE_HMI)
        Page.CLIMATE -> listOf(Apps.HVAC, Apps.HVAC_HMI)
        Page.ENERGY -> listOf(Apps.ENERGY, Apps.ENERGY_SWI165)
        Page.PHONE -> listOf(Apps.BT_PHONE, Apps.BT_CALL)
        Page.SETTINGS -> listOf(Apps.SETTINGS, Apps.SETTINGS_HMI)
        else -> emptyList()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindNavButton(activity: Activity, cell: View, item: Item, current: Page, longPress: Boolean, onLongClick: (() -> Boolean)? = null) {
        cell.setOnClickListener { open(activity, item, current) }
        if (longPress) {
            cell.setOnTouchListener(null)
            if (onLongClick != null) { cell.isLongClickable = true; cell.setOnLongClickListener { onLongClick() } }
            else { cell.setOnLongClickListener(null); cell.isLongClickable = false }
            return
        }
        cell.setOnLongClickListener(null)
        cell.isLongClickable = false
        var deferredToUp = false
        cell.setOnTouchListener { v, ev ->
            if (!v.isEnabled) return@setOnTouchListener false
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val edgePx = EdgeSwipe.EDGE_DP * v.resources.displayMetrics.density
                    val w = activity.window.decorView.width
                    deferredToUp = w > 0 && (ev.rawX <= edgePx || ev.rawX >= w - edgePx) && MediaHub.phoneProjecting
                    v.isPressed = true
                    if (!deferredToUp) open(activity, item, current)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (ev.x < 0f || ev.x > v.width || ev.y < 0f || ev.y > v.height) { deferredToUp = false; v.isPressed = false }
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> { deferredToUp = false; v.isPressed = false; true }
                MotionEvent.ACTION_UP -> {
                    val shouldOpen = deferredToUp && ev.x >= 0f && ev.x <= v.width && ev.y >= 0f && ev.y <= v.height
                    deferredToUp = false; v.isPressed = false
                    if (shouldOpen) open(activity, item, current)
                    true
                }
                else -> false
            }
        }
    }

    private fun pageGestures(activity: Activity, cell: View, item: Item, current: Page, longPress: Boolean): Boolean {
        val stock = stockScreens(item.page)
        if (stock.isEmpty()) return false
        bindNavButton(activity, cell, item, current, longPress) { Apps.open(activity, Apps.stock(activity, *stock.toTypedArray()), "SAIC"); true }
        return true
    }

    /** Android Wi-Fi settings, otherwise the car's settings. */
    fun openWifi(activity: Activity) {
        try { activity.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { Apps.open(activity, Apps.stock(activity, Apps.SETTINGS, Apps.SETTINGS_HMI), activity.getString(R.string.dock_settings)) }
    }

    private fun open(activity: Activity, item: Item, current: Page) {
        (activity as? MainActivity)?.exitMapFullscreen()
        if (item.label == R.string.dock_aa) {
            if (Prefs(activity).connectionOff != null) ConnectionToggle.restore(activity)
            openProjection(activity)
            return
        }
        val page = item.page ?: return
        val activePage = (activity as? MainActivity)?.currentPage ?: current
        if (activity is MainActivity) {
            if (page == Page.HOME) { activity.showPage(Page.HOME); return }
            if (page in INLINE_PAGES) { if (activePage == page) return; if (activity.showPage(page)) return }
        } else if (activity is SettingsActivity && page in INLINE_PAGES && MainActivity.canRouteInline(page)) {
            activity.startActivity(Intent(activity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION).putExtra(MainActivity.EXTRA_PAGE, page.name))
            activity.finish()
            @Suppress("DEPRECATION") activity.overridePendingTransition(0, 0)
            return
        }
        val target = when (page) {
            Page.HOME -> MainActivity::class.java
            Page.VEHICLE -> VehicleActivity::class.java
            Page.CLIMATE -> ClimateActivity::class.java
            Page.ENERGY -> EnergyActivity::class.java
            Page.PHONE -> PhoneActivity::class.java
            Page.SETTINGS -> SettingsActivity::class.java
            Page.RADIO, Page.APPS -> return
        }
        val under = page == activePage && !target.isInstance(activity)
        if (page == activePage && !under) return
        val intent = Intent(activity, target).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION).apply {
            if (under) addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            else if (page != Page.HOME) addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            else putExtra(MainActivity.EXTRA_PAGE, Page.HOME.name)
        }
        activity.startActivity(intent)
        if (page == Page.HOME) { if (activePage != Page.HOME) activity.finish() }
        else if (activity !is MainActivity && (under || (!isTopPage(activity) && activePage != Page.HOME))) activity.finish()
        @Suppress("DEPRECATION") activity.overridePendingTransition(0, 0)
    }
}
