package app.mg4dash.system

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import app.mg4dash.MainActivity
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState

/**
 * The page opened when the car starts (#239), the profile's own choice, home by default. Once per start of the head unit,
 * and only over home left alone: anything the driver touches, Android Auto or a call ends it, the camera or another screen
 * makes it wait. The Home button still goes home.
 */
object StartPage {
    private const val TAG = "StartPage"
    /** In the order of the menu: no Apps nor Settings. */
    val PAGES = listOf(WheelPage.HOME, WheelPage.CLIMATE, WheelPage.ENERGY, WheelPage.VEHICLE, WheelPage.SOUND, WheelPage.PHONE, WheelPage.TRIPS)
    private const val BOOT_KEY = "start_page_boot"
    /** Past this, the driver is using home: no page comes over it. */
    internal const val WINDOW_MS = 60_000L
    /** Home in front this long: the SAIC launcher is opened for a moment over it at each start. */
    internal const val STEADY_MS = 2_000L
    private const val STEP_MS = 500L

    /** Any other value (a backup written by hand): home. */
    fun chosen(p: Prefs): WheelPage = PAGES.find { it.name == p.startPage } ?: WheelPage.HOME

    internal enum class Step { WAIT, OPEN, OVER }

    /** [profileComing]: the profile of the car's start is not applied yet. [plugPage]: the cable is in and opens its own page (#240). */
    internal data class Seen(val now: Long, val page: WheelPage, val homeInFront: Boolean, val profileComing: Boolean = false,
        val touched: Boolean = false, val projection: Boolean = false, val call: Boolean = false, val plugPage: Boolean = false)

    /** The decision alone, no Android call in it. [Seen.now] counts from MG4Dash's start. */
    internal class Watch {
        private var homeSince: Long? = null
        fun step(s: Seen): Step {
            if (s.touched || s.projection || s.call || s.plugPage || s.now > WINDOW_MS) return Step.OVER
            if (!s.homeInFront) { homeSince = null; return Step.WAIT }
            val since = homeSince ?: s.now.also { homeSince = it }
            // Home chosen: still watched, a paired phone's profile may come with a page of its own
            if (s.profileComing || s.page == WheelPage.HOME || s.now - since < STEADY_MS) return Step.WAIT
            return Step.OPEN
        }
    }

    @Volatile private var touched = false
    /** The driver touched home: it stays. */
    fun homeTouched() { touched = true }

    private fun boot(c: Context) = try { Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT) } catch (_: Exception) { null }

    /** Null when the start is not known: no page rather than one at each restart of MG4Dash. */
    internal fun newStart(c: Context, boot: Int? = boot(c)): Boolean = boot != null && DataFiles.live(c).getInt(BOOT_KEY, -1) != boot
    internal fun over(c: Context, boot: Int? = boot(c)) { boot?.let { DataFiles.live(c).edit().putInt(BOOT_KEY, it).apply() } }

    fun start(context: Context) {
        val app = context.applicationContext
        if (Maintenance.blocks(app, "StartPage") || !newStart(app)) return
        val prefs = Prefs(app); val watch = Watch(); val main = Handler(Looper.getMainLooper())
        val t0 = SystemClock.elapsedRealtime()
        touched = false
        main.postDelayed(object : Runnable {
            override fun run() {
                val page = chosen(prefs)
                val step = try { watch.step(seen(app, prefs, page, SystemClock.elapsedRealtime() - t0)) }
                    catch (e: Exception) { Log.w(TAG, "${e.message}"); Step.OVER }
                if (step == Step.WAIT) { main.postDelayed(this, STEP_MS); return }
                over(app)
                if (step == Step.OVER) { if (page != WheelPage.HOME) Log.i(TAG, "${page.name} not opened: home stays"); return }
                Log.i(TAG, "car start: ${page.name}")
                app.startActivity(Intent(app, page.screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            }
        }, STEP_MS)
    }

    @Suppress("DEPRECATION")
    private fun seen(c: Context, prefs: Prefs, page: WheelPage, now: Long): Seen {
        val top = (c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getRunningTasks(1).firstOrNull()?.topActivity
        return Seen(now, page, homeInFront = top?.className == MainActivity::class.java.name, profileComing = Profiles.startPending, touched = touched,
            projection = WheelShortcuts.projectionInFront(top?.packageName, WheelShortcuts.projectionPackages(c)),
            call = app.mg4dash.ui.Fullscreen.inCall(c),
            plugPage = prefs.plugEnergyPage && VehicleState.isPlugged(CarBridge.state.value.chargeStatus))
    }
}
