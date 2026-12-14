package app.mg4dash

import app.mg4dash.system.LogCopyReceiver
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LogCopyTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun copiesTheFilesAndTheCrashFolder() {
        val src = tmp.newFolder("logs")
        File(src, "mg4dash_20261214_064400.log").writeText("a")
        File(src, "crashes").mkdirs(); File(src, "crashes/c1.txt").writeText("b")
        val dst = File(tmp.root, "out/logs")
        assertEquals(2, LogCopyReceiver.copy(src, dst))
        assertEquals("a", File(dst, "mg4dash_20261214_064400.log").readText())
        assertEquals("b", File(dst, "crashes/c1.txt").readText())
        // Copied again: replaced, not refused
        File(src, "mg4dash_20261214_064400.log").writeText("c")
        assertEquals(2, LogCopyReceiver.copy(src, dst))
        assertEquals("c", File(dst, "mg4dash_20261214_064400.log").readText())
    }

    @Test fun noFolderNothingCopied() {
        assertEquals(0, LogCopyReceiver.copy(File(tmp.root, "none"), File(tmp.root, "out")))
    }
}
