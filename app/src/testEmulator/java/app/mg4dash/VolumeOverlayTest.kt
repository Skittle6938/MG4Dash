package app.mg4dash

import android.content.pm.PackageInfo
import app.mg4dash.system.Overlays
import app.mg4dash.system.SystemUiRace
import app.mg4dash.system.VolumeOverlay
import app.mg4dash.system.VolumeOverlay.Variant
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** The car's volume bar is emptied only on a SystemUI whose every number is known: a wrong one crashes it (#113). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class VolumeOverlayTest {
    private fun systemUi(layout: String, ids: Map<String, Int>) = { type: String, name: String -> if (type == "layout") (if (name == layout) 1 else 0) else ids[name] ?: 0 }
    private fun of(v: Variant, numbers: List<Int>, layout: String = v.layout) = systemUi(layout, v.ids.zip(numbers).toMap())

    @Test fun theKnownSystemUis() {
        for (v in Variant.values()) for (k in v.known) assertEquals("$k", v, VolumeOverlay.match(k.name, of(v, k.numbers)))
        assertEquals(setOf("A9_Systemui_V1.0.0.222", "A9_Systemui_V1.0.0.153", "A9_Systemui_V1.0.0.141", "SystemUI.48101", "SystemUI.45091", "1.0.0_EH32_SOP_2502201113", "1.0.0", "1.0.0_EH32_MCE24_SOP_20240227_2502201117"), Variant.values().flatMap { it.known }.map { it.name }.toSet())
    }

    @Test fun anyOtherKeepsTheCarsBar() {
        for (v in Variant.values()) for ((name, n) in v.known) {
            for (i in n.indices) {
                assertNull("$v: one number off", VolumeOverlay.match(name, of(v, n.toMutableList().also { it[i] = 0x7f0802ff })))
                assertNull("$v: one missing", VolumeOverlay.match(name, of(v, n.toMutableList().also { it[i] = 0 })))
            }
            assertNull("no such layout", VolumeOverlay.match(name, of(v, n, "another")))
            assertNull("another version, the same numbers", VolumeOverlay.match(name + "1", of(v, n))); assertNull(VolumeOverlay.match(null, of(v, n)))
        }
        // One version with another's numbers
        assertNull(VolumeOverlay.match("A9_Systemui_V1.0.0.222", of(Variant.A9, Variant.A9.known[1].numbers)))
    }

    /** The start asked for is one; any further one within the minute gives the car its bar back. */
    @Test fun aSystemUiThatGoesDown() {
        fun down(vararg pidAndAsked: Pair<Int?, Int>) = VolumeOverlay.Starts().let { s -> pidAndAsked.map { s.goesDown(it.first, it.second) }.any { it } }
        assertFalse(down(10 to 1, null to 1, 20 to 1, 20 to 1)); assertFalse(down(null to 1, 20 to 1, 20 to 1))
        assertTrue(down(10 to 1, null to 1, 20 to 1, null to 1, 30 to 1))
        // The setting switched several times within the minute: MG4Dash's own restarts
        assertFalse(down(10 to 1, 20 to 1, 20 to 2, 30 to 2, 30 to 3, 40 to 3))
        assertTrue("and a crash after them", down(10 to 1, 20 to 1, 20 to 2, 30 to 2, 40 to 2))
    }

    // ── The system's overlay manager played ──

    /** Same calls as the system's. [obeys]: an overlay whose resources cannot be read stays off. */
    class Manager(var obeys: Boolean = true) {
        val on = HashSet<String>()
        class Info(private val on: Boolean) { fun isEnabled() = on }
        fun getOverlayInfo(pkg: String, user: Int): Info = Info(pkg in on)
        fun setEnabled(pkg: String, enable: Boolean, user: Int): Boolean { if (enable && obeys) on += pkg else on -= pkg; return obeys }
    }
    private val c get() = RuntimeEnvironment.getApplication()
    private val kills = ArrayList<String>()
    private fun car(v: Variant, m: Manager = Manager()): Manager {
        VolumeOverlay.resetForTests(); VolumeOverlay.settleMs = 0
        VolumeOverlay.idsForTest = of(v, v.known[0].numbers)
        val pm = shadowOf(c.packageManager)
        pm.installPackage(PackageInfo().apply { packageName = "com.android.systemui"; versionName = v.known[0].name })
        for (p in VolumeOverlay.PKGS) pm.installPackage(PackageInfo().apply { packageName = p; longVersionCode = VolumeOverlay.BUNDLED_VERSION })
        Overlays.managerForTest = m; kills.clear(); SystemUiRace.killForTest = { kills += it }
        return m
    }
    @After fun real() { Overlays.managerForTest = null; SystemUiRace.killForTest = null; VolumeOverlay.resetForTests() }

    @Test fun emptiedThenGivenBack() {
        for (v in Variant.values()) {
            val m = car(v); val restarts = if (v == Variant.A9) 1 else 0
            VolumeOverlay.now(c, true, "test")
            assertEquals(setOf(v.pkg), m.on); assertTrue(VolumeOverlay.active); assertEquals("$v", restarts, kills.size)
            // MG4Dash's next start: nothing more
            VolumeOverlay.now(c, true, "test"); assertEquals(restarts, kills.size)
            VolumeOverlay.now(c, false, "test")
            assertTrue(m.on.isEmpty()); assertFalse(VolumeOverlay.active); assertEquals(2 * restarts, kills.size)
            VolumeOverlay.now(c, false, "test"); assertEquals(2 * restarts, kills.size)
        }
    }

    /** Never restarted for an overlay the system does not take, at any start; and ours does not open on top of the car's. */
    @Test fun refusedByTheSystem() {
        for (v in listOf(Variant.A9, Variant.SWI165)) {
            car(v, Manager(obeys = false))
            repeat(3) { VolumeOverlay.now(c, true, "test") }
            assertTrue("$v", kills.isEmpty()); assertFalse(VolumeOverlay.active)
        }
    }

    /** SystemUI changed by an update of the car with the overlay on: off, whichever was made for the old one. */
    @Test fun anotherSystemUiSince() {
        val m = car(Variant.A9); VolumeOverlay.now(c, true, "test"); assertEquals(1, kills.size)
        VolumeOverlay.resetForTests(); VolumeOverlay.settleMs = 0; VolumeOverlay.idsForTest = { _, _ -> 1 }
        VolumeOverlay.now(c, true, "test")
        assertTrue(m.on.isEmpty()); assertFalse(VolumeOverlay.active); assertEquals(2, kills.size)
    }

    @Test fun theReportGivesWhatANewOneNeeds() {
        assertEquals("layout_volume_dialog 0x1 0x2 0x3 0x4", VolumeOverlay.numbers(of(Variant.SWI68, listOf(1, 2, 3, 4))))
        assertEquals("no known layout", VolumeOverlay.numbers { _, _ -> 0 })
    }

    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "overlay/volume").isDirectory }

    /** gen.py and [VolumeOverlay] must agree: each number with the class SystemUI casts it to, all at size 0. */
    @Test fun theLayoutsHoldTheSameNumbers() {
        val a9 = listOf("FrameLayout", "ImageView", "TextView", "TextView", "SeekBar"); val old = listOf("TextView", "ImageView", "TextView", "SeekBar")
        for (v in Variant.values()) {
            val dir = File(root, "overlay/volume/${v.name.lowercase()}")
            assertTrue(File(dir, "AndroidManifest.xml").readText().contains("package=\"${v.pkg}\""))
            val wanted = v.known.flatMap { it.numbers.zip(if (v == Variant.A9) a9 else old) }.toSet()
            val files = File(dir, "res").walk().filter { it.isFile }.toList()
            assertEquals(if (v == Variant.A9) 4 else 1, files.size)
            for (f in files) {
                val xml = f.readText()
                val has = Regex("<(\\w+)[^>]*id/i_([0-9a-f]{8})").findAll(xml).map { it.groupValues[2].toLong(16).toInt() to it.groupValues[1] }.toList()
                assertEquals(f.path, wanted, has.toSet()); assertEquals("each once", wanted.size, has.size)
                assertEquals("an invisible root takes no touch", v != Variant.A9, "android:visibility=\"invisible\"" in xml)
                val tags = Regex("<[\\w.]+ ").findAll(xml).count()
                assertEquals(tags, Regex("layout_width=\"0dp\" android:layout_height=\"0dp\"").findAll(xml).count())
            }
        }
    }

    @Test fun rescueSwitchesThemAllOff() {
        val java = File(root, "rescue/src/main/java/app/mg4dash/rescue/RescueService.java").readText()
        val list = java.substringAfter("VOLUME_OVERLAYS = {").substringBefore("}")
        assertEquals(VolumeOverlay.PKGS, Regex("\"([^\"]+)\"").findAll(list).map { it.groupValues[1] }.toList())
    }
}
