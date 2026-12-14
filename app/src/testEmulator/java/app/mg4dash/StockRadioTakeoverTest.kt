package app.mg4dash

import android.provider.Settings
import app.mg4dash.system.Prefs
import app.mg4dash.system.StockRadioTakeover
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The trial's switch read by Radio Dash: Radio Dash takes the radio back from the stock radio's service (LEGACY only). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StockRadioTakeoverTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private fun global(): String? = Settings.Global.getString(ctx.contentResolver, StockRadioTakeover.KEY)

    @After fun tearDown() { Prefs(ctx).valetMode = false; Prefs(ctx).raw.edit().remove(StockRadioTakeover.PREF).commit() }

    @Test fun keysAndService() {
        assertEquals("radiodash_stock_takeover", StockRadioTakeover.KEY)
        assertEquals("com.saicmotor.service.radio", StockRadioTakeover.SERVICE)
    }

    @Test fun offeredOnlyOnLegacyWithRadioDashAndTheStockService() {
        assertTrue(StockRadioTakeover.offered(legacy = true, radioDash = true, service = true))
        assertFalse(StockRadioTakeover.offered(legacy = false, radioDash = true, service = true))
        assertFalse(StockRadioTakeover.offered(legacy = true, radioDash = false, service = true))
        assertFalse(StockRadioTakeover.offered(legacy = true, radioDash = true, service = false))
    }

    @Test fun absentKeyIsOff() {
        assertFalse(StockRadioTakeover.on(null))
        assertFalse(StockRadioTakeover.on("0"))
        assertFalse(StockRadioTakeover.on(""))
        assertTrue(StockRadioTakeover.on("1"))
        assertFalse("off by default", StockRadioTakeover.option(ctx))
    }

    @Test fun writesOneAndZero() {
        StockRadioTakeover.apply(ctx, "start")
        assertNull("never on: the key stays absent", global())
        StockRadioTakeover.setOption(ctx, true)
        assertEquals("1", global())
        StockRadioTakeover.setOption(ctx, false)
        assertEquals("0", global())
    }

    @Test fun zeroInMaintenanceThenTheChoiceBack() {
        StockRadioTakeover.setOption(ctx, true)
        Prefs(ctx).valetMode = true
        StockRadioTakeover.apply(ctx, "maintenance")
        assertEquals("0", global())
        assertTrue("the choice is kept", StockRadioTakeover.option(ctx))
        Prefs(ctx).valetMode = false
        StockRadioTakeover.apply(ctx, "maintenance left")
        assertEquals("1", global())
        StockRadioTakeover.restore(ctx, "uninstall")
        assertEquals("0", global())
    }
}
