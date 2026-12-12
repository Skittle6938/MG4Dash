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
 * does not say; not in P within [WAIT_P_MS]: given up for this boot.
 *
 * In MG4Dash rather than the rescue: both have the system uid (the log, the restart), both start with the car, and
 * only MG4Dash reads the gear and the calls; a new link between the two apps would need both updated together.
 */
object SystemUiRace {
    private const val TAG = "SysUiRace"
    /** Settings.Global: the boot count of this boot's one restart. */
    const val KEY = "mg4dash_sysui_restart"
    private const val SYSUI = "com.android.systemui"
    internal const val WAIT_P_MS = 5 * 60_000L
    private const val POLL_MS = 5_000L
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

    enum class Step { NOTHING, WAIT, RESTART, GIVE_UP }

    /**
     * [loaded]: our overlay seen in SystemUI's memory (null: unreadable), a race the log shows that did no harm;
     * [parked]: the lever in P (null: unreadable, not P).
     */
    internal fun decide(
        raced: Boolean?, anyOverlayOn: Boolean, loaded: Boolean?, doneThisBoot: Boolean, maintenance: Boolean,
        parked: Boolean?, inCall: Boolean, waitedMs: Long,
    ): Step = when {
        raced != true || !anyOverlayOn || loaded == true || doneThisBoot || maintenance -> Step.NOTHING
        parked == true && !inCall -> Step.RESTART
        waitedMs >= WAIT_P_MS -> Step.GIVE_UP
        else -> Step.WAIT
    }

    /** At MG4Dash's start: looked at once for this boot, off the main thread. */
    fun start(context: Context) {
        if (BuildConfig.MOCK) return
        val app = context.applicationContext
        Thread({ try { run(app) } catch (e: Exception) { Log.w(TAG, "check: ${e.message}") } }, "sysui-race").start()
    }

    private fun run(c: Context) {
        val boot = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
        if (boot < 0 || done(c, boot)) return
        val lines = readLog() ?: run { Log.i(TAG, "log unreadable: nothing"); return }
        val raced = raced(lines) ?: return
        if (!raced) return
        val on = enabledOverlays()
        Log.i(TAG, "SystemUI started at ${lines.sysuiStart} s, the overlays registered at ${lines.overlaysCommit} s; enabled: $on")
        val began = android.os.SystemClock.elapsedRealtime()
        while (true) {
            val waited = android.os.SystemClock.elapsedRealtime() - began
            val parked = ReadyState.inPark()
            val call = try { app.mg4dash.ui.Fullscreen.inCall(c) } catch (_: Exception) { true }
            when (decide(true, on.isNotEmpty(), loaded(on), done(c, boot), Maintenance.on(c), parked, call, waited)) {
                Step.NOTHING -> { Log.i(TAG, "no restart (overlays loaded, maintenance or already done)"); return }
                Step.GIVE_UP -> { Log.i(TAG, "not in P (or in a call) for ${WAIT_P_MS / 60_000} min: no restart in this boot"); return }
                Step.WAIT -> Thread.sleep(POLL_MS)
                Step.RESTART -> { restart(c, boot, on); return }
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
