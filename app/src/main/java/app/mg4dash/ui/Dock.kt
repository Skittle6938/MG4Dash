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
import app.mg4dash.MainActivity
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
import java.util.Locale

/**
 * Bottom dock common to all screens: clock + Home, Vehicle, Climate, Energy, Phone,
 * Android Auto, Settings. Move from one page to another without going back through home.
 * Same rule on the vertical bar (#38): a tap opens the MG4Dash page, a long press the car's own screen
 * ([stockScreens]); Home: long press = list of apps; Android Auto: long press = choose its app. No double tap.
 */
object Dock {
    enum class Page { HOME, VEHICLE, CLIMATE, ENERGY, PHONE, SETTINGS, APPS }

    private data class Item(val icon: Int, val label: Int, val page: Page?, val accent: Boolean = false)

    private val ITEMS = listOf(
        Item(R.drawable.ic_home, R.string.dock_home, Page.HOME),
        Item(R.drawable.ic_car, R.string.dock_vehicle, Page.VEHICLE),
        Item(R.drawable.ic_snow, R.string.dock_climate, Page.CLIMATE),
        Item(R.drawable.ic_bolt, R.string.dock_energy, Page.ENERGY),
        Item(R.drawable.ic_phone, R.string.dock_phone, Page.PHONE),
        Item(R.drawable.ic_navigation, R.string.dock_aa, null, accent = true),
        Item(R.drawable.ic_settings, R.string.dock_settings, Page.SETTINGS),
    )

    fun build(activity: Activity, dock: LinearLayout, current: Page, simple: Boolean = false) {
        val kit = Kit(activity)
        fun color(r: Int) = app.mg4dash.ui.Themes.color(activity, r)
        dock.removeAllViews()
        // The dock sets its own appearance: identical on home and on all pages.
        dock.orientation = LinearLayout.HORIZONTAL
        dock.setBackgroundResource(R.drawable.bg_panel)
        dock.setPadding(kit.dp(8), kit.dp(6), kit.dp(8), kit.dp(6))
        dock.elevation = kit.dp(6).toFloat()

        val clockCell = kit.column().apply { gravity = Gravity.CENTER; setPadding(kit.dp(12), 0, kit.dp(20), 0) }
        // Left slot: clock or Wi-Fi shortcut, chosen by long press
        val wifi = app.mg4dash.system.Prefs(activity).dockSlot == 1
        clockCell.setOnLongClickListener {
            Windows.pick(activity, activity.getString(R.string.dock_slot_pick),
                listOf(activity.getString(R.string.dock_slot_clock), activity.getString(R.string.dock_slot_wifi)), selected = app.mg4dash.system.Prefs(activity).dockSlot) { w ->
                app.mg4dash.system.Prefs(activity).dockSlot = w
                build(activity, dock, current, simple)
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
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); includeFontPadding = false
        }
        val date = TextView(activity).apply { setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f) }
        if (!wifi) { clockCell.addView(clock); clockCell.addView(date); dock.addView(clockCell, LinearLayout.LayoutParams(-2, -1)) }
        val tick = object : Runnable {
            override fun run() {
                val now = Date()
                clock.text = app.mg4dash.system.Clock.hm(activity, now)
                date.text = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(now).trimEnd('.')
                clock.postDelayed(this, 60_000L - System.currentTimeMillis() % 60_000L)
            }
        }
        tick.run()

        // Simple home: only Home, Phone, Android Auto and Settings, larger.
        val shown = if (simple) ITEMS.filter {
            it.label == R.string.dock_home || it.label == R.string.dock_phone || it.label == R.string.dock_aa || it.label == R.string.dock_settings
        } else ITEMS
        shown.forEachIndexed { index, item ->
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
            cell.addView(iconView.apply {
                val appIcon = custom?.let { Shortcuts.appIcon(activity, it) ?: if (it.packageName == Apps.CARPLAY.packageName) pkgIcon(activity, it.packageName) else null }
                if (appIcon != null) setImageDrawable(appIcon) else {
                    setImageResource(item.icon)
                    setColorFilter(color(if (selected) R.color.accent_action else R.color.text_sub))   // only the open tab in blue (27/11)
                }
                if (item.label == R.string.dock_aa) markOff(activity, this)
            }, LinearLayout.LayoutParams(kit.dp(if (simple) 40 else 30), kit.dp(if (simple) 40 else 30)))
            cell.addView(TextView(activity).apply {
                if (custom == Apps.CARPLAY) setText(R.string.dock_cp)
                else if (custom != null) text = Shortcuts.appLabel(activity, custom) else setText(item.label)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (simple) 26f else 19f); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(color(if (selected) R.color.text_value else R.color.text_sub))
                setPadding(kit.dp(12), 0, 0, 0)
            })
            if (item.label == R.string.dock_vehicle) watchEsc(activity, cell, iconView, selected)
            when (item.label) {
                R.string.dock_home -> cell.setOnLongClickListener { if (current != Page.APPS) activity.startActivity(Intent(activity, AppsActivity::class.java)); true }
                R.string.dock_aa -> aaGestures(activity, cell, { open(activity, item, current) }) { build(activity, dock, current, simple) }
                else -> pageGestures(activity, cell, item, current)
            }
            dock.addView(cell, LinearLayout.LayoutParams(0, -1, 1f).apply { if (index >= 0) leftMargin = kit.dp(6) })
        }
    }

    private fun pkgIcon(activity: Activity, pkg: String): android.graphics.drawable.Drawable? =
        try { activity.packageManager.getApplicationIcon(pkg) } catch (_: Exception) { null }

    /** MG's fog light button falls on MG4Dash's bar (no room to keep on the cards): the vertical bar on the left only (#108). */
    internal fun fogOnBar(vertical: Boolean, rightSide: Boolean) = vertical && !rightSide

    /** The fog light button's corner is kept free (the button is there: shortcuts menu off, or an overlay that does not fit, #113). */
    fun fogShown(context: android.content.Context): Boolean =
        keepFogRoom(app.mg4dash.system.FogOverlay.hasButton(context), app.mg4dash.system.FogOverlay.hides(context))

    /** Room kept for MG's fog light button: only when this SystemUI has one (#118) and it is not hidden by the overlay. */
    internal fun keepFogRoom(hasButton: Boolean, hidden: Boolean) = hasButton && !hidden

    /** Vertical bar chosen in the settings (all screens); always in Grand affichage, where a bottom bar ate a quarter of each place (study v4, A). */
    fun vertical(context: android.content.Context): Boolean = Prefs(context).verticalDock || BigDisplay.on(context)   // Grand affichage: on the driver's side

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
        // At startup, the car does not answer yet: the bar went left on a right-hand drive
        // (#75). The last side read is kept and used as long as reading is not possible.
        val rhd = app.mg4dash.car.CarProps.rightHandDrive()
        if (rhd != null) { if (sp.getBoolean("rhd_cached", false) != rhd || !sp.contains("rhd_cached")) sp.edit().putBoolean("rhd_cached", rhd).apply(); return rhd }
        return sp.getBoolean("rhd_cached", false)
    }

    /**
     * Places a screen's dock: at the bottom (horizontal dock) or, if the option is chosen, as a vertical
     * bar on the left. [root] is the screen's column, [dock] its last child.
     * When vertical, all other children move to a column to the right of the bar.
     */
    fun mount(activity: Activity, root: LinearLayout, dock: LinearLayout, current: Page, simple: Boolean = false) {
        if (!vertical(activity)) { build(activity, dock, current, simple); return }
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
            if (right) rightMargin = kit.dp(12) else leftMargin = kit.dp(12)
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
    /** Slim left dock width (Hero view default): narrower than the full vertical bar. */
    private const val SLIM_BAR_DP = 64

    /** Slim left dock mode: essential icons only (Home, Map, Music, Apps, Climate with temp, Settings). */
    fun slim(context: android.content.Context): Boolean = Prefs(context).verticalDock && Prefs(context).dockSlim && !BigDisplay.on(context)

    /** Label resource IDs shown in the slim vertical dock, in top-to-bottom order (tests). */
    internal fun slimOrder(showMap: Boolean): List<Int> = buildList {
        add(R.string.dock_home)
        if (showMap) add(R.string.dock_map)
        add(R.string.dock_music)
        add(R.string.dock_apps)
        add(R.string.dock_climate)
        add(R.string.dock_settings)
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
    fun barDp(context: android.content.Context): Int =
        if (slim(context) && !Prefs(context).wideBar) SLIM_BAR_DP else Math.round(BAR_DP * wideFactor(context))

    /** How much the wide bar enlarges the bar and its icons: Grand affichage's own factor, 1 when that mode is on. */
    internal fun wideFactor(context: android.content.Context): Float =
        if (!Prefs(context).wideBar || BigDisplay.factor(context) > 1f) 1f else BigDisplay.DPI / 160f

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
        val tick = object : Runnable {
            override fun run() {
                if (!badge.isAttachedToWindow) return
                val on = try { app.mg4dash.system.StatusMonitor.read(activity).wifiConnected } catch (_: Exception) { false }
                badge.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
                badge.postDelayed(this, 5_000)
            }
        }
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
        val prefsBar = Prefs(activity)
        val slimBar = slim(activity) && !prefsBar.wideBar
        val lightMode = Themes.isLight(activity)
        val slimCyan = if (lightMode) Themes.select(activity) else 0xFF22D3EE.toInt()
        if (slimBar && !lightMode) {
            bar.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = kit.dp(16).toFloat()
                setColor(0xFF131922.toInt())
                setStroke(kit.dp(1).coerceAtLeast(1), 0xFF253041.toInt())
            }
        } else {
            bar.setBackgroundResource(R.drawable.bg_panel)
        }
        bar.elevation = kit.dp(6).toFloat()
        bar.setPadding(kit.dp(if (slimBar) 6 else 4), kit.dp(if (slimBar) 8 else 4), kit.dp(if (slimBar) 6 else 4), kit.dp(if (slimBar) 8 else 6))
        // Place of the fog light button (overlaid by MG, it cannot be drawn by us);
        // on the right (right-hand drive), it stays on the left: the bar takes the full height
        // (the shortcuts menu hides the button: full height, as on the right)
        if (!rightSide(activity) && fogShown(activity)) bar.addView(android.view.View(activity), LinearLayout.LayoutParams(-1, kit.dp(BigDisplay.unscaled(sized, 68))))   // under MG's fog button: its pixels
        val order = if (slim(activity)) {
            buildList {
                add(Item(R.drawable.ic_home, R.string.dock_home, Page.HOME))
                if (prefsBar.dockShowMap) add(Item(R.drawable.ic_map, R.string.dock_map, null))
                add(Item(R.drawable.ic_music, R.string.dock_music, null))
                add(Item(R.drawable.ic_apps, R.string.dock_apps, Page.APPS))
                add(Item(R.drawable.ic_fan, R.string.dock_climate, Page.CLIMATE))
                add(Item(R.drawable.ic_settings, R.string.dock_settings, Page.SETTINGS))
            }
        } else {
            listOf(
                ITEMS.first { it.label == R.string.dock_settings },
                ITEMS.first { it.label == R.string.dock_aa },
                ITEMS.first { it.label == R.string.dock_phone },
                ITEMS.first { it.label == R.string.dock_energy },
                ITEMS.first { it.label == R.string.dock_vehicle },
                ITEMS.first { it.label == R.string.dock_home },
            )
        }
        order.forEach { item ->
            val selected = item.page == current
            val cell = android.widget.FrameLayout(activity).apply {
                isSelected = selected
                isClickable = true; isFocusable = true
                contentDescription = activity.getString(item.label)   // an icon alone: its name for TalkBack (and the tests)
                when {
                    slimBar && selected -> background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = kit.dp(12).toFloat()
                        setColor(if (lightMode) slimCyan and 0x00FFFFFF or (0x24 shl 24) else 0xFF172C39.toInt())
                        setStroke(kit.dp(2).coerceAtLeast(1), slimCyan)
                    }
                    slimBar && item.label == R.string.dock_climate -> background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = kit.dp(12).toFloat()
                        setColor(if (lightMode) color(R.color.button_idle) else 0xFF19212D.toInt())
                        setStroke(kit.dp(1).coerceAtLeast(1), if (lightMode) color(R.color.panel_border) else 0xFF2A3547.toInt())
                    }
                    else -> setBackgroundResource(R.drawable.bg_dock_item)
                }
            }
            val icon = ImageView(activity)
            val custom = if (item.label == R.string.dock_aa) customAa(activity) else null
            // Android Auto and CarPlay: a single neutral pictogram; another app keeps its icon (grey)
            val projection = item.label == R.string.dock_aa && (custom == null || custom.packageName == Apps.CARPLAY.packageName ||
                custom.packageName.startsWith("com.allgo.app.androidauto"))
            val appIcon = if (projection) null else custom?.let { Shortcuts.appIcon(activity, it) }
            val activeTint = if (slimBar) slimCyan else color(R.color.accent_action)
            val idleTint = if (slimBar && !lightMode) 0xFF94A3B8.toInt() else color(R.color.text_sub)
            if (projection) {
                icon.setImageResource(R.drawable.ic_projection)
                icon.setColorFilter(if (selected) activeTint else idleTint)
            } else if (appIcon != null) {
                // App icon in greyscale, to match the bar's other icons
                icon.setImageDrawable(appIcon.mutate().apply {
                    colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
                })
            } else {
                icon.setImageResource(item.icon)
                icon.setColorFilter(if (selected) activeTint else idleTint)
            }
            // Vehicle and Home are flatter drawings than the others (and Android Auto taller): resized for
            // an equal visual gap between icons, and recentred (car drawn from y=5 to 21, house from 3 to 20
            // in their 24 frame) so the drawing, not only its frame, is in the centre.
            val size = when {
                slimBar && item.label == R.string.dock_climate -> 22
                slimBar -> if (item.label == R.string.dock_home) 28 else 26
                item.label == R.string.dock_vehicle -> 38
                item.label == R.string.dock_home -> 37
                projection -> 32
                else -> 34
            }.let { Math.round(it * wideFactor(sized)) }
            icon.translationY = when (item.label) {
                R.string.dock_vehicle -> -kit.dp(size) / 24f
                R.string.dock_home -> kit.dp(size) / 48f
                else -> 0f
            }
            if (item.label == R.string.dock_aa) markOff(activity, icon)
            if (slimBar && item.label == R.string.dock_climate) {
                val climBox = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                }
                climBox.addView(icon, LinearLayout.LayoutParams(kit.dp(size), kit.dp(size)))
                val tempTv = TextView(activity).apply {
                    setTextColor(if (selected) activeTint else if (lightMode) color(R.color.text_value) else 0xFFCBD5E1.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    maxLines = 1
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                }
                climBox.addView(tempTv, LinearLayout.LayoutParams(-2, -2).apply { topMargin = kit.dp(3) })
                cell.addView(climBox, android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.CENTER))
                watchClimateTemp(tempTv)
            } else {
                cell.addView(icon, android.widget.FrameLayout.LayoutParams(kit.dp(size), kit.dp(size), android.view.Gravity.CENTER))
            }
            if (slimBar && selected) {
                val glow = android.view.View(activity).apply {
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = kit.dp(2).toFloat()
                        setColor(slimCyan)
                    }
                }
                cell.addView(glow, android.widget.FrameLayout.LayoutParams(kit.dp(20), kit.dp(3), android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL).apply {
                    bottomMargin = kit.dp(4)
                })
            }
            // Replaced by the weather's connection icons, absent from simple home (#86)
            val prefs = app.mg4dash.system.Prefs(activity)
            if (item.label == R.string.dock_vehicle && (!prefs.connectionIcons || prefs.homeStyle == 1)) wifiBadge(activity, cell, size)
            if (item.label == R.string.dock_vehicle) watchEsc(activity, cell, icon, selected)
            if (!pageGestures(activity, cell, item, current)) {
                cell.setOnClickListener { open(activity, item, current) }
                if (item.label == R.string.dock_home) cell.setOnLongClickListener { if (current != Page.APPS) activity.startActivity(Intent(activity, AppsActivity::class.java)); true }
                if (item.label == R.string.dock_music) cell.setOnLongClickListener {
                    activity.startActivity(Intent(activity, app.mg4dash.pages.SoundActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
                    true
                }
                // Long press: choice of app
                if (item.label == R.string.dock_aa) aaGestures(activity, cell, { open(activity, item, current) }) { buildVertical(activity, bar, current) }
            }
            bar.addView(cell, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = kit.dp(4) })
        }
    }

    /** Vehicle icon: red, skidding, while ESC is off. */
    private fun tintVehicle(activity: Activity, icon: ImageView, selected: Boolean) {
        fun color(r: Int) = app.mg4dash.ui.Themes.color(activity, r)
        val esc = app.mg4dash.car.CarBridge.escActive()
        // #193 review: no answer in time: unknown, the icon kept as it is
        if (esc == null && icon.tag != null && app.mg4dash.car.CarBridge.escUnanswered()) return
        val escOff = esc == false
        icon.setColorFilter(color(when { escOff -> R.color.accent_danger; selected -> R.color.accent_action; else -> R.color.text_sub }))
        val res = if (escOff) R.drawable.ic_car_drift else R.drawable.ic_car
        if (icon.tag != res) { icon.setImageResource(res); icon.tag = res }
    }

    /** ESC state reread regularly: it can also change from the MG menu. */
    private fun watchEsc(activity: Activity, cell: android.view.View, icon: ImageView, selected: Boolean) {
        tintVehicle(activity, icon, selected)
        val refresh = object : Runnable {
            override fun run() { if (cell.isAttachedToWindow) { tintVehicle(activity, icon, selected); cell.postDelayed(this, 3000) } }
        }
        cell.postDelayed(refresh, 3000)
    }

    /** Live cabin target temperature on the slim dock Climate tile (e.g. 21.5°C). */
    private fun watchClimateTemp(tv: TextView) {
        fun update() {
            val t = app.mg4dash.car.CarBridge.state.value.driverTemp
            tv.text = if (t != null) String.format(Locale.US, "%.1f°C", t) else "—"
        }
        update()
        val tick = object : Runnable {
            override fun run() {
                if (!tv.isAttachedToWindow) return
                update()
                tv.postDelayed(this, 3_000L)
            }
        }
        tv.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) { tv.removeCallbacks(tick); tv.post(tick) }
            override fun onViewDetachedFromWindow(v: android.view.View) { tv.removeCallbacks(tick) }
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
     * Vehicle, Climate, Energy, Phone and Settings, the same on both bars (#79, #38): a tap opens the MG4Dash page,
     * a long press the car's own screen. No double tap: the special functions are in the shortcuts menu.
     * Returns false if this button has none: it then keeps its simple touch.
     */
    private fun pageGestures(activity: Activity, cell: android.view.View, item: Item, current: Page): Boolean {
        val stock = stockScreens(item.page)
        if (stock.isEmpty()) return false
        cell.setOnClickListener { open(activity, item, current) }
        cell.setOnLongClickListener {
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
        if (!app.mg4dash.system.ConnectionToggle.isOff(activity)) return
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
     * The Android Auto button pressed elsewhere (Radio Dash's bars, MG4Radio #5): as on MG4Dash's bar, a connection
     * cut by a long press is reminded, otherwise the chosen app or the phone's projection opens.
     */
    fun pressProjection(activity: Activity, done: () -> Unit = {}) {
        if (app.mg4dash.system.ConnectionToggle.isOff(activity)) {
            Toasts.show(activity, activity.getString(R.string.dock_conn_off, connectionName(activity)), long = true); done(); return
        }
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
        when (item.label) {
            R.string.dock_aa -> {
                // Connection cut by a long press: remind it instead of opening an empty screen
                if (app.mg4dash.system.ConnectionToggle.isOff(activity)) {
                    Toasts.show(activity, activity.getString(R.string.dock_conn_off, connectionName(activity)), long = true); return
                }
                openProjection(activity)
                return
            }
            R.string.dock_music -> {
                if (app.mg4dash.media.MediaHub.openCarPlayNowPlaying() || app.mg4dash.media.MediaHub.openServiceMediaApp()) return
                when (val t = app.mg4dash.media.MediaHub.tapTarget()) {
                    is app.mg4dash.media.MediaHub.Tap.Open -> Apps.open(activity, t.cn, "Media")
                    app.mg4dash.media.MediaHub.Tap.Radio -> Apps.open(activity, Apps.RADIO, "Radio")
                    else -> Apps.open(activity, Apps.RADIO, "Radio")
                }
                return
            }
            R.string.dock_apps -> {
                if (current == Page.APPS) return
                activity.startActivity(Intent(activity, AppsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
                if (current != Page.HOME) activity.finish()
                @Suppress("DEPRECATION")
                activity.overridePendingTransition(0, 0)
                return
            }
            R.string.dock_map -> {
                val cn = Prefs(activity).mapApp?.let { android.content.ComponentName.unflattenFromString(it) }
                if (cn != null && activity.packageManager.getLaunchIntentForPackage(cn.packageName) != null) {
                    Shortcuts.launch(activity, cn)
                } else {
                    pressProjection(activity)
                }
                return
            }
            // Touch: MG4Dash settings; long press: car settings
            R.string.dock_settings -> {
                if (current == Page.SETTINGS) return
                activity.startActivity(Intent(activity, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
                if (current != Page.HOME) activity.finish()
                @Suppress("DEPRECATION")
                activity.overridePendingTransition(0, 0)
                return
            }
        }
        val page = item.page ?: return
        val target = when (page) {
            Page.HOME -> MainActivity::class.java
            Page.VEHICLE -> VehicleActivity::class.java
            Page.CLIMATE -> ClimateActivity::class.java
            Page.ENERGY -> EnergyActivity::class.java
            Page.PHONE -> app.mg4dash.pages.PhoneActivity::class.java
            Page.SETTINGS -> SettingsActivity::class.java
            Page.APPS -> return
        }
        // A screen under a page (the charge pages under Energy): its button goes back to the page itself (01/12/2026)
        val under = page == current && !target.isInstance(activity)
        if (page == current && !under) return
        // Home (singleTask) closes the pages above it; between two pages,
        // replace the current page so as not to stack the history.
        activity.startActivity(Intent(activity, target).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION).apply {
            // The page already open below: brought back as it was, the screens above it closed
            if (under) addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        })
        if (current != Page.HOME) activity.finish()
        @Suppress("DEPRECATION")
        activity.overridePendingTransition(0, 0)
    }
}
