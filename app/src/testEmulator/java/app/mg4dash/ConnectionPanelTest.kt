package app.mg4dash

import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import app.mg4dash.system.Prefs
import app.mg4dash.ui.ConnectionRow
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.SimpleHome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * Connections panel (#249): auto-closes after inactivity (reset on interaction inside the panel),
 * consumes outside taps via a full-screen non-focusable backdrop so tiles underneath are never clicked,
 * and cleans up on detach across Standard, Big Display, and Simple homes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class ConnectionPanelTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())

    private fun openHome(style: Int): Pair<MainActivity, ConnectionRow> {
        prefs.raw.edit().clear()
            .putBoolean("vertical_dock", true)
            .putBoolean("tutorial_shortcuts_seen", true)
            .putInt("home_style", style)
            .putString("home_layout", "full")
            .commit()
        HomeSlots.setConnectionsChoice(prefs, HomeSlots.Layout.FULL, null)
        val act = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(6) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val row = if (style == 1) {
            val simple = MainActivity::class.java.getDeclaredField("simple").apply { isAccessible = true }.get(act) as SimpleHome
            simple.header.connections
        } else {
            MainActivity::class.java.getDeclaredField("connections").apply { isAccessible = true }.get(act) as ConnectionRow
        }
        return act to row
    }

    private fun layoutBackdrop(backdrop: ViewGroup, w: Int = 1920, h: Int = 720) {
        backdrop.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
        )
        backdrop.layout(0, 0, w, h)
    }

    private fun dispatchTap(target: View, x: Float, y: Float): Pair<Boolean, Boolean> {
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, x, y, 0)
        try {
            val d = target.dispatchTouchEvent(down)
            val u = target.dispatchTouchEvent(up)
            return d to u
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    private fun allViews(root: View): List<View> = buildList {
        add(root)
        if (root is ViewGroup) for (i in 0 until root.childCount) addAll(allViews(root.getChildAt(i)))
    }

    @Test fun autoClosesAfterTimeoutInStandardHome() {
        val (_, row) = openHome(style = 0)
        assertTrue(row.performClick())
        val popup = row.panel
        assertNotNull("panel opened", popup)
        assertTrue(popup!!.isShowing)

        shadowOf(Looper.getMainLooper()).idleFor(ConnectionRow.PANEL_TIMEOUT_MS - 1_000L, TimeUnit.MILLISECONDS)
        assertTrue("still open before timeout", popup.isShowing)

        shadowOf(Looper.getMainLooper()).idleFor(1_000L, TimeUnit.MILLISECONDS)
        assertFalse("closed at timeout", popup.isShowing)
        assertNull("panel reference cleared", row.panel)

        // Immediately reopening after timeout works without being blocked by the reopen guard
        assertTrue(row.performClick())
        assertTrue("reopened after timeout", row.panel?.isShowing == true)
        row.panel?.dismiss()
    }

    @Test fun autoClosesAfterTimeoutInSimpleHome() {
        val (_, row) = openHome(style = 1)
        assertTrue(row.performClick())
        val popup = row.panel!!
        assertTrue(popup.isShowing)

        shadowOf(Looper.getMainLooper()).idleFor(ConnectionRow.PANEL_TIMEOUT_MS - 500L, TimeUnit.MILLISECONDS)
        assertTrue("still open before timeout", popup.isShowing)

        shadowOf(Looper.getMainLooper()).idleFor(500L, TimeUnit.MILLISECONDS)
        assertFalse("closed at timeout in Simple home", popup.isShowing)
        assertNull(row.panel)
    }

    @Test fun autoClosesAndFitsInBigDisplay() {
        val (_, row) = openHome(style = 2)
        // Detail panel
        assertTrue(row.performClick())
        val popup = row.panel!!
        assertTrue(popup.isShowing)
        val backdrop = popup.contentView as FrameLayout
        val card = backdrop.getChildAt(0)
        val lp = card.layoutParams as FrameLayout.LayoutParams
        assertTrue("panel fits screen height", lp.height <= row.resources.displayMetrics.heightPixels)
        shadowOf(Looper.getMainLooper()).idleFor(ConnectionRow.PANEL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        assertFalse(popup.isShowing)

        // Long-press chooser
        assertTrue(row.performLongClick())
        val chooser = row.panel!!
        assertTrue(chooser.isShowing)
        val chooserCard = (chooser.contentView as FrameLayout).getChildAt(0)
        val chooserLp = chooserCard.layoutParams as FrameLayout.LayoutParams
        assertTrue("chooser fits screen height", chooserLp.height <= row.resources.displayMetrics.heightPixels)
        shadowOf(Looper.getMainLooper()).idleFor(ConnectionRow.PANEL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        assertFalse(chooser.isShowing)
    }

    @Test fun touchInsidePanelResetsTimeout() {
        val (_, row) = openHome(style = 0)
        assertTrue(row.performClick())
        val popup = row.panel!!
        val backdrop = popup.contentView as FrameLayout
        layoutBackdrop(backdrop)
        val card = backdrop.getChildAt(0)

        shadowOf(Looper.getMainLooper()).idleFor(7_000L, TimeUnit.MILLISECONDS)
        assertTrue("still open at 7 s", popup.isShowing)

        // Tap inside the panel header (non-dismissing area)
        dispatchTap(backdrop, card.left + 20f, card.top + 20f)
        assertTrue("still open after tap inside", popup.isShowing)

        // 7 s more (14 s total since open, 7 s since interaction) → still open
        shadowOf(Looper.getMainLooper()).idleFor(7_000L, TimeUnit.MILLISECONDS)
        assertTrue("timeout was reset by touch inside", popup.isShowing)

        // Remaining 3 s → closes
        shadowOf(Looper.getMainLooper()).idleFor(3_000L, TimeUnit.MILLISECONDS)
        assertFalse("closed 10 s after last interaction", popup.isShowing)
        assertNull(row.panel)
    }

    @Test fun chooserToggleResetsTimeout() {
        val (_, row) = openHome(style = 0)
        assertTrue(row.performLongClick())
        val popup = row.panel!!
        assertTrue(popup.isShowing)

        shadowOf(Looper.getMainLooper()).idleFor(7_000L, TimeUnit.MILLISECONDS)
        assertTrue(popup.isShowing)

        val toggle = allViews(popup.contentView).filterIsInstance<TextView>()
            .first { it.hasOnClickListeners() }
        assertTrue(toggle.performClick())
        assertTrue("chooser stays open after toggling an icon", popup.isShowing)

        shadowOf(Looper.getMainLooper()).idleFor(7_000L, TimeUnit.MILLISECONDS)
        assertTrue("timeout was reset by toggle click", popup.isShowing)

        shadowOf(Looper.getMainLooper()).idleFor(3_000L, TimeUnit.MILLISECONDS)
        assertFalse("closed 10 s after last toggle", popup.isShowing)
    }

    @Test fun outsideTapClosesAndConsumesTouchWithoutClickThrough() {
        val (act, row) = openHome(style = 0)
        var tileClicked = false
        val behindTile = act.findViewById<View>(R.id.energyCard)
        behindTile.setOnClickListener { tileClicked = true }

        assertTrue(row.performClick())
        val popup = row.panel!!
        assertTrue(popup.isShowing)
        // Full-screen non-focusable touch-catching popup: preserves SAIC fullscreen and blocks click-through
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, popup.width)
        assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, popup.height)
        assertTrue("popup intercepts touches", popup.isTouchable)
        assertFalse("non-focusable to keep SAIC fullscreen", popup.isFocusable)

        val backdrop = popup.contentView as FrameLayout
        layoutBackdrop(backdrop)
        val card = backdrop.getChildAt(0)

        // Pick a point clearly outside the panel card
        val outX = if (card.left > 40) 20f else (card.right + 40f).coerceAtMost(1900f)
        val outY = if (card.top > 40) 20f else (card.bottom + 40f).coerceAtMost(700f)
        val (downConsumed, upConsumed) = dispatchTap(backdrop, outX, outY)

        assertTrue("ACTION_DOWN outside consumed by backdrop", downConsumed)
        assertTrue("ACTION_UP outside consumed by backdrop", upConsumed)
        assertFalse("panel dismissed by outside tap", popup.isShowing)
        assertNull("panel reference cleared", row.panel)
        assertFalse("tile behind panel was not clicked", tileClicked)
    }

    @Test fun detachDismissesPanelAndCancelsTimeout() {
        val (_, row) = openHome(style = 0)
        assertTrue(row.performClick())
        val popup = row.panel!!
        assertTrue(popup.isShowing)

        (row.parent as ViewGroup).removeView(row)
        assertFalse("panel dismissed on detach", popup.isShowing)
        assertNull("panel cleared on detach", row.panel)

        // Advancing past timeout after detach must not crash or leak
        shadowOf(Looper.getMainLooper()).idleFor(ConnectionRow.PANEL_TIMEOUT_MS + 5_000L, TimeUnit.MILLISECONDS)
        assertNull(row.panel)
    }
}
