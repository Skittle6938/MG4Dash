package app.mg4dash

import android.content.Context
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.system.SaicLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** SAIC's debug log (#111): switched exactly as SAIC's engineering app does, again when SAIC turns it back on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SaicLogTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    /** The car's properties, and every set in order. */
    private class FakeProps(vararg start: Pair<String, String>) : SaicLog.Props {
        val values = mutableMapOf(*start)
        val sets = ArrayList<String>()
        override fun get(key: String) = values[key] ?: ""
        override fun set(key: String, value: String): Boolean {
            sets += "$key=$value"
            when {
                key == "ctl.stop" || key == "ctl.start" -> {}
                else -> values[key] = value
            }
            return true
        }
    }

    private fun onCar() = FakeProps("persist.sys.bdlogd" to "1", "persist.sys.bdklogd" to "1", "persist.sys.bdlogd.list" to "1:app;1:kernel")

    @Before fun clean() { ctx.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().clear().commit() }
    @After fun reset() = SaicLog.resetForTest()

    @Test fun hiddenWithoutTheProperties() {
        SaicLog.props = FakeProps()
        assertFalse(SaicLog.available())
        SaicLog.props = onCar()
        assertTrue(SaicLog.available())
    }

    @Test fun onByDefault() {
        val p = onCar(); SaicLog.props = p
        assertTrue(Prefs(ctx).saicLogOff)
        assertTrue(SaicLog.check(ctx, "start +0 s"))
        assertFalse(SaicLog.running())
    }

    @Test fun aChoiceMadeStays() {
        val p = onCar(); SaicLog.props = p
        Prefs(ctx).saicLogOff = false
        assertFalse(SaicLog.check(ctx, "test"))
        assertTrue(p.sets.isEmpty())
    }

    @Test fun nothingDoneWithoutTheProperties() {
        val p = FakeProps(); SaicLog.props = p
        assertFalse(SaicLog.check(ctx, "test"))
        assertTrue(p.sets.isEmpty())
    }

    @Test fun offAsTheEngineeringApp() {
        val p = onCar(); SaicLog.props = p
        SaicLog.setOff(ctx, true, "test")
        assertEquals(listOf("persist.sys.bdklogd=0", "persist.sys.bdlogd=0", "ctl.stop=bdlogd_start"), p.sets)
        assertFalse(SaicLog.running())
        // Already off: nothing written again
        p.sets.clear()
        assertFalse(SaicLog.check(ctx, "test"))
        assertTrue(p.sets.isEmpty())
    }

    @Test fun offAgainWhenSaicTurnsItBackOn() {
        val p = onCar(); SaicLog.props = p
        SaicLog.setOff(ctx, true, "test")
        // SAIC's boot receiver
        p.values["persist.sys.bdlogd"] = "1"; p.values["persist.sys.bdklogd"] = "1"
        assertTrue(SaicLog.check(ctx, "start +30 s"))
        assertFalse(SaicLog.running())
    }

    @Test fun backOnAsTheEngineeringApp() {
        val p = onCar(); SaicLog.props = p
        SaicLog.setOff(ctx, true, "test")
        p.sets.clear()
        SaicLog.setOff(ctx, false, "test")
        assertEquals(listOf("persist.sys.bdklogd=1", "persist.sys.bdlogd=1", "persist.sys.bdlogd.list=1:app;1:kernel", "ctl.start=bdlogd_start"), p.sets)
        assertTrue(SaicLog.running())
        assertFalse(Prefs(ctx).saicLogOff)
        assertFalse(SaicLog.check(ctx, "test"))
    }

    @Test fun checkedEvery5sForTwoMinutes() {
        val early = SaicLog.CHECKS_MS.filter { it <= 120_000 }
        assertEquals(0L, early.first()); assertEquals(120_000L, early.last())
        assertTrue(early.zipWithNext().all { (a, b) -> b - a == 5_000L })
        assertTrue(SaicLog.CHECKS_MS.last() < SaicLog.LATER_MS)
    }

    @Test fun sharedByEveryProfile() = assertFalse(Profiles.isPersonal(SaicLog.KEY))
    @Test fun maintenanceTurnsItBackOnAndNeverOff() {
        val p = FakeProps("persist.sys.bdlogd" to "0", "persist.sys.bdklogd" to "0", "persist.sys.bdlogd.list" to "1:app;1:kernel")
        SaicLog.props = p
        Prefs(ctx).valetMode = true
        SaicLog.maintenance(ctx, true)
        assertTrue(SaicLog.running())
        assertTrue(Prefs(ctx).saicLogOff)
        // SAIC's checks after a start in maintenance mode switch nothing off
        assertFalse(SaicLog.check(ctx, "start +5 s"))
        assertTrue(SaicLog.running())
    }

    @Test fun leavingMaintenanceTurnsItOffAgain() {
        val p = onCar(); SaicLog.props = p
        Prefs(ctx).valetMode = false
        SaicLog.maintenance(ctx, false)
        assertFalse(SaicLog.running())
    }

    @Test fun leavingMaintenanceKeepsItOnWhenTheSettingIsOff() {
        val p = onCar(); SaicLog.props = p
        Prefs(ctx).saicLogOff = false
        SaicLog.maintenance(ctx, false)
        assertTrue(SaicLog.running())
    }

    @Test fun maintenanceWithTheSettingOffChangesNothing() {
        val p = FakeProps("persist.sys.bdlogd" to "0", "persist.sys.bdklogd" to "0")
        SaicLog.props = p
        Prefs(ctx).saicLogOff = false
        Prefs(ctx).valetMode = true
        SaicLog.maintenance(ctx, true)
        assertTrue(p.sets.isEmpty())
    }

    @Test fun uninstallTurnsItBackOn() {
        val p = FakeProps("persist.sys.bdlogd" to "0", "persist.sys.bdklogd" to "0")
        SaicLog.props = p
        SaicLog.restoreForUninstall()
        assertTrue(SaicLog.running())
        assertTrue(Prefs(ctx).saicLogOff)
    }
}
