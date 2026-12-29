package app.mg4dash.radio

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.system.Prefs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class RadioSettingsDeduplicationTest {

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> listOf(v.text.toString())
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun findByText(v: View, target: String): View? = when {
        v is TextView && v.text.toString() == target -> v
        v is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findByText(v.getChildAt(it), target) }
        else -> null
    }

    @Test fun radioLayoutFollowsHomeSimpleOrFull() {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        prefs.raw.edit().clear().commit()
        prefs.homeStyle = 0
        prefs.radioLayout = 0
        assertFalse("follow Standard home -> Full", prefs.simpleLayout(prefs.radioLayout))
        prefs.homeStyle = 1
        assertTrue("follow Simple home -> Simple", prefs.simpleLayout(prefs.radioLayout))
        prefs.radioLayout = 2
        assertFalse("explicit Full overrides Simple home", prefs.simpleLayout(prefs.radioLayout))
        prefs.homeStyle = 0
        prefs.radioLayout = 1
        assertTrue("explicit Simple overrides Standard home", prefs.simpleLayout(prefs.radioLayout))
    }

    @Test fun radioSettingsDialogOmitsAppearanceTabAndHostsMovedSettings() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).commit()
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        RadioSettingsDialog.show(act)
        shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
        val dv = ShadowDialog.getLatestDialog().window!!.decorView

        // No Appearance tab in Radio settings
        val initialTexts = texts(dv)
        assertFalse("Appearance tab must be removed from RadioSettingsDialog", initialTexts.contains(act.getString(R.string.st_tab_look)))

        // FM / RDS tab hosts FM logos download, country picker, and cache clear
        findByText(dv, act.getString(R.string.rd_tab_fm))!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val fmTexts = texts(dv)
        assertTrue("FM logos download", fmTexts.contains(act.getString(R.string.st_fm_logos_download)))
        assertTrue("FM country picker", fmTexts.contains(act.getString(R.string.st_fm_country)))
        assertTrue("FM logos clear", fmTexts.contains(act.getString(R.string.st_fm_logos_clear)))

        // Radio tab hosts DAB/FM split sources
        findByText(dv, act.getString(R.string.rd_title))!!.let { v ->
            // Pick the tab button (inside the dialog's body, not the window title)
            val tabs = mutableListOf<View>()
            fun collect(x: View) {
                if (x is TextView && x.isClickable && x.text.toString() == act.getString(R.string.rd_title)) tabs += x
                if (x is ViewGroup) for (i in 0 until x.childCount) collect(x.getChildAt(i))
            }
            collect(dv)
            tabs.first().performClick()
        }
        shadowOf(Looper.getMainLooper()).idle()
        val stockTexts = texts(dv)
        assertTrue("DAB/FM sources moved to Radio tab", stockTexts.contains(act.getString(R.string.st_radio_bands)))

        ShadowDialog.getLatestDialog().dismiss()
        act.finish()
    }
}
