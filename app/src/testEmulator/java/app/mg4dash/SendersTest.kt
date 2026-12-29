package app.mg4dash

import app.mg4dash.system.Senders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Who may send our broadcasts (18/12): each receiver of one of our own actions asks the sender for [Senders.PERMISSION].
 * Without it Android 9 notes a system_server "wtf" at each broadcast of the system's uid, and any app could send them.
 */
class SendersTest {
    private fun file(p: String) = listOf(File(p), File("../$p")).first { it.exists() }

    /** Receivers registered in code: without a permission, only for what Android or the car itself announces. */
    @Test fun ourOwnActionsAreProtected() {
        val open = Regex("""registerReceiver\([^\n]*?IntentFilter\(([^)]*)\)\s*\)""")
        val bad = file("app/src/main/java").walk().filter { it.extension == "kt" }.flatMap { f ->
            open.findAll(f.readText()).map { it.groupValues[1] }
                .filter { a -> !a.contains("Intent.ACTION_") && !a.startsWith("\"android.") && a.isNotEmpty() && !(f.name == "StarKey.kt" && a == "ACTION") }
                .map { "${f.name}: $it" }
        }.toList()
        assertEquals("no permission asked", emptyList<String>(), bad)
        // The filters built apart (moved to GlobalTopStripOverlay.kt in v2)
        assertTrue("c.registerReceiver(r, filter, Senders.PERMISSION, null)" in file("app/src/main/java/app/mg4dash/ui/shortcuts/GlobalTopStripOverlay.kt").readText())
    }

    /** The rescue's receiver: every one of its senders (MG4Dash, itself, adb, the system) holds the permission. */
    @Test fun theRescueReceiverIsProtected() {
        val m = file("rescue/src/main/AndroidManifest.xml").readText()
        val tag = Regex("""<receiver\s[^>]*BootReceiver[^>]*>""").find(m)!!.value
        assertTrue(tag, "android:permission=\"${Senders.PERMISSION}\"" in tag)
    }

    /** Our broadcasts to the rescue name it: an implicit one would reach nobody on Android 9. */
    @Test fun broadcastsToTheRescueNameIt() {
        for (line in file("app/src/main/java/app/mg4dash/system/Rescue.kt").readLines().filter { "sendBroadcast(" in it })
            assertTrue(line, ".setPackage(PKG)" in line || ".setComponent(" in line || ".setClassName(" in line)
    }
}
