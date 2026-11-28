package app.mg4dash.car

import app.mg4dash.system.Log
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/** One confirmed stock switch. Names and wire values come from the SWI69 R45 and SWI68 R67 settings apps. */
internal class LaneWarningSwitch private constructor(
    private val service: Any,
    private val setter: Method,
    private val wireOff: Int,
    val value: Int,
) {
    fun set(desired: Int): Boolean {
        if (desired !in 0..1) return false
        if (value == desired) return true
        return try {
            setter.invoke(service, wireOff + desired) != false
        } catch (e: Exception) {
            Log.w("Drive", "${setter.name}: ${(e.cause ?: e).message}")
            false
        }
    }

    private data class Methods(val getter: Method?, val setter: Method?, val snapshot: Method?)

    companion object {
        // Cache the API shape, including absent methods, but never cache services or readings across reconnections.
        private val methods = ConcurrentHashMap<Pair<Class<*>, String>, Methods>()

        private fun Class<*>.method(name: String, vararg params: Class<*>): Method? =
            try { getMethod(name, *params) } catch (_: NoSuchMethodException) { null }

        fun read(service: Any?, option: DriveSettings.Assist, route: DriveSettings.Route): LaneWarningSwitch? {
            if (service == null || !option.isLaneWarning) return null
            val type = service.javaClass
            val name = option.method(route)
            val api = methods.getOrPut(type to name) {
                val getter = type.method("get$name")
                // Some legacy SDKs expose the current value on the settings snapshot.
                val snapshot = if (getter == null && route != DriveSettings.Route.A9) type.method("getVehicleSettingStatus") else null
                Methods(getter ?: snapshot?.returnType?.method("get$name"), type.method("set$name", Int::class.javaPrimitiveType!!), snapshot)
            }
            val setter = api.setter ?: return null
            val getter = api.getter ?: return null
            val raw = try {
                val source = if (api.snapshot == null) service else api.snapshot.invoke(service) ?: return null
                getter.invoke(source) as? Int
            } catch (_: Exception) { null } ?: return null
            val off = if (route == DriveSettings.Route.A9) 0 else 1
            if (raw !in off..off + 1) return null
            return LaneWarningSwitch(service, setter, off, raw - off)
        }
    }
}
