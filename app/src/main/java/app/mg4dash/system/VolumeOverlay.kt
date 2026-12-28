package app.mg4dash.system

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import app.mg4dash.BuildConfig

// SystemUI's names for the bar's views, A9's and the older ones'
private val A9_IDS = listOf("layout_root", "iv_volume_type", "tv_volume_type", "tv_volume_value", "seekbar_volume")
private val OLD_IDS = listOf("volume_dialog_digit", "volume_dialog_icon", "volume_dialog_label", "volume_dialog_progress")

/**
 * The car's volume bar emptied, MG4Dash drawing its own ([app.mg4dash.ui.VolumeBar], 19/12, the owner): a resource
 * overlay of SystemUI replaces the bar's layout with one that holds the same views at size 0 (overlay/volume, embedded in
 * the car version's assets, platform signed). SystemUI opens its bar as usual, with nothing in it.
 *
 * SystemUI looks the views up by number and casts them without a check, and its versions number them differently: a wrong
 * one is a crash of SystemUI (#113). So an overlay is enabled only on the very versions it was made with, every number
 * being theirs ([Variant], the same table as overlay/volume/gen.py); elsewhere the car keeps its bar. And a SystemUI that
 * goes down again and again once its bar is emptied gets it back for good ([refuse]).
 *
 * A9: SystemUI builds its bar once, so it is restarted at each change (the system bar blinks a second). The older ones
 * build it at each opening.
 */
object VolumeOverlay {
    private const val TAG = "VolumeOverlay"
    private const val SYSTEMUI = "com.android.systemui"
    internal const val BUNDLED_VERSION = 1L

    /** A SystemUI: its version and the numbers of the variant's ids, in order. */
    data class Known(val name: String, val numbers: List<Int>)

    /** [known]: each SystemUI the overlay holds. */
    enum class Variant(val pkg: String, val asset: String, val layout: String, val ids: List<String>, val known: List<Known>) {
        A9("app.mg4dash.overlay.volume", "overlay_volume_a9.apk", "dialog_volume", A9_IDS, listOf(
            Known("A9_Systemui_V1.0.0.222", listOf(0x7f08011a, 0x7f080103, 0x7f0801e5, 0x7f0801e6, 0x7f08016e)),    // SWI69 R45, SWI132 R43
            Known("A9_Systemui_V1.0.0.153", listOf(0x7f080116, 0x7f0800ff, 0x7f0801db, 0x7f0801dc, 0x7f080166)),    // SWI173, SWI86 R14
            Known("A9_Systemui_V1.0.0.141", listOf(0x7f08010c, 0x7f0800f5, 0x7f0801ce, 0x7f0801cf, 0x7f08015c)))),  // SWI131 R27
        SWI165("app.mg4dash.overlay.volume.swi165", "overlay_volume_swi165.apk", "layout_volume_dialog", OLD_IDS, listOf(
            Known("SystemUI.48101", listOf(0x7f080183, 0x7f080184, 0x7f080185, 0x7f080186)))),
        SWI68("app.mg4dash.overlay.volume.swi68", "overlay_volume_swi68.apk", "layout_volume_dialog", OLD_IDS, listOf(
            Known("1.0.0_EH32_SOP_2502201113", listOf(0x7f080184, 0x7f080185, 0x7f080186, 0x7f080187)))),  // R73
        SWI68R46("app.mg4dash.overlay.volume.swi68r46", "overlay_volume_swi68r46.apk", "layout_volume_dialog", OLD_IDS, listOf(
            Known("SystemUI.45091", listOf(0x7f07017e, 0x7f07017f, 0x7f070180, 0x7f070181)))),
        SWI133("app.mg4dash.overlay.volume.swi133", "overlay_volume_swi133.apk", "layout_volume_dialog", OLD_IDS, listOf(
            Known("1.0.0", listOf(0x7f0a0293, 0x7f0a0294, 0x7f0a0295, 0x7f0a0296)), // R30 (#264)
            Known("1.0.0_EH32_MCE24_SOP_20240227_2502201117", listOf(0x7f0a0293, 0x7f0a0294, 0x7f0a0295, 0x7f0a0296)))),  // R42
    }
    val PKGS = Variant.values().map { it.pkg }

    /** The overlay made with this SystemUI, its version [name] and [id] giving its numbers by type and name (0: none); null: the car keeps its bar. */
    internal fun match(name: String?, id: (String, String) -> Int): Variant? = if (name == null) null else
        Variant.values().firstOrNull { v -> id("layout", v.layout) != 0 && Known(name, v.ids.map { id("id", it) }) in v.known }

    /** A SystemUI's numbers, for the compatibility report: what a new one needs to be added. */
    internal fun numbers(id: (String, String) -> Int): String = listOf("dialog_volume" to A9_IDS, "layout_volume_dialog" to OLD_IDS)
        .filter { id("layout", it.first) != 0 }.joinToString("; ") { (l, ids) -> "$l " + ids.joinToString(" ") { "0x" + Integer.toHexString(id("id", it)) } }.ifEmpty { "no known layout" }

    private class Read(val name: String?, val variant: Variant?, val numbers: String)
    @Volatile private var read: Read? = null
    /** Tests: SystemUI's numbers, or a throw for an unreadable one. */
    @Volatile internal var idsForTest: ((String, String) -> Int)? = null

    /** Null while SystemUI cannot be read (a cold start), never kept. */
    private fun read(c: Context): Read? {
        read?.let { return it }
        return try {
            val id = idsForTest ?: c.packageManager.getResourcesForApplication(SYSTEMUI).let { r -> { type: String, name: String -> r.getIdentifier(name, type, SYSTEMUI) } }
            val name = c.packageManager.getPackageInfo(SYSTEMUI, 0).versionName
            Read(name, match(name, id), "$name, ${numbers(id)}").also { read = it; Log.i(TAG, "SystemUI's volume bar: ${it.numbers} → ${it.variant ?: "left to the car"}") }
        } catch (e: Exception) { Log.w(TAG, "SystemUI unreadable for now: ${e.message}"); null }
    }
    fun readable(c: Context) = read(c) != null
    fun variant(c: Context): Variant? = read(c)?.takeIf { it.variant != null && Prefs(c).raw.getString(REFUSED, null) != it.name }?.variant

    /** SystemUI's version which went down with its bar emptied: the car's own there, for good. */
    private const val REFUSED = "volume_overlay_refused"
    fun refuse(c: Context) {
        val name = read(c)?.name ?: return
        Log.w(TAG, "SystemUI $name goes down with its bar emptied: the car's own bar from now on")
        Prefs(c).raw.edit().putString(REFUSED, name).commit()
        app.mg4dash.ui.VolumeBar.settingChanged(c)
    }
    fun report(c: Context): String = read(c)?.let { "${it.numbers} (${it.variant ?: "car's bar kept"}${if (it.variant != null && variant(c) == null) ", refused" else ""})" } ?: "SystemUI unreadable"

    private val worker by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }

    /**
     * The car's bar emptied ([on]) or given back; one made for another SystemUI switched off in any case. SystemUI
     * unreadable for now: emptying waits, giving back does not.
     */
    fun apply(c: Context, on: Boolean, why: String) {
        if (BuildConfig.MOCK) return
        val app = c.applicationContext
        worker.execute { try { now(app, on, why) } catch (e: Throwable) { Log.w(TAG, "$why: ${(e.cause ?: e).message}") } }
    }

    /** The car's bar is emptied by the overlay of this SystemUI, read back from the system; false until then: ours would come on top of the car's. */
    @Volatile var active = false
        internal set
    /** The system gives the new resources to the processes a moment after the change: restarted before it, SystemUI would keep the old ones. */
    @Volatile internal var settleMs = 700L

    internal fun now(c: Context, on: Boolean, why: String) {
        if (on && !readable(c)) return
        val v = if (on) variant(c) else null
        val om = Overlays.manager() ?: return
        for (p in PKGS) if (p != v?.pkg && Overlays.enabled(om, p) == true) {
            Overlays.setEnabled(om, p, false); active = false; Log.i(TAG, "$p disabled ($why)")
            if (p == Variant.A9.pkg) { watching++; Thread.sleep(settleMs); SystemUiRace.kill(c, "the car's volume bar back") }
        }
        if (v == null) active = false
        if (v == null || !Overlays.ensureInstalled(c, v.pkg, v.asset, BUNDLED_VERSION, Result::class.java, TAG)) return
        if (Overlays.enabled(om, v.pkg) == true) { active = true; return }
        Overlays.setEnabled(om, v.pkg, true)
        Thread.sleep(settleMs)
        // Refused by the system: no restart for nothing, at this start nor at the next ones
        if (Overlays.enabled(om, v.pkg) != true) { active = false; Log.w(TAG, "${v.pkg} not enabled by the system ($why): the car's bar stays"); return }
        active = true; Log.i(TAG, "${v.pkg} enabled ($why)")
        if (v == Variant.A9 && SystemUiRace.kill(c, "the car's volume bar emptied")) watch(c)
    }

    private const val WATCH_S = 60
    /** One watch at a time: it ends when the bar is given back or emptied again. */
    @Volatile private var watching = 0

    /** SystemUI's process seen each second: more starts than the one MG4Dash asked for. Each further one it asks for counts afresh. */
    internal class Starts {
        private val seen = HashSet<Int>(); private var asked = -1
        fun goesDown(pid: Int?, asked: Int): Boolean {
            if (asked != this.asked) { this.asked = asked; seen.clear() }
            pid?.let { seen += it }
            // The process that ends may still be seen, then the one asked for
            return seen.size > 2
        }
    }
    /** SystemUI's process each second for a minute after it was restarted with its bar emptied. */
    private fun watch(c: Context) {
        val mine = ++watching
        Thread({
            val starts = Starts()
            for (i in 0 until WATCH_S) {
                if (mine != watching) return@Thread
                if (starts.goesDown(SystemUiRace.sysuiPid(), SystemUiRace.asked)) { refuse(c); return@Thread }
                Thread.sleep(1_000)
            }
            Log.i(TAG, "SystemUI stays up with its bar emptied")
        }, "volume-overlay-watch").start()
    }

    class Result : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)
            Log.i(TAG, "overlay install result: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            // Enabled only if still wanted
            if (status == PackageInstaller.STATUS_SUCCESS) app.mg4dash.ui.VolumeBar.settingChanged(context)
        }
    }

    internal fun resetForTests() { read = null; idsForTest = null; active = false; settleMs = 700L; watching++ }
}
