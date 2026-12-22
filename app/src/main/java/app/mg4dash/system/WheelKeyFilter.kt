package app.mg4dash.system

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import app.mg4dash.BuildConfig
import app.mg4dash.climate.ClimatePopup
import app.mg4dash.climate.WheelCentre
import java.util.concurrent.ConcurrentHashMap

/**
 * The wheel's keys before the car's apps, by an accessibility service that reads nothing of the screen:
 * - MG4Dash's climate pop-up open, the joystick is its own ([ClimatePopup], #255). The wheel's keys enter Android by SAIC's
 *   own way into InputReader (a D-Bus message, no Linux input device), the same on every firmware read (SWI68, 69, 86, 131, 132,
 *   133, 173), then by this filter; only after it does PhoneWindowManager broadcast them to the car's apps
 *   (com.saic.keyevent.hardkey.report). A key taken here is never broadcast: neither the volume nor the station moves;
 * - a star learnt before 18/12, on firmwares which route it through Android's foreground key handling: only that device
 *   and scan/key code (the button that learnt them is gone), kept even with no action on the star.
 * MG4Dash switches it on by itself, only while a "*" opens its pop-up ([ensure]).
 */
class WheelKeyFilter : AccessibilityService() {
    private val held = ConcurrentHashMap<String, WheelSide>()

    /** Its calls on their own thread: the main thread, busy drawing, would make each key of the car wait for it. */
    override fun getMainLooper(): Looper = if (BuildConfig.MOCK) super.getMainLooper() else thread.looper

    override fun onServiceConnected() {
        serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS }
        connected = true
        Log.i(TAG, "key filter running")
        ClimatePopup.filterRuns(this)
    }

    override fun onUnbind(intent: Intent?): Boolean { stopped(); return super.onUnbind(intent) }

    override fun onDestroy() {
        stopped()
        held.clear()
        super.onDestroy()
    }

    private fun stopped() {
        if (!connected) return
        connected = false
        Log.i(TAG, "key filter stopped")
        ClimatePopup.filterGone(this)
    }

    override fun onInterrupt() {}
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return false
        val down = event.action == KeyEvent.ACTION_DOWN
        if (wheelKey(event.keyCode, down)) return true
        val device = event.device ?: return false
        val token = "${device.descriptor}/${event.keyCode}/${event.scanCode}"
        return physicalKey(token, down, event.repeatCount, event.isLongPress)
    }

    /** The joystick's keys: noted as seen, and taken when they are the climate pop-up's. */
    internal fun wheelKey(code: Int, down: Boolean): Boolean {
        if (code !in WheelCentre.KEY_UP..WheelCentre.KEY_CENTRE) return false
        seen(this)
        return ClimatePopup.key(code, down)
    }

    internal fun physicalKey(token: String, down: Boolean, repeats: Int, long: Boolean): Boolean {
        val taken = held[token]
        if (taken != null) {
            if (!down) held.remove(token)
            report(taken, down, long)
            return true
        }
        if (!down || repeats != 0 || Prefs(this).valetMode) return false
        val side = WheelSide.values().firstOrNull { mapping(this, it) == token } ?: return false
        if (!WheelShortcuts.assigned(this, side)) return false
        held[token] = side
        report(side, true, false)
        return true
    }

    /** The stars' presses are followed on MG4Dash's main thread. */
    private fun report(side: WheelSide, down: Boolean, long: Boolean) {
        if (Looper.myLooper() == Looper.getMainLooper()) WheelShortcuts.report(this, side, down, long)
        else main.post { WheelShortcuts.report(this, side, down, long) }
    }

    companion object {
        private const val TAG = "WheelKeys"
        @Volatile var connected = false
            internal set
        private val thread by lazy { HandlerThread("wheel-keys", android.os.Process.THREAD_PRIORITY_DISPLAY).apply { start() } }
        private val main = Handler(Looper.getMainLooper())
        private fun prefs(c: Context) = c.getSharedPreferences("mg4_wheel_hardware", Context.MODE_PRIVATE)
        private fun key(s: WheelSide) = "input_${Firmware.gen}_${s.name}"
        private fun mapping(c: Context, s: WheelSide) = prefs(c).getString(key(s), null)
        fun routes(c: Context, s: WheelSide) = connected && mapping(c, s) != null

        // ---- This car's joystick comes through the filter ----
        private const val SEEN = "joystick_seen"
        /** Seen in this run, [ClimatePopup.keysSeen] told. */
        @Volatile internal var seen = false

        private fun seen(c: Context) {
            if (seen || proven(c)) return
            seen = true
            ClimatePopup.keysSeen(c)
        }

        /** It was seen here once, with this firmware. */
        fun proven(c: Context): Boolean = prefs(c).getString(SEEN, null) == Firmware.version
        internal fun prove(c: Context) = prefs(c).edit().putString(SEEN, Firmware.version).apply()

        // ---- Switched on and off in Android's list of accessibility services ----
        /** MG4Dash itself switched it on: only then does it switch it off. */
        private const val BY_DASH = "filter_by_dash"

        /** On while a "*" opens MG4Dash's climate pop-up, off otherwise. Off the main thread. */
        fun ensure(context: Context) = switch(context.applicationContext, ClimatePopup.filterNeeded(context))
        /** Off whatever the settings say (maintenance mode, uninstall). */
        fun switchOff(context: Context) = switch(context.applicationContext, false)

        /** In Android's list and yet not running: out of it and in again. Off the main thread. */
        internal fun again(context: Context) {
            val c = context.applicationContext
            try {
                val cr = c.contentResolver
                list(Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), me(c), false)?.let {
                    Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, it)
                    Thread.sleep(if (BuildConfig.MOCK) 0 else 500)
                }
            } catch (e: Exception) { Log.w(TAG, "key filter off and on: ${e.message}") }
            ensure(c)
        }

        private fun me(c: Context) = ComponentName(c, WheelKeyFilter::class.java)

        /** The list [current] with [me] in it or out of it, the other apps' services as they are; null: nothing to change. */
        internal fun list(current: String?, me: ComponentName, on: Boolean): String? {
            val all = current.orEmpty().split(':').filter { it.isNotBlank() }
            val mine = all.filter { ComponentName.unflattenFromString(it) == me }
            return when {
                on == mine.isNotEmpty() -> null
                on -> all + me.flattenToString()
                else -> all - mine.toSet()
            }?.joinToString(":")
        }

        @Synchronized private fun switch(c: Context, on: Boolean) {
            // A learnt star needs it too; switched on by someone else, it is theirs
            if (!on && (WheelSide.values().any { mapping(c, it) != null } || !prefs(c).getBoolean(BY_DASH, false))) return
            try {
                val cr = c.contentResolver
                val next = list(Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), me(c), on)
                if (next != null) {
                    Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next)
                    Log.i(TAG, "key filter switched ${if (on) "on" else "off"}")
                }
                if (next != null || !on) prefs(c).edit().putBoolean(BY_DASH, on).apply()
                // Android's own switch for them all: on with ours, off only when ours was the last one
                val all = if (next == "") 0 else 1
                if ((on || next != null) && Settings.Secure.getInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 0) != all)
                    Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, all)
            } catch (e: Exception) { Log.w(TAG, "key filter ${if (on) "on" else "off"}: ${e.message}") }
        }
    }
}
