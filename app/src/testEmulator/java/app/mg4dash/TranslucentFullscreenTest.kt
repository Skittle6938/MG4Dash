package app.mg4dash

import android.view.View
import app.mg4dash.shortcuts.HaConfirmActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The translucent windows over Dash keep its full screen: the SAIC side bar does not come back with them (04/12). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class TranslucentFullscreenTest {
    @Suppress("DEPRECATION")
    private val hidden = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY

    @Suppress("DEPRECATION")
    @Test fun haConfirmationHidesTheBars() {
        val ctx = RuntimeEnvironment.getApplication()
        val intent = android.content.Intent(ctx, HaConfirmActivity::class.java)
            .putExtra(HaConfirmActivity.EXTRA_ENTITY, "switch.garage").putExtra(HaConfirmActivity.EXTRA_LABEL, "Garage")
        val a = Robolectric.buildActivity(HaConfirmActivity::class.java, intent).setup().get()
        assertEquals(hidden, a.window.decorView.systemUiVisibility and hidden)
        // Focus given back (after a toast or the car's window): hidden again
        a.window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        a.onWindowFocusChanged(true)
        assertEquals(hidden, a.window.decorView.systemUiVisibility and hidden)
    }
}
