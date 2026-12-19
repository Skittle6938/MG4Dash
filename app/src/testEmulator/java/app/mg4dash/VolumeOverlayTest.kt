package app.mg4dash

import app.mg4dash.system.VolumeOverlay
import app.mg4dash.system.VolumeOverlay.Variant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The car's volume bar is emptied only on a SystemUI whose every number is known: a wrong one crashes it (#113). */
class VolumeOverlayTest {
    private fun systemUi(layout: String, ids: Map<String, Int>) = { type: String, name: String -> if (type == "layout") (if (name == layout) 1 else 0) else ids[name] ?: 0 }
    private fun of(v: Variant, numbers: List<Int>, layout: String = v.layout) = systemUi(layout, v.ids.zip(numbers).toMap())

    @Test fun theKnownSystemUis() {
        for (v in Variant.values()) for (k in v.known) assertEquals("$k", v, VolumeOverlay.match(k.name, of(v, k.numbers)))
        assertEquals(setOf("A9_Systemui_V1.0.0.222", "A9_Systemui_V1.0.0.153", "A9_Systemui_V1.0.0.141", "SystemUI.48101", "SystemUI.45091", "1.0.0_EH32_SOP_2502201113", "1.0.0_EH32_MCE24_SOP_20240227_2502201117"), Variant.values().flatMap { it.known }.map { it.name }.toSet())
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
        assertFalse(VolumeOverlay.goesDown(listOf(10, null, 20, 20))); assertFalse(VolumeOverlay.goesDown(listOf(null, 20, 20)))
        assertTrue(VolumeOverlay.goesDown(listOf(10, null, 20, null, 30)))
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
