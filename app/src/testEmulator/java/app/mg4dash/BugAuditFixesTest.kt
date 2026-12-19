package app.mg4dash

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Binder
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import app.mg4dash.brightness.SmartBrightness
import app.mg4dash.car.CarBridge
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.LegacyCar
import app.mg4dash.cards.LyricsCard
import app.mg4dash.climate.ClimateHold
import app.mg4dash.system.BtAudio
import app.mg4dash.system.Prefs
import app.mg4dash.system.StatusMonitor
import app.mg4dash.ui.ConnectionRow
import app.mg4dash.ui.SimplePages
import app.mg4dash.ui.Toasts
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/** Regression tests for runtime, coroutine lifecycle, and UI bugs found in the audit. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class BugAuditFixesTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    @After
    fun cleanup() {
        DriveSettings.testRoute = null
        SmartBrightness.setEnabled(ctx, true)
        SmartBrightness.resumeForTest()
        ClimateHold.stop("test cleanup")
        Toasts.clear()
        SimpleHomeBench.reset()
    }

    @Test
    fun setLaneModeReportsFailureAndFallsBackOnVpm133() {
        val settingField = LegacyCar::class.java.getDeclaredField("setting").apply { isAccessible = true }
        val settingInitField = LegacyCar::class.java.getDeclaredField("settingInit").apply { isAccessible = true }
        val binderField = DriveSettings::class.java.getDeclaredField("vehicleBinder").apply { isAccessible = true }
        val oldSetting = settingField.get(LegacyCar)
        val oldSettingInit = settingInitField.getBoolean(LegacyCar)
        val oldBinder = binderField.get(DriveSettings)
        try {
            settingField.set(LegacyCar, null)
            settingInitField.setBoolean(LegacyCar, true)

            DriveSettings.testRoute = DriveSettings.Route.A9
            assertFalse("A9 must return false when no service is bound", DriveSettings.setLaneMode(2))

            DriveSettings.testRoute = DriveSettings.Route.VSM_68
            assertFalse("VSM_68 must return false when no service is bound", DriveSettings.setLaneMode(2))

            // VPM_133: when VSM method throws, fall back to elkBinderSet(0x54, mode)
            var txCode = -1
            var txValue = -1
            val failingVsm = object {
                @Suppress("unused")
                fun setLaneKeepingAsstMode(@Suppress("UNUSED_PARAMETER") mode: Int) {
                    throw RuntimeException("simulated VSM failure")
                }
            }
            val fakeBinder = object : Binder() {
                override fun isBinderAlive(): Boolean = true
                override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                    txCode = code
                    data.enforceInterface("com.saicmotor.sdk.vehiclesettings.IVehicleSettingService")
                    txValue = data.readInt()
                    return true
                }
            }
            settingField.set(LegacyCar, failingVsm)
            binderField.set(DriveSettings, fakeBinder)
            DriveSettings.testRoute = DriveSettings.Route.VPM_133
            assertTrue("VPM_133 should succeed via elkBinderSet fallback", DriveSettings.setLaneMode(3))
            assertEquals(0x54, txCode)
            assertEquals(3, txValue)
        } finally {
            DriveSettings.testRoute = null
            settingField.set(LegacyCar, oldSetting)
            settingInitField.setBoolean(LegacyCar, oldSettingInit)
            binderField.set(DriveSettings, oldBinder)
        }
    }

    @Test
    fun smartBrightnessDisableCancelsActiveRampAndPendingLearn() {
        val raw = Prefs(ctx).raw
        raw.edit().clear().commit()
        val cr = ctx.contentResolver
        Settings.System.putInt(cr, "screen_brightness", 50)
        Settings.System.putInt(cr, "screen_brightness_mode", 0)
        SmartBrightness.resumeForTest()
        SmartBrightness.setEnabled(ctx, true)

        SmartBrightness.ramp(ctx, 50, 220, 400)
        SmartBrightness.userSet(ctx, 240, final = true)
        SmartBrightness.setEnabled(ctx, false)
        assertEquals(1, Settings.System.getInt(cr, "screen_brightness_mode"))

        Thread.sleep(550)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, Settings.System.getInt(cr, "screen_brightness_mode"))
        assertEquals(50, Settings.System.getInt(cr, "screen_brightness"))
        assertTrue("No curve point should be saved after disabling", SmartBrightness.curve(ctx).points.isEmpty())
    }

    @Test
    fun lyricsCardOverlayButtonKeepsCircularRadiusAfterRepaint() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val card = LyricsCard(activity)
        val choose = LyricsCard::class.java.getDeclaredField("choose").apply { isAccessible = true }.get(card) as ImageButton
        val overlayButton = LyricsCard::class.java.getDeclaredField("overlayButton").apply { isAccessible = true }.get(card) as ImageButton
        val paintMethod = LyricsCard::class.java.getDeclaredMethod("paintOverlayButtons").apply { isAccessible = true }

        val expectedRadius = (choose.background as GradientDrawable).cornerRadius
        paintMethod.invoke(card)
        val afterRadius = (overlayButton.background as GradientDrawable).cornerRadius
        assertEquals("overlayButton should keep circular radius matching choose", expectedRadius, afterRadius, 0.1f)
    }

    @Test
    fun connectionRowLargePreservesPhoneSignalMarginAfterBatteryShown() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val row = ConnectionRow(activity, large = true)
        val showMethod = ConnectionRow::class.java.getDeclaredMethod("show", StatusMonitor.Connections::class.java).apply { isAccessible = true }
        val phoneSignal = ConnectionRow::class.java.getDeclaredField("phoneSignal").apply { isAccessible = true }.get(row) as View
        val phoneBattery = ConnectionRow::class.java.getDeclaredField("phoneBattery").apply { isAccessible = true }.get(row) as View
        val prefs = Prefs(activity)

        // First measure with phoneBattery hidden (simulates missing battery icon on initial layout)
        prefs.hiddenSimpleIcons = setOf("phone_battery")
        showMethod.invoke(
            row,
            StatusMonitor.Connections(true, true, "Phone", true, true, "Home", false, 3, 4, 1, 2, BtAudio.PhoneIndicators(4, 2, "Op"))
        )
        assertEquals(View.GONE, phoneBattery.visibility)
        val wSpec = View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(80, View.MeasureSpec.EXACTLY)
        row.measure(wSpec, hSpec)
        row.layout(0, 0, 600, 80)

        // Now show phoneBattery and measure again: margin between phoneBattery and phoneSignal must be > 0
        prefs.hiddenSimpleIcons = emptySet()
        showMethod.invoke(
            row,
            StatusMonitor.Connections(true, true, "Phone", true, true, "Home", false, 3, 4, 1, 2, BtAudio.PhoneIndicators(4, 2, "Op"))
        )
        assertEquals(View.VISIBLE, phoneBattery.visibility)
        row.measure(wSpec, hSpec)
        row.layout(0, 0, 600, 80)
        val lp = phoneSignal.layoutParams as LinearLayout.LayoutParams
        assertTrue("Expected positive leftMargin for phoneSignal, got ${lp.leftMargin}", lp.leftMargin > 0)
    }

    @Test
    fun simplePaneStepButtonStopsRepeatingOnDetach() {
        SimpleHomeBench.reset()
        val a = SimpleHomeBench.open { putInt("simple_start", SimplePages.Page.CLIMATE.ordinal) }
        val pane = SimpleHomeBench.home(a).pane
        val startTemp = SimpleHomeBench.car.value.driverTemp
        val plus = SimpleHomeBench.shown(pane.view).filterIsInstance<ImageButton>()
            .first { SimpleHomeBench.at(it).left > 500 && SimpleHomeBench.at(it).top < 60 }

        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, plus.width / 2f, plus.height / 2f, 0)
        plus.dispatchTouchEvent(down)
        down.recycle()
        assertTrue(plus.isPressed)

        // Detach the button while held without sending ACTION_UP / ACTION_CANCEL
        val parent = plus.parent as ViewGroup
        parent.removeView(plus)
        assertFalse(plus.isPressed)

        shadowOf(Looper.getMainLooper()).idleFor(1500, TimeUnit.MILLISECONDS)
        assertEquals("Temperature must not keep stepping after detach", startTemp, SimpleHomeBench.car.value.driverTemp)
    }

    @Test
    fun climateHoldStopCancelsDelayedChosenJob() {
        Prefs(ctx).climateHoldTemp = 22f
        Prefs(ctx).climateHoldFan = 3
        ClimateHold.start(ctx, maxMin = 10, lockSec = 30)
        val chosenJobField = ClimateHold::class.java.getDeclaredField("chosenJob").apply { isAccessible = true }
        assertNotNull(chosenJobField.get(ClimateHold))

        ClimateHold.stop("test")
        assertEquals(ClimateHold.Phase.IDLE, ClimateHold.status.value.phase)
        assertNull(chosenJobField.get(ClimateHold) as Job?)
    }

    @Test
    fun simpleHomeShowsDriveRefusedToast() {
        SimpleHomeBench.reset()
        Toasts.clear()
        val a = SimpleHomeBench.open()
        @Suppress("UNCHECKED_CAST")
        val flow = CarBridge::class.java.getDeclaredField("_driveRefused").apply { isAccessible = true }.get(CarBridge) as MutableSharedFlow<String>
        flow.tryEmit("drive mode 4")
        shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS)
        val expected = a.getString(R.string.dv_not_confirmed)
        assertTrue("Expected drive refusal toast '$expected', saw ${Toasts.sent.map { it.text }}", Toasts.sent.any { it.text.toString() == expected })
    }
}
