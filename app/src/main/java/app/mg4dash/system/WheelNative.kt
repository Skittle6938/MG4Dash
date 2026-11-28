package app.mg4dash.system

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarBridge
import java.util.concurrent.Executors

/** The factory assignment is local to this head unit. Never copy its restore value through USB.
 * On other SWIs keep the OEM value and allow the physical Android key filter to own the button. */
internal object WheelNative {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private fun file(c: Context) = c.getSharedPreferences("mg4_wheel_hardware", Context.MODE_PRIVATE)
    private fun key(side: WheelSide) = "original_${Firmware.gen}_${side.name}"
    private fun setting(s: WheelSide) = if (s == WheelSide.LEFT) "star_key_function" else "right_star_key_function"

    fun sync(context: Context, side: WheelSide, attempt: Int = 0) {
        if (BuildConfig.MOCK || Firmware.gen != Firmware.Gen.SWI69) return
        val c = context.applicationContext
        if (!WheelShortcuts.assigned(c, side) && !file(c).contains(key(side))) return
        io.execute {
            val ok = try { reconcile(c, side) } catch (e: Exception) { Log.w("StarKey", "factory button: ${e.message}"); false }
            if (!ok && attempt < 5) main.postDelayed({ sync(c, side, attempt + 1) }, 1_500L * (attempt + 1))
        }
    }

    private fun reconcile(c: Context, side: WheelSide): Boolean {
        val file = file(c)
        val key = key(side)
        val owned = WheelShortcuts.assigned(c, side) && !Prefs(c).valetMode
        if (!owned && !file.contains(key)) return true
        val right = side == WheelSide.RIGHT
        val ipk = if (right) {
            CarBridge.ipkStar() ?: return false
        } else null
        fun read(): Int? {
            return if (ipk != null) ipk.hvacCustomSwitch()
            else Settings.System.getString(c.contentResolver, setting(side))?.toIntOrNull()
        }
        return reconcileAssignment(file, key, if (right) 7 else -1, owned, ::read) { target ->
            if (ipk != null) {
                ipk.setHvacCustomSwitch(target)
            } else {
                Settings.System.putInt(c.contentResolver, setting(side), target)
            }
        }
    }

    /** The next pass acknowledges the write by reading it back. The saved original survives process death. */
    internal fun reconcileAssignment(file: android.content.SharedPreferences, key: String, neutral: Int,
                                     owned: Boolean, read: () -> Int?, write: (Int) -> Unit): Boolean {
        if (!owned && !file.contains(key)) return true
        val current = read() ?: return false
        val original = file.getInt(key, current)
        if (!owned && current != neutral && current != original) return file.edit().remove(key).commit()
        if (owned && !file.contains(key) && !file.edit().putInt(key, current).commit()) return false
        val desired = if (owned) neutral else original
        if (current != desired) {
            write(desired)
            return false
        }
        return owned || file.edit().remove(key).commit()
    }
}
