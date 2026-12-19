package app.mg4dash

import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.system.StartPage
import app.mg4dash.system.StartPage.Seen
import app.mg4dash.system.StartPage.Step
import app.mg4dash.system.WheelPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #239: the page opened at the car's start, once, over home left alone only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StartPageTest {
    private val c get() = RuntimeEnvironment.getApplication()

    /** Every half second from [from] until something is decided: what, and when. */
    private fun run(from: Long = 500, seen: (Long) -> Seen): Pair<Step, Long> {
        val w = StartPage.Watch(); var t = from
        while (true) { val s = w.step(seen(t)); if (s != Step.WAIT) return s to t; t += 500 }
    }
    private fun home(t: Long, page: WheelPage = WheelPage.CLIMATE) = Seen(t, page, homeInFront = true)

    @Test fun opensOnceHomeIsSteady() { assertEquals(Step.OPEN to 2_500L, run { home(it) }) }
    @Test fun homeByDefaultOpensNothing() { assertEquals(Step.OVER, run { home(it, WheelPage.HOME) }.first) }
    @Test fun waitsForTheStartProfile() { assertEquals(Step.OPEN to 8_000L, run { home(it).copy(profileComing = it < 8_000) }) }
    @Test fun aPhonesProfileHasItsOwn() { assertEquals(Step.OPEN to 20_000L, run { home(it, if (it < 20_000) WheelPage.HOME else WheelPage.ENERGY) }) }

    /** The SAIC launcher opened for a moment, the camera: home must be back, and steady again. */
    @Test fun neverOverAnotherScreen() {
        assertEquals(Step.OPEN to 7_000L, run { home(it).copy(homeInFront = it < 1_500 || it >= 5_000) })
        assertEquals(Step.OVER, run { home(it).copy(homeInFront = false) }.first)
    }
    @Test fun overForGood() {
        val ends = listOf<(Seen) -> Seen>({ it.copy(touched = true) }, { it.copy(moving = true) }, { it.copy(homeInFront = false, elsewhere = true) }, { it.copy(projection = true) }, { it.copy(call = true) }, { it.copy(plugPage = true) })
        ends.forEachIndexed { i, end -> assertEquals("case $i", Step.OVER to 1_000L, run { t -> home(t).let { if (t >= 1_000) end(it) else it } }) }
        assertEquals("too late", Step.OVER, StartPage.Watch().step(home(StartPage.WINDOW_MS + 1)))
    }

    /** A paired phone's profile may still come: waited for, not for long. */
    @Test fun waitsALittleForAPhone() {
        assertEquals(Step.OPEN to 12_000L, run { home(it).copy(late = it < 12_000) })
        assertEquals(Step.OPEN to StartPage.LATE_MS, run { home(it).copy(late = true) })
    }

    /** A screen in front before home ever was: the car starting, not the driver. */
    @Test fun screensOfTheStart() {
        assertEquals(Step.OPEN to 6_000L, run { home(it).copy(homeInFront = it >= 4_000, elsewhere = it < 4_000) })
        assertTrue(StartPage.byItself("com.saicmotor.launcher")); assertTrue(StartPage.byItself("com.saicmotor.hmi.aroundview")); assertFalse(StartPage.byItself(c.packageName))
    }

    @Test fun aSwitchUnderway() {
        Profiles.current(c); val f = c.getSharedPreferences(Profiles.FILE, 0)
        assertFalse(Profiles.switching(c)); f.edit().putString("switching", "a>b").commit(); assertTrue(Profiles.switching(c)); f.edit().remove("switching").commit()
    }

    @Test fun oncePerStart() {
        assertTrue(StartPage.newStart(c, 7)); StartPage.over(c, 7)
        // MG4Dash's process gone at once: read again from the disk
        app.mg4dash.system.DataFiles.resetForTest()
        assertFalse("MG4Dash restarted", StartPage.newStart(c, 7)); assertTrue("the next start", StartPage.newStart(c, 8))
        assertFalse("start not known", StartPage.newStart(c, null))
    }

    @Test fun theChoice() {
        val p = Prefs(c); p.raw.edit().clear().commit()
        assertEquals(WheelPage.HOME, StartPage.chosen(p))
        p.startPage = "ENERGY"; assertEquals(WheelPage.ENERGY, StartPage.chosen(p))
        for (other in listOf("SETTINGS", "APPS", "nothing")) { p.startPage = other; assertEquals(other, WheelPage.HOME, StartPage.chosen(p)) }
    }

    @Test fun eachProfileItsOwn() {
        val p = Prefs(c); p.raw.edit().clear().commit(); p.startPage = "CLIMATE"
        val main = Profiles.current(c); val other = Profiles.create(c, "Second", fromCurrent = false).first!!
        Profiles.switchTo(c, other.id, "test"); assertEquals(WheelPage.HOME, StartPage.chosen(p))
        Profiles.switchTo(c, main.id, "test"); assertEquals(WheelPage.CLIMATE, StartPage.chosen(p))
    }
}
