package app.mg4dash

import android.content.pm.PackageInfo
import app.mg4dash.system.CallOverlay
import app.mg4dash.system.CallOverlay.Variant
import app.mg4dash.system.Overlays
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

/** SAIC's call banners/cards are hidden only on exact known firmwares, with btphone restart deferred during calls. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CallOverlayTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "overlay/call").isDirectory }

    private fun res(layouts: Set<String>, ids: Map<String, Int>) = { type: String, name: String ->
        if (type == "layout") (if (name in layouts) 1 else 0) else ids[name] ?: 0
    }

    private fun of(v: Variant, numbers: List<Int>, layouts: Set<String> = v.requiredLayouts.toSet()) =
        res(layouts, v.ids.zip(numbers).toMap())

    class Manager(var obeys: Boolean = true) {
        val on = HashSet<String>()
        class Info(private val on: Boolean) { fun isEnabled() = on }
        fun getOverlayInfo(pkg: String, user: Int): Info = Info(pkg in on)
        fun setEnabled(pkg: String, enable: Boolean, user: Int): Boolean {
            if (enable && obeys) on += pkg else on -= pkg
            return obeys
        }
    }

    private val kills = ArrayList<String>()

    private fun setupCar(v: Variant, m: Manager = Manager(), inCall: Boolean = false): Manager {
        CallOverlay.resetForTests()
        CallOverlay.settleMs = 0L
        CallOverlay.restartWaitMs = 0L
        CallOverlay.targetForTest = v.target
        CallOverlay.versionNameForTest = v.known[0].name
        CallOverlay.idsForTest = of(v, v.known[0].numbers)
        CallOverlay.inCallForTest = { inCall }
        kills.clear()
        CallOverlay.killBtPhoneForTest = { kills += it; true }
        val pm = shadowOf(c.packageManager)
        pm.installPackage(PackageInfo().apply { packageName = v.target; versionName = v.known[0].name })
        for (p in CallOverlay.PKGS) pm.installPackage(PackageInfo().apply { packageName = p; longVersionCode = CallOverlay.BUNDLED_VERSION })
        Overlays.managerForTest = m
        return m
    }

    @After fun cleanup() {
        Overlays.managerForTest = null
        CallOverlay.resetForTests()
    }

    @Test fun matchesAllNineVariantsAndAllSeventeenFirmwares() {
        assertEquals(9, Variant.values().size)
        val allNames = Variant.values().flatMap { v ->
            v.known.map { k ->
                assertEquals("${v.name}/${k.name}", v, CallOverlay.match(v.target, k.name, of(v, k.numbers)))
                k.name
            }
        }.toSet()
        assertEquals(
            setOf(
                "A9_Btphone_Ob_V1.0.0.141",
                "A9_Btphone_V1.0.0.90", "A9_Btphone_V1.0.0.99", "A9_Btphone_V1.0.0.101", "A9_Btphone_V1.0.0.105",
                "A9_Btphone_V1.0.0.76", "A9_Btphone_V1.0.0.80",
                "A9_Btphone_V1.0.0.72",
                "SystemUI.45091",
                "SystemUI.4C131", "1.0.0_EH32_SOP_2407251339", "1.0.0_EH32_SOP_2502201113", "1.0.0_EH32_SOP_TUR_20241128_2501131435",
                "SystemUI.48101",
                "0.9.0",
                "1.0.0", "1.0.0_EH32_MCE24_SOP_20240227_2406281056", "1.0.0_EH32_MCE24_SOP_20240227_2502201117",
            ),
            allNames,
        )
    }

    @Test fun rejectsAnyWrongIdMissingIdMissingLayoutOrWrongVersion() {
        for (v in Variant.values()) for ((name, n) in v.known) {
            for (i in n.indices) {
                assertNull("$v/$name: wrong id[$i]", CallOverlay.match(v.target, name, of(v, n.toMutableList().also { it[i] = 0x7f0802ff })))
                assertNull("$v/$name: zero id[$i]", CallOverlay.match(v.target, name, of(v, n.toMutableList().also { it[i] = 0 })))
            }
            for (l in v.requiredLayouts) {
                assertNull("$v/$name: missing $l", CallOverlay.match(v.target, name, of(v, n, v.requiredLayouts.toSet() - l)))
            }
            assertNull("$v/$name: version suffix", CallOverlay.match(v.target, name + "1", of(v, n)))
            assertNull("$v/$name: wrong target", CallOverlay.match(if (v.isA9) CallOverlay.SYSTEMUI else CallOverlay.BT_PHONE, name, of(v, n)))
            assertNull("$v/$name: null version", CallOverlay.match(v.target, null, of(v, n)))
        }
    }

    @Test fun enableDisableLifecycleAndA9Restart() {
        for (v in Variant.values()) {
            val m = setupCar(v)
            val expectedKills = if (v.isA9) 1 else 0
            CallOverlay.now(c, true, "test")
            assertEquals("$v enabled", setOf(v.pkg), m.on)
            assertTrue("$v active", CallOverlay.active)
            assertFalse("$v no pending restart", CallOverlay.pendingRestart)
            assertEquals("$v kills on enable", expectedKills, kills.size)

            // Idempotent
            CallOverlay.now(c, true, "test")
            assertEquals("$v idempotent", expectedKills, kills.size)

            CallOverlay.now(c, false, "test")
            assertTrue("$v disabled", m.on.isEmpty())
            assertFalse("$v inactive", CallOverlay.active)
            assertEquals("$v kills on disable", 2 * expectedKills, kills.size)
        }
    }

    @Test fun a9RestartIsDeferredWhileInCall() {
        val m = setupCar(Variant.A9_141, inCall = true)
        CallOverlay.now(c, true, "during call")
        assertEquals(setOf(Variant.A9_141.pkg), m.on)
        assertTrue("restart must be deferred while in call", CallOverlay.pendingRestart)
        assertFalse("not active until restarted", CallOverlay.active)
        assertTrue("btphone must not be killed during call", kills.isEmpty())

        // Call ends -> restart runs now
        CallOverlay.inCallForTest = { false }
        CallOverlay.now(c, true, "call ended")
        assertFalse("pending cleared", CallOverlay.pendingRestart)
        assertTrue("active after restart", CallOverlay.active)
        assertEquals(1, kills.size)
    }

    @Test fun refusedBySystemDoesNotRestart() {
        for (v in listOf(Variant.A9_141, Variant.SWI68)) {
            setupCar(v, Manager(obeys = false))
            CallOverlay.now(c, true, "test")
            assertFalse("$v active", CallOverlay.active)
            assertTrue("$v no kills", kills.isEmpty())
        }
    }

    @Test fun firmwareChangeDisablesOldOverlay() {
        val m = setupCar(Variant.A9_141)
        CallOverlay.now(c, true, "test")
        assertEquals(1, kills.size)
        CallOverlay.resetForTests()
        CallOverlay.settleMs = 0L
        CallOverlay.restartWaitMs = 0L
        CallOverlay.targetForTest = CallOverlay.BT_PHONE
        CallOverlay.versionNameForTest = "A9_Btphone_UNKNOWN"
        CallOverlay.idsForTest = { _, _ -> 1 }
        CallOverlay.inCallForTest = { false }
        CallOverlay.killBtPhoneForTest = { kills += it; true }
        CallOverlay.now(c, true, "after update")
        assertTrue(m.on.isEmpty())
        assertFalse(CallOverlay.active)
        assertEquals(2, kills.size)
    }

    @Test fun reportPrintsKnownAndUnknownDetails() {
        setupCar(Variant.SWI68)
        val r = CallOverlay.report(c)
        assertTrue(r, r.contains("SystemUI.4C131") && r.contains("SWI68"))
        CallOverlay.resetForTests()
        CallOverlay.targetForTest = CallOverlay.BT_PHONE
        CallOverlay.versionNameForTest = "A9_Btphone_NEW"
        CallOverlay.idsForTest = { t, n -> if (t == "layout" && n == "activity_bt_incall_small") 1 else 0x7f080001 }
        val r2 = CallOverlay.report(c)
        assertTrue(r2, r2.contains("A9_Btphone_NEW") && r2.contains("car's banner kept"))
    }

    @Test fun generatedLayoutsAssetsAndRescueMatchCallOverlay() {
        val swi133Classes = setOf("tv_three_first_phone_name", "bt_phone_num", "tv_three_second_name", "tv_three_second_number")
        for (v in Variant.values()) {
            val short = v.pkg.substringAfterLast('.')
            val dir = File(root, "overlay/call/$short")
            val manifest = File(dir, "AndroidManifest.xml").readText()
            assertTrue("$short pkg", manifest.contains("package=\"${v.pkg}\""))
            assertTrue("$short target", manifest.contains("android:targetPackage=\"${v.target}\""))
            assertTrue("$short asset exists", File(root, "app/src/car/assets/${v.asset}").isFile)

            val idToName = v.ids.zip(v.known[0].numbers).associate { (nm, num) -> num to nm }
            val files = File(dir, "res").walk().filter { it.isFile }.toList()
            assertTrue("$short has layouts", files.isNotEmpty())
            val seenIds = HashSet<Int>()
            for (f in files) {
                val xml = f.readText()
                assertTrue("${f.path} invisible", "android:visibility=\"invisible\"" in xml)
                val tags = Regex("<([\\w.]+)\\s").findAll(xml).map { it.groupValues[1] }.toList()
                val rootCls = tags.first()
                assertEquals("${f.path} root class", if (v.isA9) "RelativeLayout" else "FrameLayout", rootCls)
                val sized = Regex("layout_width=\"0dp\"\\s+android:layout_height=\"0dp\"").findAll(xml).count()
                assertEquals("${f.path} all 0dp", tags.size, sized)
                for (m in Regex("<([\\w.]+)[^>]*id/i_([0-9a-f]{8})").findAll(xml)) {
                    val cls = m.groupValues[1]
                    val num = m.groupValues[2].toLong(16).toInt()
                    val nm = idToName[num] ?: error("${f.path}: unknown id 0x${Integer.toHexString(num)}")
                    seenIds += num
                    if (v == Variant.SWI133 && nm in swi133Classes) {
                        assertEquals("${f.path} $nm must be LocaleChangeTextView", "com.android.systemui.saicmotor.view.LocaleChangeTextView", cls)
                    }
                }
            }
            assertEquals("$short covers every declared ID", v.known[0].numbers.toSet(), seenIds)
        }

        val java = File(root, "rescue/src/main/java/app/mg4dash/rescue/RescueService.java").readText()
        val list = java.substringAfter("CALL_OVERLAYS = {").substringBefore("}")
        assertEquals(CallOverlay.PKGS, Regex("\"([^\"]+)\"").findAll(list).map { it.groupValues[1] }.toList())
        val a9List = java.substringAfter("CALL_A9_OVERLAYS = {").substringBefore("}")
        assertEquals(CallOverlay.A9_PKGS, Regex("\"([^\"]+)\"").findAll(a9List).map { it.groupValues[1] }.toList())
    }
}
