package app.mg4dash.system

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import app.mg4dash.BuildConfig

/**
 * SAIC's offline debug log (#111), the head unit's main writer: bdlogd copies the whole logcat to
 * /sdcard/logs/offlinelogs, 4 MB every 40 to 60 s, about 230 to 300 MB an hour (measured with storaged, uid root).
 *
 * Switched as SAIC's engineering app (com.saicmotor.diag, "HU log") switches it, read from its code:
 * - off: persist.sys.bdklogd and persist.sys.bdlogd to 0, then ctl.stop bdlogd_start;
 * - on: both to 1, persist.sys.bdlogd.list to "1:app;1:kernel", then ctl.start bdlogd_start.
 *
 * That app turns the log back on at each BOOT_COMPLETED, and the head unit boots at each start of the car, so with
 * the setting on MG4Dash checks again a few times after its start and turns it off each time it finds it on.
 * Logs already written are left alone (the "Limit the car's own system logs" setting trims them).
 *
 * In maintenance mode (the driver's or the crash guard's) the log is SAIC's again: switched back on, never off, until
 * MG4Dash is home again. MG4Dash's uninstall switches it back on too. The setting itself is never changed by these.
 */
object SaicLog {
    private const val TAG = "SaicLog"
    const val KEY = "saic_log_off"
    private const val APP = "persist.sys.bdlogd"
    private const val KERNEL = "persist.sys.bdklogd"
    private const val LIST = "persist.sys.bdlogd.list"
    private const val LIST_DEFAULT = "1:app;1:kernel"
    private const val SERVICE = "bdlogd_start"

    /**
     * Checks after MG4Dash's start: every 5 s for 2 min (SAIC's app turns the log back on about 20 s after MG4Dash's
     * start, 3.5 MB written before the 30 s check on 5/12), then at 5 and 10 min, then every half hour. A check that
     * finds the log off writes nothing, not even a log line.
     */
    internal val CHECKS_MS = LongArray(25) { it * 5_000L } + longArrayOf(300_000, 600_000)
    internal const val LATER_MS = 30 * 60_000L

    /** System properties, replaced in the tests. */
    interface Props {
        fun get(key: String): String
        fun set(key: String, value: String): Boolean
    }

    private const val SETPROP_WAIT_S = 2L

    private object SystemProps : Props {
        override fun get(key: String): String = try {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, key) as? String ?: ""
        } catch (_: Exception) { "" }

        override fun set(key: String, value: String): Boolean = try {
            val p = Runtime.getRuntime().exec(arrayOf("setprop", key, value))
            // Bounded: maintenance mode is also entered from the crash guard, which must reach SAIC home (06/12 review)
            val done = p.waitFor(SETPROP_WAIT_S, java.util.concurrent.TimeUnit.SECONDS)
            if (!done) { p.destroy(); Log.w(TAG, "setprop $key $value: no answer") }
            val exit = if (done) p.exitValue() else -1
            if (done && exit != 0) Log.w(TAG, "setprop $key $value: exit $exit ${p.errorStream.bufferedReader().readText().trim()}")
            exit == 0
        } catch (e: Exception) { Log.w(TAG, "setprop $key $value: ${e.message}"); false }
    }

    @Volatile internal var props: Props = SystemProps
    private var handler: Handler? = null

    /** This firmware has SAIC's log (both properties set): the setting is shown only then. */
    fun available(): Boolean = props.get(APP).isNotEmpty() && props.get(KERNEL).isNotEmpty()

    /** SAIC's log is switched on (either of its two parts). */
    fun running(): Boolean = props.get(APP) == "1" || props.get(KERNEL) == "1"

    fun wanted(context: Context): Boolean = Prefs(context).saicLogOff

    /** MG4Dash may switch the log off: the setting on, and not in maintenance mode. */
    private fun mayStop(context: Context): Boolean = wanted(context) && !Prefs(context).valetMode

    /** Maintenance mode entered ([on]) or left: the log back on while it lasts, off again after it if the setting is on. */
    fun maintenance(context: Context, on: Boolean) {
        if (on) {
            handler?.removeCallbacksAndMessages(null)
            if (wanted(context) && available() && !running()) turnOn("maintenance mode")
            else Log.i(TAG, "maintenance mode: SAIC log left as it is")
        } else {
            Log.i(TAG, "maintenance mode left: checks ${if (wanted(context)) "started again" else "not needed"}")
            check(context, "maintenance left"); start(context)
        }
    }

    /** [maintenance] off the calling thread: setprop and getprop can take up to [SETPROP_WAIT_S] s each. */
    fun maintenanceAsync(context: Context, on: Boolean) {
        val app = context.applicationContext
        Thread({ try { maintenance(app, on) } catch (e: Exception) { Log.w(TAG, "maintenance: ${e.message}") } }, "saic-log").start()
    }

    /** Before MG4Dash's uninstall: the log back on, whatever the setting (it stays saved but nothing reads it any more). */
    fun restoreForUninstall() {
        handler?.removeCallbacksAndMessages(null)
        if (available() && !running()) turnOn("before MG4Dash's uninstall")
    }

    /** At MG4Dash's start: with the setting on, the checks after start, then every half hour. */
    fun start(context: Context) {
        if (BuildConfig.MOCK || !mayStop(context) || !available()) return
        val app = context.applicationContext
        val h = handler ?: HandlerThread("saic-log").apply { start() }.let { Handler(it.looper) }.also { handler = it }
        h.removeCallbacksAndMessages(null)
        CHECKS_MS.forEach { at -> h.postDelayed({ check(app, "start +${at / 1000} s") }, at) }
        val later = object : Runnable {
            override fun run() { check(app, "every 30 min"); h.postDelayed(this, LATER_MS) }
        }
        h.postDelayed(later, CHECKS_MS.last() + LATER_MS)
    }

    /** The setting changed (Settings › System): saved, then the log switched at once. */
    fun setOff(context: Context, off: Boolean, why: String) {
        Prefs(context).saicLogOff = off
        Log.i(TAG, "setting ${if (off) "on (log off)" else "off (log on)"} ($why)")
        if (off) { check(context, why); start(context) }
        else {
            handler?.removeCallbacksAndMessages(null)
            if (available() && !running()) turnOn(why)
        }
    }

    /** With the setting on, turns SAIC's log off if it is on; true when it had to. */
    internal fun check(context: Context, why: String): Boolean {
        if (!mayStop(context) || !available() || !running()) return false
        Log.i(TAG, "SAIC log on ($why): turning it off")
        props.set(KERNEL, "0")
        props.set(APP, "0")
        props.set("ctl.stop", SERVICE)
        if (running()) Log.w(TAG, "SAIC log still on: app=${props.get(APP)}, kernel=${props.get(KERNEL)}")
        else Log.i(TAG, "SAIC log off")
        return true
    }

    private fun turnOn(why: String) {
        Log.i(TAG, "turning SAIC log back on ($why)")
        props.set(KERNEL, "1")
        props.set(APP, "1")
        props.set(LIST, LIST_DEFAULT)
        props.set("ctl.start", SERVICE)
        Log.i(TAG, "SAIC log ${if (running()) "on" else "still off: app=${props.get(APP)}, kernel=${props.get(KERNEL)}"}")
    }

    internal fun resetForTest() { handler?.removeCallbacksAndMessages(null); props = SystemProps }
}
