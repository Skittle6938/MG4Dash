package app.mg4dash.system

import java.io.File

/** A small file written whole: its text in place of the old one. */
object FileWrites {
    /** Tests: the process dying after that many bytes written. */
    @androidx.annotation.VisibleForTesting internal var cutAfter: Int? = null

    class Cut : RuntimeException("process gone")

    fun write(f: File, text: String) {
        val bytes = text.toByteArray()
        val cut = cutAfter
        f.outputStream().use { o ->
            if (cut != null && cut < bytes.size) { o.write(bytes, 0, cut); throw Cut() }
            o.write(bytes)
        }
    }
}
