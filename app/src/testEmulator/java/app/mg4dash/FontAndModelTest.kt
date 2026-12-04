package app.mg4dash

import android.content.res.Configuration
import app.mg4dash.system.AppLanguage
import app.mg4dash.system.Firmware
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #170: MG4Dash's own text size whatever the car's font size; #166: an SWI68 is never taken for a 51 kWh. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FontAndModelTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    /** The car's font size enlarged: MG4Dash's screens stay at their own size; at 1, nothing is wrapped. */
    @Test fun ownTextSize() {
        val big = ctx.createConfigurationContext(Configuration(ctx.resources.configuration).apply { fontScale = 1.3f })
        assertEquals(1.3f, big.resources.configuration.fontScale)
        assertEquals(1f, AppLanguage.wrap(big).resources.configuration.fontScale)
        val normal = ctx.createConfigurationContext(Configuration(ctx.resources.configuration).apply { fontScale = 1f })
        assertSame("nothing to change", normal, AppLanguage.wrap(normal))
    }

    private fun firmware(gen: Firmware.Gen?) {
        Firmware::class.java.getDeclaredField("cached").apply { isAccessible = true }.set(Firmware, gen)
    }

    /** Never chosen: 64 kWh on SWI68, 51 elsewhere; a choice made stays. */
    @Test fun batteryModelByFirmware() {
        val p = Prefs(ctx)
        try {
            p.raw.edit().remove("battery_model").commit()
            firmware(Firmware.Gen.SWI68); assertEquals(64, p.batteryModel)
            firmware(Firmware.Gen.SWI69); assertEquals(51, p.batteryModel)
            firmware(Firmware.Gen.SWI68); p.batteryModel = 77
            assertEquals(77, Prefs(ctx).batteryModel)
        } finally { firmware(null); p.raw.edit().remove("battery_model").commit() }
    }
}
