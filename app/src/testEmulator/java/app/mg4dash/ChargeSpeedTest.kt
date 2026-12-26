package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargePoint
import app.mg4dash.energy.ChargeSession
import app.mg4dash.energy.ChargeSpeed
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.energy.TrueSoc
import app.mg4dash.pages.ChargeActivity
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.ui.ChargeCard
import app.mg4dash.ui.SimpleSlot
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ChargeSpeedTest {
    private val appCtx get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(appCtx)
    private lateinit var carBefore: VehicleState
    private lateinit var localeBefore: Locale
    private var carConsBefore: Float? = null
    private lateinit var lastYearBefore: EnergyMonitor.Totals

    @Suppress("UNCHECKED_CAST")
    private fun setLastYear(t: EnergyMonitor.Totals) {
        val f = EnergyMonitor::class.java.getDeclaredField("_lastYear").apply { isAccessible = true }
        (f.get(EnergyMonitor) as MutableStateFlow<EnergyMonitor.Totals>).value = t
    }

    @Before fun setup() {
        carBefore = CarBridge.state.value
        localeBefore = Locale.getDefault()
        carConsBefore = ChargeSpeed.carConsPer100
        lastYearBefore = EnergyMonitor.lastYear.value
        Locale.setDefault(Locale.FRANCE)
        prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).putFloat("battery_kwh", 61f).commit()
        TrueSocStore.forTests(false, TrueSoc.IDENTITY)
        ChargeSpeed.setCarConsForTest(null)
    }

    @After fun tearDown() {
        Locale.setDefault(localeBefore)
        ChargeSpeed.setCarConsForTest(carConsBefore)
        ChargeLog.setForTest(null, emptyList())
        ChargeShots.car(carBefore)
        TrueSocStore.forTests(false, TrueSoc.IDENTITY)
        setLastYear(lastYearBefore)
        prefs.raw.edit().clear().commit()
    }

    private fun allTexts(v: View): List<TextView> =
        (if (v is TextView) listOf(v) else emptyList()) +
            if (v is ViewGroup) (0 until v.childCount).flatMap { allTexts(v.getChildAt(it)) } else emptyList()

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)

    private fun dcSession(kw: Float = 88f): ChargeSession {
        val now = System.currentTimeMillis()
        return ChargeSession(
            id = 42L,
            kind = ChargeKind.DC,
            start = now - 18 * 60_000L,
            end = now,
            socStart = 22f,
            socEnd = 64f,
            kwh = 24.7f,
            kwMax = 118f,
            activeMs = 18 * 60_000L,
            open = true,
            points = listOf(
                ChargePoint(0L, 22f, 70f, 385f, 182f, 0f),
                ChargePoint(18 * 60_000L, 64f, kw, 396f, kw * 1000f / 396f, 24.7f),
            ),
        )
    }

    private fun v2lSession(): ChargeSession {
        val now = System.currentTimeMillis()
        return ChargeSession(
            id = 43L,
            kind = ChargeKind.V2L,
            start = now - 10 * 60_000L,
            end = now,
            socStart = 78f,
            socEnd = 76f,
            kwh = 1.2f,
            kwMax = 3.0f,
            activeMs = 10 * 60_000L,
            open = true,
            points = listOf(ChargePoint(10 * 60_000L, 76f, 2.5f, 390f, 6.4f, 1.2f)),
        )
    }

    @Test fun kmPerMinMathAndBounds() {
        assertEquals(8.148f, ChargeSpeed.kmPerMin(88f, 18f)!!, 0.01f)
        assertEquals(1.018f, ChargeSpeed.kmPerMin(11f, 18f)!!, 0.01f)
        assertNull(ChargeSpeed.kmPerMin(0.49f, 18f))
        assertNull(ChargeSpeed.kmPerMin(-5f, 18f))
        assertNull(ChargeSpeed.kmPerMin(Float.NaN, 18f))
        assertNull(ChargeSpeed.kmPerMin(88f, 2.5f))
        assertNull(ChargeSpeed.kmPerMin(88f, 65f))
        assertNull(ChargeSpeed.kmPerMin(88f, Float.POSITIVE_INFINITY))
        assertNull(ChargeSpeed.kmPerMin(null, 18f))
        assertNull(ChargeSpeed.kmPerMin(88f, null))
    }

    @Test fun formatFrenchEnglishMilesAndNoPlus() {
        ChargeSpeed.setCarConsForTest(18f)
        val car = VehicleState(connected = true, chargeStatus = 10, batteryPercent = 64, rangeKm = null)

        Locale.setDefault(Locale.FRANCE)
        prefs.units = 1
        val frDc = ChargeSpeed.format(appCtx, 88f, car)!!
        assertEquals("8,1 km/min", frDc)
        assertFalse(frDc.contains("+"))

        val frAc = ChargeSpeed.format(appCtx, 11f, car)!!
        assertEquals("1,0 km/min", frAc)
        assertFalse(frAc.contains("+"))

        // Very slow charge rounding to 0.0 km/min or 0.0 mi/min is hidden
        assertNull(ChargeSpeed.format(appCtx, 0.5f, car))
        prefs.units = 2
        assertNull(ChargeSpeed.format(appCtx, 0.8f, car))

        // Miles
        val frMi = ChargeSpeed.format(appCtx, 88f, car)!!
        assertEquals("5,1 mi/min", frMi)
        assertFalse(frMi.contains("+"))

        // English locale
        Locale.setDefault(Locale.UK)
        prefs.units = 1
        val enDc = ChargeSpeed.format(appCtx, 88f, car)!!
        assertEquals("8.1 km/min", enDc)
        assertFalse(enDc.contains("+"))

        // Hidden in V2L
        assertNull(ChargeSpeed.format(appCtx, 88f, car.copy(chargeStatus = 13)))
        assertNull(ChargeSpeed.format(appCtx, 88f, car, v2l = true))
    }

    @Test fun consumptionCascadeUsesImpliedCarSocThenCarConsThenLastYear() {
        val car = VehicleState(connected = true, chargeStatus = 10, batteryPercent = 50, rangeKm = 200)
        // Enable skewed True SOC: implied consumption must still use the car's own % (50 %), not True SOC
        TrueSocStore.forTests(true, TrueSoc.IDENTITY.map { it * 0.8f }.toFloatArray())
        setLastYear(EnergyMonitor.Totals(outKwh = 200f, regenKwh = 0f, km = 1000)) // 20 kWh/100

        // 1) Car-range-implied consumption wins: (50% * 61 kWh) / 200 km * 100 = 15.25 kWh/100
        ChargeSpeed.setCarConsForTest(16f)
        assertEquals(15.25f, ChargeSpeed.consPer100(appCtx, car)!!, 0.05f)

        // 2) Fallback to car announced consumption when range is missing or sentinel 2000
        assertEquals(16f, ChargeSpeed.consPer100(appCtx, car.copy(rangeKm = null))!!, 0.01f)
        assertEquals(16f, ChargeSpeed.consPer100(appCtx, car.copy(rangeKm = 2000))!!, 0.01f)

        // 3) Fallback to last year's average when range and ELEC_CSUMP_PERKM are missing
        ChargeSpeed.setCarConsForTest(null)
        assertEquals(20f, ChargeSpeed.consPer100(appCtx, car.copy(rangeKm = null))!!, 0.01f)
        assertEquals(20f, ChargeSpeed.consPer100(appCtx, car.copy(rangeKm = 2000))!!, 0.01f)

        // 4) Null when everything is unavailable
        setLastYear(EnergyMonitor.Totals())
        assertNull(ChargeSpeed.consPer100(appCtx, car.copy(rangeKm = null)))
    }

    @Test fun chargeCardShowsSpeedForChargeAndHidesForV2l() {
        ChargeSpeed.setCarConsForTest(18f)
        prefs.units = 1
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val card = ChargeCard(a)
        val car = VehicleState(connected = true, batteryPercent = 64, chargeStatus = 10, chargeCtrl = 1, chargeRemainMin = 12)
        card.show(dcSession(88f), car)
        val texts = allTexts(card).filter { it.visibility == View.VISIBLE }.map { it.text.toString() }
        assertTrue("expected 8,1 km/min in $texts", texts.contains("8,1 km/min"))
        assertTrue("no + before km/min in $texts", texts.none { it.contains("+") && it.contains("km/min") })

        card.show(v2lSession(), car.copy(chargeStatus = 13, chargeCtrl = 2, dischargeCtrl = 1))
        val v2lTexts = allTexts(card).filter { it.visibility == View.VISIBLE }.map { it.text.toString() }
        assertTrue("no km/min in V2L: $v2lTexts", v2lTexts.none { it.contains("km/min") })
    }

    @Test fun simpleCenterShowsSpeedDuringChargeAndHidesForV2l() {
        ChargeSpeed.setCarConsForTest(18f)
        prefs.units = 1
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val slot = SimpleSlot(a)
        val car = VehicleState(connected = true, batteryPercent = 64, chargeStatus = 10, chargeCtrl = 1, chargeRemainMin = 12)
        slot.render(car, dcSession(88f))
        val texts = allTexts(slot.view).filter { it.visibility == View.VISIBLE }.map { it.text.toString() }
        assertTrue("expected 8,1 km/min in $texts", texts.contains("8,1 km/min"))
        assertTrue("no + before km/min in $texts", texts.none { it.contains("+") && it.contains("km/min") })

        slot.render(car.copy(chargeStatus = 13, chargeCtrl = 2, dischargeCtrl = 1), v2lSession())
        val v2lTexts = allTexts(slot.view).filter { it.visibility == View.VISIBLE }.map { it.text.toString() }
        assertTrue("no km/min in V2L: $v2lTexts", v2lTexts.none { it.contains("km/min") })
    }

    @Test fun chargeActivityPowerTileShowsSpeedLiveOnly() {
        ChargeSpeed.setCarConsForTest(18f)
        prefs.units = 1
        val car = VehicleState(connected = true, batteryPercent = 64, chargeStatus = 10, chargeCtrl = 1, chargeRemainMin = 12)
        ChargeShots.car(car)
        ChargeLog.setForTest(dcSession(88f), emptyList())
        val c = Robolectric.buildActivity(ChargeActivity::class.java).setup().visible()
        idle()
        val texts = allTexts(c.get().window.decorView).map { it.text.toString() }
        assertTrue("expected '8,1 km/min · max 118 kW' in $texts", texts.any { it.contains("8,1 km/min") && it.contains("max 118 kW") })
        assertTrue("no + before km/min in $texts", texts.none { it.contains("+") && it.contains("km/min") })
        c.pause().stop().destroy()

        // V2L live: hidden
        ChargeShots.car(car.copy(chargeStatus = 13, chargeCtrl = 2, dischargeCtrl = 1))
        ChargeLog.setForTest(v2lSession(), emptyList())
        val v = Robolectric.buildActivity(ChargeActivity::class.java).setup().visible()
        idle()
        val vTexts = allTexts(v.get().window.decorView).map { it.text.toString() }
        assertTrue("no km/min in V2L: $vTexts", vTexts.none { it.contains("km/min") })
        v.pause().stop().destroy()

        // Paused live: hidden
        ChargeShots.car(car.copy(chargeStatus = 8, chargeCtrl = 2))
        ChargeLog.setForTest(dcSession(88f), emptyList())
        val p = Robolectric.buildActivity(ChargeActivity::class.java).setup().visible()
        idle()
        val pTexts = allTexts(p.get().window.decorView).map { it.text.toString() }
        assertTrue("no km/min when paused: $pTexts", pTexts.none { it.contains("km/min") })
        p.pause().stop().destroy()

        // Closed session (live = false): hidden
        ChargeShots.car(car)
        ChargeLog.setForTest(dcSession(88f).copy(open = false), emptyList())
        val closed = Robolectric.buildActivity(ChargeActivity::class.java).setup().visible()
        idle()
        val closedTexts = allTexts(closed.get().window.decorView).map { it.text.toString() }
        assertTrue("no km/min when closed: $closedTexts", closedTexts.none { it.contains("km/min") })
        closed.pause().stop().destroy()
    }

    @Test fun energyActivityShowsSpeedForSignedChargingCurrentAndHidesOtherwise() {
        ChargeSpeed.setCarConsForTest(18f)
        prefs.units = 1
        for (layout in listOf(1, 2)) {
            prefs.energyLayout = layout
            val car = VehicleState(connected = true, batteryPercent = 64, chargeStatus = 10, chargeCtrl = 1, chargeRemainMin = 12)
            ChargeShots.car(car)
            val c = Robolectric.buildActivity(EnergyActivity::class.java).setup().visible()
            idle()
            val activity = c.get()
            val page = (EnergyActivity::class.java.getDeclaredField("controller\$delegate").apply { isAccessible = true }.get(activity) as Lazy<*>).value!!
            val propsCls = Class.forName("app.mg4dash.pages.EnergyPage\$Props")
            val ctor = propsCls.declaredConstructors.first { it.parameterCount == 13 }.apply { isAccessible = true }
            val renderProps = page.javaClass.getDeclaredMethod("renderProps", propsCls).apply { isAccessible = true }
            val powerField = page.javaClass.getDeclaredField("power").apply { isAccessible = true }

            // refreshProps() runs readCarCons() on IO during startup (returns mock 15.6f in emulatorDebug)
            ChargeSpeed.setCarConsForTest(18f)

            // DC charging with negative signed pack current (-88 kW), no AC input -> 1 line
            val pCharging = ctor.newInstance(
                4, 3, 2, Pair(22, 0), Pair(6, 0), 2,
                400f, -220f, floatArrayOf(-1f, -1f, -1f, -1f), 1, 0, null, null,
            )
            renderProps.invoke(page, pCharging)
            val powerView = powerField.get(page) as TextView
            val powerCharSeq = powerView.text
            val powerText = powerCharSeq.toString()
            assertNotNull(powerText)
            val dcLines = powerText.lines()
            assertEquals("layout $layout DC should be 1 line: '$powerText'", 1, dcLines.size)
            assertTrue("layout $layout: expected 88,0 kW in '$powerText'", dcLines[0].contains("88,0 kW"))
            assertTrue("layout $layout: expected 8,1 km/min in '$powerText'", dcLines[0].contains("8,1 km/min"))
            assertTrue("layout $layout: expected 12 min in '$powerText'", dcLines[0].contains("12 min"))
            assertFalse("layout $layout: no + before km/min in '$powerText'", powerText.contains("+") && powerText.contains("km/min"))
            val dcSpanned = powerCharSeq as android.text.Spanned
            val dcIcons = dcSpanned.getSpans(0, dcSpanned.length, android.text.style.ImageSpan::class.java)
            assertEquals("layout $layout DC should have 2 ImageSpans (bolt + chrono)", 2, dcIcons.size)

            // AC charging (218 V, 30.8 A, 158 min remaining) -> 2 lines
            ChargeShots.car(car.copy(chargeRemainMin = 158))
            val pAc = ctor.newInstance(
                4, 3, 2, Pair(22, 0), Pair(6, 0), 2,
                400f, -220f, floatArrayOf(-1f, -1f, -1f, -1f), 1, 0, 218f, 30.8f,
            )
            renderProps.invoke(page, pAc)
            val acCharSeq = powerView.text
            val acText = acCharSeq.toString()
            val acLines = acText.lines()
            assertEquals("layout $layout AC should be 2 lines: '$acText'", 2, acLines.size)
            assertTrue("layout $layout AC line1 kW: '${acLines[0]}'", acLines[0].contains("88,0 kW"))
            assertTrue("layout $layout AC line1 km/min: '${acLines[0]}'", acLines[0].contains("8,1 km/min"))
            assertFalse("layout $layout AC no +: '${acLines[0]}'", acLines[0].contains("+"))
            assertTrue("layout $layout AC line1 duration 2 h 38: '${acLines[0]}'", acLines[0].contains("2 h 38"))
            assertEquals("layout $layout AC line2", "AC 218 V · 30,8 A", acLines[1])
            val acSpanned = acCharSeq as android.text.Spanned
            val acIcons = acSpanned.getSpans(0, acSpanned.length, android.text.style.ImageSpan::class.java)
            assertEquals("layout $layout AC should have 2 ImageSpans (bolt + chrono)", 2, acIcons.size)

            // Restore chargeRemainMin = 12 for subsequent checks
            ChargeShots.car(car)

            // Not charging (e.g. driving / unplugged)
            ChargeShots.car(car.copy(chargeStatus = 0, chargeCtrl = 2))
            renderProps.invoke(page, pCharging)
            val idleText = (powerField.get(page) as TextView).text.toString()
            assertFalse("layout $layout: hidden when unplugged: '$idleText'", idleText.contains("km/min"))

            // V2L
            ChargeShots.car(car.copy(chargeStatus = 13, chargeCtrl = 2, dischargeCtrl = 1))
            renderProps.invoke(page, pCharging)
            val v2lText = (powerField.get(page) as TextView).text.toString()
            assertFalse("layout $layout: hidden in V2L: '$v2lText'", v2lText.contains("km/min"))

            // Paused (chargeStatus = 8)
            ChargeShots.car(car.copy(chargeStatus = 8, chargeCtrl = 2))
            renderProps.invoke(page, pCharging)
            val pausedText = (powerField.get(page) as TextView).text.toString()
            assertFalse("layout $layout: hidden when paused: '$pausedText'", pausedText.contains("km/min"))

            // Positive current (+220 A, net discharge)
            ChargeShots.car(car)
            val pDischarge = ctor.newInstance(
                4, 3, 2, Pair(22, 0), Pair(6, 0), 2,
                400f, 220f, floatArrayOf(-1f, -1f, -1f, -1f), 1, 0, null, null,
            )
            renderProps.invoke(page, pDischarge)
            val dischargeText = (powerField.get(page) as TextView).text.toString()
            assertFalse("layout $layout: hidden on positive current: '$dischargeText'", dischargeText.contains("km/min"))

            // Out-of-range voltage (50 V)
            val pLowVolt = ctor.newInstance(
                4, 3, 2, Pair(22, 0), Pair(6, 0), 2,
                50f, -220f, floatArrayOf(-1f, -1f, -1f, -1f), 1, 0, null, null,
            )
            renderProps.invoke(page, pLowVolt)
            val lowVoltText = (powerField.get(page) as TextView).text.toString()
            assertFalse("layout $layout: hidden on low voltage: '$lowVoltText'", lowVoltText.contains("km/min"))

            c.pause().stop().destroy()
        }
    }
}
