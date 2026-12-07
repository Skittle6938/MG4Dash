package app.mg4dash

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Looper
import app.mg4dash.system.PingReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * #193 review: MG4Dash Rescue's ping, for real. A PingReceiver missing or declared wrong would make every ping fail,
 * and the rescue would put SAIC home back on every healthy car.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PingReceiverTest {
    private val ctx = RuntimeEnvironment.getApplication()

    private fun rescueSource(): String = listOf(
        java.io.File("../rescue/src/main/java/app/mg4dash/rescue/RescueService.java"),
        java.io.File("rescue/src/main/java/app/mg4dash/rescue/RescueService.java"),
    ).first { it.exists() }.readText()

    @Test fun theRealOrderedBroadcastIsAnsweredOne() {
        // As RescueService.responds(): explicit component, foreground, ordered, initial result 0
        var code = -1
        val intent = Intent(PingReceiver.ACTION).setComponent(ComponentName(ctx.packageName, "app.mg4dash.system.PingReceiver"))
            .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        ctx.sendOrderedBroadcast(intent, null, object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { code = resultCode }
        }, null, Activity.RESULT_CANCELED, null, null)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(PingReceiver.ANSWER, code)
        assertEquals(1, code)
    }

    @Test fun declaredAsTheRescueExpects() {
        val info = ctx.packageManager.getReceiverInfo(ComponentName(ctx.packageName, "app.mg4dash.system.PingReceiver"), PackageManager.GET_META_DATA)
        assertNotNull(info)
        assertTrue("exported: the rescue is another app", info.exported)
        assertEquals("only a system app may ask", "android.permission.WRITE_SECURE_SETTINGS", info.permission)
        assertTrue(info.enabled)
        // The rescue's own constants: the same class and action, the answer it waits for
        val r = rescueSource()
        assertTrue(r.contains("ACTION_PING = \"${PingReceiver.ACTION}\""))
        assertTrue(r.contains("new ComponentName(DASH, \"${PingReceiver::class.java.name}\")"))
        assertTrue(r.contains("code[0] == ${PingReceiver.ANSWER}"))
    }

    @Test fun anotherActionIsNotAnswered() {
        var code = -1
        ctx.sendOrderedBroadcast(Intent("app.mg4dash.OTHER").setComponent(ComponentName(ctx.packageName, "app.mg4dash.system.PingReceiver")),
            null, object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { code = resultCode } }, null, 0, null, null)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, code)
    }
}
