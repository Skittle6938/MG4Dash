package app.mg4dash

import app.mg4dash.system.StockRadioSwitch
import app.mg4dash.system.StockRadioSwitch.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The stock radio switched off for the trial (MG4Radio #6), and back whenever it should be. */
class StockRadioSwitchTest {
    private fun d(option: Boolean = true, legacy: Boolean = true, rd: Boolean = true, rdOn: Boolean = true, stock: Boolean = true,
                  maintenance: Boolean = false, stockOff: Boolean = false, marked: Boolean = false) =
        StockRadioSwitch.decide(option, legacy, rd, rdOn, stock, maintenance, stockOff, marked)

    @Test fun offeredOnlyOnLegacyWithBothRadios() {
        assertTrue(StockRadioSwitch.offered(legacy = true, radioDash = true, stockRadio = true))
        assertFalse(StockRadioSwitch.offered(legacy = false, radioDash = true, stockRadio = true))
        assertFalse(StockRadioSwitch.offered(legacy = true, radioDash = false, stockRadio = true))
        assertFalse(StockRadioSwitch.offered(legacy = true, radioDash = true, stockRadio = false))
    }

    @Test fun switchedOffWhenTheOptionIsOn() {
        assertEquals(Action.SWITCH_OFF, d())
        assertEquals("already off by us", Action.NONE, d(stockOff = true, marked = true))
        assertEquals("off by someone else: left alone", Action.NONE, d(stockOff = true, marked = false))
        assertEquals("option off, never touched", Action.NONE, d(option = false))
    }

    @Test fun backOnWheneverItShouldBe() {
        val ours = { o: Boolean, l: Boolean, rd: Boolean, rdOn: Boolean, m: Boolean -> d(option = o, legacy = l, rd = rd, rdOn = rdOn, maintenance = m, stockOff = true, marked = true) }
        assertEquals("option off", Action.SWITCH_ON, ours(false, true, true, true, false))
        assertEquals("Radio Dash removed", Action.SWITCH_ON, ours(true, true, false, false, false))
        assertEquals("Radio Dash switched off", Action.SWITCH_ON, ours(true, true, true, false, false))
        assertEquals("maintenance mode", Action.SWITCH_ON, ours(true, true, true, true, true))
        assertEquals("not LEGACY any more", Action.SWITCH_ON, ours(true, false, true, true, false))
        // Out of maintenance mode, the option still on: off again
        assertEquals(Action.SWITCH_OFF, d(maintenance = false, stockOff = false, marked = false))
    }

    @Test fun serviceFollowsTheApp() {
        val ds = { before: Boolean, after: Boolean, off: Boolean -> StockRadioSwitch.decideService(before, after, off) }
        assertEquals("switched off with the app", Action.SWITCH_OFF, ds(false, true, false))
        assertEquals("caught up where only the app was off (before #215)", Action.SWITCH_OFF, ds(true, true, false))
        assertEquals("already off", Action.NONE, ds(true, true, true))
        assertEquals("back on with the app", Action.SWITCH_ON, ds(true, false, true))
        assertEquals("off by someone else: left alone", Action.NONE, ds(false, false, true))
        assertEquals("never touched", Action.NONE, ds(false, false, false))
    }

    @Test fun keys() {
        assertEquals("mg4dash_stock_radio_off", StockRadioSwitch.KEY)
        assertEquals("com.saicmotor.hmi.radio", StockRadioSwitch.STOCK_RADIO)
        assertEquals("com.saicmotor.service.radio", StockRadioSwitch.SERVICE)
    }
}
