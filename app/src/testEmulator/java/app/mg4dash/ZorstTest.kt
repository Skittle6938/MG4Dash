package app.mg4dash

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Looper
import app.mg4dash.system.Prefs
import app.mg4dash.system.WheelShortcuts
import app.mg4dash.system.Zorst
import app.mg4dash.system.Zorst.Status
import app.mg4dash.system.Zorst.Tap
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.Toasts
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** MG4Zorst's engine sound (its issue #1): states, commands sent, and Dash's rules (maintenance, calls, tile). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ZorstTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private var now = 1_000_000L
    private val inCall = Zorst.inCall

    @Before fun setUp() {
        Zorst.clock = { now }
        Zorst.inCall = { false }
        install(128)
    }

    @After fun tearDown() {
        listOf("panel", "page").forEach { Zorst.unlisten(it) }
        Zorst.clock = { android.os.SystemClock.elapsedRealtime() }
        Zorst.inCall = inCall
        Prefs(ctx).valetMode = false
    }

    private fun install(versionCode: Long?) {
        val pm = shadowOf(ctx.packageManager)
        pm.removePackage(Zorst.PKG)
        if (versionCode != null) pm.installPackage(PackageInfo().apply {
            packageName = Zorst.PKG; longVersionCode = versionCode
            applicationInfo = ApplicationInfo().apply { packageName = Zorst.PKG }
        })
    }

    private fun sent(): List<Intent> = shadowOf(ctx).broadcastIntents.filter { it.component?.packageName == Zorst.PKG }
    private fun commands() = sent().map { it.action!!.removePrefix(Zorst.PREFIX) }
    private fun clearSent() = shadowOf(ctx).clearBroadcastIntents()
    private fun idle(ms: Long) { now += ms; shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS) }

    private fun state(running: Boolean = false, stopping: Boolean = false, enabled: Boolean = true, engine: String = "v8") =
        Intent(Zorst.STATE).apply {
            putExtra("api", 1); putExtra("enabled", enabled)
            if (enabled) {
                putExtra("running", running); putExtra("stopping", stopping); putExtra("test", false)
                putExtra("engine", engine); putExtra("name", "V8 Cross"); putExtra("induction", 1); putExtra("style", 2)
                putExtra("overrun", 2); putExtra("volume", 40); putExtra("profiles", true); putExtra("profile", 1)
            }
        }

    private fun answer(i: Intent) = Zorst.received(Zorst.parse(i)!!)

    // ── State machine ──

    @Test fun statusFromStateAndRequest() {
        val on = Zorst.State(true, running = true)
        assertEquals("never answered", Status.WAITING, Zorst.status(null, 0, 0, now))
        assertEquals("waiting for the first answer", Status.WAITING, Zorst.status(null, 0, now, now + 1_999))
        assertEquals("no answer in 2 s: unavailable, never stopped", Status.UNAVAILABLE, Zorst.status(null, 0, now, now + 2_000))
        assertEquals(Status.RUNNING, Zorst.status(on, now, now - 5, now))
        assertEquals(Status.STOPPED, Zorst.status(Zorst.State(true), now, now - 5, now))
        assertEquals("stopping checked before running", Status.STOPPING, Zorst.status(Zorst.State(true, running = true, stopping = true), now, 0, now))
        assertEquals(Status.NOT_ALLOWED, Zorst.status(Zorst.State(false), now, 0, now))
        assertEquals("a command waiting: the last state stays shown", Status.RUNNING, Zorst.status(on, now - 100, now, now + 500))
        assertEquals("a command unanswered: unavailable", Status.UNAVAILABLE, Zorst.status(on, now - 100, now, now + 2_000))
    }

    @Test fun parseOnlyApiOne() {
        assertNull(Zorst.parse(Intent(Zorst.STATE)))
        assertNull(Zorst.parse(Intent(Zorst.STATE).putExtra("api", 2)))
        assertNull(Zorst.parse(Intent("other").putExtra("api", 1)))
        assertEquals(Zorst.State(false), Zorst.parse(state(enabled = false)))
        val s = Zorst.parse(state(running = true))!!
        assertTrue(s.running); assertEquals("v8", s.engine); assertEquals("V8 Cross", s.engineLabel)
        assertEquals(1, s.induction); assertEquals(2, s.style); assertEquals(2, s.overrun); assertEquals(40, s.volume)
        assertTrue(s.profiles); assertEquals(1, s.profile)
        assertEquals("readable name from the list without a label", "Orbit EV", Zorst.engineName("futuristicb"))
        assertFalse(Zorst.parse(state(engine = "f1v10"))!!.inductionOffered)
    }

    @Test fun tapNeverToggledBlindly() {
        assertEquals(Tap.STOP, Zorst.tap(Status.RUNNING, false))
        assertEquals(Tap.START, Zorst.tap(Status.STOPPED, false))
        assertEquals("fading out: starts again", Tap.START, Zorst.tap(Status.STOPPING, false))
        assertEquals("a command waiting: nothing more", Tap.WAIT, Zorst.tap(Status.RUNNING, true))
        assertEquals(Tap.ASK, Zorst.tap(Status.UNAVAILABLE, false))
        assertEquals(Tap.ASK, Zorst.tap(Status.WAITING, false))
        assertEquals(Tap.ALLOW, Zorst.tap(Status.NOT_ALLOWED, false))
    }

    @Test fun listenRegistersBeforeAskingThenTimesOut() {
        Zorst.listen(ctx, "panel") {}
        assertTrue("receiver registered", shadowOf(ctx).registeredReceivers.any { it.intentFilter.hasAction(Zorst.STATE) })
        assertEquals(listOf("GET_STATE"), commands())
        assertEquals(Status.WAITING, Zorst.status())
        idle(1_000); assertEquals(Status.WAITING, Zorst.status())
        idle(1_100); assertEquals(Status.UNAVAILABLE, Zorst.status())
        // Asked again (touch on the tile): only GET_STATE, never a command
        clearSent(); Zorst.toggle(ctx)
        assertEquals(listOf("GET_STATE"), commands())
        answer(state(running = false)); assertEquals(Status.STOPPED, Zorst.status())
        Zorst.unlisten("panel")
        assertFalse(Zorst.listening); assertNull("forgotten when no screen shows it", Zorst.last)
    }

    @Test fun stateBroadcastReachesTheReceiver() {
        Zorst.listen(ctx, "panel") {}
        ctx.sendBroadcast(state(running = true))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(Status.RUNNING, Zorst.status())
    }

    @Test fun nothingChangesBeforeTheAnswer() {
        Zorst.listen(ctx, "panel") {}
        answer(state(running = false))
        clearSent()
        assertEquals(Tap.START, Zorst.toggle(ctx))
        assertEquals(listOf("START"), commands())
        assertEquals("still stopped until STATE", Status.STOPPED, Zorst.status())
        assertEquals(ctx.getString(R.string.zs_stopped), ShortcutTiles.zorst(ctx).state)
        assertFalse(ShortcutTiles.zorst(ctx).inverted)
        assertEquals("a second touch meanwhile sends nothing", Tap.WAIT, Zorst.toggle(ctx))
        assertEquals(listOf("START"), commands())
        answer(state(stopping = true, running = true))
        assertEquals(ctx.getString(R.string.zs_stopping), ShortcutTiles.zorst(ctx).state)
        answer(state(running = true))
        assertTrue("lit once MG4Zorst says so", ShortcutTiles.zorst(ctx).inverted)
    }

    @Test fun notAllowedSaysWhere() {
        Zorst.listen(ctx, "panel") {}
        answer(state(enabled = false))
        assertEquals(ctx.getString(R.string.zs_not_allowed), ShortcutTiles.zorst(ctx).state)
        clearSent()
        assertEquals(Tap.ALLOW, Zorst.toggle(ctx))
        assertEquals("asks again, sends no command", listOf("GET_STATE"), commands())
        assertTrue(Toasts.sent.last().text.toString().contains("Startup > Allow external app control"))
    }

    // ── Broadcasts ──

    @Test fun exactBroadcasts() {
        Zorst.listen(ctx, "panel") {}
        clearSent()
        Zorst.setEngine(ctx, "v6")
        Zorst.setInduction(ctx, 1, 2)
        Zorst.setInduction(ctx, 0, 1)
        Zorst.setOverrun(ctx, 3)
        Zorst.setVolume(ctx, 140)
        Zorst.setProfiles(ctx, false)
        val i = sent()
        i.forEach { assertEquals(Zorst.RECEIVER, it.component!!.className) }
        assertEquals(listOf("SET_ENGINE", "SET_INDUCTION", "SET_INDUCTION", "SET_OVERRUN", "SET_VOLUME", "SET_PROFILES"), commands())
        assertEquals("v6", i[0].getStringExtra("engine"))
        assertEquals(1, i[1].extras!!.get("induction")); assertEquals(2, i[1].extras!!.get("style"))
        assertEquals(0, i[2].extras!!.get("induction")); assertFalse("no style for NA", i[2].hasExtra("style"))
        assertEquals("Int, not a string", 3, i[3].extras!!.get("overrun"))
        assertEquals("0..100", 100, i[4].extras!!.get("volume"))
        assertEquals(false, i[5].extras!!.get("profiles"))
        assertEquals("com.mg4.zorst.action.GET_STATE", Zorst.intent("GET_STATE").action)
        assertTrue(Zorst.intent("GET_STATE").extras == null)
    }

    // ── Dash's rules ──

    @Test fun absentOrOlderHidesEverything() {
        assertFalse(Zorst.supports(127)); assertTrue(Zorst.supports(128)); assertFalse(Zorst.supports(null))
        for (v in listOf(null, 127L)) {
            install(v)
            assertFalse(Zorst.offered(ctx))
            assertFalse("tile not offered", ShortcutTiles.read(ctx, ShortcutTiles.Tile.ZORST).available)
            clearSent()
            assertFalse(Zorst.send(ctx, "START"))
            Zorst.listen(ctx, "panel") {}
            assertFalse(Zorst.listening)
            assertTrue("nothing sent", sent().isEmpty())
        }
    }

    @Test fun maintenanceSendsNothing() {
        Prefs(ctx).valetMode = true
        assertFalse(Zorst.offered(ctx))
        assertFalse("tile absent", ShortcutTiles.read(ctx, ShortcutTiles.Tile.ZORST).available)
        assertFalse(Zorst.send(ctx, "STOP"))
        Zorst.wheel(ctx)
        assertTrue("star ignored", sent().isEmpty())
    }

    @Test fun callRefusesStartOnly() {
        Zorst.inCall = { true }
        Zorst.listen(ctx, "panel") {}
        answer(state(running = false)); clearSent()
        Zorst.toggle(ctx)
        assertTrue("no start during a call", sent().isEmpty())
        assertEquals(ctx.getString(R.string.zs_call), Toasts.sent.last().text.toString())
        answer(state(running = true))
        Zorst.toggle(ctx)
        assertEquals("stopping stays possible", listOf("STOP"), commands())
    }

    @Test fun tileNotInTheDefaultSelection() {
        assertFalse(ShortcutTiles.Tile.ZORST in ShortcutTiles.DEFAULT)
        assertFalse(ShortcutTiles.Tile.ZORST in ShortcutTiles.order(null))
        assertEquals(listOf(ShortcutTiles.Tile.ZORST), ShortcutTiles.order(listOf("zorst")))
        assertEquals(ctx.getString(R.string.zs_waiting), ShortcutTiles.read(ctx, ShortcutTiles.Tile.ZORST).state)
    }

    @Test fun wheelStarAsksThenSendsThenTells() {
        Zorst.wheel(ctx)
        assertEquals("a fresh state first", listOf("GET_STATE"), commands())
        answer(state(running = false))
        assertEquals(listOf("GET_STATE", "START"), commands())
        answer(state(running = false))
        assertEquals("an acknowledgement on the former state waits", 2, Zorst.wheelStep)
        answer(state(running = true))
        assertEquals(ctx.getString(R.string.zs_toast_on, "V8 Cross"), Toasts.sent.last().text.toString())
        assertEquals(0, Zorst.wheelStep)
        assertFalse("STATE no longer listened to", Zorst.listening)
        assertEquals(ctx.getString(R.string.zs_wheel), WheelShortcuts.label(ctx, WheelShortcuts.ZORST))
    }

    @Test fun wheelStarWithoutAnswer() {
        Zorst.wheel(ctx)
        idle(2_100)
        assertEquals(ctx.getString(R.string.zs_no_answer_title), Toasts.sent.last().text.toString())
        assertFalse(Zorst.listening)
        assertEquals(listOf("GET_STATE"), commands())
    }
    /** 14/12: the volume let go rebuilt the controls while the slider's own touch was dispatched, and MG4Dash crashed. */
    @Test fun volumeReleaseRebuildsAfterTheTouch() {
        val z = app.mg4dash.ui.ZorstControls(ctx, { 0xFF808080.toInt() }, 0xFF00D2FF.toInt(), withProfiles = false, stacked = false, columns = 4, rowDp = 74)
        Zorst.listen(ctx, "page") { z.show() }
        answer(state(running = true)); idle(10)
        z.measure(android.view.View.MeasureSpec.makeMeasureSpec(1200, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED))
        z.layout(0, 0, 1200, z.measuredHeight)
        fun slider(v: android.view.View): android.view.View? = if (v.javaClass.simpleName == "Slider") v
            else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { slider(g.getChildAt(it)) } }
        val sl = slider(z)!!
        clearSent()
        fun touch(a: Int) = android.view.MotionEvent.obtain(0, 0, a, sl.width * 0.75f, sl.height / 2f, 0).also { sl.dispatchTouchEvent(it); it.recycle() }
        touch(android.view.MotionEvent.ACTION_DOWN)
        touch(android.view.MotionEvent.ACTION_UP)
        assertEquals(listOf("SET_VOLUME"), commands())
        assertTrue("still in place while its touch ends", slider(z) === sl)
        idle(10)
        assertTrue("rebuilt once the touch is over", slider(z) !== sl && slider(z) != null)
    }
    /** 14/12 (the owner): a setting sent is shown at once and held a second until MG4Zorst confirms it, for every setting. */
    @Test fun settingsSentAreHeldASecondUntilConfirmed() {
        data class Case(val name: String, val send: () -> Unit, val read: (Zorst.State) -> Any, val wanted: Any, val confirm: (Intent) -> Unit)
        val cases = listOf(
            Case("volume", { Zorst.setVolume(ctx, 70) }, { it.volume }, 70) { it.putExtra("volume", 70) },
            Case("engine", { Zorst.setEngine(ctx, "r3") }, { it.engine }, "r3") { it.putExtra("engine", "r3"); it.putExtra("name", "") },
            Case("induction", { Zorst.setInduction(ctx, 2) }, { it.induction }, 2) { it.putExtra("induction", 2) },
            Case("style", { Zorst.setInduction(ctx, 1, 0) }, { it.style }, 0) { it.putExtra("style", 0) },
            Case("lift-off", { Zorst.setOverrun(ctx, 3) }, { it.overrun }, 3) { it.putExtra("overrun", 3) },
            Case("profiles", { Zorst.setProfiles(ctx, false) }, { it.profiles }, false) { it.putExtra("profiles", false) },
        )
        Zorst.listen(ctx, "page") {}
        for (c in cases) {
            answer(state(running = true)); idle(2_000)
            val before = c.read(Zorst.last!!)
            c.send()
            assertEquals("${c.name}: shown at once", c.wanted, c.read(Zorst.shown()!!))
            idle(300); answer(state(running = true))
            assertEquals("${c.name}: an older STATE does not put it back", c.wanted, c.read(Zorst.shown()!!))
            answer(state(running = true).also(c.confirm))
            assertEquals("${c.name}: confirmed", c.wanted, c.read(Zorst.shown()!!))
            // Not confirmed: MG4Zorst's own value after a second
            answer(state(running = true)); idle(2_000)
            c.send(); idle(400); answer(state(running = true))
            assertEquals(c.wanted, c.read(Zorst.shown()!!))
            idle(600)
            assertEquals("${c.name}: no confirmation in a second", before, c.read(Zorst.shown()!!))
        }
    }
}
