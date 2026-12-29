package app.mg4dash.system

import android.content.Context
import android.provider.Settings
import app.mg4dash.BuildConfig
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * ADB over the car's USB port, as the "adbutil" app does it (same steps and pauses, read from its code): the debugging
 * setting, the port put in gadget mode (persist.sys.service.otg_gadget, allgo.usb.interface), the USB functions set to
 * "mass_storage,adb", then adbd restarted. Because persist.sys.service.otg_gadget=1 survives reboots and puts the USB-C
 * port in device mode (SWI69/SWI133 init.mt2712.rc), [disable] reverses the sequence to restore USB-C host mode.
 */
object AdbSwitch {
    private const val TAG = "Adb"
    private const val PROP_OTG_GADGET = "persist.sys.service.otg_gadget"
    private const val PROP_ALLGO_IFACE = "allgo.usb.interface"
    private const val PROP_USB_CONFIG = "sys.usb.config"
    private const val PROP_USB_STATE = "sys.usb.state"
    private val defaultExecutor: Executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "adb-switch").apply { isDaemon = true }
    }

    internal var isMock: () -> Boolean = { BuildConfig.MOCK }
    internal var executor: Executor = defaultExecutor
    internal var propReader: (String) -> String = ::readSystemProp
    internal var propWriter: (String, String) -> Unit = ::writeSystemProp
    internal var adbSettingReader: (Context) -> Int = {
        Settings.Global.getInt(it.contentResolver, Settings.Global.ADB_ENABLED, 0)
    }
    internal var adbSettingWriter: (Context, Int) -> Unit = { c, v ->
        Settings.Global.putInt(c.contentResolver, Settings.Global.ADB_ENABLED, v)
    }
    internal var sleeper: (Long) -> Unit = { Thread.sleep(it) }

    internal fun resetForTest() {
        isMock = { BuildConfig.MOCK }
        executor = defaultExecutor
        propReader = ::readSystemProp
        propWriter = ::writeSystemProp
        adbSettingReader = { Settings.Global.getInt(it.contentResolver, Settings.Global.ADB_ENABLED, 0) }
        adbSettingWriter = { c, v -> Settings.Global.putInt(c.contentResolver, Settings.Global.ADB_ENABLED, v) }
        sleeper = { Thread.sleep(it) }
    }

    private fun adbdRunning(context: Context): Boolean = try {
        adbSettingReader(context) == 1 && propReader(PROP_USB_STATE).contains("adb")
    } catch (_: Exception) { false }

    /** True while the persistent OTG gadget property holds the USB-C port in device mode. */
    fun isGadgetOn(): Boolean = try {
        propReader(PROP_OTG_GADGET) == "1"
    } catch (_: Exception) { false }

    /** ADB on: debugging active with adbd, or the persistent OTG gadget mode still latched on USB-C. */
    fun on(context: Context): Boolean = adbdRunning(context) || isGadgetOn()

    /** Turns ADB on (off the main thread, about 3 s), serialized on a single daemon executor. */
    fun enable(context: Context, why: String) {
        if (isMock()) return
        val app = context.applicationContext ?: context
        executor.execute {
            try {
                if (adbdRunning(app) && isGadgetOn()) { Log.i(TAG, "already on ($why)"); return@execute }
                Log.i(TAG, "turning on ($why)")
                adbSettingWriter(app, 1)
                for ((k, v) in ENABLE_STEPS) {
                    sleeper(500L)
                    propWriter(k, v)
                }
                Log.i(TAG, "on: ${on(app)} (usb ${propReader(PROP_USB_STATE)}, otg ${propReader(PROP_OTG_GADGET)})")
            } catch (e: Exception) { Log.w(TAG, "turn on: ${e.message}") }
        }
    }

    /** Turns ADB off and restores USB-C host mode (clearing persist.sys.service.otg_gadget). */
    fun disable(context: Context, why: String) {
        if (isMock()) return
        val app = context.applicationContext ?: context
        executor.execute {
            try {
                val setting = try { adbSettingReader(app) } catch (_: Exception) { 0 }
                val allgoUp = try { propReader(PROP_ALLGO_IFACE) == "up" } catch (_: Exception) { false }
                val usbAdb = try { propReader(PROP_USB_STATE).contains("adb") } catch (_: Exception) { false }
                if (!on(app) && setting == 0 && !allgoUp && !usbAdb) { Log.i(TAG, "already off ($why)"); return@execute }
                Log.i(TAG, "turning off ($why)")
                adbSettingWriter(app, 0)
                for ((k, v) in DISABLE_STEPS) {
                    sleeper(300L)
                    propWriter(k, v)
                }
                Log.i(TAG, "off: on=${on(app)} (usb ${propReader(PROP_USB_STATE)}, otg ${propReader(PROP_OTG_GADGET)})")
            } catch (e: Exception) { Log.w(TAG, "turn off: ${e.message}") }
        }
    }

    internal val ENABLE_STEPS = listOf(
        PROP_OTG_GADGET to "1",
        PROP_ALLGO_IFACE to "up",
        PROP_USB_CONFIG to "none",
        PROP_USB_CONFIG to "mass_storage,adb",
        "ctl.restart" to "adbd",
    )

    internal val DISABLE_STEPS = listOf(
        "ctl.stop" to "adbd",
        PROP_USB_CONFIG to "none",
        PROP_ALLGO_IFACE to "down",
        PROP_OTG_GADGET to "0",
        PROP_USB_CONFIG to "host",
    )

    private fun writeSystemProp(key: String, value: String) {
        val p = Runtime.getRuntime().exec(arrayOf("setprop", key, value))
        val exit = p.waitFor()
        if (exit != 0) Log.w(TAG, "setprop $key $value: exit $exit ${p.errorStream.bufferedReader().readText().trim()}")
    }

    private fun readSystemProp(key: String): String = try {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, key) as? String ?: ""
    } catch (_: Exception) { "" }
}
