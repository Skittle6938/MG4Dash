package app.mg4dash.system

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock

/**
 * Shared short-lived snapshot of ActivityManager.getRunningTasks(30) so periodic watchers
 * on background threads don't issue redundant synchronous binder calls every second.
 */
object RunningTasks {
    private const val LIMIT = 30
    private val lock = Any()
    private var seq = 0L
    private var cachedSeq = 0L
    private var cachedAt = 0L
    private var cached: List<ActivityManager.RunningTaskInfo> = emptyList()

    @Suppress("DEPRECATION")
    fun snapshot(ctx: Context, maxAgeMs: Long = 800L): List<ActivityManager.RunningTaskInfo> {
        val now = SystemClock.elapsedRealtime()
        val mySeq = synchronized(lock) {
            if (maxAgeMs > 0L && cachedAt != 0L && now - cachedAt in 0L until maxAgeMs) return cached
            ++seq
        }
        val fresh = try {
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getRunningTasks(LIMIT).orEmpty()
        } catch (_: Throwable) {
            return emptyList()
        }
        synchronized(lock) {
            if (mySeq > cachedSeq) {
                cachedSeq = mySeq
                cachedAt = SystemClock.elapsedRealtime()
                cached = fresh
            }
        }
        return fresh
    }
}
