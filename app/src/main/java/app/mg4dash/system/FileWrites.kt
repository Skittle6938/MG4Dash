package app.mg4dash.system

import java.io.File

/** A small file written whole: a reader sees the old text or the new one, never part of it (the process dying). */
object FileWrites {
    /** Tests: the process dying after that many bytes written. */
    @androidx.annotation.VisibleForTesting internal var cutAfter: Int? = null

    class Cut : RuntimeException("process gone")

    fun write(f: File, text: String) {
        val bytes = text.toByteArray()
        val tmp = File(f.parentFile, f.name + ".tmp")
        java.io.FileOutputStream(tmp).use { o ->
            val cut = cutAfter
            if (cut != null && cut < bytes.size) { o.write(bytes, 0, cut); throw Cut() }
            o.write(bytes)
            o.fd.sync()
        }
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) throw java.io.IOException("${f.name}: not replaced") }
    }
}
