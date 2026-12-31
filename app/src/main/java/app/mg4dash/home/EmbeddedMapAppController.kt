package app.mg4dash.home

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.system.Log
import app.mg4dash.ui.Dock
import app.mg4dash.ui.EmbeddedApp
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.Toasts

/** Manages an external app embedded inside the map card's virtual display. */
internal class EmbeddedMapAppController(private val host: MainActivity) {

    /** App embedded in the map widget (#41, trial) and its component. */
    var view: ViewGroup? = null
        private set
    var component: ComponentName? = null
        private set
    var pendingRebuild = false

    fun relaunchOnResize(pkg: String): Boolean = pkg.startsWith("com.shihab.diplay")

    fun rebuildMapApp() {
        if (host.currentPage != Dock.Page.HOME) {
            pendingRebuild = true
            return
        }
        pendingRebuild = false
        dropMapApp()
        applyMapApp(host.isShown(Card.MAP) || host.floatHost.mapDetached)
        host.frameOf(Card.MAP)?.let { host.touchCoordinator.updateToggle(it) }
    }

    /** The map's app leaves (its virtual display with it); [applyMapApp] starts it again. */
    fun dropMapApp() {
        view?.let { EmbeddedApp.release(it); host.b.mapCard.removeView(it) }
        view = null
        component = null
    }

    /** Map app chosen, gone or failed: the map card follows. */
    fun refreshMap() {
        host.frameOf(Card.MAP)?.let { host.showFrame(it) } ?: applyMapApp(false)
    }

    /** If the map's app came in front of the home screen (on the main screen), bring home back in front. */
    private fun reclaimFromApp(pkg: String) {
        try {
            val am = host.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            @Suppress("DEPRECATION")
            val top = am.getRunningTasks(1).firstOrNull() ?: return
            if (top.topActivity?.packageName == pkg && top.id != host.taskId) {
                am.moveTaskToFront(host.taskId, 0)
                Log.i("MapApp", "$pkg came in front of home: home brought back to front")
            }
        } catch (e: Throwable) {
            Log.w("MapApp", "reclaim: ${e.message}")
        }
    }

    /**
     * Chosen app that does not fit in the map (Camera…): it closes at once or never
     * starts, and the map stayed black (#66). 6 s after launch, with no task of this app, go
     * back to the OpenStreetMap map.
     */
    private fun checkMapAppAlive(cn: ComponentName) {
        host.b.mapCard.postDelayed({
            if (component != cn || view?.isAttachedToWindow != true) return@postDelayed
            val alive = try {
                @Suppress("DEPRECATION")
                (host.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getRunningTasks(50)
                    .any { it.baseActivity?.packageName == cn.packageName || it.topActivity?.packageName == cn.packageName }
            } catch (_: Throwable) {
                true
            }
            if (!alive) {
                Log.i("MapApp", "${cn.packageName} not running in the map card: back to the map")
                Toasts.show(host, R.string.map_app_failed, long = true)
                host.prefs.mapApp = null
                refreshMap()
            }
        }, 6_000)
    }

    /** Map app still installed? (uninstalled, the map stayed black with no long press, #54) */
    fun mapAppInstalled(cn: ComponentName): Boolean =
        try {
            host.packageManager.getActivityInfo(cn, 0)
            true
        } catch (_: Exception) {
            false
        }

    fun applyMapApp(show: Boolean) {
        var cn = host.prefs.mapApp?.let { ComponentName.unflattenFromString(it) }
        if (cn != null && !mapAppInstalled(cn)) {
            Log.i("MapApp", "${cn.packageName} uninstalled: back to the map")
            Toasts.show(host, R.string.map_app_unavailable, long = true)
            host.prefs.mapApp = null
            cn = null
        }
        if (cn != component) {
            view?.let { host.b.mapCard.removeView(it) }
            view = null
            component = null
        }
        EmbeddedApp.immersive(host, cn?.packageName)
        if (cn == null) {
            setBuiltinMapVisible(true)
            pendingRebuild = false
            host.frameOf(Card.MAP)?.let { host.touchCoordinator.updateToggle(it) }
            return
        }
        if (view == null) {
            // Brought back to the map's size only a few seconds after the actual launch
            // (at car start, the virtual display sometimes takes more than 10 s to be ready)
            var created: View? = null
            val relaunches = relaunchOnResize(cn.packageName)
            val v = EmbeddedApp.create(host, cn) {
                if (!relaunches) created?.let { av ->
                    av.postDelayed({ if (av.isAttachedToWindow) av.layoutParams = FrameLayout.LayoutParams(-1, -1) }, 5000)
                }
                checkMapAppAlive(cn)
            }
            if (v == null) {
                setBuiltinMapVisible(true)
                Toasts.show(host, R.string.map_app_unavailable, long = true)
                host.prefs.mapApp = null
                host.frameOf(Card.MAP)?.let { host.touchCoordinator.updateToggle(it) }
                return
            }
            // Above the map and its buttons, under the switch button
            // Created first at screen width (then brought back to the map): Android sets the size of
            // the app's surface from its virtual display at creation; created at the size
            // of the map, the app then stayed cut off on the right in full screen
            val screenW = host.resources.displayMetrics.widthPixels
            host.b.mapCard.addView(v, FrameLayout.LayoutParams(if (relaunches) -1 else screenW, -1))
            created = v
            view = v
            component = cn
            // Home rebuilt (day / night theme…): the old virtual display disappears and Android
            // brings the app to the foreground, in full screen. Take back control: the new map
            // can then get it back.
            for (delay in longArrayOf(800, 1800, 3000, 4500)) v.postDelayed({ reclaimFromApp(cn.packageName) }, delay)
        }
        // Keep the built-in OpenStreetMap and its controls hidden behind an embedded app so
        // moving/resizing the ActivityView SurfaceView (e.g. #273 5-finger 16:9 flip) never flashes OSM through.
        setBuiltinMapVisible(false)
        view?.visibility = if (show) View.VISIBLE else View.GONE
        // Its SurfaceView too (30/11): on Android 9 it follows only its own visibility, so the hidden app's surface came
        // through the card shown at the same place (the Android Auto card); the app keeps running on its virtual display
        view?.let { EmbeddedApp.surfaceShown(it, show && host.currentPage == Dock.Page.HOME) }
        // At rest, the swipes over an embedded app change card (#44)
        host.frameOf(Card.MAP)?.let { host.touchCoordinator.updateToggle(it) }
    }

    /** Hide or restore the built-in OpenStreetMap views inside [host.b.mapCard] while an embedded app owns it. */
    internal fun setBuiltinMapVisible(visible: Boolean) {
        val vis = if (visible) View.VISIBLE else View.INVISIBLE
        val mapCard = host.b.mapCard
        for (i in 0 until mapCard.childCount) {
            val child = mapCard.getChildAt(i)
            if (child === view || child === host.navBanner) continue
            if (child === host.b.mapEmpty) {
                if (!visible) child.visibility = View.GONE
                continue
            }
            child.visibility = vis
        }
        if (visible) {
            val mapShown = host.isShown(Card.MAP) || host.floatHost.mapDetached
            val loc = app.mg4dash.map.LocationRepo.location.value
            host.b.mapEmpty.visibility = if (mapShown && (loc == null || !host.mapCard.available)) View.VISIBLE else View.GONE
        }
    }

    fun onResumeCheck() {
        component?.let { if (!mapAppInstalled(it)) refreshMap() }
    }

    fun onLeaveHome() {
        view?.let { EmbeddedApp.surfaceShown(it, false) }
    }

    fun onRestoreHomeOverlays() {
        view?.let { EmbeddedApp.surfaceShown(it, host.isShown(Card.MAP) || host.floatHost.mapDetached) }
        if (pendingRebuild && host.currentPage == Dock.Page.HOME) host.b.mapCard.post { rebuildMapApp() }
    }
}
