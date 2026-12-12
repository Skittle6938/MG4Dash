package app.mg4dash

import app.mg4dash.car.CarBridge
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.OnePedalConfig
import app.mg4dash.car.VehicleState
import app.mg4dash.system.PresetField
import app.mg4dash.ui.DrivingCard
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** One-pedal driving hidden on a car that does not have it (#213), as the stock settings app (byte 0x2170426c = 1). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class OnePedalConfigTest {
    @After fun forget() = OnePedalConfig.setForTest(null)

    @Test fun byteAsTheStockApp() {
        assertEquals(0, OnePedalConfig.fromBytes(byteArrayOf(0)))
        assertEquals(1, OnePedalConfig.fromBytes(byteArrayOf(1, 5)))
        assertNull("any other value: unknown", OnePedalConfig.fromBytes(byteArrayOf(-1)))
        assertNull(OnePedalConfig.fromBytes(byteArrayOf()))
        assertNull(OnePedalConfig.fromBytes(null))
    }

    @Test fun offeredUnlessTheCarSaysNo() {
        OnePedalConfig.setForTest(null); assertTrue("unread: as before", OnePedalConfig.offered())
        OnePedalConfig.setForTest(0); assertTrue(OnePedalConfig.offered())
        OnePedalConfig.setForTest(1); assertFalse(OnePedalConfig.offered())
    }

    @Test fun manualChoiceWins() {
        OnePedalConfig.setForTest(1)
        OnePedalConfig.choice = 1; assertTrue("shown by hand", OnePedalConfig.offered())
        OnePedalConfig.setForTest(0)
        OnePedalConfig.choice = 2; assertFalse("hidden by hand", OnePedalConfig.offered())
        OnePedalConfig.setForTest(null)
        OnePedalConfig.choice = 2; assertFalse(OnePedalConfig.offered())
    }

    @Test fun profileChoices() {
        OnePedalConfig.setForTest(0)
        assertTrue(DriveSettings.REGEN_ONE_PEDAL in PresetField.REGEN.options())
        OnePedalConfig.setForTest(1)
        assertEquals(listOf(0, 1, 2, 3), PresetField.REGEN.options())
    }

    @Test fun noToggleWhenNotFitted() {
        OnePedalConfig.setForTest(1)
        val before = CarBridge.state.value.onePedal
        CarBridge.toggleOnePedal()
        assertEquals(before, CarBridge.state.value.onePedal)
    }

    private fun chips(v: View, out: MutableList<TextView> = mutableListOf()): List<TextView> {
        if (v is TextView && v.isClickable && v.text.isNotEmpty()) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) chips(v.getChildAt(i), out)
        return out
    }

    @Test fun drivingCardFollowsTheCar() {
        val act = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val card = DrivingCard(act).apply { form = DrivingCard.Form.FULL }
        fun shown() = chips(card).count { it.text.toString() == act.getString(R.string.rg_one_pedal) }
        card.show()
        assertEquals(1, shown())
        OnePedalConfig.setForTest(1)
        card.show()
        assertEquals("hidden once the car says it has none", 0, shown())
    }
}
