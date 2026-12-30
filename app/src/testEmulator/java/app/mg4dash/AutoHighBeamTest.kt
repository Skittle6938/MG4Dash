package app.mg4dash

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.VehicleState
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.system.Prefs
import app.mg4dash.system.PresetField
import app.mg4dash.system.ProfileCategory
import app.mg4dash.system.Profiles
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.shortcuts.ShortcutsModalDialogs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.concurrent.TimeUnit

/** #283: Auto high beams (IHC, 0x2140932b) in Driver assistances, Vehicle pages, and Profiles. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class AutoHighBeamTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(ctx)

    @Before fun reset() {
        prefs.raw.edit().clear().commit()
        CarBridge.clearPending()
        CarBridge.driveSink = null
        CarBridge.testState { VehicleState(connected = true, lasMode = 3, fcwState = 2, udw = 1, autoHighBeam = 1) }
        CarProps.setInt(CarProps.AUTO_MAIN_BEAM, 1, "test seed")
    }

    @After fun teardown() {
        CarProps.setInt(CarProps.AUTO_MAIN_BEAM, 1, "test restore")
        CarBridge.clearPending()
        CarBridge.driveSink = null
    }

    private fun walk(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(walk(v.getChildAt(i)))
    }

    @Test fun driveSettingsReadsAndWritesAutoHighBeam() {
        CarProps.setInt(CarProps.AUTO_MAIN_BEAM, 1, "test on")
        assertEquals(true, DriveSettings.autoHighBeamOn())
        assertTrue(DriveSettings.setAutoHighBeam(false))
        assertEquals(false, DriveSettings.autoHighBeamOn())
        // 3 = unavailable / not fitted on _P
        CarProps.setInt(CarProps.AUTO_MAIN_BEAM, 3, "test unavailable")
        assertNull(DriveSettings.autoHighBeamOn())
        // Invalid value also treated as unavailable
        CarProps.setInt(CarProps.AUTO_MAIN_BEAM, 99, "test invalid")
        assertNull(DriveSettings.autoHighBeamOn())
    }

    @Test fun shortcutTilesAidsIncludesAutoHighBeamOnlyWhenKnown() {
        val allOn = ShortcutTiles.aids(VehicleState(lasMode = 3, fcwState = 2, autoHighBeam = 1))
        assertEquals(true, allOn.autoHighBeam)
        val shownOn = ShortcutTiles.aidsShown(ctx, allOn)
        assertTrue(shownOn.available)

        val ahbOff = ShortcutTiles.aids(VehicleState(lasMode = 3, fcwState = 2, autoHighBeam = 0))
        assertEquals(false, ahbOff.autoHighBeam)
        assertEquals(ctx.getString(R.string.sc_aids_some), ShortcutTiles.aidsShown(ctx, ahbOff).state)

        val unavailable = ShortcutTiles.aids(VehicleState(lasMode = 3, fcwState = 2, autoHighBeam = null))
        assertNull(unavailable.autoHighBeam)
        assertEquals(listOf(true, true), listOfNotNull(unavailable.lane, unavailable.fcw))
        val shownUnavail = ShortcutTiles.aidsShown(ctx, unavailable)
        assertTrue(shownUnavail.available)
        assertEquals(ctx.getString(R.string.sc_aids_on), shownUnavail.state)
    }

    @Test fun setAutoHighBeamUpdatesStateOptimistically() {
        assertEquals(1, CarBridge.state.value.autoHighBeam)
        CarBridge.setAutoHighBeam(false)
        assertEquals(0, CarBridge.state.value.autoHighBeam)
        CarBridge.setAutoHighBeam(true)
        assertEquals(1, CarBridge.state.value.autoHighBeam)
    }

    @Test fun aidsBoxTogglesAndHidesAutoHighBeamWithDivider() {
        var box: LinearLayout? = null
        var refresh: (() -> Unit)? = null
        var lastAids: ShortcutTiles.Aids? = null
        val host = ShortcutsModalDialogs.Host(
            ctx = ctx,
            main = Handler(Looper.getMainLooper()),
            c = { ctx.getColor(it) },
            accent = 0xFF3388FF.toInt(),
            accentText = 0xFFFFFFFF.toInt(),
            accentBorder = 0xFF3388FF.toInt(),
            accentTint = 0x333388FF,
            showBox = { b, _ -> box = b },
            closeBox = {},
            closeMenu = {},
            onLimitChosen = {},
            onRadioConfirmed = {},
            onAidsChanged = { lastAids = it },
            setAidsRefresh = { refresh = it },
            onZorstOpened = { _, _, _ -> },
        )
        ShortcutsModalDialogs.aidsBox(host)
        Thread.sleep(100)
        shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
        val root = box!!
        val label = walk(root).filterIsInstance<TextView>().first { it.text.toString() == ctx.getString(R.string.sc_auto_high_beam) }
        val row = label.parent as View
        val divider = root.getChildAt(root.indexOfChild(row) + 1)
        assertEquals(View.VISIBLE, row.visibility)
        assertEquals(View.VISIBLE, divider.visibility)

        // Toggle off -> updates CarBridge and reports new Aids
        row.performClick()
        assertEquals(0, CarBridge.state.value.autoHighBeam)
        assertEquals(false, lastAids?.autoHighBeam)

        // Toggle back on, then press "All off"
        row.performClick()
        assertEquals(1, CarBridge.state.value.autoHighBeam)
        walk(root).filterIsInstance<TextView>().first { it.text.toString() == ctx.getString(R.string.sc_all_off) }.performClick()
        assertEquals(0, CarBridge.state.value.autoHighBeam)
        assertEquals(false, lastAids?.autoHighBeam)

        // Unavailable -> both row and its divider are GONE
        CarBridge.testState { it.copy(autoHighBeam = null) }
        refresh!!.invoke()
        Thread.sleep(100)
        shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
        assertEquals(View.GONE, row.visibility)
        assertEquals(View.GONE, divider.visibility)
    }

    @Test fun presetFieldAutoHighBeamAvailabilityAndRoundTrip() {
        val f = PresetField.AUTO_HIGH_BEAM
        val withAhb = VehicleState(autoHighBeam = 1)
        val withoutAhb = VehicleState(autoHighBeam = null)
        assertTrue(f.availableIn(withAhb))
        assertFalse(f.availableIn(withoutAhb))
        assertEquals(1, f.read(withAhb))
        assertNull(f.read(withoutAhb))
        f.send(0)
        assertEquals(0, CarBridge.state.value.autoHighBeam)

        Profiles.list(ctx)
        Profiles.saveValues(ctx, "p1", ProfileCategory.AIDS, mapOf(f to 0))
        assertEquals(0, Profiles.values(ctx, "p1", ProfileCategory.AIDS)[f])
    }

    @Test fun vehiclePageShowsAutoHighBeamOnlyWhenAvailable() {
        prefs.homeStyle = Prefs.STYLE_STANDARD
        val ctrl = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
        try {
            val a = ctrl.get()
            a.render(VehicleState(connected = true, autoHighBeam = 1))
            val title = walk(a.window.decorView).filterIsInstance<TextView>()
                .first { it.text.toString() == a.getString(R.string.vh_auto_high_beam) }
            assertTrue("tile visible when car reports autoHighBeam", title.isShown)
            a.render(VehicleState(connected = true, autoHighBeam = null))
            assertFalse("tile hidden when car does not report autoHighBeam", title.isShown)
        } finally {
            ctrl.pause().stop().destroy()
        }
    }

    @Test fun simpleVehicleShowsAutoHighBeamOnlyWhenAvailable() {
        prefs.homeStyle = Prefs.STYLE_SIMPLE
        val ctrl = Robolectric.buildActivity(VehicleActivity::class.java).setup().visible()
        try {
            val a = ctrl.get()
            // Open the Aids tab so its lazy view is inflated
            walk(a.window.decorView).first { it.isClickable && it.contentDescription == a.getString(R.string.simple_aids) }.performClick()
            a.render(VehicleState(connected = true, autoHighBeam = 1))
            val title = walk(a.window.decorView).filterIsInstance<TextView>()
                .first { it.text.toString() == a.getString(R.string.vh_auto_high_beam) }
            assertTrue("simple aids row visible when car reports autoHighBeam", title.isShown)
            a.render(VehicleState(connected = true, autoHighBeam = null))
            assertFalse("simple aids row hidden when car does not report autoHighBeam", title.isShown)
        } finally {
            ctrl.pause().stop().destroy()
        }
    }
}
