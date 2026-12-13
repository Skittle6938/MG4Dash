package app.mg4dash.system

import android.content.Context
import android.provider.Settings
import app.mg4dash.BuildConfig
import app.mg4dash.car.ReadyState

/**
 * 09/12: at that day's 17:14 start, Android started SystemUI 4 ms before it registered the overlays' paths (in
 * the 45 boots before, the overlays came 40 to 250 ms first), so SystemUI ran the whole trip without them: the car's
 * own fog light button and climate popup, both overlays still enabled. Seen in this boot's log (its two lines), with
 * one of our overlays enabled: SystemUI restarted once, in P and out of a call, so that it loads them (the system bar
 * blinks a second). Never in maintenance, at most once per boot (one write, the boot's number), nothing when the log
 * does not say.
 *
 * 13/12 (fog light button and the car's popup back after a pre-heat, and now and then without): the restart waited
 * 5 min at most for P, then gave up for the whole boot. A pre-heat (not READY, the gear maybe unreadable) or a drive
 * started at once lasted longer, and the driver had the trip without the overlays. Now the race found is kept for the
 * boot ([RACE_KEY]: a later MG4Dash start in it no longer depends on a log that rotated) and the restart waits as
 * long as it takes, for the first safe moment: in P, or not READY (the car cannot move), out of a call, never in
 * maintenance. Read every [POLL_MS] for [WAIT_P_MS], then every [SLOW_POLL_MS].
 *
 * In MG4Dash rather than the rescue: both have the system uid (the log, the restart), both start with the car, and
 * only MG4Dash reads the gear and the calls; a new link between the two apps would need both updated together.
 */
object SystemUiRace {
    private const val TAG = "SysUiRace"
    /** Settings.Global: the boot count of this boot's one restart. */
    const val KEY = "mg4dash_sysui_restart"
    private const val SYSUI = "com.android.systemui"
    /** Settings.Global: the boot count whose log showed the race. */
    const val RACE_KEY = "mg4dash_sysui_race"
    internal const val WAIT_P_MS = 5 * 60_000L
    internal const val POLL_MS = 5_000L
    internal const val SLOW_POLL_MS = 30_000L
    private const val VERIFY_MS = 15_000L

    /** Seconds since the boot of SystemUI's first start and of the overlays' registration; null when not in the log. */
    data class Lines(val sysuiStart: Double?, val overlaysCommit: Double?)

    private val START = Regex("""ActivityManager: Start proc \d+:com\.android\.systemui/""")
    private val COMMIT = Regex("""commit_sys_config_file: \[overlays,""")

    /** The first of each line in a log read with "-v monotonic" (seconds since the boot first). */
    internal fun parse(lines: Sequence<String>): Lines {
        var start: Double? = null; var commit: Double? = null
        for (l in lines) {
            if (start == null && START.containsMatchIn(l)) start = time(l)
            else if (commit == null && COMMIT.containsMatchIn(l)) commit = time(l)
            if (start != null && commit != null) break
        }
        return Lines(start, commit)
    }

    private fun time(l: String): Double? = l.trimStart().substringBefore(' ').toDoubleOrNull()

    /** Both lines this early or they are not the boot's (a buffer that rotated keeps only a later commit). */
    internal const val BOOT_S = 120.0

    /** True: SystemUI started before the overlays were registered; null: the log does not say. */
    internal fun raced(l: Lines): Boolean? {
        val s = l.sysuiStart ?: return null
        val c = l.overlaysCommit ?: return null
        if (s > BOOT_S || c > BOOT_S) return null
        return s < c
    }

    enum class Step { NOTHING, WAIT, RESTART }

    /**
     * [loaded]: our overlay seen in SystemUI's memory (null: unreadable), a race the log shows that did no harm;
     * [parked]: the lever in P, [ready]: READY on. Only values read count: null (a read that failed, a slow car link)
     * is never safe; not READY is not safe either with the lever read out of P.
     */
    internal fun decide(
        raced: Boolean?, anyOverlayOn: Boolean, loaded: Boolean?, doneThisBoot: Boolean, maintenance: Boolean,
        parked: Boolean?, ready: Boolean?, inCall: Boolean,
    ): Step = when {
        raced != true || !anyOverlayOn || loaded == true || doneThisBoot || maintenance -> Step.NOTHING
        !inCall && (parked == true || (ready == false && parked != false)) -> Step.RESTART
        else -> Step.WAIT
    }

    /** The pause before the next look: quick at first, then slow for as long as it takes. */
    internal fun pause(waitedMs: Long) = if (waitedMs < WAIT_P_MS) POLL_MS else SLOW_POLL_MS

    /** At MG4Dash's start: looked at once for this boot, off the main thread. */
    fun start(context: Context) {
        if (BuildConfig.MOCK) return
        val app = context.applicationContext
        Thread({ try { run(app) } catch (e: Exception) { Log.w(TAG, "check: ${e.message}") } }, "sysui-race").start()
    }

    private fun run(c: Context) {
        val boot = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
        if (boot < 0 || done(c, boot)) return
        // Kept for the boot: a later MG4Dash start in it does not read a log that may have rotated
        val known = Settings.Global.getString(c.contentResolver, RACE_KEY) == boot.toString()
        if (!known) {
            val lines = readLog() ?: run { Log.i(TAG, "log unreadable: nothing"); return }
            val raced = raced(lines) ?: return
            if (!raced) return
            Settings.Global.putString(c.contentResolver, RACE_KEY, boot.toString())
            Log.i(TAG, "SystemUI started at ${lines.sysuiStart} s, the overlays registered at ${lines.overlaysCommit} s")
        } else Log.i(TAG, "race of this boot already found (boot $boot)")
        val began = android.os.SystemClock.elapsedRealtime()
        var last: String? = null
        while (true) {
            val waited = android.os.SystemClock.elapsedRealtime() - began
            val on = enabledOverlays()
            val parked = ReadyState.inPark()
            val ready = ReadyState.ready()
            val call = try { app.mg4dash.ui.Fullscreen.inCall(c) } catch (_: Exception) { true }
            when (decide(true, on.isNotEmpty(), loaded(on), done(c, boot), Maintenance.on(c), parked, ready, call)) {
                Step.NOTHING -> { Log.i(TAG, "no restart (overlays loaded or off, maintenance or already done)"); return }
                Step.RESTART -> { restart(c, boot, on); return }
                Step.WAIT -> {
                    val why = "waiting: P $parked, READY $ready, call $call, enabled $on"
                    if (why != last) { Log.i(TAG, why); last = why }
                    Thread.sleep(pause(waited))
                }
            }
        }
    }

    private fun done(c: Context, boot: Int) = Settings.Global.getString(c.contentResolver, KEY) == boot.toString()

    private fun readLog(): Lines? = try {
        val p = ProcessBuilder("logcat", "-d", "-b", "main,system,events", "-v", "monotonic", "-s", "ActivityManager:I", "commit_sys_config_file:I")
            .redirectErrorStream(true).start()
        val l = p.inputStream.bufferedReader().useLines { parse(it) }
        p.waitFor(); l
    } catch (e: Exception) { Log.w(TAG, "logcat: ${e.message}"); null }

    private fun enabledOverlays(): List<String> {
        val om = Overlays.manager() ?: return emptyList()
        return listOf(FogOverlay.PKG, HvacPopupOverlay.PKG).filter { Overlays.enabled(om, it) == true }
    }

    private fun sysuiPid(): Int? = try {
        java.io.File("/proc").listFiles()?.firstNotNullOfOrNull { d ->
            d.name.toIntOrNull()?.takeIf { (try { java.io.File(d, "cmdline").readText() } catch (_: Exception) { "" }).trimEnd('\u0000') == SYSUI }
        }
    } catch (_: Exception) { null }

    /** Whether SystemUI's process has one of [pkgs]'s files mapped; null when its memory map is unreadable. */
    private fun loaded(pkgs: List<String>): Boolean? {
        val pid = sysuiPid() ?: return null
        val maps = try { java.io.File("/proc/$pid/maps").readText() } catch (_: Exception) { return null }
        if (maps.isEmpty()) return null
        return pkgs.any { maps.contains("/$it-") }
    }

    private fun restart(c: Context, boot: Int, on: List<String>) {
        // Written before the restart: never a second one in this boot, whatever happens next
        Settings.Global.putString(c.contentResolver, KEY, boot.toString())
        val before = sysuiPid()
        try {
            val uid = c.packageManager.getApplicationInfo(SYSUI, 0).uid
            val am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
            am.javaClass.getMethod("killApplicationProcess", String::class.java, Int::class.javaPrimitiveType).invoke(am, SYSUI, uid)
            Log.i(TAG, "SystemUI restarted (pid $before) to load the overlays")
        } catch (e: Exception) { Log.w(TAG, "restart: ${(e.cause ?: e).message}"); return }
        Thread.sleep(VERIFY_MS)
        val after = sysuiPid()
        Log.i(TAG, "SystemUI back: pid $after${if (after == before) " (same process!)" else ""}, overlays loaded ${loaded(on)}")
    }
}
