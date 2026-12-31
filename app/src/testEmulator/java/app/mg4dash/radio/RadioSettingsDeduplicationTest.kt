package app.mg4dash.radio

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.system.Prefs
import app.mg4dash.ui.SwitchView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

    private fun collectSwitches(v: View): List<SwitchView> = when (v) {
        is SwitchView -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { collectSwitches(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun collectInfoButtons(v: View): List<View> {
        val out = mutableListOf<View>()
        if (v.tag == RadioSettingsDialog.INFO_BTN_TAG) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) out += collectInfoButtons(v.getChildAt(i))
        return out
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
        findByText(dv, act.getString(R.string.rd_title))!!.let {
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

    @Test fun radioSettingsSwitchesUniformAcrossAllTabsAndInfoPopupsWork() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).commit()
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val d = act.resources.displayMetrics.density
        val expectedW = kotlin.math.round(84 * d).toInt()
        val expectedH = kotlin.math.round(48 * d).toInt()

        RadioSettingsDialog.show(act)
        shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
        val mainDlg = ShadowDialog.getLatestDialog()
        val dv = mainDlg.window!!.decorView

        // 1. DAB+ tab: 2 reception + 11 announcement switches = 13 switches, ALL 84×48 dp, and 3 info buttons
        val dabTab = findByText(dv, act.getString(R.string.rd_tab_dab))
        assertNotNull("DAB+ tab must be present", dabTab)
        dabTab!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dabSwitches = collectSwitches(dv)
        assertEquals("DAB+ tab has 13 switches", 13, dabSwitches.size)
        dabSwitches.forEach { sw ->
            assertEquals("DAB+ switch width must match 84 dp", expectedW, sw.layoutParams.width)
            assertEquals("DAB+ switch height must match 48 dp", expectedH, sw.layoutParams.height)
        }
        val dabInfos = collectInfoButtons(dv)
        assertEquals("DAB+ tab must have 3 info buttons (FM auto, Service follow, Announcements)", 3, dabInfos.size)

        // Tap FM auto info button: opens explanation dialog without flipping the switch
        val fallbackBefore = RadioEngine.state.value.dabFallbackOn
        val autoFmInfo = dabInfos.first { it.contentDescription == act.getString(R.string.rd_auto_fm) }
        autoFmInfo.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val infoDlg = ShadowDialog.getLatestDialog()
        assertTrue("Info popup must be distinct from settings dialog", infoDlg !== mainDlg && infoDlg.isShowing)
        val infoTexts = texts(infoDlg.window!!.decorView)
        assertTrue("Info popup shows title", infoTexts.contains(act.getString(R.string.rd_auto_fm)))
        assertTrue("Info popup shows explanation", infoTexts.contains(act.getString(R.string.rd_info_auto_fm)))
        assertEquals("Tapping (i) must not toggle FM auto switch", fallbackBefore, RadioEngine.state.value.dabFallbackOn)
        // Dismiss via OK button
        val okBtn = findByText(infoDlg.window!!.decorView, act.getString(android.R.string.ok))
        assertNotNull("Info popup has OK button", okBtn)
        okBtn!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("OK dismisses info popup", infoDlg.isShowing)

        // 2. FM / RDS tab: 4 RDS + 1 logos switches = 5 switches all 84×48 dp, and 4 info buttons
        findByText(dv, act.getString(R.string.rd_tab_fm))!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val fmSwitches = collectSwitches(dv)
        assertEquals("FM tab has 5 switches", 5, fmSwitches.size)
        fmSwitches.forEach { sw ->
            assertEquals("FM switch width must match 84 dp", expectedW, sw.layoutParams.width)
            assertEquals("FM switch height must match 48 dp", expectedH, sw.layoutParams.height)
        }
        val fmInfos = collectInfoButtons(dv)
        assertEquals("FM tab must have 4 info buttons (AF, TA, REG, Distant/Local)", 4, fmInfos.size)

        // Tap Distant/Local info button and verify switching tabs auto-dismisses the open info popup
        fmInfos.first { it.contentDescription == act.getString(R.string.rd_rds_distant) }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val fmInfoDlg = ShadowDialog.getLatestDialog()
        assertTrue("FM info popup open", fmInfoDlg !== mainDlg && fmInfoDlg.isShowing)
        assertTrue("FM info shows explanation", texts(fmInfoDlg.window!!.decorView).contains(act.getString(R.string.rd_info_rds_distant)))

        // 3. Radio tab: switching tab closes open info popup; Bridge toggle was removed (always enabled)
        val stockTab = mutableListOf<View>().apply {
            fun collect(x: View) {
                if (x is TextView && x.isClickable && x.text.toString() == act.getString(R.string.rd_title)) add(x)
                if (x is ViewGroup) for (i in 0 until x.childCount) collect(x.getChildAt(i))
            }
            collect(dv)
        }.first()
        stockTab.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("Switching tab must auto-dismiss open info popup", fmInfoDlg.isShowing)
        collectSwitches(dv).forEach { sw ->
            assertEquals("Radio tab switch width 84 dp", expectedW, sw.layoutParams.width)
            assertEquals("Radio tab switch height 48 dp", expectedH, sw.layoutParams.height)
        }
        assertEquals("Radio tab has no info button after removing Bridge toggle", 0, collectInfoButtons(dv).size)

        // Open FM info popup again and dismiss main dialog -> info popup closes too
        findByText(dv, act.getString(R.string.rd_tab_fm))!!.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        collectInfoButtons(dv).first().performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val reopenedInfoDlg = ShadowDialog.getLatestDialog()
        assertTrue("Info popup open", reopenedInfoDlg !== mainDlg && reopenedInfoDlg.isShowing)

        mainDlg.dismiss()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("Dismissing settings dialog closes open info popup", reopenedInfoDlg.isShowing)
        act.finish()
    }

    private fun findScrollView(v: View): android.widget.ScrollView? = when (v) {
        is android.widget.ScrollView -> v
        is ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { findScrollView(v.getChildAt(it)) }
        else -> null
    }

    private fun assertDabFitsWithoutScroll(label: String, vertical: Boolean, wideBar: Boolean, bigDisplay: Boolean) {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).raw.edit().clear()
            .putBoolean("vertical_dock", vertical)
            .putBoolean("wide_bar", wideBar)
            .putBoolean("big_display", bigDisplay)
            .putBoolean("tutorial_shortcuts_seen", true)
            .commit()
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        RadioSettingsDialog.show(act)
        shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS)
        val dlg = ShadowDialog.getLatestDialog()
        val lp = dlg.window!!.attributes
        val contentRoot = dlg.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        contentRoot.measure(
            View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(lp.height, View.MeasureSpec.EXACTLY),
        )
        contentRoot.layout(0, 0, lp.width, lp.height)
        val scroll = findScrollView(contentRoot)
        assertNotNull("$label: ScrollView found", scroll)
        val host = scroll!!.getChildAt(0) as ViewGroup
        val child = host.getChildAt(0)
        // Measure natural content height unconstrained to detect any overflow beyond scroll viewport
        child.measure(
            View.MeasureSpec.makeMeasureSpec(scroll.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        assertTrue(
            "$label: DAB+ content (${child.measuredHeight}px) must fit inside scroll viewport (${scroll.height}px) without scrolling",
            child.measuredHeight <= scroll.height,
        )
        if (!vertical) {
            val d = act.resources.displayMetrics.density
            val expectedMaxH = 720 - kotlin.math.round(96 * d).toInt() - 2 * kotlin.math.round(12 * d).toInt()
            assertTrue("$label: bottom dock must not be overlapped (popH=${lp.height} <= $expectedMaxH)", lp.height <= expectedMaxH)
        }
        dlg.dismiss()
        act.finish()
    }

    @Test fun dabTabFitsWithoutScrollingOn1920x720Modes() {
        assertDabFitsWithoutScroll("vertical dock 160dpi", vertical = true, wideBar = false, bigDisplay = false)
        assertDabFitsWithoutScroll("bottom dock normal 160dpi", vertical = false, wideBar = false, bigDisplay = false)
        assertDabFitsWithoutScroll("bottom dock wide 160dpi", vertical = false, wideBar = true, bigDisplay = false)
        assertDabFitsWithoutScroll("vertical dock BigDisplay 213dpi", vertical = true, wideBar = false, bigDisplay = true)
    }
}
