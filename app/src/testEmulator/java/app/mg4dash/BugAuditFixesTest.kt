package app.mg4dash

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Binder
import android.os.Looper
import android.os.Parcel
import android.widget.ImageButton
import app.mg4dash.car.CarBridge
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.LegacyCar
import app.mg4dash.cards.LyricsCard
import app.mg4dash.ui.Toasts
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.After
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
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

/** What the audit of PR #244 found: the lane setting's fallback, the lyrics button's shape, the Simple home's refusals. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class BugAuditFixesTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    @After
    fun cleanup() {
        DriveSettings.testRoute = null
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
