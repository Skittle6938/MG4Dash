package app.mg4dash

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.pages.ChargeActivity
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.TripsActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.Prefs
import app.mg4dash.ui.FadeOutline
import app.mg4dash.ui.Fonts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class WarmNavigationTest {
    private val controllers = mutableListOf<ActivityController<out Activity>>()
    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS) }
    private fun <T : Activity> launch(cls: Class<T>, intent: Intent? = null): T {
        val c = if (intent != null) Robolectric.buildActivity(cls, intent) else Robolectric.buildActivity(cls)
        controllers += c
        return c.setup().get()
    }

    @Before
    fun setUp() {
        MainActivity.clearAliveForTest()
        Prefs(RuntimeEnvironment.getApplication()).raw.edit()
            .clear()
            .putBoolean("vertical_dock", true)
            .putInt("theme_mode", 1)
            .commit()
    }

    @After
    fun tearDown() {
        controllers.forEach { runCatching { it.pause().stop().destroy() } }
        controllers.clear()
    }

    private fun clickDockItem(activity: Activity, labelRes: Int) {
        val label = activity.getString(labelRes)
        val dock = activity.findViewById<LinearLayout>(R.id.dock)
        assertNotNull("dock present on ${activity.javaClass.simpleName}", dock)
        val target = (0 until dock.childCount).map { dock.getChildAt(it) }
            .firstOrNull { it.contentDescription == label }
        assertNotNull("dock item '$label' present on ${activity.javaClass.simpleName}", target)
        target!!.performClick()
    }

    private fun assertWarmTransition(src: Activity, labelRes: Int, expectedTarget: Class<out Activity>) {
        clickDockItem(src, labelRes)
        val next = shadowOf(src).nextStartedActivity
        assertNotNull("intent launched for ${expectedTarget.simpleName}", next)
        assertEquals(expectedTarget.name, next.component?.className)
        assertTrue("FLAG_ACTIVITY_REORDER_TO_FRONT set", next.flags and Intent.FLAG_ACTIVITY_REORDER_TO_FRONT != 0)
        assertTrue("FLAG_ACTIVITY_NO_ANIMATION set", next.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION != 0)
        assertFalse("${src.javaClass.simpleName} should stay warm (not finishing)", src.isFinishing)
    }

    @Test
    fun dockTopLevelTransitionsKeepSourceWarm() {
        val vehicle = launch(VehicleActivity::class.java).also { idle() }
        assertWarmTransition(vehicle, R.string.dock_energy, EnergyActivity::class.java)

        val energy = launch(EnergyActivity::class.java).also { idle() }
        assertWarmTransition(energy, R.string.dock_settings, SettingsActivity::class.java)

        val settings = launch(SettingsActivity::class.java).also { idle() }
        assertWarmTransition(settings, R.string.dock_climate, ClimateActivity::class.java)

        val climate = launch(ClimateActivity::class.java).also { idle() }
        assertWarmTransition(climate, R.string.dock_phone, app.mg4dash.pages.PhoneActivity::class.java)

        val phone = launch(app.mg4dash.pages.PhoneActivity::class.java).also { idle() }
        assertWarmTransition(phone, R.string.dock_vehicle, VehicleActivity::class.java)
    }

    @Test
    fun dockHomeFromTopLevelFinishesSource() {
        val vehicle = launch(VehicleActivity::class.java).also { idle() }
        clickDockItem(vehicle, R.string.dock_home)
        val vNext = shadowOf(vehicle).nextStartedActivity
        assertEquals(MainActivity::class.java.name, vNext?.component?.className)
        assertTrue("VehicleActivity finishes when going Home", vehicle.isFinishing)

        val settings = launch(SettingsActivity::class.java).also { idle() }
        clickDockItem(settings, R.string.dock_home)
        val sNext = shadowOf(settings).nextStartedActivity
        assertEquals(MainActivity::class.java.name, sNext?.component?.className)
        assertTrue("SettingsActivity finishes when going Home", settings.isFinishing)
    }

    @Test
    fun dockFromSubPagesFinishesSource() {
        val trips = launch(TripsActivity::class.java).also { idle() }
        clickDockItem(trips, R.string.dock_settings)
        val tNext = shadowOf(trips).nextStartedActivity
        assertEquals(SettingsActivity::class.java.name, tNext?.component?.className)
        assertTrue("TripsActivity finishes on dock switch", trips.isFinishing)

        val charge = launch(ChargeActivity::class.java).also { idle() }
        clickDockItem(charge, R.string.dock_climate)
        val cNext = shadowOf(charge).nextStartedActivity
        assertEquals(ClimateActivity::class.java.name, cNext?.component?.className)
        assertTrue("ChargeActivity finishes on dock switch", charge.isFinishing)

        val chargeUnder = launch(ChargeActivity::class.java).also { idle() }
        clickDockItem(chargeUnder, R.string.dock_energy)
        val eNext = shadowOf(chargeUnder).nextStartedActivity
        assertEquals(EnergyActivity::class.java.name, eNext?.component?.className)
        assertTrue("FLAG_ACTIVITY_CLEAR_TOP set for under-page", eNext.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)
        assertTrue("FLAG_ACTIVITY_SINGLE_TOP set for under-page", eNext.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertTrue("ChargeActivity finishes when returning to Energy", chargeUnder.isFinishing)
    }

    @Test
    fun backNavigationTopLevelGoesHomeSubPageJustFinishes() {
        val vehicle = launch(VehicleActivity::class.java).also { idle() }
        @Suppress("DEPRECATION")
        vehicle.onBackPressed()
        val vNext = shadowOf(vehicle).nextStartedActivity
        assertEquals(MainActivity::class.java.name, vNext?.component?.className)
        assertTrue("VehicleActivity finishes on back", vehicle.isFinishing)

        val settings = launch(SettingsActivity::class.java).also { idle() }
        @Suppress("DEPRECATION")
        settings.onBackPressed()
        val sNext = shadowOf(settings).nextStartedActivity
        assertEquals(MainActivity::class.java.name, sNext?.component?.className)
        assertTrue("SettingsActivity finishes on back", settings.isFinishing)

        val trips = launch(TripsActivity::class.java).also { idle() }
        @Suppress("DEPRECATION")
        trips.onBackPressed()
        assertNull("TripsActivity does not launch MainActivity on back", shadowOf(trips).nextStartedActivity)
        assertTrue("TripsActivity finishes on back", trips.isFinishing)

        val finishOnly = launch(
            SettingsActivity::class.java,
            Intent().putExtra(SettingsActivity.EXTRA_FINISH_ONLY, true),
        ).also { idle() }
        @Suppress("DEPRECATION")
        finishOnly.onBackPressed()
        assertNull("SettingsActivity with EXTRA_FINISH_ONLY does not launch MainActivity", shadowOf(finishOnly).nextStartedActivity)
        assertTrue("SettingsActivity with EXTRA_FINISH_ONLY finishes", finishOnly.isFinishing)
    }

    @Test
    fun settingsTabsPreStyledBeforeSwitch() {
        val a = launch(SettingsActivity::class.java)
        // Allow buildNextTab() to build and synchronously style tabs 0..3.
        idle()
        idle()

        fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        val root = a.window.decorView
        val tabLabels = listOf(R.string.st_tab_home, R.string.st_tab_look, R.string.st_tab_car, R.string.st_tab_system)
        for (labelRes in tabLabels) {
            val chip = all(root).filterIsInstance<TextView>().first { it.text == a.getString(labelRes) && it.isClickable }
            chip.performClick()
            // Intentionally NO idle() here: panels must already have elevation == 0f immediately!
            val page = all(root).filterIsInstance<ScrollView>().first { it.visibility == View.VISIBLE }
            val unstyled = all(page).filter { it.elevation >= 5.5f * a.resources.displayMetrics.density && it.background != null }
            assertEquals("tab ${a.getString(labelRes)} has pre-styled panels (elevation 0f)", emptyList<View>(), unstyled)
            val panel = all(page).firstOrNull { it.background != null && it.elevation == 0f && it is LinearLayout && it.orientation == LinearLayout.VERTICAL }
            assertNotNull("tab ${a.getString(labelRes)} has styled panel", panel)
            assertTrue("classic panel uses FadeOutline", panel!!.background is FadeOutline)
        }
    }

    @Test
    fun settingsTabsPreStyledSoftLightIncludingHiddenStorageLow() {
        Prefs(RuntimeEnvironment.getApplication()).raw.edit()
            .putInt("theme_mode", 2)
            .putInt("theme_style", 2)
            .commit()
        val a = launch(SettingsActivity::class.java)
        idle()
        idle()

        fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        val root = a.window.decorView
        val tabLabels = listOf(R.string.st_tab_home, R.string.st_tab_look, R.string.st_tab_car, R.string.st_tab_system)
        for (labelRes in tabLabels) {
            val chip = all(root).filterIsInstance<TextView>().first { it.text == a.getString(labelRes) && it.isClickable }
            chip.performClick()
            val page = all(root).filterIsInstance<ScrollView>().first { it.visibility == View.VISIBLE }
            val unstyled = all(page).filter { it.elevation >= 5.5f * a.resources.displayMetrics.density && it.background != null }
            assertEquals("soft+light tab ${a.getString(labelRes)} has pre-styled panels (including GONE)", emptyList<View>(), unstyled)
            val panel = all(page).firstOrNull { it.background != null && it.elevation == 0f && it is LinearLayout && it.orientation == LinearLayout.VERTICAL }
            assertNotNull("soft+light tab ${a.getString(labelRes)} has styled panel", panel)
            assertTrue("soft panel uses GradientDrawable", panel!!.background is GradientDrawable)
        }
        val storageLow = all(root).firstOrNull { it.tag == SettingsActivity.TAG_STORAGE_LOW }
        assertNotNull("storage_low banner exists", storageLow)
        assertEquals("storage_low pre-styled with elevation 0f", 0f, storageLow!!.elevation, 0f)
        assertTrue("soft storage_low uses GradientDrawable", storageLow.background is GradientDrawable)
    }

    @Test
    fun fontsCachesIdenticalInstances() {
        assertSame(Fonts.medium, Fonts.medium)
        assertSame(Fonts.light, Fonts.light)
        assertSame(Fonts.regular, Fonts.regular)
        assertSame(Fonts.mediumBold, Fonts.mediumBold)
        assertSame(Fonts.of("sans-serif-medium", Typeface.NORMAL), Fonts.medium)
        assertSame(Fonts.of("sans-serif", Typeface.BOLD), Fonts.of("sans-serif", Typeface.BOLD))
    }
}
