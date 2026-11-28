package app.mg4dash.system

import android.content.Context

/** Decoder and switches for profiles saved before fixed vehicle presets. */
object DriveMemory {
    /** The car's drive mode, regeneration level and one pedal (1 = on), as noted; null where unknown. */
    data class Drive(val mode: Int?, val regen: Int?, val onePedal: Int?) {
        companion object {
            fun decode(s: String?): Drive? = s?.split(',')?.takeIf { it.size == 3 }?.let { p -> Drive(p[0].toIntOrNull(), p[1].toIntOrNull(), p[2].toIntOrNull()) }
        }
    }

    /** [profile] keeps its drive (24/11: a choice of each profile; the shared switch it once was is the starting value). */
    fun enabled(c: Context, profile: String) =
        c.getSharedPreferences(Profiles.FILE, Context.MODE_PRIVATE).getBoolean("drive_on_$profile", Prefs(c).profilesDrive)

    fun setEnabled(c: Context, profile: String, on: Boolean) =
        c.getSharedPreferences(Profiles.FILE, Context.MODE_PRIVATE).edit().putBoolean("drive_on_$profile", on).apply()
}
