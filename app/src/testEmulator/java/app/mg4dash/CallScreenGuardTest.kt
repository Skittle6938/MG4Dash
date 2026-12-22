package app.mg4dash

import android.content.ComponentName
import android.content.Context
import app.mg4dash.system.Apps
import app.mg4dash.system.CallScreenGuard
import app.mg4dash.system.CallScreenGuard.Front
import app.mg4dash.ui.CallBarRoom
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 21/12: the car's phone screen never opens by itself, on the A9 phone and on the old one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CallScreenGuardTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val g = CallScreenGuard
    private val saved = listOf(g.front, g.moveToFront, g.openPhonePage, g.allowed, g.a9, g.oldPhone, g.shrink, g.inCall, g.largeWindow, g.now, g.sleep, g.run, g.embedded)

    private var t = 100_000L
    private var fronts: MutableList<Front?> = mutableListOf()
    private var last: Front? = null
    private val shrunk = mutableListOf<String>()
    private val moved = mutableListOf<Int>()
    private var pages = 0
    private var allowed = true; private var a9 = true; private var calling = true; private var large = false

    private val home by lazy { Front(7, ComponentName(c.packageName, "app.mg4dash.MainActivity")) }
    private val phonePage by lazy { Front(7, ComponentName(c.packageName, "app.mg4dash.pages.PhoneActivity")) }
    private val spotify = Front(9, ComponentName("com.spotify.music", "com.spotify.music.MainActivity"))
    private val androidAuto = Front(11, ComponentName("com.allgo.app.androidauto", "com.allgo.app.androidauto.ProjectionActivity"))
    private val aroundView = Front(12, ComponentName("com.saicmotor.hmi.aroundview", "com.saicmotor.hmi.aroundview.AroundViewActivity"))
    private val btCall = Front(20, Apps.BT_CALL)
    private val btPhone = Front(21, Apps.BT_PHONE)
    /** The app shown in the map card: its task is on the card's own display. */
    private val mapsApp = Front(40, ComponentName("com.google.android.apps.maps", "com.google.android.maps.MapsActivity"))

    /** A call in progress for a minute, its window small. */
    private fun oldCall() { calling = true; large = false; g.windows(c); t += 60_000 }

    /** What is in front: the next of [fronts] at each look, the last one after. */
    private fun shows(vararg f: Front?) { fronts = f.toMutableList(); last = f.lastOrNull() }

    @Before fun setUp() {
        g.reset()
        g.front = { if (fronts.isNotEmpty()) fronts.removeAt(0) else last }
        g.moveToFront = { _, task -> moved += task }
        g.openPhonePage = { pages++ }
        g.allowed = { allowed }
        g.a9 = { a9 }
        g.oldPhone = { !a9 }
        g.shrink = { _, why -> shrunk += why }
        g.inCall = { calling }
        g.largeWindow = { large }
        g.now = { t }
        g.sleep = { t += it }
        g.run = { _, block -> block() }
        g.embedded = { setOf(mapsApp.component.packageName) }
    }

    @Suppress("UNCHECKED_CAST")
    @After fun tearDown() {
        g.front = saved[0] as (Context) -> Front?; g.moveToFront = saved[1] as (Context, Int) -> Unit
        g.openPhonePage = saved[2] as (Context) -> Unit; g.allowed = saved[3] as (Context) -> Boolean
        g.a9 = saved[4] as (Context) -> Boolean; g.oldPhone = saved[5] as (Context) -> Boolean
        g.shrink = saved[6] as (Context, String) -> Unit; g.inCall = saved[7] as (Context) -> Boolean
        g.largeWindow = saved[8] as () -> Boolean; g.now = saved[9] as () -> Long; g.sleep = saved[10] as (Long) -> Unit
        g.run = saved[11] as (String, () -> Unit) -> Unit
        g.embedded = saved[12] as (Context) -> Set<String>
        g.reset()
    }

    // ── A9 ───────────────────────────────────────────────────────────────────

    @Test fun a9ADialledCallShrinksAtItsFirstEventOnce() {
        shows(spotify)
        g.onCall(c, CallScreenGuard.DIALING, "call 1")
        g.onCall(c, CallScreenGuard.ALERTING, "call 1")
        g.onCall(c, CallScreenGuard.ACTIVE, "call 1")
        assertEquals("over any app, once per call", listOf("new call"), shrunk)
        g.onCall(c, CallScreenGuard.DIALING, "call 2")
        assertEquals("a second call dialled", 2, shrunk.size)
        assertEquals("nothing opened", 0, pages)
    }

    @Test fun a9ARingingCallKeepsItsBannerThenItsAnsweredOnceShrinks() {
        shows(home)
        g.onCall(c, CallScreenGuard.INCOMING, "in")
        g.onCall(c, CallScreenGuard.WAITING, "in 2")
        assertTrue("ringing: the banner is the small one (12 Nov)", shrunk.isEmpty())
        g.onCall(c, CallScreenGuard.ACTIVE, "in")
        assertEquals("answered (the wheel, or a call already there at the connection)", 1, shrunk.size)
        g.onCall(c, CallScreenGuard.TERMINATED, "x")
        assertEquals(1, shrunk.size)
    }

    @Test fun a9LeftAloneWhereItMustBe() {
        shows(home); allowed = false
        g.onCall(c, CallScreenGuard.DIALING, "1")
        assertTrue("maintenance mode or another home", shrunk.isEmpty())
        allowed = true
        shows(aroundView); g.onCall(c, CallScreenGuard.DIALING, "2")
        shows(androidAuto); g.onCall(c, CallScreenGuard.DIALING, "3")
        assertTrue("the 360° view, Android Auto", shrunk.isEmpty())
        CallScreenGuard.openedOnPurpose(Apps.BT_PHONE.packageName)
        shows(btPhone); g.onCall(c, CallScreenGuard.DIALING, "4")
        assertTrue("SAIC's phone opened on purpose from MG4Dash", shrunk.isEmpty())
    }

    @Test fun a9TheLargeWindowSeenDuringACall() {
        /** The window small again at one check, then large: each case below is a new enlargement. */
        fun anew() { large = false; g.windows(c); large = true; g.windows(c) }
        shows(home); oldCall(); large = true
        g.backAt = t - 10_000
        g.windows(c)
        assertEquals("over MG4Dash: shrunk, then MG4Dash's Phone page (a tap on the small card)", listOf("large window seen"), shrunk)
        assertEquals(1, pages)
        shows(phonePage); anew()
        assertEquals("already on the Phone page: nothing to open", 1, pages)
        shows(home); g.backAt = t - 1_000; anew()
        assertEquals("one of our screens just came back (360° view, Android Auto): the burst only", 1, pages)
        g.backAt = t - 10_000; g.lastCallAt = t - 2_000; anew()
        assertEquals("a call just started: the burst only", 1, pages)
        g.lastCallAt = -1_000_000
        shows(spotify); anew()
        assertEquals("another app in front: shrunk only", 1, pages)
        assertEquals(5, shrunk.size)
        shows(androidAuto); anew(); shows(aroundView); anew()
        assertEquals("never over Android Auto or the 360° view", 5, shrunk.size)
        shows(home); calling = false; g.windows(c)
        large = false; calling = true; g.windows(c)
        assertEquals("no call (Telecom), no large window", 5, shrunk.size)
    }

    @Test fun a9TheLargeWindowToldFromTheIncomingBanner() {
        fun win(type: String, h: Int) = listOf(
            "  Window #3 Window{1 u0 com.saicmotor.btphone}:", "    mOwnerUid=1000 package=com.saicmotor.btphone",
            "    mAttrs={(0,0)(fillxfill) ty=$type fmt=TRANSLUCENT}", "    mViewVisibility=0x0 mHaveFrame=true",
            "    mHasSurface=true", "    mFrame=[0,0][1920,$h] last=[0,0][1920,$h]",
        )
        assertTrue(CallBarRoom.large(win("SYSTEM_DIALOG", 720)))
        assertFalse("the incoming call's banner", CallBarRoom.large(win("SYSTEM_DIALOG", 403)))
        assertFalse("the small card", CallBarRoom.large(win("STATUS_BAR_PANEL", 720)))
        assertFalse("hidden", CallBarRoom.large(win("SYSTEM_DIALOG", 720).map { it.replace("0x0", "0x8") }))
    }

    @Test fun a9TheCarsPhoneScreenNotAskedForGivesThePhonePage() {
        shows(btPhone)
        g.tick(c)
        assertEquals("steering wheel key or another way: MG4Dash's Phone page", 1, pages)
        assertEquals("its call window shrunk first", 1, shrunk.size)
    }

    // ── Old phone (SWI68, SWI133, SWI165) ────────────────────────────────────

    @Test fun oldPhoneTheScreenBeforeTheCallComesBackOnce() {
        a9 = false
        shows(spotify, spotify, spotify, btCall)
        g.onCall(c, CallScreenGuard.DIALING, "out")
        assertEquals("the app in front before the call", listOf(spotify.task), moved)
        shows(btCall); g.onCall(c, CallScreenGuard.ACTIVE, "out")
        assertEquals("once per call", 1, moved.size)
        shows(home, btCall); g.onCall(c, CallScreenGuard.ACTIVE, "answered at the wheel")
        assertEquals("R46: answered with the wheel's key", listOf(spotify.task, home.task), moved)
        shows(androidAuto, btCall); g.onCall(c, CallScreenGuard.DIALING, "under AA")
        assertEquals("Android Auto or CarPlay brought back too", androidAuto.task, moved.last())
        assertEquals("never our page instead", 0, pages)
    }

    @Test fun oldPhoneNothingWithoutTheCallScreen() {
        a9 = false
        shows(home)
        val from = t
        g.onCall(c, CallScreenGuard.DIALING, "a")
        assertTrue(moved.isEmpty())
        assertTrue("watched 6 s at most", t - from in CallScreenGuard.CALL_WATCH_MS..CallScreenGuard.CALL_WATCH_MS + CallScreenGuard.STEP_MS)
        shows(aroundView, btCall); g.onCall(c, CallScreenGuard.DIALING, "b")
        assertTrue("under the 360° view: left alone", moved.isEmpty())
        shows(btCall); g.onCall(c, CallScreenGuard.DIALING, "c")
        assertTrue("its screen already in front: nothing to bring back", moved.isEmpty())
    }

    @Test fun oldPhoneTheWheelKeyOrSystemUiGivesThePhonePage() {
        a9 = false
        shows(btCall); g.tick(c)
        assertEquals(1, pages)
        assertTrue("no shrink command there", shrunk.isEmpty())
        // A new call's own watch first: the screen that was there comes back, not the Phone page
        g.lastCallAt = t; g.tick(c)
        assertEquals(1, pages)
    }

    @Test fun ourScreenCoveredIsReplacedAtOnce() {
        a9 = false
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        shows(home, home, btCall)
        val from = t
        g.onActivityPaused(a)
        assertEquals("seen within 1 s, not at the next second's check", 1, pages)
        assertEquals(2 * CallScreenGuard.STEP_MS, t - from)
        shows(spotify); pages = 0; t += 10_000
        g.onActivityPaused(a)
        assertEquals("another app: nothing", 0, pages)
    }

    @Test fun openedOnPurposeStaysUntilItLeaves() {
        a9 = false
        CallScreenGuard.openedOnPurpose(Apps.BT_CALL.packageName)
        shows(home); g.tick(c)
        shows(btCall); g.tick(c); g.tick(c)
        assertEquals("asked from MG4Dash: left", 0, pages)
        shows(home); g.tick(c)
        shows(btCall); g.tick(c)
        assertEquals("left the screen, then opened by the car: replaced", 1, pages)
        CallScreenGuard.openedOnPurpose("com.spotify.music")
        g.tick(c)
        assertEquals("only the phone apps count", 2, pages)
    }

    @Test fun neverWhenMg4DashIsNotTheHome() {
        allowed = false; a9 = false
        shows(btCall); g.tick(c)
        shows(spotify, btCall); g.onCall(c, CallScreenGuard.DIALING, "x")
        assertEquals(0, pages); assertTrue(moved.isEmpty())
    }

    @Test fun whatIsLeftAlone() {
        for (n in listOf("com.saicmotor.hmi.aroundview/.AroundViewActivity", "com.saicmotor.ecall/.ECallActivity", "com.saicmotor.engmode/.MainActivity",
            "com.android.setupwizard/.Setup", "com.saicmotor.abupdate/.Main", "com.saicmotor.rvc/.ReverseCameraActivity",
            "com.saicmotor.hmi.btcall/.ECallActivity"))
            assertTrue(n, g.never(ComponentName.unflattenFromString(n)))
        assertFalse(g.never(home.component)); assertFalse(g.never(btCall.component)); assertFalse(g.never(androidAuto.component))
        assertTrue(g.projection(androidAuto.component))
        assertTrue(g.phoneScreen(Apps.BT_CALL)); assertTrue(g.phoneScreen(Apps.BT_PHONE)); assertFalse(g.phoneScreen(home.component))
    }

    // ── After the review (21/12) ────────────────────────────────────────────

    private val eCall = Front(30, ComponentName("com.saicmotor.hmi.btcall", "com.saicmotor.hmi.btcall.ECallActivity"))

    @Test fun theEmergencyCallIsNeverReplaced() {
        a9 = false
        assertFalse("SOS screen, in the phone's own package", g.phoneScreen(eCall.component))
        assertTrue(g.never(eCall.component))
        shows(eCall); g.tick(c)
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        shows(home, eCall); g.onActivityPaused(a)
        shows(spotify, eCall); g.onCall(c, CallScreenGuard.DIALING, "sos")
        assertEquals("no Phone page over it", 0, pages)
        assertTrue("nothing brought back over it", moved.isEmpty())
    }

    @Test fun thePhonePageIsNotStacked() {
        @Suppress("UNCHECKED_CAST") val open = saved[2] as (Context) -> Unit
        open(c)
        val i = org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals("app.mg4dash.pages.PhoneActivity", i.component?.className)
        assertTrue("single top", i.flags and android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertTrue(i.flags and android.content.Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun aLateEventBringsBackTheScreenTheCheckSaw() {
        a9 = false
        shows(spotify); g.tick(c)
        shows(btCall); g.onCall(c, CallScreenGuard.DIALING, "late")
        assertEquals("the call's screen already in front: the last one seen comes back", listOf(spotify.task), moved)
        assertEquals(0, pages)
        t += CallScreenGuard.SEEN_MS + 1
        shows(btCall); g.onCall(c, CallScreenGuard.DIALING, "later")
        assertEquals("seen too long ago: nothing", 1, moved.size)
    }

    @Test fun anEndedCallIsForgotten() {
        shows(home)
        g.onCall(c, CallScreenGuard.DIALING, "0612345678")
        g.onCall(c, CallScreenGuard.TERMINATED, "0612345678")
        g.onCall(c, CallScreenGuard.DIALING, "0612345678")
        assertEquals("a second call to the same number (no UUID on that firmware)", 2, shrunk.size)
    }

    @Test fun noLoopWithTheCarsScreen() {
        a9 = false
        shows(btCall)
        repeat(4) { g.tick(c); t += 2_000 }
        assertEquals("three times, then left alone", 3, pages)
        t += 30_000; g.tick(c)
        assertEquals("still resting", 3, pages)
        t += CallScreenGuard.REST_MS; g.tick(c)
        assertEquals("after the rest: again", 4, pages)
    }

    @Test fun theReadmesSayTheBannerIsOnMg4DashsScreens() {
        fun read(n: String) = listOf(java.io.File("../$n"), java.io.File(n)).first { it.exists() }.readText()
        assertTrue(read("README.md").contains("a red banner at the top of MG4Dash's screens on some firmwares"))
        assertTrue(read("README.fr.md").contains("un bandeau rouge en haut des écrans de MG4Dash sur certains firmwares"))
    }

    // ── Second review (21/12) ────────────────────────────────────────────────

    @Test fun aLargeWindowThatStaysDoesNotLoop() {
        shows(home); oldCall(); large = true
        repeat(30) { g.windows(c); t += CallScreenGuard.WINDOWS_MS }
        assertEquals("shrunk at the first two checks only", 2, shrunk.size)
        assertEquals("one Phone page at most", 1, pages)
        large = false; g.windows(c); large = true; g.windows(c)
        assertEquals("small, then large again: acts again", 3, shrunk.size)
        assertEquals(2, pages)
    }

    @Test fun aNewCallStartsTheLargeWindowCountAgain() {
        shows(home); t += 60_000; large = true
        repeat(5) { g.windows(c); t += CallScreenGuard.WINDOWS_MS }
        assertEquals(2, shrunk.size)
        calling = false; g.windows(c)
        calling = true; g.windows(c)
        assertEquals("a call ended, then a new one", 3, shrunk.size)
    }

    @Test fun theShortcutToTheCarsPhoneIsOnPurpose() {
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        app.mg4dash.shortcuts.Shortcuts.launch(a, Apps.BT_PHONE)
        shows(btPhone); g.tick(c)
        assertEquals("opened from the home's shortcut: left alone", 0, pages)
    }

    @Test fun theCameraOverItKeepsItAskedFor() {
        g.openedOnPurpose(Apps.BT_PHONE.packageName)
        shows(btPhone); g.tick(c)
        shows(aroundView); g.tick(c)
        t += 10_000
        shows(btPhone); g.tick(c)
        assertEquals("back from the 360° view: still asked for", 0, pages)
    }

    @Test fun theMapCardsAppBringsBackMg4Dash() {
        a9 = false
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        g.onActivityStarted(a); g.onActivityResumed(a)
        shows(mapsApp, btCall); g.onCall(c, CallScreenGuard.DIALING, "from the card")
        assertEquals("MG4Dash's task, not the card's", listOf(a.taskId), moved)
        moved.clear()
        shows(mapsApp); g.tick(c)
        shows(btCall); g.onCall(c, CallScreenGuard.DIALING, "late, from the card")
        assertEquals("seen by the check: MG4Dash's task too", listOf(a.taskId), moved)
    }

    @Test fun theSameAppFullScreenIsItselfBroughtBack() {
        a9 = false
        val a = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        g.onActivityStarted(a); g.onActivityResumed(a); g.onActivityPaused(a); g.onActivityStopped(a)
        g.onActivityStopped(a)
        moved.clear(); pages = 0
        shows(mapsApp, btCall); g.onCall(c, CallScreenGuard.DIALING, "full screen")
        assertEquals("MG4Dash stopped: the app itself", listOf(mapsApp.task), moved)
        moved.clear()
        shows(mapsApp); g.tick(c)
        shows(btCall); g.onCall(c, CallScreenGuard.DIALING, "late, full screen")
        assertEquals("seen by the check: the app itself too", listOf(mapsApp.task), moved)
    }

    @Test fun noShrinkWithoutACall() {
        calling = false
        shows(btPhone); g.tick(c)
        assertEquals("the phone key without a call: the page", 1, pages)
        assertTrue("nothing to shrink", shrunk.isEmpty())
    }

    @Test fun theReadmesSayHowToReachTheCarsPhone() {
        fun read(n: String) = listOf(java.io.File("../$n"), java.io.File(n)).first { it.exists() }.readText()
        assertTrue(read("README.md").contains("a long press on the bar's phone icon (and with the button in the header of the full page)"))
        assertTrue(read("README.fr.md").contains("un appui long sur l'icône téléphone de la barre (et par le bouton de l'en-tête sur la page complète)"))
    }

    // ── Before the guard (cold start) and the map card's app on the A9 (21/12) ─

    private fun screen() = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()

    @Test fun theBootScreensStopAloneDoesNotHideTheHome() {
        a9 = false
        val splash = screen(); val home = screen()
        g.onActivityStarted(home); g.onActivityResumed(home)
        g.onActivityStopped(splash)
        shows(mapsApp, btCall); g.onCall(c, CallScreenGuard.DIALING, "after a cold start")
        assertEquals("MG4Dash still visible: its task comes back", listOf(home.taskId), moved)
    }

    @Test fun aHomeOpenedBeforeTheGuardIsSeenAtItsPause() {
        a9 = false
        val home = screen()
        g.onActivityPaused(home)
        moved.clear(); pages = 0
        shows(mapsApp, btCall); g.onCall(c, CallScreenGuard.DIALING, "guard registered late")
        assertEquals("only its pause seen: MG4Dash's task comes back", listOf(home.taskId), moved)
    }

    @Test fun a9TheMapCardsAppOverAVisibleMg4DashOpensThePhonePage() {
        val home = screen()
        g.onActivityStarted(home); g.onActivityResumed(home)
        shows(mapsApp); oldCall(); large = true
        g.windows(c)
        assertEquals("shrunk", 1, shrunk.size)
        assertEquals("and MG4Dash's Phone page, once", 1, pages)
        g.windows(c)
        assertEquals(1, pages)
    }

    @Test fun a9TheSameAppFullScreenIsOnlyShrunk() {
        val home = screen()
        g.onActivityStarted(home); g.onActivityResumed(home); g.onActivityStopped(home)
        shows(mapsApp); oldCall(); large = true
        g.windows(c)
        assertEquals("shrunk", 1, shrunk.size)
        assertEquals("no Phone page over a full screen app", 0, pages)
    }

    // ── The home and its map stay in front of a new call (22/12) ────────────

    /** The car's log of 22/12, 17:46: the call placed from the home, SAIC's window seen 0.6 s later, the event after. */
    @Test fun a9ACallPlacedHereNeverCoversTheHome() {
        shows(home); calling = false; g.windows(c); t += 60_000
        g.placedHere(c)
        t += 560; calling = true; large = true; g.windows(c)
        assertEquals("the large window is shrunk", listOf("large window seen"), shrunk)
        assertEquals("the home and its map stay", 0, pages)
        t += 1_000; large = false; g.onCall(c, CallScreenGuard.DIALING, "out")
        repeat(20) { t += CallScreenGuard.WINDOWS_MS; g.windows(c) }
        g.onCall(c, CallScreenGuard.ACTIVE, "out")
        assertEquals("nor later in the call", 0, pages)
        large = true; g.windows(c)
        assertEquals("a tap on the small card still opens the Phone page", 1, pages)
    }

    @Test fun a9ASecondCallPlacedHereNeither() {
        shows(home); oldCall()
        g.placedHere(c)
        t += 560; large = true; g.windows(c)
        assertEquals("shrunk", 1, shrunk.size)
        assertEquals("the first call has been going on for a minute: the home stays all the same", 0, pages)
    }

    @Test fun a9ACallPlacedElsewhereWhoseEventComesLateNeither() {
        shows(home); calling = false; g.windows(c); t += 60_000
        calling = true; large = true; g.windows(c)
        assertEquals("shrunk", 1, shrunk.size)
        assertEquals("Telecom has had the call for less than 6 s: the home stays", 0, pages)
        large = false; t += CallScreenGuard.CALL_WATCH_MS + 1; g.windows(c)
        large = true; g.windows(c)
        assertEquals("later, a tap on the small card", 1, pages)
        calling = false; large = false; g.windows(c); t += 60_000
        calling = true; large = true; g.windows(c)
        assertEquals("the next call: again nothing", 1, pages)
    }

    @Test fun oldPhoneACallPlacedHereBringsTheHomeBackWithoutItsEvent() {
        a9 = false
        shows(home, home, home, btCall, home)
        g.placedHere(c)
        assertEquals("the car's call screen covers the home before the call's event", listOf(home.task), moved)
        shows(btCall)
        g.onActivityPaused(screen()); g.tick(c)
        assertEquals("the call's own watch, not the Phone page", 0, pages)
        shows(phonePage, btCall); g.placedHere(c)
        assertEquals("placed from the Phone page: it stays", listOf(home.task, phonePage.task), moved)
    }

    @Test fun aCallPlacedHereWhereTheGuardDoesNothing() {
        a9 = false; allowed = false
        shows(home, btCall); g.placedHere(c)
        assertTrue("maintenance mode or another home", moved.isEmpty())
        allowed = true
        shows(eCall); g.placedHere(c)
        assertTrue("never over the emergency call", moved.isEmpty())
        a9 = true
        shows(home, btPhone); g.placedHere(c)
        assertTrue("A9: nothing to bring back, its call is a window", moved.isEmpty())
    }

    @Test fun theGuardKnowsOfTheCallBeforeTelecom() {
        val src = listOf(java.io.File("src/main/java"), java.io.File("app/src/main/java")).first { it.exists() }
        val body = java.io.File(src, "app/mg4dash/pages/PhoneActivity.kt").readText().substringAfter("fun placeCall(").substringBefore("private fun mockCalls")
        val guard = body.indexOf("CallScreenGuard.placedHere("); val telecom = body.indexOf("tm.placeCall(")
        assertTrue("told", guard >= 0)
        assertTrue("before Telecom gets the call: the car's window comes at once", guard < telecom)
        val others = src.walkTopDown().filter { it.extension == "kt" && it.name != "PhoneActivity.kt" && Regex("(?<!PhoneActivity)\\.placeCall\\(").containsMatchIn(it.readText()) }
        assertEquals("the only place that gives a call to Telecom", emptyList<String>(), others.map { it.name }.toList())
    }
}
