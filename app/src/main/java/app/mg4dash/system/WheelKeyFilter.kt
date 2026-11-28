package app.mg4dash.system

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/** Optional OS input path for firmwares which route their star through Android's foreground key handling.
 * Learn the device and scan/key code explicitly. SAIC broadcast numbers are not Android key codes. */
class WheelKeyFilter : AccessibilityService() {
    private val held = mutableMapOf<String, WheelSide>()
    override fun onServiceConnected() {
        serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS }
        connected = true
    }
    override fun onDestroy() {
        connected = false
        held.clear()
        learningPresses.clear()
        learn(null, null)
        super.onDestroy()
    }
    override fun onInterrupt() {}
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return false
        val device = event.device ?: return false
        val token = "${device.descriptor}/${event.keyCode}/${event.scanCode}"
        return physicalKey(token, event.keyCode, event.scanCode, event.action == KeyEvent.ACTION_DOWN,
            event.repeatCount, event.isLongPress)
    }

    internal fun physicalKey(token: String, code: Int, scan: Int, down: Boolean, repeats: Int, long: Boolean): Boolean {
        val taken = held[token]
        if (taken != null) {
            if (!down) held.remove(token)
            if (!learningPresses.contains(token)) WheelShortcuts.report(this, taken, down, long)
            if (!down) learningPresses.remove(token)
            return true
        }
        if (!down || repeats != 0 || Prefs(this).valetMode) return false
        val requested = learning
        if (requested != null && code !in reserved && (code != KeyEvent.KEYCODE_UNKNOWN || scan > 0)) {
            if (WheelSide.values().any { it != requested && mapping(this, it) == token }) return false
            prefs(this).edit().putString(key(requested), token).apply()
            held[token] = requested
            learningPresses.add(token)
            val done = learned
            learn(null, null)
            done?.invoke()
            return true
        }
        val side = WheelSide.values().firstOrNull { mapping(this, it) == token } ?: return false
        if (!WheelShortcuts.testing && !WheelShortcuts.assigned(this, side)) return false
        held[token] = side
        WheelShortcuts.report(this, side, true, false)
        return true
    }

    companion object {
        var connected = false
            private set
        private val learningPresses = mutableSetOf<String>()
        private val reserved = setOf(KeyEvent.KEYCODE_POWER, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)
        private var learning: WheelSide? = null
        private var learned: (() -> Unit)? = null
        fun learn(side: WheelSide?, done: (() -> Unit)?) { learning = side; learned = done }
        val learningActive get() = learning != null
        private fun prefs(c: Context) = c.getSharedPreferences("mg4_wheel_hardware", Context.MODE_PRIVATE)
        private fun key(s: WheelSide) = "input_${Firmware.gen}_${s.name}"
        private fun mapping(c: Context, s: WheelSide) = prefs(c).getString(key(s), null)
        fun forget(c: Context, s: WheelSide) { prefs(c).edit().remove(key(s)).apply() }
        fun routes(c: Context, s: WheelSide) = connected && mapping(c, s) != null
    }
}
