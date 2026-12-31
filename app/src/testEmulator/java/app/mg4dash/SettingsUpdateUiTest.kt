package app.mg4dash

import android.content.Context
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.AirlinkUpdater
import app.mg4dash.system.Mg4PlayUpdater
import app.mg4dash.system.UpdateAll
import app.mg4dash.system.UpdateAll.Item
import app.mg4dash.system.UpdateAll.ItemState
import app.mg4dash.system.UpdateAll.Status
import app.mg4dash.system.UpdateAll.Target
import app.mg4dash.system.Updater
import app.mg4dash.ui.UninstallWindow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class SettingsUpdateUiTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val linkItem = Item(Target.LINK, "MG4Link", Updater.Release("2.3.2-beta3", "", 2_000_000L, ""))

    @Before fun setUp() {
        UpdateAll.setStatusForTest(Status.Idle)
        app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit()
            .clear()
            .putInt("theme_mode", 1)
            .putBoolean("settings_tabs_v2", true)
            .putBoolean("settings_tabs_v3", true)
            .putBoolean("settings_tabs_v4", true)
            .putBoolean("settings_tabs_v5", true)
            .putBoolean("settings_tabs_v6", true)
            .putInt("settings_tab", SettingsActivity.TAB_SYSTEM)
            .putLong("upd_checked_at", 1L)
            .putString("upd_new_app", "9.9.9-beta1")
            .commit()
    }

    @After fun tearDown() {
        UpdateAll.setStatusForTest(Status.Idle)
    }

    private fun idle() {
        repeat(6) { shadowOf(Looper.getMainLooper()).idleFor(150, TimeUnit.MILLISECONDS) }
    }

    private fun findCard(root: View, title: String): ViewGroup? {
        if (root is ViewGroup) {
            val first = root.getChildAt(0) as? TextView
            if (first?.text?.toString() == title && root.childCount == 2 && root.getChildAt(1) is TextView) {
                return (root.parent as? ViewGroup)?.parent as? ViewGroup
            }
            for (i in 0 until root.childCount) {
                findCard(root.getChildAt(i), title)?.let { return it }
            }
        }
        return null
    }

    private fun allProgressBars(v: View): List<ProgressBar> =
        (if (v is ProgressBar) listOf(v) else emptyList()) +
            if (v is ViewGroup) (0 until v.childCount).flatMap { allProgressBars(v.getChildAt(it)) } else emptyList()

    @Test fun compactFormatAndShortInstallButton() {
        val act = Robolectric.buildActivity(SettingsActivity::class.java).setup().visible().get()
        idle()

        val card = findCard(act.window.decorView, "MG4Dash")
        assertNotNull("MG4Dash update card found", card)
        assertNull("Standalone MG4Radio update card must be removed", findCard(act.window.decorView, "MG4Radio"))
        val topRow = card!!.getChildAt(0) as ViewGroup
        val texts = topRow.getChildAt(0) as ViewGroup
        val state = texts.getChildAt(1) as TextView
        val button = topRow.getChildAt(1) as Button

        assertEquals("${BuildConfig.VERSION_NAME} → 9.9.9-beta1", state.text.toString())
        assertEquals(act.getString(R.string.st_update_install), button.text.toString())
        assertEquals(View.VISIBLE, button.visibility)
    }

    @Test fun updateAllShowsInlineProgressBarsPerCardWithNoGlobalBar() {
        val act = Robolectric.buildActivity(SettingsActivity::class.java).setup().visible().get()
        idle()

        val dashCard = findCard(act.window.decorView, "MG4Dash")!!
        val linkCard = findCard(act.window.decorView, "MG4Link")

        UpdateAll.setStatusForTest(
            Status.Running(
                index = 0,
                total = 2,
                current = linkItem,
                step = UpdateAll.Step.DOWNLOADING,
                pct = 42,
                items = mapOf(
                    Target.LINK to ItemState.Downloading(42),
                    Target.DASH to ItemState.Queued,
                ),
                versions = mapOf(
                    Target.LINK to "2.3.2-beta3",
                    Target.DASH to "1.9.3-beta9",
                ),
            ),
        )
        idle()

        val dashBar = dashCard.getChildAt(1) as ProgressBar
        val dashState = ((dashCard.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(1) as TextView
        assertEquals(View.GONE, dashBar.visibility)
        assertEquals("1.9.3-beta9 · ${act.getString(R.string.st_upd_queued)}", dashState.text.toString())

        if (linkCard != null && AirlinkUpdater.installedVersion(act) != null) {
            val lb = linkCard.getChildAt(1) as ProgressBar
            val lState = ((linkCard.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(1) as TextView
            assertEquals(View.VISIBLE, lb.visibility)
            assertFalse(lb.isIndeterminate)
            assertEquals(42, lb.progress)
            assertTrue(lState.text.toString().startsWith("2.3.2-beta3 · "))
        }

        val cardBars = listOfNotNull(dashCard, linkCard).map { it.getChildAt(1) }.toSet()
        val allBars = allProgressBars(act.window.decorView)
        assertTrue("all ProgressBars must be inside an app card: ${allBars.size}", allBars.all { it in cardBars || it.visibility == View.GONE })

        UpdateAll.setStatusForTest(
            Status.Failed(
                item = linkItem,
                message = "boom",
                items = mapOf(
                    Target.LINK to ItemState.Failed("boom"),
                    Target.DASH to ItemState.Queued,
                ),
                versions = mapOf(
                    Target.LINK to "2.3.2-beta3",
                    Target.DASH to "1.9.3-beta9",
                ),
            ),
        )
        idle()

        assertTrue("no ProgressBar should stay VISIBLE after Status.Failed", allProgressBars(act.window.decorView).none { it.visibility == View.VISIBLE })
        assertEquals("${BuildConfig.VERSION_NAME} → 9.9.9-beta1", dashState.text.toString())
        val dashButton = (dashCard.getChildAt(0) as ViewGroup).getChildAt(1) as Button
        assertEquals(View.VISIBLE, dashButton.visibility)
        assertEquals(act.getString(R.string.st_update_install), dashButton.text.toString())

        if (linkCard != null && AirlinkUpdater.installedVersion(act) != null) {
            val linkState = ((linkCard.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(1) as TextView
            assertEquals("2.3.2-beta3 · boom", linkState.text.toString())
        }
    }

    private fun allViews(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { allViews(v.getChildAt(it)) } else emptyList()

    @Test fun mg4playRowShowsExperimentalInfoInstallAndNeverTriggersUpdateAllWhenUninstalled() {
        // Even if upd_new_play and upd_new_aa are cached in prefs, neither app is installed -> Update all must stay hidden!
        app.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit()
            .putString("upd_new_aa", "2.3.3-beta5")
            .putString("upd_new_play", "0.1.0-beta1")
            .commit()

        val act = Robolectric.buildActivity(SettingsActivity::class.java).setup().visible().get()
        idle()

        val views = allViews(act.window.decorView)
        val playTitle = act.getString(R.string.st_play_title)
        val titleView = views.filterIsInstance<TextView>().firstOrNull { it.text?.toString() == playTitle }
        assertNotNull("MG4Play experimental title must be shown", titleView)

        // Always-visible info badge ("i") right next to the title
        val heading = titleView!!.parent as ViewGroup
        val infoBadge = (0 until heading.childCount).map { heading.getChildAt(it) }
            .filterIsInstance<TextView>()
            .firstOrNull { it.text?.toString() == "i" }
        assertNotNull("MG4Play info badge must be shown", infoBadge)
        assertEquals(View.VISIBLE, infoBadge!!.visibility)

        // Install button is visible even though MG4Play is not installed yet
        val topRow = (heading.parent as ViewGroup).parent as ViewGroup
        val installBtn = topRow.getChildAt(1) as Button
        assertEquals(View.VISIBLE, installBtn.visibility)
        assertEquals(act.getString(R.string.st_update_install), installBtn.text.toString())

        // "Update all (N)" button MUST stay GONE when only MG4Dash is installed (never installs uninstalled apps)
        val updateAllPrefix = act.getString(R.string.st_upd_all_count, 2).substringBefore("2")
        val updateAllBtns = views.filterIsInstance<Button>().filter {
            it.visibility == View.VISIBLE && it.text.toString().startsWith(updateAllPrefix)
        }
        assertTrue("Update all must not appear for uninstalled apps", updateAllBtns.isEmpty())

        // UninstallWindow does NOT offer MG4Play when not installed (or stock AllGo versionCode 104)
        val playUninstall = UninstallWindow.apps(act).first { it.pkg == Mg4PlayUpdater.PKG }
        assertFalse("MG4Play must not be marked installed before install", playUninstall.installed)

        // Once MG4Play (versionCode >= 2000) is installed, UninstallWindow offers it cleanly
        val pi = android.content.pm.PackageInfo().apply {
            packageName = Mg4PlayUpdater.PKG
            versionName = "0.1.0-beta1"
            longVersionCode = 2000L
            applicationInfo = android.content.pm.ApplicationInfo().apply {
                packageName = Mg4PlayUpdater.PKG
                flags = android.content.pm.ApplicationInfo.FLAG_SYSTEM or android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            }
        }
        shadowOf(app.packageManager).installPackage(pi)
        val playUninstallAfter = UninstallWindow.apps(act).first { it.pkg == Mg4PlayUpdater.PKG }
        assertTrue("Installed MG4Play must appear in UninstallWindow", playUninstallAfter.installed)
        assertEquals("0.1.0-beta1", playUninstallAfter.version)
    }
}
