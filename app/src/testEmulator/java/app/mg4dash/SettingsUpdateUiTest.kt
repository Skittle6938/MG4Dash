package app.mg4dash

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.AirlinkUpdater
import app.mg4dash.system.RadioDashUpdater
import app.mg4dash.system.UpdateAll
import app.mg4dash.system.UpdateAll.Item
import app.mg4dash.system.UpdateAll.ItemState
import app.mg4dash.system.UpdateAll.Status
import app.mg4dash.system.UpdateAll.Target
import app.mg4dash.system.Updater
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class SettingsUpdateUiTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val radioItem = Item(Target.RADIO, "MG4Radio", Updater.Release("1.6.6-beta.7", "", 1_000_000L, ""))
    private val linkItem = Item(Target.LINK, "MG4Link", Updater.Release("2.3.2-beta3", "", 2_000_000L, ""))
    private val dashItem = Item(Target.DASH, "MG4Dash", Updater.Release("1.9.3-beta9", "", 3_000_000L, ""))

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
                // texts -> topRow -> card
                return (root.parent as? ViewGroup)?.parent as? ViewGroup
            }
            for (i in 0 until root.childCount) {
                findCard(root.getChildAt(i), title)?.let { return it }
            }
        }
        return null
    }

    private fun findButtonByText(root: View, text: String): Button? = when {
        root is Button && root.text?.toString() == text -> root
        root is ViewGroup -> (0 until root.childCount).firstNotNullOfOrNull { findButtonByText(root.getChildAt(it), text) }
        else -> null
    }

    private fun allProgressBars(v: View): List<ProgressBar> =
        (if (v is ProgressBar) listOf(v) else emptyList()) +
            if (v is ViewGroup) (0 until v.childCount).flatMap { allProgressBars(v.getChildAt(it)) } else emptyList()

    private fun outDir(): String? =
        (System.getProperty("mg4dash.outDir") ?: System.getenv("MG4DASH_OUTDIR"))?.takeIf { it.isNotBlank() }

    private fun saveIfRequested(root: View, name: String) {
        val dir = outDir() ?: return
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
        )
        root.layout(0, 0, 1920, 720)
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(File(dir).apply { mkdirs() }, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun compactFormatAndShortInstallButton() {
        val act = Robolectric.buildActivity(SettingsActivity::class.java).setup().visible().get()
        idle()

        val card = findCard(act.window.decorView, "MG4Dash")
        assertNotNull("MG4Dash update card found", card)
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
        val radioCard = findCard(act.window.decorView, "MG4Radio")
        val linkCard = findCard(act.window.decorView, "MG4Link")

        UpdateAll.setStatusForTest(
            Status.Running(
                index = 1,
                total = 3,
                current = linkItem,
                step = UpdateAll.Step.DOWNLOADING,
                pct = 42,
                items = mapOf(
                    Target.RADIO to ItemState.Downloaded,
                    Target.LINK to ItemState.Downloading(42),
                    Target.DASH to ItemState.Queued,
                ),
                versions = mapOf(
                    Target.RADIO to "1.6.6-beta.7",
                    Target.LINK to "2.3.2-beta3",
                    Target.DASH to "1.9.3-beta9",
                ),
            ),
        )
        idle()

        // MG4Dash is Queued -> its inline bar is hidden and state shows version · Waiting…
        val dashBar = dashCard.getChildAt(1) as ProgressBar
        val dashState = ((dashCard.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(1) as TextView
        assertEquals(View.GONE, dashBar.visibility)
        assertEquals("1.9.3-beta9 · ${act.getString(R.string.st_upd_queued)}", dashState.text.toString())

        // If MG4Radio/MG4Link are installed in the test environment, verify their inline bars and version prefixes too
        if (radioCard != null && RadioDashUpdater.installed(act)) {
            val rb = radioCard.getChildAt(1) as ProgressBar
            val rState = ((radioCard.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(1) as TextView
            assertEquals(View.VISIBLE, rb.visibility)
            assertFalse(rb.isIndeterminate)
            assertEquals(100, rb.progress)
            assertTrue(rState.text.toString().startsWith("1.6.6-beta.7 · "))
        }
        if (linkCard != null && AirlinkUpdater.installedVersion(act) != null) {
            val lb = linkCard.getChildAt(1) as ProgressBar
            val lState = ((linkCard.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(1) as TextView
            assertEquals(View.VISIBLE, lb.visibility)
            assertFalse(lb.isIndeterminate)
            assertEquals(42, lb.progress)
            assertTrue(lState.text.toString().startsWith("2.3.2-beta3 · "))
        }

        // Every ProgressBar on the screen belongs to a card (no standalone global bar)
        val cardBars = listOfNotNull(dashCard, radioCard, linkCard).map { it.getChildAt(1) }.toSet()
        val allBars = allProgressBars(act.window.decorView)
        assertTrue("all ProgressBars must be inside an app card: ${allBars.size}", allBars.all { it in cardBars || it.visibility == View.GONE })

        // On Status.Failed: no ProgressBar remains visible, unstarted/downloaded cards restore their normal state + Install button
        UpdateAll.setStatusForTest(
            Status.Failed(
                item = linkItem,
                message = "boom",
                items = mapOf(
                    Target.RADIO to ItemState.Downloaded,
                    Target.LINK to ItemState.Failed("boom"),
                    Target.DASH to ItemState.Queued,
                ),
                versions = mapOf(
                    Target.RADIO to "1.6.6-beta.7",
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
        if (radioCard != null && RadioDashUpdater.installed(act)) {
            val radioState = ((radioCard.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup).getChildAt(1) as TextView
            assertFalse("radio must not stay stuck on downloaded", radioState.text.toString() == act.getString(R.string.st_upd_downloaded))
        }
    }

    @Test fun exportSimulatedUpdateScreenshotsWhenRequested() {
        if (outDir() == null) return

        val available = SettingsActivity::class.java
            .getDeclaredMethod("updateAvailable", String::class.java, String::class.java)
            .apply { isAccessible = true }

        fun cardParts(card: ViewGroup): Triple<TextView, Button, ProgressBar> {
            val topRow = card.getChildAt(0) as ViewGroup
            val texts = topRow.getChildAt(0) as ViewGroup
            return Triple(texts.getChildAt(1) as TextView, topRow.getChildAt(1) as Button, card.getChildAt(1) as ProgressBar)
        }

        fun prepare(): Triple<SettingsActivity, Map<String, Triple<TextView, Button, ProgressBar>>, Button?> {
            val act = Robolectric.buildActivity(SettingsActivity::class.java).setup().visible().get()
            idle()
            val dashCard = findCard(act.window.decorView, "MG4Dash")!!
            val radioCard = findCard(act.window.decorView, "MG4Radio")!!
            val linkCard = findCard(act.window.decorView, "MG4Link")!!
            val parts = mapOf(
                "MG4Dash" to cardParts(dashCard),
                "MG4Radio" to cardParts(radioCard),
                "MG4Link" to cardParts(linkCard),
            )
            // Update all (3) button sits right beside "Vérifier les mises à jour"
            val checkBtn = findButtonByText(act.window.decorView, act.getString(R.string.st_check_updates))
            val btnRow = checkBtn?.parent as? ViewGroup
            val allBtn = btnRow?.let { (0 until it.childCount).map { i -> it.getChildAt(i) }.filterIsInstance<Button>().getOrNull(1) }
            return Triple(act, parts, allBtn)
        }

        // 1) 3 beta updates available
        val (act1, p1, allBtn1) = prepare()
        p1["MG4Dash"]!!.let { (st, b, bar) ->
            st.text = available.invoke(act1, "1.9.3-beta8", "1.9.3-beta9") as CharSequence
            b.text = act1.getString(R.string.st_update_install)
            b.visibility = View.VISIBLE; b.isEnabled = true; bar.visibility = View.GONE
        }
        p1["MG4Radio"]!!.let { (st, b, bar) ->
            st.text = available.invoke(act1, "1.6.6-beta.6", "1.6.6-beta.7") as CharSequence
            b.text = act1.getString(R.string.st_update_install)
            b.visibility = View.VISIBLE; b.isEnabled = true; bar.visibility = View.GONE
        }
        p1["MG4Link"]!!.let { (st, b, bar) ->
            st.text = available.invoke(act1, "2.3.2-beta2", "2.3.2-beta3") as CharSequence
            b.text = act1.getString(R.string.st_update_install)
            b.visibility = View.VISIBLE; b.isEnabled = true; bar.visibility = View.GONE
        }
        allBtn1?.apply {
            text = act1.getString(R.string.st_upd_all_count, 3)
            visibility = View.VISIBLE
            isEnabled = true
        }
        idle()
        saveIfRequested(act1.window.decorView, "settings_updates_available.png")

        // 2) During "Tout mettre à jour": MG4Radio Downloaded (100%), MG4Link Downloading (62%), MG4Dash Queued
        val (act2, p2, allBtn2) = prepare()
        // Highlight first, then apply batch state so card tint stays visible
        p2["MG4Dash"]!!.let { (st, b, bar) ->
            st.text = "1.9.3-beta9 · ${act2.getString(R.string.st_upd_queued)}"
            b.visibility = View.GONE; b.isEnabled = false
            bar.visibility = View.GONE
        }
        p2["MG4Radio"]!!.let { (st, b, bar) ->
            st.text = "1.6.6-beta.7 · ${act2.getString(R.string.st_upd_downloaded)}"
            b.visibility = View.GONE; b.isEnabled = false
            bar.visibility = View.VISIBLE; bar.isIndeterminate = false; bar.progress = 100
        }
        p2["MG4Link"]!!.let { (st, b, bar) ->
            st.text = "2.3.2-beta3 · ${act2.getString(R.string.st_update_downloading, 62)}"
            b.visibility = View.GONE; b.isEnabled = false
            bar.visibility = View.VISIBLE; bar.isIndeterminate = false; bar.progress = 62
        }
        allBtn2?.apply {
            text = act2.getString(R.string.st_upd_all_count, 3)
            visibility = View.VISIBLE
            isEnabled = false
        }
        idle()
        saveIfRequested(act2.window.decorView, "settings_updates_downloading.png")
    }
}
