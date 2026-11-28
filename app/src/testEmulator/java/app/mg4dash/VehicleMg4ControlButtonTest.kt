package app.mg4dash

import android.content.pm.PackageInfo
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Vehicle page's "Open MG4 Control" button, only when MG4Control is on the car (28/11, owner). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class VehicleMg4ControlButtonTest {
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()

    private fun buttons(): Int {
        val act = Robolectric.buildActivity(app.mg4dash.pages.VehicleActivity::class.java).setup().get()
        val label = act.getString(R.string.vh_mg4control)
        return all(act.window.decorView).count { it is TextView && it.text.toString() == label }
    }

    @Test fun hiddenWithoutMg4Control() = assertEquals(0, buttons())

    @Test fun shownWithMg4Control() {
        val ctx = RuntimeEnvironment.getApplication()
        shadowOf(ctx.packageManager).installPackage(PackageInfo().apply { packageName = "com.mg4.control" })
        assertEquals(1, buttons())
    }
}
