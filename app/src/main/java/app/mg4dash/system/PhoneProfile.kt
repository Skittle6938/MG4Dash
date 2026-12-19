package app.mg4dash.system

import android.content.Context

/**
 * Profiles, step 11: a phone paired with a profile switches to it at its first connection after a start. MG4Dash
 * listens to the phone's Bluetooth connection (calls, else music) and compares its address to the profiles' phones,
 * once per start; with two phones connected the one of the calls wins. A choice made by hand before (Settings, the
 * tile) is kept, and after that only a choice by hand changes the profile.
 */
object PhoneProfile {
    private const val TAG = "Profiles"
    @Volatile private var decided = false
    @Volatile private var started = false

    /** Whether to switch, and to which profile: null to stay. */
    internal fun choose(profiles: List<Profiles.Profile>, current: String, phones: List<String>, manual: Boolean, decided: Boolean, reapplyCurrent: Boolean = false): String? {
        if (decided || manual) return null
        val p = phones.firstNotNullOfOrNull { phone ->
            profiles.firstOrNull { it.phoneEnabled && it.phone.equals(phone, ignoreCase = true) }
        } ?: return null
        return p.id.takeIf { it != current || reapplyCurrent }
    }

    fun start(context: Context) {
        if (app.mg4dash.system.Maintenance.blocks(context, "PhoneProfile")) return
        if (started) return
        started = true
        val app = context.applicationContext
        val filter = android.content.IntentFilter().apply {
            addAction(android.bluetooth.BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction("android.bluetooth.headsetclient.profile.action.CONNECTION_STATE_CHANGED")
            addAction("android.bluetooth.a2dp-sink.profile.action.CONNECTION_STATE_CHANGED")
        }
        app.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: Context?, i: android.content.Intent?) {
                // The profiles settle a moment after the link: read them a little later
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ check(app, "Bluetooth") }, 3_000)
            }
        }, filter)
        check(app, "start")
    }

    /** The profile the car's start just applied (05/12): the same phone's profile is not applied twice. */
    @Volatile private var startApplied: String? = null

    /** The start profile is applied: a phone already connected is looked at now (#169, 05/12). */
    fun afterStart(context: Context, applied: String?) {
        startApplied = applied
        if (started) check(context.applicationContext, "after the start profile")
    }

    /** A paired phone may still bring its profile at this start. */
    fun mayCome(context: Context): Boolean = !decided && !Profiles.manualThisStart && Profiles.list(context).any { it.phoneEnabled }

    /** A phone connected now: its profile, once per start. */
    fun check(context: Context, why: String) {
        if (decided) return
        // The start profile still waits for the car link: the phone comes after it (afterStart), never during (05/12)
        if (Profiles.startPending) { Log.i(TAG, "phone check ($why) after the start profile"); return }
        val list = Profiles.list(context)
        if (list.none { it.phoneEnabled } || !BtAudio.phoneConnected()) return
        val current = Profiles.current(context).id
        val id = choose(list, current, BtAudio.connectedPhoneAddresses(), Profiles.manualThisStart, decided, reapplyCurrent = true) ?: return
        decided = true
        if (id == current && id == startApplied) { Log.i(TAG, "phone's profile already applied at the car's start ($why)"); return }
        if (id == current) {
            val hasPreset = ProfileCategory.values().any { it != ProfileCategory.DASHBOARD && Profiles.enabled(context, id, it) && Profiles.values(context, id, it).isNotEmpty() }
            if (!hasPreset) return
        }
        Log.i(TAG, "phone paired with a profile connected ($why)")
        Profiles.switchTo(context, id, "phone")
    }
}
