package app.mg4dash

import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CruiseMode
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.LaneModes
import app.mg4dash.car.VehicleState
import app.mg4dash.system.AidSwitch
import app.mg4dash.system.Firmware
import app.mg4dash.system.PresetField
import app.mg4dash.system.ProfileVehicle
import app.mg4dash.system.WheelPress
import app.mg4dash.system.WheelShortcuts
import app.mg4dash.system.WheelSide
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.ShortcutTiles.Tile
import app.mg4dash.ui.Toasts
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

/** #231: ACC / TJA and lane keeping from a star key, the menu, the Vehicle page and the profiles. */
@RunWith(RobolectricTestRunner::class)
class CruiseModeTest {
    private val c: Context = ApplicationProvider.getApplicationContext()
    private val before = CarBridge.state.value
    /** The car's calls, in order, and its values. */
    private val calls = mutableListOf<Pair<String, Int>>()
    private var car = mutableMapOf<String, Int?>()

    @Before fun setUp() {
        DriveSettings.cruiseHook = { name, v -> if (v == null) car[name] else { calls += name to v; null } }
        AidSwitch.towing = { false }
        Toasts.sent.clear()
    }

    @After fun tearDown() {
        DriveSettings.cruiseHook = null; DriveSettings.testRoute = null; CarBridge.driveSink = null
        AidSwitch.towing = { app.mg4dash.car.TowingMode.read() }
        LaneModes.setForTest(null, null); CarBridge.clearPending(); CarBridge.testState { before }
    }

    private fun wait(done: () -> Boolean) {
        for (i in 0 until 200) { shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS); if (done()) return; Thread.sleep(10) }
        fail("not done")
    }
    private fun said() = Toasts.sent.lastOrNull()?.text?.toString()

    @Test fun eachRouteReadsAndWritesItsOwnCall() {
        data class Case(val route: DriveSettings.Route, val get: String, val set: String, val acc: Int, val tja: Int, val off: Int)
        for (k in listOf(
            Case(DriveSettings.Route.A9, "getAccTjaState", "setAccTjaState", 1, 2, 4),
            Case(DriveSettings.Route.VSM_68, "getAccTjaMode", "setAccTjaMode", 1, 2, 4),
            Case(DriveSettings.Route.VPM_133, "getMixProperty", "setMixProperty", 3, 4, 0))) {
            DriveSettings.testRoute = k.route
            for ((mode, raw) in listOf(CruiseMode.ACC to k.acc, CruiseMode.TJA to k.tja, CruiseMode.OFF to k.off)) {
                car = mutableMapOf(k.get to raw); calls.clear()
                assertEquals("${k.route} read $raw", mode, DriveSettings.cruiseMode())
                assertTrue(DriveSettings.setCruiseMode(mode))
                assertEquals("${k.route} write", listOf(k.set to raw), calls)
            }
            for (bad in listOf(null, -1, 99)) { car = mutableMapOf(k.get to bad); assertNull("${k.route} $bad", DriveSettings.cruiseMode()) }
            calls.clear(); assertFalse(DriveSettings.setCruiseMode(CruiseMode.LIMITER)); assertTrue(calls.isEmpty())
        }
    }

    @Test fun limiterOffWithAccAsTheStockPage() {
        DriveSettings.testRoute = DriveSettings.Route.A9
        car["getSasMode"] = 2
        DriveSettings.setCruiseMode(CruiseMode.TJA)
        assertEquals(listOf("setAccTjaState" to 2, "setSasMode" to 0), calls)
        calls.clear(); DriveSettings.setCruiseMode(CruiseMode.OFF)
        assertEquals("cruise off leaves the limiter", listOf("setAccTjaState" to 4), calls)
        DriveSettings.testRoute = DriveSettings.Route.VPM_133
        for (v in 1..2) { car["getMixProperty"] = v; assertEquals(CruiseMode.LIMITER, DriveSettings.cruiseMode()) }
    }

    @Test fun neverOffFromAStar() {
        for (v in listOf(CruiseMode.ACC, CruiseMode.TJA, CruiseMode.OFF, CruiseMode.LIMITER)) assertNotEquals(CruiseMode.OFF, CruiseMode.toggled(v))
        assertEquals(CruiseMode.TJA, CruiseMode.toggled(CruiseMode.ACC)); assertEquals(CruiseMode.ACC, CruiseMode.toggled(CruiseMode.TJA))
        assertEquals(CruiseMode.OFF, CruiseMode.next(CruiseMode.TJA))
        LaneModes.setForTest(69, 3)
        assertEquals(listOf<Int?>(2, 3, 1), (1..3).map { AidSwitch.Aid.LANE.next(VehicleState(lasMode = it)) })
        assertEquals("shown as assist", 1, AidSwitch.Aid.LANE.next(VehicleState(lasMode = 5)))
        assertNull(AidSwitch.Aid.CRUISE.next(VehicleState()))
    }

    @Test fun starPressSwitchesAndTellsTheMode() {
        val sent = mutableListOf<String>(); CarBridge.driveSink = { f, _ -> sent += f }
        CarBridge.testState { it.copy(cruiseMode = CruiseMode.ACC) }
        assertTrue(AidSwitch.step(c, AidSwitch.Aid.CRUISE))
        wait { said() != null }
        assertEquals(listOf("cruiseMode"), sent); assertEquals(CruiseMode.TJA, CarBridge.state.value.cruiseMode)
        assertEquals(c.getString(R.string.cr_now, c.getString(R.string.vh_cruise), CruiseMode.label(CruiseMode.TJA)), said())
    }

    @Test fun refusalAndTowingAreTold() {
        val sent = mutableListOf<String>()
        // The car puts its own value back once the command is sent
        CarBridge.driveSink = { f, _ -> sent += f; CarBridge.testState { it.copy(cruiseMode = CruiseMode.ACC) } }
        CarBridge.testState { it.copy(cruiseMode = CruiseMode.ACC) }
        var undone = 0
        AidSwitch.step(c, AidSwitch.Aid.CRUISE) { undone++ }
        wait { said() != null }
        assertEquals(c.getString(R.string.dv_not_confirmed), said()); assertEquals(1, undone)

        sent.clear(); Toasts.sent.clear(); AidSwitch.towing = { true }
        for (aid in AidSwitch.Aid.values()) {
            CarBridge.testState { it.copy(cruiseMode = CruiseMode.ACC, lasMode = 1) }
            Toasts.sent.clear(); AidSwitch.step(c, aid); wait { said() != null }
            assertEquals(c.getString(R.string.cr_towing), said())
        }
        assertTrue("nothing sent while towing", sent.isEmpty())

        CarBridge.testState { it.copy(cruiseMode = null) }; Toasts.sent.clear()
        assertFalse(AidSwitch.step(c, AidSwitch.Aid.CRUISE))
        assertEquals(c.getString(R.string.dv_unavailable), said())
    }

    @Test fun offeredOnlyWhenTheCarAnswers() {
        CarBridge.testState { it.copy(cruiseMode = null, lasMode = 2) }
        assertFalse(WheelShortcuts.aidOffered(WheelShortcuts.CRUISE)); assertTrue(WheelShortcuts.aidOffered(WheelShortcuts.LANE))
        assertFalse(ShortcutTiles.read(c, Tile.CRUISE).available)
        assertFalse(PresetField.CRUISE.availableIn(CarBridge.state.value))
        CarBridge.testState { it.copy(cruiseMode = CruiseMode.TJA) }
        assertTrue(WheelShortcuts.aidOffered(WheelShortcuts.CRUISE)); assertTrue(PresetField.CRUISE.availableIn(CarBridge.state.value))
        val shown = ShortcutTiles.read(c, Tile.CRUISE)
        for ((mode, icon) in listOf(CruiseMode.ACC to R.drawable.ic_sc_cruise, CruiseMode.TJA to R.drawable.ic_sc_tja, CruiseMode.OFF to R.drawable.ic_sc_cruise))
            assertEquals("icon of mode $mode", icon, ShortcutTiles.icon(Tile.CRUISE, ShortcutTiles.aidShown(AidSwitch.Aid.CRUISE, mode)))
        for ((mode, icon) in listOf(1 to R.drawable.ic_sc_lane, 2 to R.drawable.ic_sc_lane_alert, 3 to R.drawable.ic_sc_lane, 5 to R.drawable.ic_sc_lane))
            assertEquals("icon of lane mode $mode", icon, ShortcutTiles.icon(Tile.LANE, ShortcutTiles.aidShown(AidSwitch.Aid.LANE, mode)))
        assertEquals(CruiseMode.label(CruiseMode.TJA), shown.state); assertTrue(ShortcutTiles.lit(Tile.CRUISE, shown))
        CarBridge.testState { it.copy(cruiseMode = CruiseMode.OFF, lasMode = 1) }
        assertFalse(ShortcutTiles.lit(Tile.CRUISE, ShortcutTiles.read(c, Tile.CRUISE)))
        assertFalse(ShortcutTiles.lit(Tile.LANE, ShortcutTiles.read(c, Tile.LANE)))
        WheelShortcuts.set(c, WheelSide.RIGHT, WheelPress.LONG, WheelShortcuts.CRUISE)
        assertEquals(c.getString(R.string.wh_cruise), WheelShortcuts.label(c, WheelShortcuts.action(c, WheelSide.RIGHT, WheelPress.LONG)))
        WheelShortcuts.clear(c, WheelSide.RIGHT)
    }

    @Test fun profiles() {
        val f = PresetField.CRUISE
        assertEquals(CruiseMode.CHOICES.toList(), f.options())
        for (v in f.options()) { assertTrue(f.accepts(v)); assertTrue(f.label(c, v).isNotBlank()) }
        assertEquals("the limiter counts as off", CruiseMode.OFF, f.read(VehicleState(cruiseMode = CruiseMode.LIMITER)))
        assertFalse("held while towing", ProfileVehicle.applies(f, true)); assertTrue(ProfileVehicle.applies(f, false))
        val sent = mutableListOf<String>(); CarBridge.driveSink = { n, _ -> sent += n }
        f.send(CruiseMode.TJA)
        assertEquals(listOf("cruiseMode"), sent); assertEquals(CruiseMode.TJA, f.read(CarBridge.state.value))
    }

    /** The Vehicle page's three tiles: every name and mode whole in every language, in both docks. */
    @Test fun theThreeTilesShowTheirTextsWhole() {
        val lasModes = listOf(1, 2, 3, 5); val cut = mutableListOf<String>()
        for (l in listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs")) {
            org.robolectric.RuntimeEnvironment.setQualifiers("$l-w1920dp-h720dp-land-mdpi")
            CarBridge.testState { it.copy(connected = true, cruiseMode = CruiseMode.ACC, lasMode = 3, fcwState = 2, fcwBrakeMode = 2) }
            val a = org.robolectric.Robolectric.buildActivity(app.mg4dash.pages.VehicleActivity::class.java).setup().get()
            fun tile(n: String) = app.mg4dash.pages.VehicleActivity::class.java.getDeclaredField(n).apply { isAccessible = true }.get(a) as app.mg4dash.showroom.ShowroomKit.Tile
            for (i in 0..3) {
                CarBridge.testState { it.copy(cruiseMode = listOf(CruiseMode.OFF, CruiseMode.ACC, CruiseMode.TJA)[i % 3], lasMode = lasModes[i], fcwState = if (i == 0) 1 else 2, fcwBrakeMode = 1 + i % 2) }
                repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS) }
                for (n in listOf("cruise", "lane", "aeb")) for (v in tile(n).let { listOf(it.title, it.value) }) {
                    assertTrue("$l $n shown", v.isShown && v.width > 0)
                    if (v.layout.getEllipsisCount(0) > 0 || v.paint.measureText(v.text.toString()) > v.width + 1) cut += "$l $n: ${v.text} ${v.paint.measureText(v.text.toString())} in ${v.width}"
                }
            }
            a.finish()
        }
        assertEquals(emptyList<String>(), cut)
    }

    @Test fun textsInEveryLanguage() {
        for (l in listOf("en", "fr", "de", "es", "it", "nl", "tr", "cs")) {
            val x = c.createConfigurationContext(android.content.res.Configuration(c.resources.configuration).apply { setLocale(java.util.Locale(l)) })
            for (r in listOf(R.string.vh_cruise, R.string.wh_cruise, R.string.wh_lane, R.string.cr_acc, R.string.cr_tja, R.string.cr_ica, R.string.cr_limiter, R.string.cr_towing))
                assertTrue("$l", x.getString(r).isNotBlank())
            val t = x.getString(R.string.cr_now, x.getString(R.string.vh_cruise), "TJA")
            assertTrue("$l: $t", t.startsWith(x.getString(R.string.vh_cruise)) && t.endsWith("TJA"))
        }
        assertEquals(c.getString(R.string.cr_ica), CruiseMode.label(CruiseMode.TJA, Firmware.Gen.SWI133))
        assertEquals(c.getString(R.string.cr_tja), CruiseMode.label(CruiseMode.TJA, Firmware.Gen.SWI69))
    }
}
