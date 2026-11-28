package app.mg4dash

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import app.mg4dash.settings.ProfileWindow
import app.mg4dash.system.Profiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

/** Profiles, step 10: the menu of the Settings banner and the New profile window. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ProfileWindowTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }

    @Before fun clean() {
        listOf("mg4launcher", "mg4_sound_triggers", Profiles.FILE).forEach { ctx.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        ctx.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().putBoolean("vertical_dock", true).commit()
    }

    private fun texts(v: View, out: MutableList<TextView> = mutableListOf()): List<TextView> {
        if (v is TextView) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
        return out
    }

    @Test fun bannerShowsTheCurrentProfile() {
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get(); idle()
        assertTrue(texts(a.window.decorView).any { it.text.toString().startsWith("Profil : Principal") })
        // Shared settings marked
        assertTrue(texts(a.window.decorView).any { it.text.toString() == "Tous les profils" })
    }

    @Test fun selectingAndEditingAnotherProfileOnlyWritesWhenExplicitlyApplied() {
        val target = Profiles.create(ctx, "Hiver", false).first!!
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get()
        val category = app.mg4dash.system.ProfileCategory.DRIVING
        app.mg4dash.settings.ProfileManager(a) {}.show(); idle()
        val manager = ShadowDialog.getLatestDialog()
        fun row(root: View, text: String) = generateSequence<View>(texts(root).first { it.text == text }) { it.parent as? View }
            .first { it.isClickable }
        row(manager.window!!.decorView, "Hiver").performClick()
        assertEquals("p1", Profiles.current(ctx).id)
        row(manager.window!!.decorView, a.getString(category.title)).performClick()
        val edit = ShadowDialog.getLatestDialog()
        row(edit.window!!.decorView, a.getString(R.string.dv_mode)).performClick()
        val pick = ShadowDialog.getLatestDialog()
        row(pick.window!!.decorView, a.getString(R.string.dm_eco)).performClick()
        assertTrue(Profiles.values(ctx, target.id, category).isEmpty())
        row(edit.window!!.decorView, a.getString(R.string.pf_save)).performClick()
        assertEquals(2, Profiles.values(ctx, target.id, category)[app.mg4dash.system.PresetField.MODE])
        assertFalse(Profiles.enabled(ctx, target.id, category))
        assertEquals("p1", Profiles.current(ctx).id)
        row(manager.window!!.decorView, a.getString(R.string.pf_activate)).performClick()
        assertEquals(target.id, Profiles.current(ctx).id)
    }

    @Test fun newProfileWindow() {
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get(); idle()
        var switched = 0
        ProfileWindow.edit(a, null) { switched++ }
        idle()
        val d = ShadowDialog.getLatestDialog() as android.app.AlertDialog
        val name = texts(d.window!!.decorView).filterIsInstance<EditText>().first()
        // Empty: refused, the window stays
        texts(d.window!!.decorView).first { it.text.toString() == a.getString(app.mg4dash.R.string.pf_save) }.performClick(); idle()
        assertTrue(d.isShowing)
        assertTrue(texts(d.window!!.decorView).any { it.text.toString() == "Donnez un nom au profil." })
        // The same name as another: refused
        name.setText("principal"); texts(d.window!!.decorView).first { it.text.toString() == a.getString(app.mg4dash.R.string.pf_save) }.performClick(); idle()
        assertTrue(d.isShowing)
        // Creating a profile selects it for editing. Only explicit activation changes the driver.
        name.setText("Sophie"); texts(d.window!!.decorView).first { it.text.toString() == a.getString(app.mg4dash.R.string.pf_save) }.performClick(); idle()
        assertTrue(!d.isShowing)
        assertEquals("Principal", Profiles.current(ctx).name)
        assertTrue(Profiles.list(ctx).any { it.name == "Sophie" })
        assertEquals(1, switched)
    }
}
