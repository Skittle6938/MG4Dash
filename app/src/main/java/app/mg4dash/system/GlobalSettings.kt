package app.mg4dash.system

import android.content.Context
import android.provider.Settings

/**
 * Safe, centralized `Settings.Global` wrappers replacing 30+ scattered try/catch blocks.
 */
object GlobalSettings {
    fun getString(context: Context, key: String, default: String? = null): String? =
        try { Settings.Global.getString(context.contentResolver, key) ?: default } catch (_: Throwable) { default }

    fun getInt(context: Context, key: String, default: Int = 0): Int =
        try { Settings.Global.getInt(context.contentResolver, key, default) } catch (_: Throwable) { default }

    fun getLong(context: Context, key: String, default: Long = 0L): Long =
        try { Settings.Global.getLong(context.contentResolver, key, default) } catch (_: Throwable) { default }

    fun putString(context: Context, key: String, value: String?): Boolean =
        try { Settings.Global.putString(context.contentResolver, key, value) } catch (_: Throwable) { false }

    fun putInt(context: Context, key: String, value: Int): Boolean =
        try { Settings.Global.putInt(context.contentResolver, key, value) } catch (_: Throwable) { false }

    fun putLong(context: Context, key: String, value: Long): Boolean =
        try { Settings.Global.putLong(context.contentResolver, key, value) } catch (_: Throwable) { false }
}
