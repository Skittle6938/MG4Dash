package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargePoint
import app.mg4dash.system.Prefs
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
 * The energy card during a charge (design A1, 01/12/2026): the live curve takes the card's place while a session is in
 * progress, and the card comes back as it was after it; turned off in the card's options, nothing changes. And the
 * curve by %: the car's % steps spread so that the line does not climb and fall at each step.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ChargeCardTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())

    @After fun reset() = ChargeLog.setForTest(null, emptyList())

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
