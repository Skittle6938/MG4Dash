package app.mg4dash

import android.app.Activity
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.LifecycleOwner
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Dock
import app.mg4dash.ui.Kit
import app.mg4dash.ui.PageHost
import app.mg4dash.ui.SimpleBoard
import app.mg4dash.ui.SlotLifecycle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class InlinePageDeckTest {
    private val controllers = mutableListOf<ActivityController<out Activity>>()

    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS) }

    private fun launchMain(): MainActivity {
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        controllers.add(c)
        idle()
        return c.get()
    }

    private fun findDockCell(root: View, labelRes: Int): View {
        val target = root.context.getString(labelRes)
        val queue = ArrayDeque<View>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            if (v.contentDescription?.toString() == target && v.isClickable) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) queue.add(v.getChildAt(i))
            }
        }
        error("Dock cell not found for $target")
    }

    @Before
    fun setUp() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).raw.edit().clear().commit()
    }

    @After
    fun tearDown() {
        controllers.reversed().forEach {
            runCatching { it.pause().stop().destroy() }
        }
        controllers.clear()
    }

    @Test
    fun simpleHomeSwitchesAllFourPagesInlineAndBackReturnsHome() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).apply { homeStyle = 1 }
        val a = launchMain()
        val dock = a.findViewById<View>(R.id.dock)
        assertNotNull(dock)
        assertEquals(Dock.Page.HOME, a.currentPage)

        val cases = listOf(
            R.string.dock_vehicle to Dock.Page.VEHICLE,
            R.string.dock_energy to Dock.Page.ENERGY,
            R.string.dock_climate to Dock.Page.CLIMATE,
            R.string.dock_phone to Dock.Page.PHONE,
        )
        for ((label, page) in cases) {
            val cell = findDockCell(dock, label)
            cell.performClick()
            idle()
            assertEquals("Page $page should be active inline", page, a.currentPage)
            assertNull("No Activity should be launched for $page", shadowOf(a).nextStartedActivity)
            assertTrue("Dock cell for $page should be selected", cell.isSelected)
            assertFalse("Home cell should not be selected", findDockCell(dock, R.string.dock_home).isSelected)
        }

        @Suppress("DEPRECATION")
        a.onBackPressed()
        idle()
        assertEquals(Dock.Page.HOME, a.currentPage)
        assertTrue(findDockCell(dock, R.string.dock_home).isSelected)
    }

    @Test
    fun standardHomeVerticalDockSwitchesAllFourPagesInline() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).apply { homeStyle = 0; verticalDock = true }
        val a = launchMain()
        val dock = a.findViewById<View>(R.id.dock)
        assertNotNull(dock)

        val cases = listOf(
            R.string.dock_vehicle to Dock.Page.VEHICLE,
            R.string.dock_energy to Dock.Page.ENERGY,
            R.string.dock_climate to Dock.Page.CLIMATE,
            R.string.dock_phone to Dock.Page.PHONE,
        )
        for ((label, page) in cases) {
            val cell = findDockCell(dock, label)
            cell.performClick()
            idle()
            assertEquals("Page $page should be active inline", page, a.currentPage)
            assertNull("No Activity should be launched for $page", shadowOf(a).nextStartedActivity)
            assertTrue("Dock cell for $page should be selected", cell.isSelected)
        }
    }

    @Test
    fun homeIntentReturnsHomeAndKeepsSlotsWarm() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).apply { homeStyle = 1 }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controllers.add(controller)
        idle()
        val a = controller.get()
        val dock = a.findViewById<View>(R.id.dock)

        findDockCell(dock, R.string.dock_vehicle).performClick()
        idle()
        assertEquals(Dock.Page.VEHICLE, a.currentPage)
        val firstView = a.pageDeck?.slotView(Dock.Page.VEHICLE)
        assertNotNull(firstView)

        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        controller.newIntent(homeIntent)
        idle()
        assertEquals(Dock.Page.HOME, a.currentPage)

        findDockCell(dock, R.string.dock_vehicle).performClick()
        idle()
        assertEquals(Dock.Page.VEHICLE, a.currentPage)
        val secondView = a.pageDeck?.slotView(Dock.Page.VEHICLE)
        assertSame("Re-entering Vehicle should reuse the warm slot view", firstView, secondView)
    }

    @Test
    fun slotLifecycleDropsHiddenToCreatedAndDestroysAll() {
        val host = object : LifecycleOwner {
            val registry = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
            override val lifecycle: Lifecycle get() = registry
        }
        val slotA = SlotLifecycle(host)
        val slotB = SlotLifecycle(host)

        assertEquals(Lifecycle.State.CREATED, slotA.lifecycle.currentState)
        assertEquals(Lifecycle.State.CREATED, slotB.lifecycle.currentState)

        slotA.setActive(true)
        assertEquals(Lifecycle.State.RESUMED, slotA.lifecycle.currentState)
        assertEquals(Lifecycle.State.CREATED, slotB.lifecycle.currentState)

        slotA.setActive(false)
        slotB.setActive(true)
        assertEquals(Lifecycle.State.CREATED, slotA.lifecycle.currentState)
        assertEquals(Lifecycle.State.RESUMED, slotB.lifecycle.currentState)

        host.registry.currentState = Lifecycle.State.DESTROYED
        assertEquals(Lifecycle.State.DESTROYED, slotA.lifecycle.currentState)
        assertEquals(Lifecycle.State.DESTROYED, slotB.lifecycle.currentState)
    }

    @Test
    fun simpleBoardAddLazyDefersHiddenTabsUntilSelectedOrIdle() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).apply { homeStyle = 1 }
        val a = launchMain()
        val kit = Kit(a)
        val host = object : PageHost {
            override val activity = a
            override val pageLifecycle: LifecycleOwner = a
            override val kit: Kit = kit
            override val header = kit.row()
            override val body = kit.row()
            override val simple = true
            override val closedForMaintenance = false
            override val textFloor: Float? = null
            override val backdropLayer: ViewGroup = android.widget.FrameLayout(a)
            override fun requestRebuild() {}
        }
        val board = SimpleBoard(host)
        var built0 = 0
        var built1 = 0
        var built2 = 0
        board.driver.addLazy(R.drawable.ic_car, R.string.dock_vehicle) { built0++; View(a) }
        board.driver.addLazy(R.drawable.ic_bolt, R.string.dock_energy) { built1++; View(a) }
        board.driver.addLazy(R.drawable.ic_fan, R.string.dock_climate) { built2++; View(a) }

        assertEquals(1, built0)
        assertEquals(0, built1)
        assertEquals(0, built2)

        board.driver.select(1, animated = false)
        assertEquals(1, built1)
        assertEquals(0, built2)

        (a.window.decorView as ViewGroup).addView(host.body)
        board.mount(host.body)
        idle()
        assertEquals(1, built2)
    }

    @Test
    fun canRouteInlineTracksAliveMainActivityLifecycle() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).apply { homeStyle = 1 }
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        controllers.add(controller)
        idle()
        assertTrue(MainActivity.canRouteInline(Dock.Page.VEHICLE))
        assertTrue(MainActivity.canRouteInline(Dock.Page.ENERGY))

        controller.pause().stop().destroy()
        controllers.remove(controller)
        assertFalse(MainActivity.canRouteInline(Dock.Page.VEHICLE))
        assertFalse(MainActivity.canRouteInline(Dock.Page.ENERGY))
    }

    @Test
    fun dockLongPressEnabledWaitsForActionUp() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).apply { homeStyle = 1; dockLongPress = true }
        val a = launchMain()
        val dock = a.findViewById<View>(R.id.dock)
        val cell = findDockCell(dock, R.string.dock_vehicle)
        assertTrue(cell.isLongClickable)

        val t = android.os.SystemClock.uptimeMillis()
        val down = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val up = android.view.MotionEvent.obtain(t, t + 40, android.view.MotionEvent.ACTION_UP, 10f, 10f, 0)
        cell.dispatchTouchEvent(down)
        assertEquals(Dock.Page.HOME, a.currentPage)
        cell.dispatchTouchEvent(up)
        idle()
        assertEquals(Dock.Page.VEHICLE, a.currentPage)
        down.recycle(); up.recycle()
    }

    @Test
    fun dockLongPressDisabledSwitchesImmediatelyOnActionDown() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs(ctx).apply { homeStyle = 1; dockLongPress = false }
        val a = launchMain()
        val dock = a.findViewById<View>(R.id.dock)
        val cell = findDockCell(dock, R.string.dock_vehicle)
        assertFalse(cell.isLongClickable)

        val t = android.os.SystemClock.uptimeMillis()
        val down = android.view.MotionEvent.obtain(t, t, android.view.MotionEvent.ACTION_DOWN, 10f, 10f, 0)
        val up = android.view.MotionEvent.obtain(t, t + 40, android.view.MotionEvent.ACTION_UP, 10f, 10f, 0)
        assertTrue(cell.dispatchTouchEvent(down))
        assertEquals(Dock.Page.VEHICLE, a.currentPage)
        assertTrue(cell.dispatchTouchEvent(up))
        assertEquals(Dock.Page.VEHICLE, a.currentPage)
        down.recycle(); up.recycle()
    }
}
