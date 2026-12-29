package app.mg4dash.system

import android.content.Context
import app.mg4dash.ui.ShortcutTiles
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
import java.util.concurrent.Executor

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class AdbSwitchTest {
    private lateinit var ctx: Context
    private val props = LinkedHashMap<String, String>()
    private val writes = mutableListOf<Pair<String, String>>()
    private var adbSetting = 0

    @Before fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        props.clear()
        writes.clear()
        adbSetting = 0
        AdbSwitch.isMock = { false }
        AdbSwitch.executor = Executor { it.run() }
        AdbSwitch.sleeper = { }
        AdbSwitch.propReader = { props[it] ?: "" }
        AdbSwitch.propWriter = { k, v ->
            writes += k to v
            when (k) {
                "sys.usb.config" -> props["sys.usb.state"] = v
                "persist.sys.service.otg_gadget", "allgo.usb.interface" -> props[k] = v
            }
        }
        AdbSwitch.adbSettingReader = { adbSetting }
        AdbSwitch.adbSettingWriter = { _, v -> adbSetting = v }
    }

    @After fun tearDown() {
        AdbSwitch.resetForTest()
    }

    @Test fun enableWritesAdbSettingAndExactGadgetSequence() {
        AdbSwitch.enable(ctx, "test")
        assertEquals(1, adbSetting)
        assertEquals(
            listOf(
                "persist.sys.service.otg_gadget" to "1",
                "allgo.usb.interface" to "up",
                "sys.usb.config" to "none",
                "sys.usb.config" to "mass_storage,adb",
                "ctl.restart" to "adbd",
            ),
            writes,
        )
        assertTrue(AdbSwitch.on(ctx))
    }

    @Test fun disableClearsAdbSettingAndRestoresUsbHostMode() {
        adbSetting = 1
        props["persist.sys.service.otg_gadget"] = "1"
        props["allgo.usb.interface"] = "up"
        props["sys.usb.state"] = "mass_storage,adb"

        AdbSwitch.disable(ctx, "test")
        assertEquals(0, adbSetting)
        assertEquals(
            listOf(
                "ctl.stop" to "adbd",
                "sys.usb.config" to "none",
                "allgo.usb.interface" to "down",
                "persist.sys.service.otg_gadget" to "0",
                "sys.usb.config" to "host",
            ),
            writes,
        )
        assertEquals("0", props["persist.sys.service.otg_gadget"])
        assertEquals("down", props["allgo.usb.interface"])
        assertEquals("host", props["sys.usb.state"])
        assertFalse(AdbSwitch.on(ctx))
    }

    @Test fun onReportsTrueWhenOtgGadgetStuckAfterRebootAndEnableStillStartsAdbd() {
        adbSetting = 0
        props["persist.sys.service.otg_gadget"] = "1"
        props["sys.usb.state"] = "host"

        assertTrue("stuck gadget must show as ON so user can disable it", AdbSwitch.on(ctx))
        AdbSwitch.enable(ctx, "boot")
        assertEquals(1, adbSetting)
        assertTrue(writes.contains("ctl.restart" to "adbd"))
    }

    @Test fun shortcutTileDisablesAdbWhenActive() {
        adbSetting = 1
        props["persist.sys.service.otg_gadget"] = "1"
        props["sys.usb.state"] = "mass_storage,adb"

        ShortcutTiles.act(ctx, ShortcutTiles.Tile.ADB, ShortcutTiles.Shown("On", inverted = true))
        assertEquals(0, adbSetting)
        assertEquals("0", props["persist.sys.service.otg_gadget"])
        assertEquals("host", props["sys.usb.state"])
    }

    @Test fun disableStillCleansUpWhenAllgoOrUsbStateStuck() {
        adbSetting = 0
        props["persist.sys.service.otg_gadget"] = "0"
        props["allgo.usb.interface"] = "up"
        props["sys.usb.state"] = "mass_storage,adb"

        AdbSwitch.disable(ctx, "cleanup")
        assertEquals("down", props["allgo.usb.interface"])
        assertEquals("host", props["sys.usb.state"])
        assertEquals("0", props["persist.sys.service.otg_gadget"])
    }
}
