package app.mg4dash

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Dock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #175: in Large display the bar stays on the side; the bottom choice is greyed and the saved one comes back after. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class BigBarChoiceTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    @Before fun clean() { ctx.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().clear().commit() }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun savedChoiceKeptAndExplainedInLargeDisplay() {
        Prefs(ctx).verticalDock = false
        Prefs(ctx).homeStyle = Prefs.STYLE_BIG
        assertTrue(Dock.vertical(ctx))
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get()
        assertTrue(texts(a.window.decorView).contains(a.getString(R.string.st_bar_big)))
        assertFalse(Prefs(ctx).verticalDock)
        // Back to the standard home: the bottom bar it was
        Prefs(ctx).homeStyle = 0
        assertFalse(Dock.vertical(ctx))
    }

    @Test fun noExplanationOutsideLargeDisplay() {
        Prefs(ctx).homeStyle = 0
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get()
        assertFalse(texts(a.window.decorView).contains(a.getString(R.string.st_bar_big)))
        assertEquals(false, Prefs(ctx).verticalDock)
    }
}
