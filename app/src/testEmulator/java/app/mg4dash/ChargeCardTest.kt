package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargePoint
import app.mg4dash.system.Prefs
import app.mg4dash.ui.ChargeButton
import app.mg4dash.ui.ChargeCard
import app.mg4dash.ui.spreadSoc
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * The energy card during a charge (design A1, 01/12/2026): the live curve takes the card's place while the power flows,
 * and the card comes back as it was after it, or while the charge waits; turned off in the card's options, nothing
 * changes. Its charge button follows the car. The side bar's Energy button from the charge pages. And the curve by %:
 * the car's % steps spread so that the line does not climb and fall at each step.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ChargeCardTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())

    /** The car as the tests before left it, given back after: the next tests in the process use it. */
    private lateinit var carBefore: VehicleState
    @org.junit.Before fun keepCar() { carBefore = CarBridge.state.value }

    @After fun reset() { ChargeLog.setForTest(null, emptyList()); ChargeShots.car(carBefore) }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)

    @Test fun inPlaceOfTheCardDuringASession() {
        prefs.raw.edit().putBoolean("tutorial_shortcuts_seen", true).commit()
        ChargeLog.setForTest(ChargeSamples.liveDc(), emptyList())
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        idle()
        val card = a.findViewById<ViewGroup>(R.id.energyCard)
        val live = all(card).filterIsInstance<ChargeCard>()
        assertEquals("one live curve in the energy card", 1, live.size)
        assertTrue(live[0].isShown)
        val rows = (0 until card.childCount).map { card.getChildAt(it) }.filter { it !== live[0] }
        assertTrue("the card's own rows hidden", rows.all { it.visibility == View.GONE })
        // The session over: the card as it was
        ChargeLog.setForTest(null, emptyList())
        idle()
        assertTrue(all(card).none { it is ChargeCard })
        assertTrue("the card's rows back", rows.any { it.visibility == View.VISIBLE })
    }

    /** the owner, 01/12/2026: plugged in, the charge paused (or not started): the card itself, with its Charge button. */
    @Test fun theCardItselfWhileNothingFlows() {
        prefs.raw.edit().putBoolean("tutorial_shortcuts_seen", true).commit()
        val live = ChargeSamples.liveAc()
        val last = live.points.last()
        ChargeLog.setForTest(live.copy(points = live.points + ChargePoint(last.t + 60_000L, last.soc, 0f, 380f, 0f, live.kwh)), emptyList())
        ChargeShots.car(VehicleState(connected = true, batteryPercent = 65, chargeStatus = 8, chargeCtrl = 2))
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        idle()
        assertTrue(all(a.findViewById(R.id.energyCard)).none { it is ChargeCard })
        val btn = a.findViewById<TextView>(R.id.chargeAction)
        assertEquals(View.VISIBLE, btn.visibility)
        assertEquals(a.getString(R.string.charge_btn), btn.text.toString())
    }

    /** the owner, 01/12/2026: the live card's button, large, says what the car is doing and does the other. */
    @Test fun theLiveCardsButtonFollowsTheCar() {
        prefs.raw.edit().putBoolean("tutorial_shortcuts_seen", true).commit()
        ChargeLog.setForTest(ChargeSamples.liveDc(), emptyList())
        ChargeShots.car(VehicleState(connected = true, batteryPercent = 49, chargeStatus = 10, chargeCtrl = 1))
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        idle()
        val live = all(a.findViewById(R.id.energyCard)).filterIsInstance<ChargeCard>().single()
        val btn = all(live).filterIsInstance<TextView>().single { it.text.toString() == a.getString(R.string.stop_btn) }
        assertTrue(btn.isShown)
        assertTrue("${btn.height} px", btn.height >= (50 * a.resources.displayMetrics.density).toInt())
        btn.performClick()
        idle()
        assertEquals(8, CarBridge.state.value.chargeStatus)
        assertEquals(a.getString(R.string.charge_btn), btn.text.toString())
        // V2L: Stop V2L while it gives, Start V2L once switched off
        ChargeLog.setForTest(ChargeSamples.liveV2l(), emptyList())
        ChargeShots.car(VehicleState(connected = true, batteryPercent = 78, chargeStatus = 13, chargeCtrl = 2, dischargeCtrl = 1))
        idle()
        val v2l = all(all(a.findViewById(R.id.energyCard)).filterIsInstance<ChargeCard>().single()).filterIsInstance<TextView>()
            .single { it.text.toString() == a.getString(R.string.v2l_stop) }
        v2l.performClick()
        idle()
        // Switched off: the card itself, with Start V2L
        assertTrue(all(a.findViewById(R.id.energyCard)).none { it is ChargeCard })
        assertEquals(a.getString(R.string.v2l_start), a.findViewById<TextView>(R.id.chargeAction).text.toString())
    }

    /** #260: SWI69 R21 / SWI131 R05 lack getChargeCtrlStatus (chargeCtrl stays null); DC/AC charging still shows Stop. */
    @Test fun dcChargingWithoutChargeCtrlStillShowsStopButton() {
        prefs.raw.edit().putBoolean("tutorial_shortcuts_seen", true).commit()
        val dc = VehicleState(connected = true, batteryPercent = 49, chargeStatus = 10, chargeCtrl = null)
        assertTrue(VehicleState.isChargingActive(dc))
        assertTrue(ChargeButton.stops(dc))
        assertTrue(ChargeButton.canStop(dc))
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        assertEquals(a.getString(R.string.stop_btn), ChargeButton.label(a, dc))
        for (status in listOf(7, 9)) {
            val idleCar = VehicleState(connected = true, batteryPercent = 49, chargeStatus = status, chargeCtrl = null)
            assertEquals("status $status", false, VehicleState.isChargingActive(idleCar))
            assertEquals("status $status", false, ChargeButton.stops(idleCar))
            assertEquals(a.getString(R.string.charge_btn), ChargeButton.label(a, idleCar))
        }
        ChargeLog.setForTest(ChargeSamples.liveDc(), emptyList())
        ChargeShots.car(dc)
        idle()
        val live = all(a.findViewById(R.id.energyCard)).filterIsInstance<ChargeCard>().single()
        val btn = all(live).filterIsInstance<TextView>().single { it.text.toString() == a.getString(R.string.stop_btn) }
        assertTrue(btn.isShown)
        btn.performClick()
        idle()
        assertEquals(8, CarBridge.state.value.chargeStatus)
    }

    /** With the three-pane Energy page, the charge page stops the charge itself, after a question. */
    @Test fun theChargePageStopsTheChargeAfterAQuestion() {
        prefs.raw.edit().putBoolean("tutorial_shortcuts_seen", true).putInt("energy_layout", 1).commit()
        ChargeLog.setForTest(ChargeSamples.liveDc(), emptyList())
        ChargeShots.car(VehicleState(connected = true, batteryPercent = 49, chargeStatus = 10, chargeCtrl = 1))
        val a = Robolectric.buildActivity(app.mg4dash.pages.ChargeActivity::class.java).setup().visible().get()
        idle()
        fun texts(v: View) = all(v).filterIsInstance<TextView>()
        val stop = a.getString(R.string.sh_charge_stop)
        fun chip() = texts(a.window.decorView).single { it.isShown && it.text.toString() == stop }
        fun answer(id: Int) {
            chip().performClick(); idle()
            val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            assertTrue(d.isShowing)
            assertEquals("nothing before the answer", 1, CarBridge.state.value.chargeCtrl)
            texts(d.window!!.decorView).single { it.isClickable && it.text.toString() == a.getString(id) }.performClick(); idle()
        }
        answer(R.string.cancel)
        assertEquals(1, CarBridge.state.value.chargeCtrl)
        answer(R.string.stop_btn)
        assertEquals(8, CarBridge.state.value.chargeStatus)
        a.finish()
    }

    /** the owner, 01/12/2026: on the charge pages, the side bar's Energy button goes back to the Energy page. */
    @Test fun theBarsEnergyButtonGoesBackToTheEnergyPage() {
        for (vertical in listOf(false, true)) {
            prefs.raw.edit().putBoolean("tutorial_shortcuts_seen", true).putBoolean("vertical_dock", vertical).commit()
            for (page in listOf(app.mg4dash.pages.ChargeActivity::class.java, app.mg4dash.pages.ChargeHistoryActivity::class.java)) {
                val a = Robolectric.buildActivity(page).setup().visible().get()
                idle()
                val label = a.getString(R.string.dock_energy)
                all(a.window.decorView).first { v -> v.isClickable && (v.contentDescription?.toString() == label ||
                    (v is ViewGroup && (0 until v.childCount).any { (v.getChildAt(it) as? TextView)?.text?.toString() == label })) }.performClick()
                val next = shadowOf(a).nextStartedActivity
                assertEquals("${page.simpleName}, vertical $vertical", app.mg4dash.pages.EnergyActivity::class.java.name, next?.component?.className)
                assertTrue(a.isFinishing)
            }
        }
    }

    @Test fun offInTheOptions() {
        prefs.raw.edit().putBoolean("tutorial_shortcuts_seen", true).putBoolean("chg_enabled", false).commit()
        ChargeLog.setForTest(ChargeSamples.liveDc(), emptyList())
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
        idle()
        assertTrue(all(a.findViewById(R.id.energyCard)).none { it is ChargeCard })
    }

    @Test fun percentStepsSpread() {
        // Whole % steps, four points each
        val pts = (0 until 12).map { i -> ChargePoint(i * 5_000L, 20f + i / 4, 100f, 380f, 263f, i * .155f) }
        val x = spreadSoc(pts)
        for (i in 1 until x.size) assertTrue("rising at $i: ${x[i - 1]} → ${x[i]}", x[i] > x[i - 1])
        assertEquals(20f, x[0], 1e-4f)
        assertEquals(20.75f, x[3], .01f)
        assertEquals(21f, x[4], 1e-4f)
        // The newest step goes on, short of the next one
        assertTrue("${x[11]}", x[11] > 22f && x[11] < 23f)
        // Tenths, every point its own: unchanged
        val fine = (0 until 10).map { i -> ChargePoint(i * 5_000L, 20f + i * .1f, 100f, 380f, 263f, i * .062f) }
        assertArrayEquals(fine.map { it.soc }.toFloatArray(), spreadSoc(fine), 1e-5f)
    }
}
