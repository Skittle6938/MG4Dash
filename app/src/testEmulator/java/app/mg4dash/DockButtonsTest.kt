package app.mg4dash

import app.mg4dash.system.Apps
import app.mg4dash.ui.Dock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The bars' buttons (#38): a tap opens the MG4Dash page, a long press the car's own screen, the same on the
 * vertical and the horizontal bar (both use [Dock.stockScreens]); no double tap anywhere.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class DockButtonsTest {
    @Test fun longPressOpensTheCarsOwnScreen() {
        assertEquals(listOf(Apps.VEHICLE, Apps.VEHICLE_HMI), Dock.stockScreens(Dock.Page.VEHICLE))
        assertEquals(listOf(Apps.HVAC, Apps.HVAC_HMI), Dock.stockScreens(Dock.Page.CLIMATE))
        assertEquals(listOf(Apps.SETTINGS, Apps.SETTINGS_HMI), Dock.stockScreens(Dock.Page.SETTINGS))
    }

    @Test fun firstInstalledAsTheirPages() {
        // Energy: the stock app, or its charging page on SWI165 (#60); Phone: BT phone, otherwise BT call
        assertEquals(listOf(Apps.ENERGY, Apps.ENERGY_SWI165), Dock.stockScreens(Dock.Page.ENERGY))
        assertEquals(listOf(Apps.BT_PHONE, Apps.BT_CALL), Dock.stockScreens(Dock.Page.PHONE))
    }

    @Test fun homeAndAndroidAutoKeepTheirOwnLongPress() {
        // Home: all apps; Android Auto (no page): choose its app
        assertTrue(Dock.stockScreens(Dock.Page.HOME).isEmpty())
        assertTrue(Dock.stockScreens(null).isEmpty())
        assertTrue(Dock.stockScreens(Dock.Page.APPS).isEmpty())
    }

    /** The bottom bar reads like the vertical one from bottom to top, and MG4Radio's: Home, Vehicle, Energy, Climate, Phone, Android Auto / CarPlay, Settings. */
    @Test fun bottomBarMatchesTheVerticalBarAndProjectionIconIsNeutral() {
        val a = org.robolectric.Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val bar = android.widget.LinearLayout(a)
        Dock.build(a, bar, Dock.Page.HOME)
        // child 0: the clock; then the seven buttons
        val cells = (1 until bar.childCount).map { bar.getChildAt(it) as android.view.ViewGroup }
        fun label(v: android.view.ViewGroup) = (0 until v.childCount).map { v.getChildAt(it) }.filterIsInstance<android.widget.TextView>().first().text.toString()
        assertEquals(
            listOf(R.string.dock_home, R.string.dock_vehicle, R.string.dock_energy, R.string.dock_climate, R.string.dock_phone, R.string.dock_aa, R.string.dock_settings).map { a.getString(it) },
            cells.map { label(it) })
        val aaIcon = (0 until cells[5].childCount).map { cells[5].getChildAt(it) }.filterIsInstance<android.widget.ImageView>().first()
        assertEquals(R.drawable.ic_projection, org.robolectric.Shadows.shadowOf(aaIcon.drawable).createdFromResId)

        // CarPlay: the same neutral pictogram, with its own label
        app.mg4dash.system.Prefs(a).dockAaTarget = Apps.CARPLAY.flattenToString()
        try {
            val carPlayBar = android.widget.LinearLayout(a)
            Dock.build(a, carPlayBar, Dock.Page.HOME)
            val cp = carPlayBar.getChildAt(6) as android.view.ViewGroup
            assertEquals(a.getString(R.string.dock_cp), label(cp))
            val cpIcon = (0 until cp.childCount).map { cp.getChildAt(it) }.filterIsInstance<android.widget.ImageView>().first()
            assertEquals(R.drawable.ic_projection, org.robolectric.Shadows.shadowOf(cpIcon.drawable).createdFromResId)
        } finally {
            app.mg4dash.system.Prefs(a).dockAaTarget = null
        }
    }

    /** 15/11: with no phone, the Android Auto button opens MG4Link (its Connect button), not a message. */
    @Test fun mg4LinkOpensWithoutPhone() {
        org.junit.Assert.assertTrue(app.mg4dash.ui.Dock.openLinkWithoutPhone(carPlay = false, mg4Link = true))
        org.junit.Assert.assertFalse(app.mg4dash.ui.Dock.openLinkWithoutPhone(carPlay = false, mg4Link = false))
        org.junit.Assert.assertFalse(app.mg4dash.ui.Dock.openLinkWithoutPhone(carPlay = true, mg4Link = true))
    }
}
