package app.mg4dash.ui.dock

import android.app.Activity
import android.content.Context
import android.os.Looper
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarProps
import app.mg4dash.system.FogOverlay
import app.mg4dash.system.Prefs
import app.mg4dash.ui.BigDisplay
import app.mg4dash.ui.PageActivity
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure layout & placement policy for the MG4Dash dock / vertical bar:
 * orientation, driver-side placement (RHD caching), bar width scaling, fog button room, and overlay margins.
 */
internal object DockPolicy {
    private const val RHD_ENABLED = true
    private const val BAR_DP = 72
    /** The wide bar's, the only one of the Simple pages. */
    const val WIDE_BAR_DP = BAR_DP * BigDisplay.DPI / 160 + 1
    /** A little smaller again than what fits (27/11). */
    const val CAR_SCALE = .88f

    private val rhdRefreshRunning = AtomicBoolean(false)
    private val rhdExecutor by lazy {
        Executors.newSingleThreadExecutor { r -> Thread(r, "dock-rhd").apply { isDaemon = true } }
    }

    /** MG's fog light button falls on MG4Dash's bar (no room to keep on the cards): the vertical bar on the left only (#108). */
    fun fogOnBar(vertical: Boolean, rightSide: Boolean) = vertical && !rightSide

    /** The fog light button's corner is kept free (the button is there: shortcuts menu off, or an overlay that does not fit, #113). */
    fun fogShown(context: Context): Boolean =
        keepFogRoom(FogOverlay.hasButton(context), FogOverlay.hides(context))

    /** Room kept for MG's fog light button: only when this SystemUI has one (#118) and it is not hidden by the overlay. */
    fun keepFogRoom(hasButton: Boolean, hidden: Boolean) = hasButton && !hidden

    /**
     * Vertical bar chosen in the settings (all screens); always in Grand affichage, where a bottom bar ate a quarter of
     * each place (study v4, A), and with the Simple home, whose three columns take the whole height (18/12).
     */
    fun vertical(context: Context): Boolean =
        (context as? PageActivity)?.simple == true || Prefs(context).let { it.verticalDock || it.homeStyle == 1 } || BigDisplay.on(context)

    /**
     * Right-hand drive: vertical bar on the right, at full height (the fog light button
     * stays on the left, handled by the car). Enabled when the reading of CAL_DRIVE_HDL_TYPE has been
     * confirmed on a right-hand drive car; "force_rhd" is used for screenshots.
     */
    fun rightSide(context: Context): Boolean {
        val sp = Prefs(context).raw
        if (sp.getBoolean("force_rhd", false)) return true
        when (Prefs(context).barSide) { 1 -> return false; 2 -> return true }   // side forced in the settings (#75)
        if (!RHD_ENABLED) return false
        // In cold start on the main thread, return cached side immediately (avoids up to 300 ms CarService stall)
        // and refresh asynchronously in the background.
        if (!BuildConfig.MOCK && Looper.myLooper() == Looper.getMainLooper() && sp.contains("rhd_cached")) {
            val cached = sp.getBoolean("rhd_cached", false)
            if (rhdRefreshRunning.compareAndSet(false, true)) {
                rhdExecutor.execute {
                    try {
                        val rhd = CarProps.rightHandDrive()
                        if (rhd != null && rhd != cached) sp.edit().putBoolean("rhd_cached", rhd).apply()
                    } finally {
                        rhdRefreshRunning.set(false)
                    }
                }
            }
            return cached
        }
        val rhd = CarProps.rightHandDrive()
        if (rhd != null) {
            if (sp.getBoolean("rhd_cached", false) != rhd || !sp.contains("rhd_cached")) sp.edit().putBoolean("rhd_cached", rhd).apply()
            return rhd
        }
        return sp.getBoolean("rhd_cached", false)
    }

    /**
     * The height the bottom dock takes from a page. The Vehicle and Energy cars are sized as with it whatever the bar
     * (#141, the owner 27/11: the smaller car looks better and leaves room around it), centred in what is left otherwise.
     */
    fun bottomRoomPx(context: Context): Int = if (vertical(context)) (96 * context.resources.displayMetrics.density).toInt() else 0

    /**
     * The "wide bar" setting (#67) gives exactly Grand affichage's bar, for who keeps the standard home and only wants
     * bigger menu buttons (28/11). In Grand affichage it adds nothing: the bar is already enlarged there.
     */
    fun barDp(context: Context): Int = Math.round(BAR_DP * wideFactor(context))

    /** How much the wide bar enlarges the bar and its icons: Grand affichage's own factor, 1 when that mode is on. */
    fun wideFactor(context: Context): Float =
        if (!wide(context) || BigDisplay.factor(context) > 1f) 1f else BigDisplay.DPI / 160f

    /** The wide bar: its setting, or the Simple home (on every page, so that the bar does not change size). */
    fun wide(context: Context): Boolean =
        (context as? PageActivity)?.simple == true || Prefs(context).let { it.wideBar || it.homeStyle == 1 }

    /**
     * The context the vertical bar is sized with: in Grand affichage, the enlarged one even on a screen kept at its normal
     * size (Settings, 20/11), so that the bar is the same as on home and does not jump when Settings opens.
     */
    fun sized(activity: Activity): Context =
        if (BigDisplay.on(activity) && BigDisplay.factor(activity) <= 1f) BigDisplay.wrap(activity, big = true) else activity

    /** Left free for the bar by a full width overlay: the bar and its margins, or the screen margin with the dock. */
    fun keyboardMarginDp(context: Context): Int =
        if (vertical(context)) barDp(context) + 24 else 16
}
