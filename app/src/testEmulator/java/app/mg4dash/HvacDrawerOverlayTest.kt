package app.mg4dash

import android.content.ComponentName
import android.content.pm.PackageInfo
import android.os.Looper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import app.mg4dash.system.Firmware
import app.mg4dash.system.HvacDrawerOverlay
import app.mg4dash.system.HvacDrawerOverlay.Variant
import app.mg4dash.system.Overlays
import app.mg4dash.system.Prefs
import app.mg4dash.system.Uninstaller
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HvacDrawerOverlayTest {
    private val c get() = RuntimeEnvironment.getApplication()
    private val root = File("..").let { if (File(it, "overlay/hvacdrawer").isDirectory) it else File(".") }

    class FakeOm {
        val on = HashSet<String>()
        class Info(private val enabled: Boolean) { fun isEnabled() = enabled }
        fun getOverlayInfo(pkg: String, user: Int): Info = Info(pkg in on)
        fun setEnabled(pkg: String, enable: Boolean, user: Int): Boolean {
            if (enable) on += pkg else on -= pkg
            return true
        }
    }

    private fun installFakeOverlay(v: Variant) {
        val info = PackageInfo().apply {
            packageName = v.pkg
            longVersionCode = HvacDrawerOverlay.BUNDLED_VERSION
        }
        shadowOf(c.packageManager).installPackage(info)
    }

    private fun setupVariant(v: Variant, k: HvacDrawerOverlay.Known = v.known[0]) {
        val byName = v.ids.zip(k.numbers).toMap()
        HvacDrawerOverlay.familyForTest = Firmware.Family.LEGACY
        HvacDrawerOverlay.homeForTest = { true }
        HvacDrawerOverlay.versionNameForTest = k.name
        HvacDrawerOverlay.idsForTest = { type, name ->
            if (type == "layout" && name == HvacDrawerOverlay.LAYOUT) 1 else byName[name] ?: 0
        }
    }

    @Before fun before() {
        HvacDrawerOverlay.resetForTests()
        Overlays.managerForTest = FakeOm()
        Prefs(c).raw.edit().clear().putBoolean("hide_saic_climate", true).commit()
    }

    @After fun after() {
        HvacDrawerOverlay.resetForTests()
        Overlays.managerForTest = null
    }

    @Test fun matchesAllFiveVariantsAndAllNineFirmwares() {
        var total = 0
        for (v in Variant.values()) {
            for (k in v.known) {
                total++
                val byName = v.ids.zip(k.numbers).toMap()
                val matched = HvacDrawerOverlay.match(k.name) { type, name ->
                    when (type) {
                        "layout" -> if (name == HvacDrawerOverlay.LAYOUT) 1 else 0
                        "id" -> byName[name] ?: 0
                        else -> 0
                    }
                }
                assertEquals("${v.name} / ${k.name}", v, matched)
            }
        }
        assertEquals(10, total)
    }

    @Test fun rejectsWrongIdMissingIdMissingLayoutOrUnknownVersion() {
        for (v in Variant.values()) {
            val k = v.known[0]
            val byName = v.ids.zip(k.numbers).toMap()
            assertNull("${v.name} unknown version", HvacDrawerOverlay.match("UNKNOWN_SYSUI") { type, name ->
                if (type == "layout" && name == HvacDrawerOverlay.LAYOUT) 1 else byName[name] ?: 0
            })
            assertNull("${v.name} missing layout", HvacDrawerOverlay.match(k.name) { type, name ->
                if (type == "layout") 0 else byName[name] ?: 0
            })
            for (badId in v.ids) {
                assertNull("${v.name} zero $badId", HvacDrawerOverlay.match(k.name) { type, name ->
                    if (type == "layout" && name == HvacDrawerOverlay.LAYOUT) 1
                    else if (name == badId) 0
                    else byName[name] ?: 0
                })
                assertNull("${v.name} wrong $badId", HvacDrawerOverlay.match(k.name) { type, name ->
                    if (type == "layout" && name == HvacDrawerOverlay.LAYOUT) 1
                    else if (name == badId) (byName[name] ?: 0) + 1
                    else byName[name] ?: 0
                })
            }
        }
    }

    @Test fun enableDisableSwitchLeaveAndRefuseLifecycle() {
        val om = Overlays.managerForTest as FakeOm
        val v = Variant.SWI133
        installFakeOverlay(v)
        om.on += Variant.SWI68.pkg
        setupVariant(v)

        // Enables matching variant and disables old one
        HvacDrawerOverlay.now(c, true, "test enable")
        assertEquals(setOf(v.pkg), om.on)
        assertTrue(HvacDrawerOverlay.active)
        assertTrue(HvacDrawerOverlay.report(c).contains("(on)"))

        // !hideSaicClimate disables and prevents re-enabling
        Prefs(c).hideSaicClimate = false
        HvacDrawerOverlay.now(c, true, "setting off")
        assertTrue(om.on.isEmpty())
        assertFalse(HvacDrawerOverlay.active)

        Prefs(c).hideSaicClimate = true
        HvacDrawerOverlay.now(c, true, "re-enabled")
        assertTrue(v.pkg in om.on)

        // Maintenance mode disables and prevents re-enabling
        Prefs(c).valetMode = true
        assertEquals(false, HvacDrawerOverlay.wanted(c))
        HvacDrawerOverlay.now(c, true, "maintenance")
        assertTrue(om.on.isEmpty())
        assertFalse(HvacDrawerOverlay.active)
        Prefs(c).valetMode = false
        HvacDrawerOverlay.now(c, true, "maintenance left")
        assertTrue(v.pkg in om.on)

        // giveBackNow disables synchronously and sets leaving = true
        HvacDrawerOverlay.giveBackNow(c)
        assertTrue(HvacDrawerOverlay.leaving)
        assertTrue(om.on.isEmpty())
        assertFalse(HvacDrawerOverlay.active)

        // Cannot re-enable while leaving
        HvacDrawerOverlay.now(c, true, "during uninstall")
        assertTrue(om.on.isEmpty())

        // Reset leaving, enable, then refuse: persists synchronously and blocks re-enable
        HvacDrawerOverlay.leaving = false
        HvacDrawerOverlay.now(c, true, "again")
        assertTrue(v.pkg in om.on)
        HvacDrawerOverlay.refuse(c)
        assertTrue(HvacDrawerOverlay.report(c).contains("[refused]"))
        assertEquals(false, HvacDrawerOverlay.wanted(c))
        HvacDrawerOverlay.now(c, true, "after refusal")
        assertTrue(om.on.isEmpty())
        assertFalse(HvacDrawerOverlay.active)

        // A9 firmware is unused and disables any previously enabled overlay
        om.on += v.pkg
        HvacDrawerOverlay.resetForTests()
        HvacDrawerOverlay.familyForTest = Firmware.Family.A9
        assertEquals("A9 (unused)", HvacDrawerOverlay.report(c))
        assertEquals(false, HvacDrawerOverlay.wanted(c))
        HvacDrawerOverlay.now(c, true, "A9 check")
        assertTrue(om.on.isEmpty())
    }

    @Test fun generatedLayoutsAssetsUninstallerAndRescueMatch() {
        val idRe = Regex("id/i_([0-9a-f]{8})")
        val dbf = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        for (v in Variant.values()) {
            val short = v.pkg.substringAfterLast('.')
            val dir = File(root, "overlay/hvacdrawer/$short")
            val manifest = File(dir, "AndroidManifest.xml").readText()
            assertTrue("$short pkg", manifest.contains("package=\"${v.pkg}\""))
            assertTrue("$short target", manifest.contains("android:targetPackage=\"${HvacDrawerOverlay.SYSTEMUI}\""))
            assertTrue("$short asset exists", File(root, "app/src/car/assets/${v.asset}").isFile)
            assertTrue("$short in Uninstaller.OVERLAYS", v.pkg in Uninstaller.OVERLAYS)

            val doc = dbf.newDocumentBuilder().parse(File(dir, "res/layout/layout_hvac_page.xml"))
            fun childElements(n: org.w3c.dom.Node): List<org.w3c.dom.Element> =
                (0 until n.childNodes.length).map { n.childNodes.item(it) }.filterIsInstance<org.w3c.dom.Element>()
            fun idOf(e: org.w3c.dom.Element): Int? = idRe.find(e.getAttribute("android:id"))?.groupValues?.get(1)?.toLong(16)?.toInt()
            fun assertZero(e: org.w3c.dom.Element) {
                assertEquals("$short ${e.tagName} width", "0dp", e.getAttribute("android:layout_width"))
                assertEquals("$short ${e.tagName} height", "0dp", e.getAttribute("android:layout_height"))
            }

            // Verify exact nested 4-view hierarchy, root visibility, and class -> ID bindings
            val rootEl = doc.documentElement
            assertEquals("$short root", "FrameLayout", rootEl.tagName)
            assertEquals("$short root invisible", "invisible", rootEl.getAttribute("android:visibility"))
            assertNull("$short root no id", idOf(rootEl))
            assertZero(rootEl)

            val rootChildren = childElements(rootEl)
            assertEquals("$short root has 1 child", 1, rootChildren.size)
            val containerEl = rootChildren[0]
            assertEquals("$short container class", "androidx.constraintlayout.widget.ConstraintLayout", containerEl.tagName)
            assertEquals("$short container id", v.known[0].numbers[0], idOf(containerEl))
            assertZero(containerEl)

            val inner = childElements(containerEl)
            assertEquals("$short container has 2 children", 2, inner.size)
            assertEquals("$short hvac class", v.hvacClass, inner[0].tagName)
            assertEquals("$short hvac id", v.known[0].numbers[1], idOf(inner[0]))
            assertZero(inner[0])
            assertTrue("$short hvac has no children", childElements(inner[0]).isEmpty())

            assertEquals("$short pickup class", "com.android.systemui.saicmotor.view.DayNightAutoChangeImageView", inner[1].tagName)
            assertEquals("$short pickup id", v.known[0].numbers[2], idOf(inner[1]))
            assertZero(inner[1])
            assertTrue("$short pickup has no children", childElements(inner[1]).isEmpty())
        }

        val java = File(root, "rescue/src/main/java/app/mg4dash/rescue/RescueService.java").readText()
        val list = java.substringAfter("HVAC_DRAWER_OVERLAYS = {").substringBefore("}")
        assertEquals(HvacDrawerOverlay.PKGS, Regex("\"([^\"]+)\"").findAll(list).map { it.groupValues[1] }.toList())
        assertFalse(HvacDrawerOverlay.PKGS.isEmpty())
    }

    @Test fun transientLostHomeReturnsNullWithoutDisablingOverlay() {
        val ourPkg = "app.mg4dash"
        val ours = ComponentName(ourPkg, "app.mg4dash.MainActivity")
        val resolver = ComponentName("android", "com.android.internal.app.ResolverActivity")
        val lens = ComponentName("com.android.support.car.lenspicker", "com.android.support.car.lenspicker.LensResolverActivity")
        val fallback = ComponentName("com.android.settings", "com.android.settings.FallbackHome")
        val otherLauncher = ComponentName("com.tommasov.mg4simplelauncher", "com.tommasov.mg4simplelauncher.MainActivity")

        assertEquals(true, HvacDrawerOverlay.homeState(ours, ourPkg, stockDisabled = true))
        assertEquals(true, HvacDrawerOverlay.homeState(ours, ourPkg, stockDisabled = false))
        assertNull(HvacDrawerOverlay.homeState(null, ourPkg, stockDisabled = true))
        assertNull(HvacDrawerOverlay.homeState(null, ourPkg, stockDisabled = false))
        assertNull(HvacDrawerOverlay.homeState(resolver, ourPkg, stockDisabled = true))
        assertNull(HvacDrawerOverlay.homeState(lens, ourPkg, stockDisabled = true))
        assertNull(HvacDrawerOverlay.homeState(fallback, ourPkg, stockDisabled = true))
        assertEquals(false, HvacDrawerOverlay.homeState(resolver, ourPkg, stockDisabled = false))
        assertEquals(false, HvacDrawerOverlay.homeState(lens, ourPkg, stockDisabled = false))
        assertEquals(false, HvacDrawerOverlay.homeState(fallback, ourPkg, stockDisabled = false))
        assertEquals(false, HvacDrawerOverlay.homeState(otherLauncher, ourPkg, stockDisabled = true))
        assertEquals(false, HvacDrawerOverlay.homeState(otherLauncher, ourPkg, stockDisabled = false))

        val om = Overlays.managerForTest as FakeOm
        val v = Variant.SWI68
        installFakeOverlay(v)
        setupVariant(v)
        HvacDrawerOverlay.now(c, true, "enabled before transient resolver")
        assertEquals(setOf(v.pkg), om.on)

        HvacDrawerOverlay.homeForTest = { null }
        assertNull(HvacDrawerOverlay.wanted(c))
        // When home state is temporarily lost, startNow retries and now() leaves the active overlay untouched
        HvacDrawerOverlay.startNow(c, "transient check")
        assertEquals(setOf(v.pkg), om.on)
        assertTrue(HvacDrawerOverlay.active)
        HvacDrawerOverlay.now(c, true, "transient mid-call")
        assertEquals(setOf(v.pkg), om.on)
        assertTrue(HvacDrawerOverlay.active)

        // refuse() still disables the overlay immediately even when home state is unknown
        HvacDrawerOverlay.refuse(c)
        assertEquals(false, HvacDrawerOverlay.wanted(c))
        HvacDrawerOverlay.now(c, true, "refused while home null")
        assertTrue(om.on.isEmpty())
        assertFalse(HvacDrawerOverlay.active)

        // Alternating true -> null advances retryCount across retries instead of resetting to 0 forever
        HvacDrawerOverlay.resetForTests()
        Prefs(c).raw.edit().clear().putBoolean("hide_saic_climate", true).commit()
        setupVariant(v)
        var calls = 0
        val secondAttemptDone = CountDownLatch(1)
        HvacDrawerOverlay.homeForTest = {
            calls++
            if (calls == 4) secondAttemptDone.countDown()
            if (calls % 2 == 1) true else null
        }
        HvacDrawerOverlay.retryMs = 1L
        HvacDrawerOverlay.startNow(c, "flapping home")
        assertEquals(1, HvacDrawerOverlay.retryCountForTest())
        shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.MILLISECONDS)
        assertTrue("retry task executed on worker", secondAttemptDone.await(2, TimeUnit.SECONDS))
        val deadline = System.currentTimeMillis() + 2_000L
        while (HvacDrawerOverlay.retryCountForTest() < 2 && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertEquals("retryCount advances to 2 instead of resetting", 2, HvacDrawerOverlay.retryCountForTest())

        // midW == false disables an already-enabled overlay instead of desyncing active
        HvacDrawerOverlay.resetForTests()
        setupVariant(v)
        HvacDrawerOverlay.now(c, true, "enabled before mid-check flip")
        assertEquals(setOf(v.pkg), om.on)
        var midCalls = 0
        HvacDrawerOverlay.homeForTest = {
            midCalls++
            midCalls <= 2
        }
        HvacDrawerOverlay.startNow(c, "mid-check became false")
        assertTrue("midW == false disables overlay instead of desyncing active", om.on.isEmpty())
        assertFalse(HvacDrawerOverlay.active)
    }
}
