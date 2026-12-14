package app.mg4dash.system

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.io.File

/**
 * 14/12: MG4Dash's log files copied where adb can read them (its external files folder, logs/), for a log of a
 * start that the log window no longer holds (MG4Dash restarted since) and with no USB stick to export to.
 * Only adb or the system can send it (DUMP permission). Nothing shown, nothing else done.
 */
class LogCopyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val pending = goAsync()
        Thread({
            try {
                val dst = File(context.getExternalFilesDir(null) ?: return@Thread, "logs")
                val n = copy(Log.folder(context), dst)
                Log.i(TAG, "log files copied for adb: $n, in ${dst.absolutePath}")
            } catch (e: Exception) { Log.w(TAG, "copy: ${e.message}") }
            finally { pending.finish() }
        }, "log-copy").start()
    }

    companion object {
        const val ACTION = "app.mg4dash.COPY_LOGS"
        private const val TAG = "Log"

        /** Every file of [src] and its sub-folders copied into [dst] (same tree, replaced); the number copied. */
        internal fun copy(src: File, dst: File): Int {
            if (!src.isDirectory) return 0
            var n = 0
            src.walkTopDown().filter { it.isFile }.forEach { f ->
                f.copyTo(File(dst, f.relativeTo(src).path), overwrite = true); n++
            }
            return n
        }
    }
}
