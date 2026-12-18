package app.mg4dash.system

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

/** Optional OS input path for firmwares which route their star through Android's foreground key handling.
 * Only the keys learnt before 18/12, device and scan/key code (the button that learnt them is gone), kept even with no
 * action on the star. SAIC broadcast numbers are not Android key codes. */
class WheelKeyFilter : AccessibilityService() {
    private val held = mutableMapOf<String, WheelSide>()
    override fun onServiceConnected() {
        serviceInfo = serviceInfo.apply { flags = flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS }
        connected = true
    }
    override fun onDestroy() {
        connected = false
        held.clear()
        super.onDestroy()
    }
    override fun onInterrupt() {}
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return false
        val device = event.device ?: return false
        val token = "${device.descriptor}/${event.keyCode}/${event.scanCode}"
        return physicalKey(token, event.action == KeyEvent.ACTION_DOWN, event.repeatCount, event.isLongPress)
    }

    internal fun physicalKey(token: String, down: Boolean, repeats: Int, long: Boolean): Boolean {
        val taken = held[token]
        if (taken != null) {
            if (!down) held.remove(token)
            WheelShortcuts.report(this, taken, down, long)
            return true
        }
        if (!down || repeats != 0 || Prefs(this).valetMode) return false
        val side = WheelSide.values().firstOrNull { mapping(this, it) == token } ?: return false
        if (!WheelShortcuts.assigned(this, side)) return false
        held[token] = side
        WheelShortcuts.report(this, side, true, false)
        return true
    }

    companion object {
        var connected = false
            private set
        private fun prefs(c: Context) = c.getSharedPreferences("mg4_wheel_hardware", Context.MODE_PRIVATE)
        private fun key(s: WheelSide) = "input_${Firmware.gen}_${s.name}"
        private fun mapping(c: Context, s: WheelSide) = prefs(c).getString(key(s), null)
        fun routes(c: Context, s: WheelSide) = connected && mapping(c, s) != null
    }
}
