package app.mg4dash

import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import app.mg4dash.car.CarBridge
import app.mg4dash.system.DataUsage
import app.mg4dash.system.DataUsage.Day
import app.mg4dash.system.DataUsage.Snapshot
import app.mg4dash.system.DataUsage.Use
import app.mg4dash.system.Download
import app.mg4dash.system.Prefs
import app.mg4dash.system.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The fixes of 02/12: the climate pop-up's centre held from manual, the update check's limits and message, the
 * MG4Link line of the 4G data, no faded edge in windows and lists, the Home Assistant list within its window.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class TodayFixesTest {
    private fun idle() = repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS) }
    private fun all(v: View): List<View> = if (v is ViewGroup) listOf(v) + (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else listOf(v)

    // ── Climate pop-up: the centre held from manual (e7d29f06) ──

    /** From manual the car's AUTO is undone before the climate goes off: off and in manual for the next start. */
    @Test fun centreHeldFromManualLeavesManualOff() {
        val ctx = RuntimeEnvironment.getApplication()
        CarBridge.start(ctx)
        idle()
        CarBridge.manualThenOff()
        idle()
        val s = CarBridge.state.value
        assertEquals(false, s.hvacOn)
        assertEquals("manual, not AUTO, for the next start", false, s.autoOn)
        // (The fan put back comes from the settings of the app CarBridge started with, shared by the tests: not checked here)
        assertTrue(app.mg4dash.climate.WheelCentre.offFromManual(wasAuto = false))
        assertFalse("from AUTO: off at once, in AUTO", app.mg4dash.climate.WheelCentre.offFromManual(wasAuto = true))
    }

    // ── Update check (84d9cff3) ──

    @Test fun checkLimitsAndOfflineMessage() {
        assertEquals("10 s per network for the name", 10_000L, Download.DNS_MS)
        assertEquals("35 s for the whole check", 35_000L, Updater.CHECK_MS)
        assertTrue("two lookups and the 4G fit", Updater.CHECK_MS >= 2 * Download.DNS_MS + 10_000L)
        val noName = Download.NoInternet("check", null)
        assertTrue("no name, no working network: no internet", Updater.saysOffline(noName, validated = false))
        assertFalse("a working network: GitHub not reached instead", Updater.saysOffline(noName, validated = true))
        assertFalse("another failure: never no internet", Updater.saysOffline(java.io.IOException("HTTP 500"), validated = false))
    }

    // ── 4G data: the MG4Link line (4d0685d0) ──

    @Test fun mg4linkTagCountsInItsOwnLine() {
        assertEquals(0x4D470009, DataUsage.MG4LINK_TAG)
        assertEquals(DataUsage.MG4LINK_TAG, Use.MG4LINK.tag)
        val tags = Use.values().map { it.tag }.filter { it != 0 }
        assertEquals("every tag its own line", tags.size, tags.toSet().size)
        assertEquals("added after the others: the days stored keep their order", Use.values().size - 2, Use.MG4LINK.ordinal)
        val n = Use.values().size
        val g = LongArray(n).also { it[Use.MG4LINK.ordinal] = 12_000_000L; it[Use.MAP.ordinal] = 5_000_000L }
        val w = LongArray(n).also { it[Use.MG4LINK.ordinal] = 3_000_000L }
        val s = Snapshot(listOf(Day(20261202, g, w)), true)
        assertEquals(12_000_000L, s.of(Use.MG4LINK))
        assertEquals(15_000_000L, s.of(Use.MG4LINK, g = true, w = true))
        assertEquals("in the month's total", 17_000_000L, s.total)
        assertEquals("never in another line", 5_000_000L, s.of(Use.MAP, g = true, w = true))
        val none = Snapshot(listOf(Day(20261202, LongArray(n))), true)
        assertEquals("0 without the tag", 0L, none.of(Use.MG4LINK, g = true, w = true))
    }

    // ── No faded edge (658c2de3) ──

    /** No source turns a vertical faded edge on any more. */
    @Test fun noFadedEdgeInTheSources() {
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val on = src.walkTopDown().filter { it.extension == "kt" }
            .filter { it.readText().contains(Regex("""isVerticalFadingEdgeEnabled\s*=\s*true""")) }.map { it.name }.toList()
        assertEquals(emptyList<String>(), on)
    }

    /** A long choice list and a tall window: scroll bar on, no faded edge. */
    @Test fun windowsScrollWithoutFade() {
        val a: Activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        app.mg4dash.ui.Windows.pick(a, "Pages", (1..30).map { "Page $it" }) {}
        idle()
        val pick = all(ShadowDialog.getLatestDialog().window!!.decorView).filterIsInstance<android.widget.ScrollView>()
        assertTrue(pick.isNotEmpty())
        pick.forEach { assertFalse(it.isVerticalFadingEdgeEnabled); assertTrue(it.isVerticalScrollBarEnabled) }
        val tall = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.VERTICAL
            repeat(40) { addView(android.widget.TextView(a).apply { text = "Line $it" }) } }
        app.mg4dash.ui.Windows.show(a, "Tall", tall)
        idle()
        all(ShadowDialog.getLatestDialog().window!!.decorView).filterIsInstance<android.widget.ScrollView>()
            .forEach { assertFalse(it.isVerticalFadingEdgeEnabled) }
    }

    // ── The Home Assistant list in its window (2b30a75a) ──

    private fun haList(keyboard: Boolean) {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        Prefs(a).ownKeyboard = keyboard
        app.mg4dash.shortcuts.Shortcuts.searchList(a, "Action Home Assistant", (1..60).map { "Action $it  ·  script.action_$it" }) {}
        idle()
        val views = all(ShadowDialog.getLatestDialog().window!!.decorView)
        val list = views.filterIsInstance<android.widget.ListView>().single()
        val search = views.filterIsInstance<android.widget.EditText>().single()
        assertTrue("list and search field within the window's room (keyboard $keyboard)",
            list.layoutParams.height + search.measuredHeight <= app.mg4dash.ui.Rows.contentRoom(a))
        views.filterIsInstance<android.widget.ScrollView>().forEach { assertFalse(it.isVerticalFadingEdgeEnabled) }
    }

    @Test fun haListFitsWithoutKeyboard() = haList(false)
    @Test fun haListFitsWithKeyboard() = haList(true)
}
