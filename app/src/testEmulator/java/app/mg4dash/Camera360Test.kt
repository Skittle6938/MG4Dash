package app.mg4dash

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import app.mg4dash.system.Camera360
import app.mg4dash.system.Firmware.Gen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The 360 camera opened as the car does, per firmware (#33, #238). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class Camera360Test {
    private val around = "com.saicmotor.hmi.aroundview"
    private val screen = "$around.AVMActivity"
    private val app: Application = RuntimeEnvironment.getApplication()

    /** [service]: the camera's service exists; as Android, startService gives null when it does not. */
    private class Car(base: Context, val service: Boolean) : ContextWrapper(base) {
        var started: Intent? = null; var shown: Intent? = null; var sent: Intent? = null
        override fun startService(i: Intent): ComponentName? { started = i; return if (service) i.component else null }
        override fun startActivity(i: Intent) { shown = i }
        override fun sendBroadcast(i: Intent) { sent = i }
    }

    @Test fun theScreenOnTheOldFirmwares() {
        for (g in listOf(Gen.SWI165, Gen.SWI68)) {
            val c = Car(app, service = true)
            assertTrue(Camera360.open(c, around, g))
            assertEquals(screen, c.shown?.component?.className); assertNull(c.started)
            assertTrue(Camera360.close(c, around, g))
            assertEquals("com.android.systemui.ACTION_HARD_KEY_APP_CLOSE", c.sent?.action); assertEquals(around, c.sent?.getStringExtra("PACKAGE_NAME"))
        }
    }

    @Test fun theServiceOnTheOthers() {
        for ((pkg, g) in listOf("com.saicmotor.avm" to Gen.SWI173, around to Gen.SWI69, "com.saicmotor.avm" to Gen.SWI165)) {
            val c = Car(app, service = true)
            assertTrue(Camera360.open(c, pkg, g))
            assertEquals("com.saicmotor.avm.START_ENTER", c.started?.action); assertNull(c.shown)
            assertTrue(Camera360.close(c, pkg, g)); assertEquals("com.saicmotor.avm.STOP", c.started?.action)
        }
    }

    @Test fun noServiceTheAppsOwnScreen() {
        val c = Car(app, service = false)
        assertFalse("no app either", Camera360.open(c, around, Gen.SWI133))
        val name = ComponentName(around, screen)
        shadowOf(app.packageManager).addActivityIfNotPresent(name)
        shadowOf(app.packageManager).addIntentFilterForActivity(name, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        assertTrue(Camera360.open(c, around, Gen.SWI133))
        assertEquals(screen, c.shown?.component?.className)
    }

    @Test fun theStarOnlyAtLowSpeedWhereTheCarDoes() {
        assertTrue(Camera360.starAllowed(around, Gen.SWI165, 15f)); assertTrue(Camera360.starAllowed(around, Gen.SWI165, null))
        assertFalse(Camera360.starAllowed(around, Gen.SWI68, 16f)); assertTrue(Camera360.starAllowed("com.saicmotor.avm", Gen.SWI173, 60f))
    }
}
