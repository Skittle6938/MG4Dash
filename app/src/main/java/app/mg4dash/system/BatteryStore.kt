package app.mg4dash.system

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import app.mg4dash.energy.BatteryByVoltage
import app.mg4dash.energy.SharedBattery

/**
 * The battery shared with MG4Link (Settings.Global [SharedBattery.KEY]); the key rules as soon as it can be read.
 * Dash keeps a copy ([COPY]) for when it can't be. Writes: one at the voltage decision, one per hand choice, one at
 * the take-over of an older choice, one when an NMC is made sure of ([NMC_SEEN], Dash's own, never in the key), and
 * Dash's settings following the key's changes; nothing periodic. In maintenance only the user's hand choice is
 * written (the key is read live, so what's used stays right; the rest is caught up at the next normal start).
 * [COPY] and [NMC_SEEN] belong to this car (SettingsBackup.LOCAL); [TAKEN_OVER] is cleared by a restore.
 */
object BatteryStore {
    const val COPY = "battery_shared_copy"
    const val TAKEN_OVER = "battery_shared_taken_over"
    const val NMC_SEEN = "battery_nmc_seen"
    private const val TAG = "BatteryStore"

    fun read(c: Context): SharedBattery.Read = try {
        SharedBattery.read(Settings.Global.getString(c.contentResolver, SharedBattery.KEY), false)
    } catch (_: Exception) { SharedBattery.Read.Unreadable }

    fun copy(c: Context): SharedBattery.Entry? = SharedBattery.parse(Prefs(c).raw.getString(COPY, null))

    fun chosen(c: Context): Int? = Prefs(c).raw.let { if (it.contains("battery_model")) it.getInt("battery_model", 51) else null }

    /** An NMC of unknown size made sure of (on any run): 64 used meanwhile where the firmware's default is 51. */
    fun nmcSeen(c: Context): Boolean = Prefs(c).raw.getBoolean(NMC_SEEN, false)

    /** The battery used by Dash. */
    fun used(c: Context): Int = SharedBattery.used(read(c), copy(c), chosen(c),
        BatteryByVoltage.meanwhile(nmcSeen(c), Prefs.defaultBatteryModel(Firmware.gen)))

    /** A 51 kWh made sure of: shared, chosen by hand or told by the voltage. The one used meanwhile does not count. */
    fun is51(c: Context): Boolean = SharedBattery.used(read(c), copy(c), chosen(c), meanwhile = 0) == 51

    fun mayDetect(c: Context) = SharedBattery.mayDetect(read(c), copy(c), chosen(c))

    /**
     * Written to the key; [byUser]: the user's own gesture, written in maintenance too. The copy follows the key as
     * read back: a write that didn't take leaves the copy alone (else "key absent with a copy" would read as a reset).
     */
    private fun write(c: Context, e: SharedBattery.Entry, byUser: Boolean = false) {
        if (!byUser && Maintenance.blocks(c, TAG)) return
        try { Settings.Global.putString(c.contentResolver, SharedBattery.KEY, e.toString()) } catch (t: Throwable) { Log.w(TAG, "key not written: $t") }
        val back = read(c)
        if (back is SharedBattery.Read.Present && back.entry == e) {
            Prefs(c).raw.edit().putString(COPY, e.toString()).apply()
            Log.i(TAG, "written $e")
        } else Log.w(TAG, "key not as written ($e), read back $back: copy left alone")
    }

    /** The user chose [kwh] on the Energy page. */
    fun choose(c: Context, kwh: Int): Unit = synchronized(this) {
        Prefs(c).raw.edit().putInt("battery_model", kwh).apply()
        write(c, SharedBattery.Entry(kwh, manual = true, byLink = false), byUser = true)
    }

    /** The voltage decided [kwh]: written only when nothing is known yet. A 51 drops an NMC kept before. */
    fun detected(c: Context, kwh: Int): Unit = synchronized(this) {
        if (!mayDetect(c) || Maintenance.blocks(c, TAG)) return
        write(c, SharedBattery.Entry(kwh, manual = false, byLink = false))
        if (kwh == 51 && nmcSeen(c)) Prefs(c).raw.edit().remove(NMC_SEEN).apply()
    }

    /** The voltage made sure of an NMC (size not told yet): kept once, in Dash's settings only. */
    fun markNmc(c: Context) {
        if (nmcSeen(c) || Maintenance.blocks(c, TAG)) return
        Prefs(c).raw.edit().putBoolean(NMC_SEEN, true).apply()
        Log.i(TAG, "NMC kept, size not known yet")
    }

    @Volatile private var started = false

    /** At start: the one-time take-over of an older choice, the key followed, then its changes. */
    fun start(c: Context) {
        if (started) return
        started = true
        val app = c.applicationContext ?: c
        takeOver(app)
        follow(app)
        try {
            app.contentResolver.registerContentObserver(Settings.Global.getUriFor(SharedBattery.KEY), false,
                object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) = follow(app)
                })
        } catch (t: Throwable) { Log.w(TAG, "not followed: $t") }
    }

    /** Once (again after a settings restore): an older hand choice written as "…;manual;dash;old". */
    internal fun takeOver(c: Context): Unit = synchronized(this) {
        val sp = Prefs(c).raw
        if (sp.getBoolean(TAKEN_OVER, false) || Maintenance.blocks(c, TAG)) return
        val key = read(c)
        if (key == SharedBattery.Read.Unreadable) return   // tried again at the next start
        SharedBattery.takeOver(chosen(c), (key as? SharedBattery.Read.Present)?.entry)?.let { write(c, it) }
        sp.edit().putBoolean(TAKEN_OVER, true).apply()
    }

    /** Dash's settings following the key ([SharedBattery.follow]); nothing in maintenance. */
    internal fun follow(c: Context): Unit = synchronized(this) {
        if (Maintenance.blocks(c, TAG)) return
        val sp = Prefs(c).raw
        val f = SharedBattery.follow(read(c), copy(c), sp.getBoolean(TAKEN_OVER, false)) ?: return
        val e = sp.edit()
        var changed = false
        val copyText = f.copy?.toString()
        if (sp.getString(COPY, null) != copyText) { if (copyText == null) e.remove(COPY) else e.putString(COPY, copyText); changed = true }
        if (f.chosen != null && chosen(c) != f.chosen) { e.putInt("battery_model", f.chosen); changed = true }
        if (f.clearChosen && sp.contains("battery_model")) { e.remove("battery_model"); changed = true }
        if (changed) { e.apply(); Log.i(TAG, "followed the key: copy $copyText, choice ${f.chosen ?: if (f.clearChosen) "cleared" else "kept"}") }
    }

    fun reportText(c: Context, readings: Int, last: String, series: String): String {
        val key = when (val r = read(c)) { is SharedBattery.Read.Present -> r.entry.toString(); SharedBattery.Read.Absent -> "absent"; else -> "unreadable" }
        return "key $key; copy ${copy(c) ?: "none"}; used ${used(c)}; readings $readings; last $last; series $series; " +
            "nmc kept ${if (nmcSeen(c)) "yes" else "no"}; setting ${if (chosen(c) != null) "manual" else "auto"}"
    }
}
