package app.mg4dash.system

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarBridge
import java.util.concurrent.Executors

/**
 * The car's own function of each "*" (SWI69, ICarIpkService: hvacCustomSwitch on the right, leftCustomSwitch on
 * the left), set from the short press chosen in MG4Dash's wheel shortcuts (30/11, owner), the only press the car acts on:
 * - "Climate pop-up": the car's Climate function (0), so the car puts the wheel on the climate and SystemUI opens
 *   its popup natively;
 * - another MG4Dash action: no function (-1, read back as 255), so the car no longer acts on the press;
 * - nothing on the short press: the car's value is left as it is (set in the car's own settings).
 * No original value is kept nor put back any more (the "Restore" buttons are gone).
 */
internal object WheelNative {
    /** The car's Climate function: the wheel on the climate and SystemUI's popup. */
    const val CLIMATE_POPUP = 0
    /** No function: the car does nothing on the press (owner's value; tried on the left, SWI69 R45, 30/11). The car keeps one byte: it reads back 255. */
    const val NONE = -1
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** The car function wanted for this short press target; null: left as it is. */
    internal fun desired(shortTarget: String?, valet: Boolean): Int? = when {
        valet || shortTarget == null -> null
        shortTarget == WheelShortcuts.HVAC_POPUP -> CLIMATE_POPUP
        else -> NONE
    }

    fun sync(context: Context, side: WheelSide, attempt: Int = 0) {
        if (BuildConfig.MOCK || Firmware.gen != Firmware.Gen.SWI69) return
        val c = context.applicationContext
        // The originals kept by the earlier versions (before 30/11) are forgotten, nothing is written for them
        c.getSharedPreferences("mg4_wheel_hardware", Context.MODE_PRIVATE).let { if (it.all.isNotEmpty()) it.edit().clear().apply() }
        val want = desired(WheelShortcuts.action(c, side, WheelPress.SHORT), Prefs(c).valetMode) ?: return
        io.execute {
            val ok = try { reconcile(side, want) } catch (e: Exception) { Log.w("StarKey", "factory button: ${e.message}"); false }
            if (!ok && attempt < 5) main.postDelayed({ sync(c, side, attempt + 1) }, 1_500L * (attempt + 1))
        }
    }

    /** The car keeps the function in one byte: -1 reads back as 255. */
    internal fun same(current: Int?, want: Int) = current != null && (current and 0xFF) == (want and 0xFF)

    /** True once the car has [want]; otherwise writes it, the next pass reads it back. */
    private fun reconcile(side: WheelSide, want: Int): Boolean {
        val ipk = CarBridge.ipkStar() ?: return false
        val right = side == WheelSide.RIGHT
        val current = if (right) ipk.hvacCustomSwitch() else ipk.leftCustomSwitch()
        if (same(current, want)) return true
        Log.i("StarKey", "${side.name.lowercase()} star: car function $current → $want")
        if (right) ipk.setHvacCustomSwitch(want) else ipk.setLeftCustomSwitch(want)
        return false
    }
}
