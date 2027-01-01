package app.mg4dash.ui.dock

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.widget.ImageView
import androidx.core.content.ContextCompat
import app.mg4dash.R
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Apps
import app.mg4dash.system.ConnectionToggle
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.Projection
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.ProjectionTileCard
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Toasts
import app.mg4dash.ui.Windows

/**
 * Handles the dock's projection button (Android Auto / CarPlay / custom app),
 * target picker dialog, MG4Link/MG4Play detection & connect extra, and struck-out disabled icon overlay.
 */
internal object ProjectionLauncher {
    /** Extra on MG4Link's launch intent asking it to connect the phone, as its Connect button does. */
    const val EXTRA_CONNECT = "mg4dash.connect"

    /** Like the stock launcher: the button opens Android Auto, CarPlay or any app. */
    fun pickAaTarget(activity: Activity, onDone: () -> Unit) {
        val choices = arrayOf(
            activity.getString(R.string.dock_aa_stock),
            activity.getString(R.string.dock_cp_stock),
            activity.getString(R.string.dock_other_app),
        )
        // App change: the one that was cut is first re-enabled
        fun choose(target: String?) {
            ConnectionToggle.restore(activity)
            Prefs(activity).dockAaTarget = target
            Themes.publish(activity)   // Radio Dash's bars follow the choice (MG4Radio #5)
            onDone()
        }
        Windows.pick(activity, activity.getString(R.string.dock_aa_pick), choices.toList()) { w ->
            when (w) {
                0 -> choose(null)
                1 -> choose(Apps.CARPLAY.flattenToString())
                else -> Shortcuts.pickApp(activity, activity.getString(R.string.dock_aa_pick)) { cn ->
                    if (cn != null) choose(cn.flattenToString())
                }
            }
        }.setOnDismissListener { Fullscreen.apply(activity) }
    }

    /** Connection cut: red icon, crossed out. */
    fun markOff(activity: Activity, icon: ImageView) {
        // Cut by an older version: being switched on again (at the start, or by the button itself)
        if (Prefs(activity).connectionOff != null || !ConnectionToggle.isOff(activity)) return
        val red = ContextCompat.getColor(activity, R.color.accent_danger)
        icon.setColorFilter(red)
        icon.foreground = StrikeDrawable(red, activity.resources.displayMetrics.density * 3f)
    }

    /** Diagonal line over an icon. */
    private class StrikeDrawable(color: Int, width: Float) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            strokeWidth = width
            strokeCap = Paint.Cap.ROUND
        }
        override fun draw(c: Canvas) {
            val b = bounds
            val i = b.width() * 0.08f
            c.drawLine(b.left + i, b.top + i, b.right - i, b.bottom - i, p)
        }
        override fun setAlpha(alpha: Int) { p.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
        @Suppress("OverridingDeprecatedMember")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    fun customAa(activity: Activity): ComponentName? {
        val p = Prefs(activity)
        val cn = p.dockAaTarget?.let { ComponentName.unflattenFromString(it) } ?: return null
        // DiAuto (com.drivehub.diauto.mg4) once had another name (app.mg4aa): the button follows whichever
        // of the two is installed if the other was uninstalled
        val twin = mapOf("com.drivehub.diauto.mg4" to "app.mg4aa", "app.mg4aa" to "com.drivehub.diauto.mg4")[cn.packageName]
        if (twin != null && activity.packageManager.getLaunchIntentForPackage(cn.packageName) == null) {
            activity.packageManager.getLaunchIntentForPackage(twin)?.component?.let {
                p.dockAaTarget = it.flattenToString()
                return it
            }
        }
        return cn
    }

    /** Opens the app of the Android Auto / CarPlay button (also one finger in from a side edge, EdgeSwipe). */
    fun openProjection(activity: Activity, done: () -> Unit = {}) = openProjection(activity, null, done)

    /** Opens the projection app, optionally preferring [preferred] (e.g. [Apps.CARPLAY] when tapping the CarPlay tile). */
    fun openProjection(activity: Activity, preferred: ComponentName?, done: () -> Unit = {}) {
        val custom = preferred ?: customAa(activity)
        if (custom != null && custom != Apps.CARPLAY) {
            Shortcuts.launch(activity, custom)
            done()
            return
        }
        // Stock Android Auto / CarPlay: with no phone connected, the screen stays black (#41).
        // Open the projection of the phone in session, or warn there is none.
        val fallback = custom ?: Apps.ANDROID_AUTO
        val wantCarPlay = custom == Apps.CARPLAY
        Thread {
            val s = Projection.session(activity)
            activity.runOnUiThread {
                val noPhone = s is Projection.Session.Read && s.target == null
                val directPkg = if (noPhone) openProjectionWithoutPhone(wantCarPlay, isMg4Link(activity), isMg4Play(activity)) else null
                when {
                    // MG4Link / MG4Play may be set not to connect at start: its own screen opens and, when it says it can,
                    // starts connecting the phone as its Connect button does (extra mg4dash.connect)
                    directPkg != null -> {
                        val launch = activity.packageManager.getLaunchIntentForPackage(directPkg)
                        if (launch != null) {
                            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            val connects = if (directPkg == Apps.CARPLAY.packageName) carPlayConnects(activity) else linkConnects(activity)
                            if (connects) launch.putExtra(EXTRA_CONNECT, true)
                            val appName = if (directPkg == Apps.CARPLAY.packageName) "MG4Play" else "MG4Link"
                            Log.i("Dock", "no phone: $appName opened${if (launch.hasExtra(EXTRA_CONNECT)) ", asked to connect" else ""}")
                            activity.startActivity(launch)
                        } else Toasts.show(activity, R.string.projection_no_phone)
                    }
                    noPhone -> Toasts.show(activity, R.string.projection_no_phone)
                    else -> {
                        val target = (s as? Projection.Session.Read)?.target ?: fallback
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
        if (Prefs(activity).connectionOff != null) ConnectionToggle.restore(activity)
        openProjection(activity, done)
    }

    /** MG4Link handles [EXTRA_CONNECT]: it says so with the meta-data of the same name set to true. */
    fun linkConnects(context: Context): Boolean = try {
        context.packageManager.getApplicationInfo(Apps.ANDROID_AUTO.packageName, PackageManager.GET_META_DATA)
            .metaData?.getBoolean(EXTRA_CONNECT, false) == true
    } catch (_: Exception) { false }

    /** MG4Play handles [EXTRA_CONNECT]: it says so with the meta-data of the same name set to true. */
    fun carPlayConnects(context: Context): Boolean = try {
        context.packageManager.getApplicationInfo(Apps.CARPLAY.packageName, PackageManager.GET_META_DATA)
            .metaData?.getBoolean(EXTRA_CONNECT, false) == true
    } catch (_: Exception) { false }

    /** No phone connected: MG4Link (not the stock AllGo app, nor CarPlay) opens its own screen instead of a message. */
    fun openLinkWithoutPhone(carPlay: Boolean, mg4Link: Boolean) = !carPlay && mg4Link

    /** No phone connected: MG4Play (not the stock AllGo CarPlay app) opens its own screen instead of a message. */
    fun openCarPlayWithoutPhone(carPlay: Boolean, mg4Play: Boolean) = carPlay && mg4Play

    /**
     * No phone connected: returns which projection package to open directly (MG4Link or MG4Play),
     * or null to show [R.string.projection_no_phone] (stock AllGo apps would stay black).
     */
    fun openProjectionWithoutPhone(carPlay: Boolean, mg4Link: Boolean, mg4Play: Boolean): String? = when {
        openLinkWithoutPhone(carPlay, mg4Link) -> Apps.ANDROID_AUTO.packageName
        openCarPlayWithoutPhone(carPlay, mg4Play) -> Apps.CARPLAY.packageName
        else -> null
    }

    /**
     * MG4Link installed in place of the stock Android Auto app (same package): told apart by its meta-data
     * mg4dash.shortcuts_pull, which the stock app does not have.
     */
    fun isMg4Link(context: Context): Boolean = try {
        context.packageManager.getApplicationInfo(Apps.ANDROID_AUTO.packageName, PackageManager.GET_META_DATA)
            .metaData?.containsKey("mg4dash.shortcuts_pull") == true
    } catch (_: Exception) { false }

    /**
     * MG4Play installed in place of the stock CarPlay app (same package): told apart by its meta-data
     * `mg4dash.shortcuts_pull` or its secondary-map tile service ([ProjectionTileCard.CARPLAY_ACTION]),
     * neither of which the stock AllGo CarPlay app has.
     */
    fun isMg4Play(context: Context): Boolean {
        val pm = context.packageManager
        val hasMeta = try {
            pm.getApplicationInfo(Apps.CARPLAY.packageName, PackageManager.GET_META_DATA)
                .metaData?.containsKey("mg4dash.shortcuts_pull") == true
        } catch (_: Exception) { false }
        if (hasMeta) return true
        return try {
            pm.resolveService(
                Intent(ProjectionTileCard.CARPLAY_ACTION).setPackage(Apps.CARPLAY.packageName),
                0,
            ) != null
        } catch (_: Exception) { false }
    }

    /** Choice of the Android Auto button for Radio Dash: 0 Android Auto, 1 CarPlay, 2 another app ([aaTargetApp]). */
    fun aaChoice(target: String?): Int = when {
        target == null -> 0
        target == Apps.CARPLAY.flattenToString() -> 1
        else -> 2
    }
}
