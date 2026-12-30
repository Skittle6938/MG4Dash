package app.mg4dash

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.databinding.ActivityMainBinding
import app.mg4dash.energy.ConsumptionEstimator
import app.mg4dash.energy.PowerTelemetrySampler
import app.mg4dash.home.EmbeddedMapAppController
import app.mg4dash.home.HomeBuildSpec
import app.mg4dash.home.HomeConnectionsHost
import app.mg4dash.home.HomeEnergyPresenter
import app.mg4dash.home.HomeFloatHost
import app.mg4dash.home.HomeTouchCoordinator
import app.mg4dash.map.LocationRepo
import app.mg4dash.map.MapCard
import app.mg4dash.media.MediaHub
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.PhoneActivity
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.ui.CardsEditor
import app.mg4dash.ui.Dock
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Card
import app.mg4dash.ui.SimpleHome
import app.mg4dash.ui.Soft
import app.mg4dash.weather.WeatherRepo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity(), app.mg4dash.ui.Tutorial.Places {
    /** Grand affichage: this screen enlarged (BigDisplay), Android's own setting untouched. */
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(app.mg4dash.ui.BigDisplay.wrap(newBase))

    internal lateinit var b: ActivityMainBinding
    internal lateinit var prefs: Prefs
    internal lateinit var mapCard: MapCard
    internal var simpleMode = false
    internal var mapLayout = false
    private var buildSpec: HomeBuildSpec? = null
    private var simple: SimpleHome? = null
    internal val simpleRoot: View? get() = simple?.root
    internal var pageDeck: app.mg4dash.ui.PageDeck? = null
        private set
    val currentPage: Dock.Page get() = pageDeck?.currentPage ?: Dock.Page.HOME
    internal val simpleVehicle: app.mg4dash.pages.SimpleVehicle?
        get() = if (currentPage == Dock.Page.VEHICLE) (pageDeck?.slotContent(Dock.Page.VEHICLE) as? app.mg4dash.pages.VehiclePage)?.simpleView else null
    internal val mountedVertical: Boolean get() = buildSpec?.vertical ?: false
    fun showPage(page: Dock.Page): Boolean = pageDeck?.show(page) ?: (page == Dock.Page.HOME)
    internal val handler = Handler(Looper.getMainLooper())

    internal val floatHost by lazy { HomeFloatHost(this) }
    internal val mapAppController by lazy { EmbeddedMapAppController(this) }
    internal val touchCoordinator by lazy { HomeTouchCoordinator(this) }
    internal val connectionsHost by lazy { HomeConnectionsHost(this) }
    internal val energyPresenter by lazy { HomeEnergyPresenter(this) }
    private val powerSampler by lazy { PowerTelemetrySampler(this) }

    /** Closed at once in maintenance mode (19/11): nothing of home runs then. */
    private var closedForMaintenance = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.mg4dash.system.StartTimes.mark("app start to home")
        if (!BuildConfig.MOCK && app.mg4dash.system.Maintenance.closeIfOn(this)) { closedForMaintenance = true; return }
        if (BuildConfig.CRASH_TEST == "freezeboot" && android.os.SystemClock.elapsedRealtime() < 300_000) { Log.e("CrashTest", "freeze before the first frame, after boot"); while (true) Thread.sleep(60_000) }
        if (BuildConfig.CRASH_TEST == "freezestart") { Log.e("CrashTest", "freeze before the first frame"); while (true) Thread.sleep(60_000) }
        if (BuildConfig.CRASH_TEST == "freeze") handler.postDelayed({ Log.e("CrashTest", "freeze"); while (true) Thread.sleep(60_000) }, 60_000)
        // MG4Dash Rescue's sign of life: once this screen is drawn, the code really loads
        app.mg4dash.system.Rescue.aliveAtFirstFrame(this)
        prefs = Prefs(this)
        if (savedInstanceState == null) LauncherApp.requestBootSound()
        app.mg4dash.ui.Themes.apply(this)
        // The car's bars hidden before the first frame: a rebuilt home (profile switch) no longer shows the side bar
        Fullscreen.apply(this)
        val initialSimple = prefs.homeStyle == 1
        buildSpec = HomeBuildSpec.capture(this, simpleMode = initialSimple)
        // Heated seats read after the screen was built (app restart): rebuild to show their buttons (#19).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                CarBridge.state.collect { buildSpec?.let { spec -> if (CarBridge.heatingKey(this@MainActivity) != spec.heatingKey) recreate() } }
            }
        }
        followTheme()
        if (initialSimple) {
            simpleMode = true
            val sh = SimpleHome(this)
            simple = sh
            setContentView(sh.root)
            homePicture(sh.root)
            app.mg4dash.ui.FadeOutline.applyTo(sh.root)
            mountPageDeck(sh.root, sh.content)
            sh.start(pageDeck!!.homeLifecycle)
            app.mg4dash.system.StartTimes.mark("home: SimpleHome built")
            sh.root.post {
                LauncherApp.onHomeFirstFrame()
                app.mg4dash.chrono.ChronoEngine.restorePending(this)
                app.mg4dash.memo.MemoRecorder.recover(this)
            }
            restoreOrOpenPage(savedInstanceState, intent)
            warmUpStockLauncherIfNeeded()
            openTour(savedInstanceState == null)
            return
        }
        registerReceiver(callChanged, android.content.IntentFilter("android.bluetooth.headsetclient.profile.action.AG_CALL_CHANGED"))
        app.mg4dash.system.StartTimes.mark("home: before its layout")
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        Soft.wordsIn(b.root)
        listOf(b.chipAc, b.chipAuto, b.chipEco).let { l -> l.forEach { Soft.button(it) }; app.mg4dash.ui.FitText.together(l) }
        // Beside words as big as their place allows, the power icon as big as the air direction's (#242)
        if (Soft.on(this)) (7 * resources.displayMetrics.density).toInt().let { p -> b.climPower.setPadding(p, p, p, p) }
        b.climateCard.setTag(R.id.card_warm, true)
        app.mg4dash.system.StartTimes.mark("home: layout inflated")
        homePicture(b.root)
        b.fanGauge.segments = VehicleState.FAN_MAX
        b.fanGauge.onSegmentPick = { CarBridge.setFanLevel(it + 1) }
        b.fanGauge.onPickHold = { climateSettings() }
        b.kersGauge.segments = 4
        b.kersGauge.onColor = color(R.color.accent_energy)
        b.kersGauge.onSegmentTap = { CarBridge.setRegenLevel(it) }
        b.kersGauge.onLongTap = { CarBridge.toggleOnePedal() }
        // Eight layouts (#38): the Full layout keeps its tightened cards, the others are built as the Map layout was
        slotLayout = HomeSlots.layoutOf(prefs)
        mapLayout = slotLayout != HomeSlots.Layout.FULL
        buildSpec = HomeBuildSpec.capture(this, simpleMode = false, slotLayout = slotLayout, cardPower = cardPower)
        if (cardPower) buildPowerEnergyCard()
        else if (!mapLayout && !Dock.vertical(this)) compactEnergyCard()
        if (!mapLayout && !Dock.vertical(this)) compactClimateCard(b.climateCard)
        buildSlots()
        buildPanels()
        layoutLook()
        app.mg4dash.ui.FadeOutline.applyTo(b.root, panels.values + climatePanel + b.mediaCard)
        mapCard = MapCard(this, b.mapHolder)
        navBanner = app.mg4dash.ui.NavBanner(this)
        val nd = resources.displayMetrics.density
        b.mapCard.addView(navBanner, android.widget.FrameLayout.LayoutParams((440 * nd).toInt(), -2, Gravity.TOP or Gravity.START).apply {
            leftMargin = (12 * nd).toInt(); topMargin = (12 * nd).toInt()
        })
        buildDock()
        val standardHomeContent = (0 until (b.root as LinearLayout).childCount)
            .map { (b.root as LinearLayout).getChildAt(it) }
            .first { it.id != R.id.dock }
        mountPageDeck(b.root as LinearLayout, standardHomeContent)
        connectionsHost.setupConnections()
        wireClimate()
        wireMedia()
        mediaStyle = app.mg4dash.ui.MediaStyle.apply(this, b)
        mediaLyrics = mediaStyle?.let { app.mg4dash.cards.MediaLyrics(this, it) }
        wireCards()
        applySlots()
        // Web app / map detached over home before: detached again once the cards are laid out
        if (prefs.webFloat && prefs.webFloating && HomeSlots.load(prefs, slotLayout, unavailable()).slotOf(Card.WEB) != null) floatHost.detachWhenLaidOut(0) { detachWeb() }
        if (prefs.mapFloat && prefs.mapFloating && HomeSlots.load(prefs, slotLayout, unavailable()).slotOf(Card.MAP) != null) floatHost.detachWhenLaidOut(0) { detachMap() }
        observe()
        b.root.post {
            LauncherApp.onHomeFirstFrame()
            app.mg4dash.chrono.ChronoEngine.restorePending(this)
            app.mg4dash.memo.MemoRecorder.recover(this)
        }
        restoreOrOpenPage(savedInstanceState, intent)
        warmUpStockLauncherIfNeeded()
        if (savedInstanceState?.getBoolean(KEY_MAP_FULL) == true || mapFullOnRecreate) b.mapCard.post { setMapFullscreen(true) }
        mapFullOnRecreate = false
        openTour(savedInstanceState == null)
        if (savedInstanceState == null && intent?.getBooleanExtra(CardsEditor.EXTRA_EDIT, false) == true) b.root.post { editCards() }
        if (CardsEditor.reopen) { CardsEditor.reopen = false; b.root.post { editCards() } }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (closedForMaintenance) { super.onSaveInstanceState(outState); return }
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_MAP_FULL, floatHost.isFullscreen)
        if (currentPage != Dock.Page.HOME) outState.putString(KEY_PAGE, currentPage.name)
        if (isChangingConfigurations && floatHost.isFullscreen) mapFullOnRecreate = true
    }

    private val restoreBars = Runnable { Fullscreen.restore(this) }
    private val callChanged = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) {
            window.decorView.removeCallbacks(restoreBars)
            window.decorView.postDelayed(restoreBars, 1500)
        }
    }

    private fun mountPageDeck(root: LinearLayout, homeContent: View) {
        aliveMainRef = java.lang.ref.WeakReference(this)
        pageDeck = app.mg4dash.ui.PageDeck(
            activity = this,
            root = root,
            homeContent = homeContent,
            onLeaveHome = { leaveHome() },
            onEnterHome = { enterHome() },
            onPageChanged = { p ->
                Dock.select(this, p)
                activeInlinePage = if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) p else null
            },
        )
    }

    private fun leaveHome() {
        touchCoordinator.setAwake(null)
        touchCoordinator.resetGestures()
        if (!simpleMode) {
            floatHost.onLeaveHome()
            mapCard.onPause()
            webCard?.pause()
            mapAppController.onLeaveHome()
        }
        handler.removeCallbacksAndMessages(null)
    }

    private fun restoreHomeOverlays() {
        floatHost.onRestoreHomeOverlays()
        mapAppController.onRestoreHomeOverlays()
    }

    private fun enterHome() {
        activeInlinePage = if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) Dock.Page.HOME else null
        if (simpleMode) {
            simple?.onResume()
        } else {
            mapCard.onResume()
            if (isShown(Card.WEB) || floatHost.webDetached) webCard?.show()
            if (isShown(Card.SHORTCUTS)) renderShortcuts()
            restoreHomeOverlays()
        }
    }

    private fun restoreOrOpenPage(savedInstanceState: Bundle?, intent: Intent?) {
        val savedName = savedInstanceState?.getString(KEY_PAGE)
        if (savedName != null) {
            Dock.Page.entries.firstOrNull { it.name == savedName }?.let { page ->
                if (!showPage(page)) launchStandalonePage(page)
            }
        } else if (savedInstanceState == null) {
            openRequestedPage(intent)
        }
    }

    private fun openRequestedPage(intent: Intent?) {
        if (intent?.action == ACTION_OPEN_RADIO) { showPage(Dock.Page.RADIO); return }
        val name = intent?.getStringExtra(EXTRA_PAGE) ?: return
        val page = Dock.Page.entries.firstOrNull { it.name == name } ?: return
        if (!showPage(page)) launchStandalonePage(page)
    }

    private fun launchStandalonePage(page: Dock.Page) {
        val target = standalonePageClass(page) ?: return
        startActivity(Intent(this, target))
    }

    override fun onDestroy() {
        if (closedForMaintenance) { super.onDestroy(); return }
        if (aliveMainRef?.get() === this) { aliveMainRef = null; activeInlinePage = null }
        pageDeck?.onHostDestroy()
        try { unregisterReceiver(callChanged) } catch (_: Exception) {}
        if (isChangingConfigurations && floatHost.isFullscreen) mapFullOnRecreate = true
        super.onDestroy()
    }

    // ── Places of the home screen (#97) ──────────────────────────────────────

    internal lateinit var slotLayout: HomeSlots.Layout
    internal val frames = LinkedHashMap<String, SlotFrame>()
    internal val panels = HashMap<Card, View>()
    private lateinit var climatePanel: View
    private lateinit var mediaPanel: View
    internal lateinit var columnsRow: LinearLayout
    private var aspect169Listener: View.OnLayoutChangeListener? = null
    private var wide169PreDraw: Pair<android.view.ViewTreeObserver, android.view.ViewTreeObserver.OnPreDrawListener>? = null
    private val homeCards = LinkedHashMap<Card, app.mg4dash.cards.HomeCard>()
    internal lateinit var shortcutsHolder: LinearLayout

    /** Trip energy, power and phone cards: same frame, title, page dots and content. */
    internal class Secondary(val title: TextView, val dots: TextView, val grid: LinearLayout)
    internal val secondary = HashMap<Card, Secondary>()
    internal val weathers get() = homeCards.values.filterIsInstance<app.mg4dash.ui.WeatherCard>().associate { it.card to it.weather }

    /** A place on screen: its frame (swipes, and the outline of a web page or an app awake) and what it shows. */
    inner class SlotFrame(var slot: HomeSlots.Slot) {
        val box = app.mg4dash.ui.SwipeBox(this@MainActivity) { dir -> swipeSlot(this, dir) }
        var fill: HomeSlots.Fill = HomeSlots.Fill.Cards(emptyList())
        var cards: List<Card> = emptyList()
        var current: Card? = null
        var instead: Card? = null
        val shown: Card? get() = instead ?: current

        init {
            box.active = { slotSwipes(this) }
        }
    }

    internal fun syncAspect169() {
        if (!::columnsRow.isInitialized || !::slotLayout.isInitialized || slotLayout.rows || !slotLayout.aspect169) return
        val lines = (0 until columnsRow.childCount).map { columnsRow.getChildAt(it) as LinearLayout }
        val gap = resources.getDimensionPixelSize(R.dimen.gap)
        applyAspect169(lines, gap)
    }

    private fun applyAspect169(lines: List<LinearLayout>, gap: Int) {
        if (columnsRow.width <= 0 || columnsRow.height <= 0) return
        val mainIdx = slotLayout.lines.indexOfFirst { line -> line.slots.any { it.size == HomeSlots.Size.WIDE169 } }
        val sideIdx = slotLayout.lines.indexOfFirst { line -> line.slots.none { it.size == HomeSlots.Size.WIDE169 } }
        if (mainIdx < 0 || sideIdx < 0) return
        val mainCol = lines[mainIdx]
        val mainLp = mainCol.layoutParams as LinearLayout.LayoutParams
        val sideLp = lines[sideIdx].layoutParams as LinearLayout.LayoutParams
        val mainBox = mainCol.getChildAt(0)
        val mainBoxLp = mainBox?.layoutParams as? LinearLayout.LayoutParams
        if (lines[sideIdx].visibility == View.GONE || mainCol.visibility == View.GONE) {
            val activeIdx = if (lines[sideIdx].visibility == View.GONE) mainIdx else sideIdx
            val activeLp = if (activeIdx == mainIdx) mainLp else sideLp
            var changed = false
            if (activeLp.width != 0 || activeLp.weight != 1f) {
                activeLp.width = 0; activeLp.weight = 1f
                lines[activeIdx].layoutParams = activeLp
                changed = true
            }
            if (activeIdx == mainIdx && mainBoxLp != null) {
                if (mainBoxLp.height != 0 || mainBoxLp.weight != 100f) {
                    mainBoxLp.height = 0; mainBoxLp.weight = 100f
                    mainBox.layoutParams = mainBoxLp
                    changed = true
                }
                if ((mainCol.gravity and Gravity.VERTICAL_GRAVITY_MASK) != Gravity.TOP) {
                    mainCol.gravity = Gravity.TOP or Gravity.START
                    changed = true
                }
            }
            if (changed) columnsRow.post { columnsRow.requestLayout() }
            return
        }
        val availW = columnsRow.width - columnsRow.paddingLeft - columnsRow.paddingRight
        val availH = columnsRow.height - columnsRow.paddingTop - columnsRow.paddingBottom
        val innerW = (availW - gap).coerceAtLeast(1)
        val minSideW = minOf(dp(320), innerW / 3)
        val maxMainW = (innerW - minSideW).coerceAtLeast(1)
        val idealW = Math.round(availH * 16f / 9f)
        val targetMainW: Int
        val targetBoxH: Int
        val targetBoxWeight: Float
        val targetGravity: Int
        if (idealW <= maxMainW) {
            targetMainW = idealW
            targetBoxH = 0
            targetBoxWeight = 100f
            targetGravity = Gravity.TOP
        } else {
            targetMainW = maxMainW
            targetBoxH = Math.round(targetMainW * 9f / 16f).coerceIn(1, availH)
            targetBoxWeight = 0f
            targetGravity = Gravity.CENTER_VERTICAL
        }
        var changed = false
        if (mainLp.width != targetMainW || mainLp.weight != 0f || sideLp.width != 0 || sideLp.weight != 1f) {
            mainLp.width = targetMainW; mainLp.weight = 0f
            sideLp.width = 0; sideLp.weight = 1f
            mainCol.layoutParams = mainLp
            lines[sideIdx].layoutParams = sideLp
            changed = true
        }
        if (mainBoxLp != null && (mainBoxLp.height != targetBoxH || mainBoxLp.weight != targetBoxWeight)) {
            mainBoxLp.height = targetBoxH; mainBoxLp.weight = targetBoxWeight
            mainBox.layoutParams = mainBoxLp
            changed = true
        }
        if ((mainCol.gravity and Gravity.VERTICAL_GRAVITY_MASK) != targetGravity) {
            mainCol.gravity = targetGravity or Gravity.START
            changed = true
        }
        if (changed) columnsRow.post { columnsRow.requestLayout() }
    }

    private fun buildSlots() {
        columnsRow = b.climateCard.parent.parent as LinearLayout
        aspect169Listener?.let { columnsRow.removeOnLayoutChangeListener(it); aspect169Listener = null }
        val lines = (0 until columnsRow.childCount).map { columnsRow.getChildAt(it) as LinearLayout }
        lines.forEach { it.removeAllViews() }
        val gap = resources.getDimensionPixelSize(R.dimen.gap)
        val rows = slotLayout.rows
        val aspect169 = !rows && slotLayout.aspect169
        columnsRow.orientation = if (rows) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        lines.forEachIndexed { li, holder ->
            val line = slotLayout.lines.getOrNull(li)
            holder.visibility = if (line == null) View.GONE else View.VISIBLE
            holder.orientation = if (rows) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            val lp = holder.layoutParams as LinearLayout.LayoutParams
            if (rows) {
                lp.width = -1; lp.height = 0; lp.weight = line?.weight ?: 0f
                lp.leftMargin = 0; lp.rightMargin = 0; lp.topMargin = if (li > 0) gap else 0
            } else if (aspect169) {
                val isMain = line?.slots?.any { it.size == HomeSlots.Size.WIDE169 } == true
                lp.width = 0; lp.height = -1; lp.weight = if (line == null) 0f else if (isMain) 2.08f else 1f; lp.topMargin = 0
                lp.leftMargin = if (li > 0) gap / 2 else 0
                lp.rightMargin = if (li < slotLayout.lines.size - 1) gap - gap / 2 else 0
            } else {
                val span = line?.span ?: 1
                lp.width = (span - 1) * gap; lp.height = -1; lp.weight = span.toFloat(); lp.topMargin = 0
                lp.leftMargin = if (li > 0) gap / 2 else 0
                lp.rightMargin = if (li < slotLayout.lines.size - 1) gap - gap / 2 else 0
            }
            holder.layoutParams = lp
            line?.slots?.forEachIndexed { i, slot ->
                val f = SlotFrame(slot)
                frames[slot.id] = f
                holder.addView(f.box, if (rows) LinearLayout.LayoutParams((slot.size.span - 1) * gap, -1, slot.size.span.toFloat()).apply { if (i > 0) leftMargin = gap }
                    else LinearLayout.LayoutParams(-1, 0, slot.weight).apply { if (i > 0) topMargin = gap })
            }
        }
        if (aspect169) {
            val listener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncAspect169() }
            aspect169Listener = listener
            columnsRow.addOnLayoutChangeListener(listener)
            applyAspect169(lines, gap)
        }
    }

    /**
     * Flips between [HomeSlots.Layout.WIDE169_LEFT] and [HomeSlots.Layout.WIDE169_RIGHT] in place (#273):
     * moves the column without an embedded app around the 16:9 column so an embedded app (e.g. LibreTube) is never
     * detached or restarted, then both columns slide smoothly into their new positions.
     */
    internal fun flipWide169() {
        if (simpleMode || !::columnsRow.isInitialized || !::slotLayout.isInitialized || !slotLayout.aspect169 || floatHost.isFullscreen) return
        val cur = slotLayout
        val next = HomeSlots.flipWide169(prefs, unavailable()) ?: return
        if (next == cur) return
        val curMainIdx = cur.lines.indexOfFirst { line -> line.slots.any { it.size == HomeSlots.Size.WIDE169 } }
        val curSideIdx = cur.lines.indexOfFirst { line -> line.slots.none { it.size == HomeSlots.Size.WIDE169 } }
        val targetMainIdx = next.lines.indexOfFirst { line -> line.slots.any { it.size == HomeSlots.Size.WIDE169 } }
        val targetSideIdx = next.lines.indexOfFirst { line -> line.slots.none { it.size == HomeSlots.Size.WIDE169 } }
        if (curMainIdx < 0 || curSideIdx < 0 || targetMainIdx < 0 || targetSideIdx < 0) return
        val mainCol = columnsRow.getChildAt(curMainIdx) as? LinearLayout ?: return
        val sideCol = columnsRow.getChildAt(curSideIdx) as? LinearLayout ?: return
        val oldMainLeft = mainCol.left + mainCol.translationX
        val oldSideLeft = sideCol.left + sideCol.translationX

        slotLayout = next
        buildSpec = HomeBuildSpec.capture(this, simpleMode = false, slotLayout = slotLayout, cardPower = cardPower)
        val mirrored = LinkedHashMap<String, SlotFrame>()
        frames.forEach { (oldId, frame) ->
            val newId = HomeSlots.mirrorWide169Slot(oldId)
            val newSlot = next.slot(newId)
            if (newSlot != null) {
                frame.slot = newSlot
                mirrored[newId] = frame
            } else {
                mirrored[oldId] = frame
            }
        }
        frames.clear()
        frames.putAll(mirrored)

        fun containsView(parent: android.view.ViewGroup, child: View?): Boolean {
            var p = child?.parent
            while (p is View) {
                if (p === parent) return true
                p = p.parent
            }
            return false
        }
        val embeddedMap = mapAppController.view?.takeIf { floatMap == null }
        val embeddedWeb = panels[Card.WEB]?.takeIf { floatWeb == null && webCard != null }
        val mainHasEmbedded = containsView(mainCol, embeddedMap) || containsView(mainCol, embeddedWeb)
        val sideHasEmbedded = containsView(sideCol, embeddedMap) || containsView(sideCol, embeddedWeb)
        // Prefer moving sideCol so the 16:9 column (and any embedded ActivityView) never detaches; if only sideCol holds one, move mainCol.
        val detachedCol = if (sideHasEmbedded && !mainHasEmbedded) {
            columnsRow.removeView(mainCol)
            columnsRow.addView(mainCol, targetMainIdx)
            mainCol
        } else {
            columnsRow.removeView(sideCol)
            columnsRow.addView(sideCol, targetSideIdx)
            sideCol
        }
        val rebuildMap = embeddedMap != null && containsView(detachedCol, embeddedMap)
        val rebuildWeb = embeddedWeb != null && containsView(detachedCol, embeddedWeb)

        val gap = resources.getDimensionPixelSize(R.dimen.gap)
        for (i in 0..1) {
            val lp = columnsRow.getChildAt(i).layoutParams as LinearLayout.LayoutParams
            lp.leftMargin = if (i > 0) gap / 2 else 0
            lp.rightMargin = if (i == 0) gap - gap / 2 else 0
            columnsRow.getChildAt(i).layoutParams = lp
        }
        connectionsHost.applyFog()
        connectionsHost.placeMapInfo()
        connectionsHost.placeConnections()
        syncAspect169()
        columnsRow.requestLayout()

        fun finishMove() {
            if (isFinishing || isDestroyed) return
            if (rebuildMap) mapAppController.rebuildMapApp()
            else if (!floatHost.mapDetached && floatMap == null && isShown(Card.MAP)) {
                mapAppController.view?.let { app.mg4dash.ui.EmbeddedApp.moved(it) }
            }
            if (rebuildWeb) { webCard?.reset(); webCard?.show() }
            else if (!floatHost.webDetached && floatWeb == null && isShown(Card.WEB)) {
                webCard?.moved()
            }
            floatMap?.sync()
            floatWeb?.sync()
        }

        wide169PreDraw?.let { (obs, l) ->
            val target = if (obs.isAlive) obs else columnsRow.viewTreeObserver
            if (target.isAlive) target.removeOnPreDrawListener(l)
        }
        wide169PreDraw = null

        if (columnsRow.width > 0) {
            val vto = columnsRow.viewTreeObserver
            val preDraw = object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    val target = if (vto.isAlive) vto else columnsRow.viewTreeObserver
                    if (target.isAlive) target.removeOnPreDrawListener(this)
                    wide169PreDraw = null
                    val dxMain = oldMainLeft - mainCol.left
                    val dxSide = oldSideLeft - sideCol.left
                    if (dxMain != 0f || dxSide != 0f) {
                        mainCol.animate().cancel(); sideCol.animate().cancel()
                        mainCol.translationX = dxMain
                        sideCol.translationX = dxSide
                        val interp = android.view.animation.DecelerateInterpolator()
                        sideCol.animate().translationX(0f).setDuration(260L).setInterpolator(interp).start()
                        mainCol.animate().translationX(0f).setDuration(260L).setInterpolator(interp)
                            .withEndAction { finishMove() }.start()
                    } else {
                        finishMove()
                    }
                    return true
                }
            }
            wide169PreDraw = vto to preDraw
            vto.addOnPreDrawListener(preDraw)
        } else {
            finishMove()
        }
        Log.i("Slots", "16:9 flipped in place: ${cur.key} → ${next.key}")
    }

    private fun buildPanels() {
        climatePanel = b.climateCard
        mediaPanel = app.mg4dash.ui.SwipeBox(this, vertical = true, horizontal = false) { MediaHub.cycleSource(it) }.apply {
            onHorizontal = { if (it > 0) MediaHub.next() else MediaHub.previous() }
            addView(b.mediaCard, android.widget.FrameLayout.LayoutParams(-1, -1))
        }
        fun frame(content: View) = (layoutInflater.inflate(R.layout.card_frame, null, false) as android.widget.FrameLayout).apply {
            addView(content, android.widget.FrameLayout.LayoutParams(-1, -1))
            tag = app.mg4dash.ui.FadeOutline.FRONT
        }
        b.mapCard.tag = app.mg4dash.ui.FadeOutline.FRONT
        b.mapHolder.radiusDp = app.mg4dash.ui.FadeOutline.radiusDp(this)
        shortcutsHolder = LinearLayout(this, null, 0, R.style.Panel).apply { orientation = LinearLayout.VERTICAL; background = null; elevation = 0f }
        val web = app.mg4dash.ui.WebCard(this).also { webCard = it }
        web.keyboardSpan = { webKeyboardSpan(it) }
        web.visibility = View.GONE
        val secondaries = mapOf(Card.TRIP to R.string.sw_energy, Card.POWER to R.string.sw_power, Card.PHONE to R.string.sw_phone).mapValues { (card, title) ->
            val v = layoutInflater.inflate(R.layout.card_secondary, null, false)
            if (card != Card.TRIP) v.id = View.NO_ID
            val s = Secondary(v.findViewById(R.id.secondaryTitle), v.findViewById(R.id.secondaryDots), v.findViewById(R.id.secondaryGrid))
            s.title.text = getString(title)
            secondary[card] = s
            v.setOnClickListener { frameOf(card)?.let { swipeSlot(it, 1) } }
            v
        }
        homeCards.clear()
        fun host(card: Card, view: View, framed: Boolean, shown: (Boolean) -> Unit = {}, options: ((app.mg4dash.ui.OptionsPopup) -> app.mg4dash.ui.OptionsPopup)? = null, closed: () -> Unit = {}) =
            app.mg4dash.cards.HostCard(card, view, framed, shown, options, closed)
        Card.entries.forEach { card ->
            val h = app.mg4dash.cards.HomeCards.create(card, this) ?: when (card) {
                Card.CLIMATE -> host(card, climatePanel, false, { climateShown.value = it; if (it) renderClimate(CarBridge.state.value) }, ::climateOptions, ::climateOptionsClosed)
                Card.MAP -> host(card, b.mapCard, false, { on ->
                    if (!on) setMapFullscreen(false)
                    mapAppController.applyMapApp(on)
                    navBanner?.show(app.mg4dash.ui.NavBanner.shown(app.mg4dash.map.NavRepo.nav.value, on, prefs.mapGuidance))
                    if (on) renderLocation(LocationRepo.location.value, CarBridge.state.value)
                })
                Card.SHORTCUTS -> host(card, shortcutsHolder, true, { if (it) renderShortcuts() }, ::shortcutsOptions)
                Card.WEB -> host(card, web, true, { on -> web.visibility = if (on) View.VISIBLE else View.GONE; if (on) web.show() else web.pause() })
                Card.ENERGY -> host(card, b.energyCard, false, {}, ::energyOptions, ::energyOptionsClosed)
                Card.TRIP -> host(card, secondaries.getValue(card), false, { if (it) renderTripEnergy() })
                Card.POWER -> host(card, secondaries.getValue(card), false, { on ->
                    if (on) { if (!powerBuilt) buildPower(); ensurePowerFx(); lifecycleScope.launch { powerSampler.updatePower() } } else if (!cardPower) dropPowerFx()
                }, ::powerOptions, ::powerOptionsClosed)
                Card.PHONE -> host(card, secondaries.getValue(card), false, { if (it) renderPhoneFavs() })
                Card.EMPTY -> host(card, View(this).apply { background = null; elevation = 0f }, false)
                else -> error("card ${card.id} has no builder: add it to HomeCards")
            }
            homeCards[card] = h
            if (h.options(app.mg4dash.ui.OptionsPopup(this, getString(card.label), card.icon)) != null) h.view.setOnLongClickListener {
                h.options(app.mg4dash.ui.OptionsPopup(this, getString(card.label), card.icon))?.show { h.optionsClosed() }; true
            }
            if (card != Card.EMPTY) {
                panels[card] = if (h.framed) frame(h.view) else h.view
                if (card in app.mg4dash.ui.FadeOutline.OPAQUE) panels[card]?.let { app.mg4dash.ui.FadeOutline.opaque(it) }
            }
        }
        floatHost.webPanel = panels[Card.WEB]
    }

    private fun layoutLook() {
        b.climHeader.visibility = if (mapLayout || Dock.vertical(this)) View.GONE else View.INVISIBLE
        (b.energyCard.getChildAt(0) as LinearLayout).getChildAt(0).visibility = View.INVISIBLE
        secondary.values.forEach { it.title.visibility = View.INVISIBLE }
        (0 until b.mapCard.childCount).map { b.mapCard.getChildAt(it) }
            .filter { it is TextView && it.text?.toString() == getString(R.string.title_position) }
            .forEach { b.mapCard.removeView(it) }
        if (mapLayout && prefs.panelOutline == 0) listOf(b.climateCard, b.mediaCard).forEach { it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, dp(2)) }
    }

    internal fun frameOf(card: Card): SlotFrame? = frames.values.firstOrNull { card in it.cards }

    private fun webKeyboardSpan(card: View): IntArray? {
        val cols = (0 until columnsRow.childCount).map { columnsRow.getChildAt(it) }
        if (cols.size != 3 || cols.any { it.visibility != View.VISIBLE || it.width == 0 }) return null
        val right = Dock.rightSide(this)
        val driver = if (right) app.mg4dash.ui.CarKeyboard.spanOf(cols[1], cols[2]) else app.mg4dash.ui.CarKeyboard.spanOf(cols[0], cols[1])
        val other = if (right) app.mg4dash.ui.CarKeyboard.spanOf(cols[0], cols[1]) else app.mg4dash.ui.CarKeyboard.spanOf(cols[1], cols[2])
        val at = IntArray(2).also { card.getLocationOnScreen(it) }
        val real = android.util.DisplayMetrics().also { windowManager.defaultDisplay.getRealMetrics(it) }
        val top = real.heightPixels - dp(app.mg4dash.ui.CarKeyboard.HEIGHT_DP + 10)
        fun covers(s: IntArray?) = s != null && at[0] < s[1] && at[0] + card.width > s[0]
        return if (at[1] + card.height <= top || !covers(driver) || covers(other)) driver else other
    }

    private fun openTour(fresh: Boolean) {
        val tour = app.mg4dash.ui.Tutorial
        if (fresh && intent?.getBooleanExtra(tour.EXTRA_SHOW, false) == true) { window.decorView.post { tour.show(this) }; return }
        if (fresh || tour.reopen || app.mg4dash.ui.HomeChooser.pending(this)) tour.showIfPending(this)
    }

    override fun tutorialView(id: Int): View? {
        if (simpleMode) return null
        fun place(f: SlotFrame?) = f?.box
        return when (id) {
            R.id.climateCard -> place(frameOf(Card.CLIMATE))
            R.id.mediaCard -> place(frames.values.firstOrNull { it.fill == HomeSlots.Fill.Media })
            R.id.energyCard -> place(frameOf(Card.ENERGY))
            R.id.mapCard -> place(frameOf(Card.MAP))
            R.id.secondaryCard -> place(listOf(Card.TRIP, Card.POWER, Card.PHONE).firstNotNullOfOrNull { c -> frameOf(c)?.takeIf { it.cards.size > 1 } }
                ?: frames.values.firstOrNull { it.cards.size > 1 && Card.MAP !in it.cards } ?: frames.values.firstOrNull { it.cards.size > 1 })
            else -> null
        }
    }

    internal fun isShown(card: Card) = frames.values.any { it.shown == card }

    /** Power shown in the energy card (#29): no Power card. */
    internal fun unavailable(): Set<Card> = (if (cardPower) setOf(Card.POWER) else emptySet()) + HomeSlots.switchedOff(prefs)

    /** What each place shows: at start, and at once after each change in the edit mode. */
    fun applySlots() {
        setMapFullscreen(false)
        val out = unavailable()
        val config = HomeSlots.load(prefs, slotLayout, out)
        HomeSlots.save(prefs, config)
        connectionsHost.clearBeforeApplySlots()
        floatHost.hostWeb()
        floatHost.hostMap()
        frames.values.forEach { f ->
            f.fill = config.fill(f.slot.id)
            f.cards = config.cards(f.slot.id).filter { it !in out && !(it == Card.WEB && floatHost.webDetached) && !(it == Card.MAP && floatHost.mapDetached) }
            f.instead = null
        }
        val want = HashMap<View, SlotFrame>()
        frames.values.forEach { f ->
            when (f.fill) {
                HomeSlots.Fill.Media -> want[mediaPanel] = f
                is HomeSlots.Fill.Cards -> f.cards.forEach { c -> panels[c]?.let { want[it] = f } }
            }
        }
        if (floatMap == null && b.mapCard.parent !== want[b.mapCard]?.box) mapAppController.dropMapApp()
        panels[Card.WEB]?.let { if (floatWeb == null && it.parent !== want[it]?.box) webCard?.reset() }
        (panels.values + mediaPanel).forEach { v ->
            val target = want[v]?.box
            if (v.parent !== target) {
                (v.parent as? android.view.ViewGroup)?.removeView(v)
                target?.addView(v, 0, android.widget.FrameLayout.LayoutParams(-1, -1))
            }
        }
        frames.values.forEach { f -> f.current = HomeSlots.current(prefs, slotLayout, f.slot.id, f.cards) }
        homeCards.forEach { (c, h) -> frameOf(c)?.slot?.size?.let { h.place(app.mg4dash.cards.CardPlace(it)) } }
        applyMapButtons()
        connectionsHost.placeMapInfo()
        connectionsHost.applyFog()
        applyBigForms()
        frames.values.forEach { showFrame(it) }
        touchCoordinator.syncMapPan()
        Card.entries.filter { frameOf(it) == null && !(it == Card.WEB && floatHost.webDetached) && !(it == Card.MAP && floatHost.mapDetached) }.forEach { cardShown(it, false) }
    }

    internal fun showFrame(f: SlotFrame) {
        f.instead = insteadOf(f)
        val shown = f.shown
        f.cards.forEach { c -> panels[c]?.visibility = if (c == shown) View.VISIBLE else View.INVISIBLE }
        if (f.fill == HomeSlots.Fill.Media) mediaPanel.visibility = View.VISIBLE
        f.cards.forEach { cardShown(it, it == shown) }
        floatMap?.sync(); floatWeb?.sync()
        val dots = !mapLayout && f.cards.size > 1 && f.cards.all { it == Card.TRIP || it == Card.POWER || it == Card.PHONE }
        f.cards.forEach { c -> secondary[c]?.dots?.text = if (dots) f.cards.joinToString(" ") { if (it == shown) "●" else "○" } else "" }
        touchCoordinator.updateToggle(f)
        connectionsHost.placeConnections()
    }

    private fun insteadOf(f: SlotFrame): Card? = when {
        fxBoost && boostFrame === f -> Card.POWER
        else -> offlineInstead(f, f.current)
    }

    private fun offlineInstead(f: SlotFrame, card: Card?): Card? = when {
        card != Card.MAP && card != Card.WEB -> null
        Card.CONSUMPTION !in f.cards || !prefs.mapOfflineSwitch || !offline() -> null
        card == Card.MAP && mapCard.hasCachedTiles(LocationRepo.location.value) -> null
        else -> Card.CONSUMPTION
    }

    internal fun cardShown(card: Card, on: Boolean) {
        val h = homeCards[card] ?: return
        h.shown(on && (!h.pausesWithHome || lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)))
    }

    fun swipeSlot(f: SlotFrame, dir: Int) {
        if (f.cards.size < 2) return
        cancelBoost(f)
        val next = HomeSlots.next(f.cards, f.shown, dir) { offlineInstead(f, it) != null } ?: return
        f.current = next
        HomeSlots.setCurrent(prefs, slotLayout, f.slot.id, next)
        showFrame(f)
    }

    private fun slotSwipes(f: SlotFrame) = f.cards.size >= 2 && !floatHost.isFullscreen && f.shown != Card.WEB && f.shown != Card.MAP

    /** Card whose page or app is awake (one at a time; reflected by tests). */
    internal var awake: SlotFrame? = null

    private fun refreshCards() {
        frames.values.forEach { f -> if (insteadOf(f) != f.instead) showFrame(f) }
        if (isShown(Card.TRIP)) renderTripEnergy()
    }

    private var lastPlugged: Boolean? = null
    internal var navBanner: app.mg4dash.ui.NavBanner? = null

    /** "Power" energy card (#29): the Power card is no longer among the cards. */
    internal val cardPower: Boolean get() = prefs.energyCardPower && !simpleMode

    private fun stackAuto(s: VehicleState) {
        val plugged = VehicleState.isPlugged(s.chargeStatus)
        if (prefs.stackAuto && plugged && lastPlugged == false) frameOf(Card.ENERGY)?.takeIf { it.cards.size > 1 }?.let { f ->
            f.current = Card.ENERGY
            HomeSlots.setCurrent(prefs, slotLayout, f.slot.id, Card.ENERGY)
            showFrame(f)
        }
        lastPlugged = plugged
    }

    internal var climateLines: List<Pair<View, android.view.ViewGroup.LayoutParams>>? = null
    internal var climateBand: List<LinearLayout>? = null
    internal var climatePlus: TextView? = null
    internal var mediaBase: FloatArray? = null

    private fun applyBigForms() {
        if (!slotLayout.big) return
        climateForm(frameOf(Card.CLIMATE)?.slot?.size)
        val media = frames.values.firstOrNull { it.fill == HomeSlots.Fill.Media }?.slot?.size
        b.mediaAlbum.visibility = if (media == HomeSlots.Size.QUARTER) View.GONE else View.VISIBLE
        b.mediaTitle.maxLines = if (media == HomeSlots.Size.QUARTER) 1 else 2
        mediaQuarter(media == HomeSlots.Size.QUARTER)
        energyPresenter.energyForm(frameOf(Card.ENERGY)?.slot?.size == HomeSlots.Size.QUARTER)
    }

    internal var connections: View? = null
    internal var climateFx: app.mg4dash.ui.ClimateFx.Effect? = null
    internal var homeAirTone: app.mg4dash.climate.AirTone? = null

    fun mapOptions() {
        val zoom = prefs.mapZoom; val theme = prefs.mapTheme
        app.mg4dash.ui.OptionsPopup(this, getString(R.string.st_style_map), R.drawable.ic_map)
            .stepper(getString(R.string.st_map_zoom), null, app.mg4dash.ui.Stepper(this, prefs.MAP_ZOOMS.first, prefs.MAP_ZOOMS.last,
                label = { "$it" }, typedTitle = getString(R.string.st_map_zoom), valueMinDp = 72,
                get = { prefs.mapZoom }, set = { prefs.mapZoom = it }))
            .choice(getString(R.string.st_map_theme), null, listOf(R.string.st_mode_auto, R.string.st_mode_light, R.string.st_mode_dark).map { getString(it) }, { prefs.mapTheme }) { prefs.mapTheme = it }
            .toggle(getString(R.string.st_map_offline_switch).trimEnd(' ', ':', '\u00A0', '\u202F'), getString(R.string.st_map_offline_switch_desc), { prefs.mapOfflineSwitch }) { prefs.mapOfflineSwitch = it }
            .toggle(getString(R.string.st_map_radar), getString(R.string.st_map_radar_desc), { prefs.mapRadar }) { prefs.switchRadar(it); mapCard.applyRadar() }
            .toggle(getString(R.string.st_map_guidance), getString(R.string.st_map_guidance_desc), { prefs.mapGuidance }) {
                prefs.mapGuidance = it
                navBanner?.show(app.mg4dash.ui.NavBanner.shown(app.mg4dash.map.NavRepo.nav.value, isShown(Card.MAP), it))
            }
            .show { if (prefs.mapZoom != zoom || prefs.mapTheme != theme) app.mg4dash.ui.Themes.recreateSmooth(this) else refreshCards() }
    }

    private fun energyOptions(popup: app.mg4dash.ui.OptionsPopup) =
        app.mg4dash.cards.CardWindows.energy(this, popup, power = cardPower) { energyPresenter.renderCharge() }

    private fun energyOptionsClosed() {
        val spec = buildSpec ?: return
        if (prefs.energyCardPower != spec.cardPower || prefs.powerVa != spec.powerVa || prefs.xpower != spec.xpower) app.mg4dash.ui.Themes.recreateSmooth(this)
    }

    private val onProfileSwitch: (app.mg4dash.system.Profiles.Profile) -> Unit = {
        runOnUiThread {
            val sig = buildSpec?.themeSig ?: 0
            if (!BuildConfig.MOCK && !isFinishing && !isDestroyed && hasWindowFocus() && app.mg4dash.ui.Themes.signature(this) != sig && !app.mg4dash.ui.Themes.popupOpen(this)) {
                app.mg4dash.ui.Themes.publish(this); recreate()
            } else if (!isFinishing && !isDestroyed && app.mg4dash.ui.Themes.signature(this) == sig) {
                if (currentPage == Dock.Page.HOME) {
                    if (isShown(Card.SHORTCUTS)) renderShortcuts()
                    homeCards.forEach { (c, h) -> if (isShown(c)) h.shown(true) }
                }
            }
        }
    }

    override fun onResume() {
        if (!BuildConfig.MOCK) app.mg4dash.ui.CallBanner.attach(this)
        if (closedForMaintenance) { super.onResume(); return }
        super.onResume()
        app.mg4dash.system.StartPage.homeShown(this)
        app.mg4dash.system.Profiles.onSwitch(onProfileSwitch)
        CarBridge.setForeground(true)
        app.mg4dash.radar.RadarWarner.sync(this)
        if (!BuildConfig.MOCK) app.mg4dash.system.SaicPhone.onHome(this)
        app.mg4dash.ui.EmbeddedApp.refreshImmersive(this)
        app.mg4dash.system.Rescue.notice?.let { app.mg4dash.system.Rescue.notice = null; app.mg4dash.ui.Toasts.show(this, it, long = true) }
        app.mg4dash.system.HomeConfirm.show(this)
        buildSpec?.let { spec ->
            val now = HomeBuildSpec.capture(this, slotLayout = if (simpleMode) null else HomeSlots.layoutOf(prefs), cardPower = cardPower)
            if (spec.needsRecreate(now)) { app.mg4dash.ui.Themes.recreateSmooth(this); return }
        }
        mapAppController.onResumeCheck()
        app.mg4dash.ui.UpdatePrompt.maybeShow(this)
        app.mg4dash.ui.DataAlert.attach(this)
        val wasPage = currentPage
        activeInlinePage = currentPage
        pageDeck?.onHostResume()
        activeInlinePage = currentPage
        if (wasPage == Dock.Page.HOME && currentPage == Dock.Page.HOME) {
            if (simpleMode) simple?.onResume()
            else {
                mapCard.onResume()
                if (isShown(Card.WEB) || floatHost.webDetached) webCard?.show()
                if (isShown(Card.SHORTCUTS)) renderShortcuts()
                restoreHomeOverlays()
            }
        }
        Fullscreen.apply(this)
    }

    private fun homePicture(root: View) {
        app.mg4dash.system.Backgrounds.homeDrawable(this, app.mg4dash.ui.Themes.isLight(this))?.let { root.background = it }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        if (closedForMaintenance) { super.onConfigurationChanged(newConfig); return }
        super.onConfigurationChanged(newConfig)
        if (app.mg4dash.ui.Themes.signature(this) != (buildSpec?.themeSig ?: 0)) { app.mg4dash.ui.Themes.publish(this); app.mg4dash.ui.Themes.recreateSmooth(this) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (closedForMaintenance) { super.onWindowFocusChanged(hasFocus); return }
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            CarBridge.onAppFocusChanged(this, true)
            Fullscreen.focusBack(this)
            Fullscreen.homeFocused(this)
        } else {
            CarBridge.onAppFocusChanged(this, false)
            if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) CarBridge.onAppFocusLost(this)
        }
    }

    override fun onPause() {
        app.mg4dash.ui.CallBanner.pause(this)
        if (closedForMaintenance) { super.onPause(); return }
        super.onPause()
        activeInlinePage = null
        pageDeck?.onHostPause()
        app.mg4dash.system.Profiles.offSwitch(onProfileSwitch)
        touchCoordinator.setAwake(null)
        touchCoordinator.resetGestures()
        app.mg4dash.ui.DataAlert.detach(this)
        CarBridge.setForeground(false)
        if (!simpleMode) mapCard.onPause()
        webCard?.pauseHome()
        handler.removeCallbacksAndMessages(null)
    }

    override fun onStop() {
        if (closedForMaintenance) { super.onStop(); return }
        pageDeck?.onHostStop()
        floatWeb?.rest()
        webCard?.closeKeyboard()
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == app.mg4dash.memo.MemoRecorder.PERMISSION_REQUEST)
            app.mg4dash.memo.MemoRecorder.permissionResult(this, grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }

    override fun onNewIntent(intent: Intent?) {
        if (closedForMaintenance) { super.onNewIntent(intent); return }
        super.onNewIntent(intent)
        val wantsPage = intent?.getStringExtra(EXTRA_PAGE) != null || intent?.action == ACTION_OPEN_RADIO
        if (intent?.hasCategory(Intent.CATEGORY_HOME) == true || wantsPage) {
            app.mg4dash.ui.ShortcutsPanel.closeAll()
            app.mg4dash.ui.Dialogs.closeAll()
            app.mg4dash.chrono.ChronoEngine.home()
            if (intent?.getBooleanExtra(CardsEditor.EXTRA_EDIT, false) != true) CardsEditor.finish(this)
            if (!wantsPage) showPage(Dock.Page.HOME)
        }
        if (!simpleMode) setMapFullscreen(false)
        val wantsTour = intent?.getBooleanExtra(app.mg4dash.ui.Tutorial.EXTRA_SHOW, false) == true
        val wantsEdit = intent?.getBooleanExtra(CardsEditor.EXTRA_EDIT, false) == true
        if (wantsTour || wantsEdit) showPage(Dock.Page.HOME)
        openRequestedPage(intent)
        if (wantsTour) window.decorView.post { app.mg4dash.ui.Tutorial.show(this) }
        if (wantsEdit) {
            if (simpleMode && prefs.homeStyle != 1) CardsEditor.reopen = true
            else window.decorView.post { editCards() }
        }
    }

    @Deprecated("Accueil : retour sans effet")
    @android.annotation.SuppressLint("MissingSuperCall")
    override fun onBackPressed() {
        if (onBackPressedDispatcher.hasEnabledCallbacks()) { onBackPressedDispatcher.onBackPressed(); return }
        if (!closedForMaintenance && currentPage != Dock.Page.HOME) { showPage(Dock.Page.HOME); return }
    }

    private fun buildDock() {
        if (Dock.vertical(this)) (columnsRow.layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
        Dock.mount(this, b.root as LinearLayout, b.dock, Dock.Page.HOME)
        buildSpec = HomeBuildSpec.capture(this, simpleMode = simpleMode, slotLayout = if (simpleMode) null else slotLayout, cardPower = cardPower)
    }

    // ── Clim ─────────────────────────────────────────────────────────────────

    internal var heatSeatL: android.widget.FrameLayout? = null
    internal var heatSeatR: android.widget.FrameLayout? = null
    internal var heatWheel: android.widget.FrameLayout? = null

    internal fun climateSettings() {
        homeCards[Card.CLIMATE]?.let { h -> h.options(app.mg4dash.ui.OptionsPopup(this, getString(Card.CLIMATE.label), Card.CLIMATE.icon))?.show { h.optionsClosed() } }
    }

    private fun powerOptions(popup: app.mg4dash.ui.OptionsPopup) = app.mg4dash.cards.CardWindows.power(this, popup)
    private fun powerOptionsClosed() { if (prefs.xpower != (buildSpec?.xpower ?: false)) app.mg4dash.ui.Themes.recreateSmooth(this) }

    internal fun mediaOptions() = app.mg4dash.cards.CardWindows.media(this,
        changed = { if (simpleMode) simple?.renderMedia(MediaHub.now.value) else renderMedia(MediaHub.now.value) },
        lyrics = { if (simpleMode) simple?.mediaLyrics?.refresh() else mediaLyrics?.refresh() })

    private fun shortcutsOptions(popup: app.mg4dash.ui.OptionsPopup): app.mg4dash.ui.OptionsPopup =
        popup.action(getString(R.string.st_ha_settings), getString(R.string.st_ha_desc), getString(R.string.opt_open)) { SettingsActivity.openHa(this) }

    private fun climateOptions(popup: app.mg4dash.ui.OptionsPopup) = app.mg4dash.cards.CardWindows.climate(this, popup) { renderClimate(CarBridge.state.value) }
    private fun climateOptionsClosed() { if (prefs.heatedSeats != (buildSpec?.heatedSeats ?: 0)) app.mg4dash.ui.Themes.recreateSmooth(this) }

    internal var insideText: String? = null
    private val climateShown = MutableStateFlow(false)
    internal fun insideOwnLine() = !slotLayout.big && (buildSpec?.vertical ?: false) && !CarBridge.heatingShown(this) && connectionsHost.connFrame?.cards?.contains(Card.CLIMATE) != true
    @Volatile internal var actualRecirc: Boolean? = null

    // ── Media / Cards / Map ──────────────────────────────────────────────────

    internal var mediaStyle: app.mg4dash.ui.MediaStyle? = null
    private var mediaLyrics: app.mg4dash.cards.MediaLyrics? = null
    internal var shownArt: android.graphics.Bitmap? = null
    private fun renderMedia(m: MediaHub.NowPlaying) = renderMediaUi(m)
    internal fun scaleUnit(t: CharSequence): CharSequence = scaleUnitText(t)

    private fun wireCards() {
        b.chargeAction.setOnClickListener { app.mg4dash.ui.ChargeButton.press() }
        b.mapCenter.setOnClickListener { mapCard.recenter(LocationRepo.location.value); tintMapCenter() }
        tintMapCenter()
        mapCard.onDoubleTap = { if (floatMap != null) { if (floatHost.mapDetached) attachMap() else detachMap() } else setMapFullscreen(!floatHost.isFullscreen) }
        applyMapButtons()
    }

    internal var shortcutsPage = 0
    private var fanSpin: android.animation.ObjectAnimator? = null
    internal fun spinFan(on: Boolean) {
        if (on == (fanSpin != null)) return
        if (on) fanSpin = android.animation.ObjectAnimator.ofFloat(b.fanIcon, View.ROTATION, 0f, 360f).apply {
            duration = 3000; repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator(); start()
        } else { fanSpin?.cancel(); fanSpin = null; b.fanIcon.rotation = 0f }
    }

    private fun applyMapButtons() {
        listOf(b.mapZoomIn, b.mapZoomOut, b.mapFullscreen).forEach { it.visibility = View.GONE }
        (b.mapCenter.layoutParams as LinearLayout.LayoutParams).let { it.topMargin = 0; b.mapCenter.layoutParams = it }
        (b.mapButtons.layoutParams as android.widget.FrameLayout.LayoutParams).let {
            it.gravity = Gravity.TOP or Gravity.RIGHT; it.topMargin = dp(14); b.mapButtons.layoutParams = it
        }
    }

    private fun tintMapCenter() = b.mapCenter.setColorFilter(color(if (mapCard.headingUp) R.color.accent_energy else R.color.accent_action))

    private fun offline(): Boolean {
        val w = WeatherRepo.weather.value
        return w == null || WeatherRepo.offline ||
            !app.mg4dash.system.StatusMonitor.hasInternet(this) && System.currentTimeMillis() - w.updatedAt > 3600_000L
    }

    /** Called by the bar: each of its buttons brings the map back to its widget size. */
    fun exitMapFullscreen() = setMapFullscreen(false)
    fun setMapFullscreen(on: Boolean, web: Boolean = false) = floatHost.setMapFullscreen(on, web)

    // ── Floating windows & reflected members ─────────────────────────────────

    internal var webCard: app.mg4dash.ui.WebCard? = null
    internal var floatWeb: app.mg4dash.ui.FloatWindow? = null
    internal var floatMap: app.mg4dash.ui.FloatWindow? = null
    @Suppress("unused") private fun getMapHole(): View = floatHost.mapHole
    internal fun showWebPage() = floatHost.showWebPage()
    fun detachWeb() = floatHost.detachWeb()
    fun attachWeb() = floatHost.attachWeb()
    fun detachMap() = floatHost.detachMap()
    fun attachMap() = floatHost.attachMap()
    fun mapMenu(onMove: (() -> Unit)?) = floatHost.mapMenu(onMove)

    /** Edit mode of the cards (#97): what each place of this layout shows. */
    fun editCards() {
        if (simpleMode) { app.mg4dash.ui.Toasts.show(this, R.string.wc_none_simple); return }
        if (CardsEditor.isOpen(this)) return
        setMapFullscreen(false)
        attachWeb()
        attachMap()
        val mapApp = CardsEditor.MapApp(
            name = { prefs.mapApp?.let { android.content.ComponentName.unflattenFromString(it) }?.let { app.mg4dash.shortcuts.Shortcuts.appLabel(this, it) } ?: getString(R.string.map_app_osm) },
            pick = { done -> app.mg4dash.shortcuts.Shortcuts.pickApp(this, getString(R.string.map_app_pick), getString(R.string.map_app_osm)) { cn ->
                prefs.mapApp = cn?.flattenToString(); done() } })
        val conn = if (!prefs.connectionIcons) null else CardsEditor.Connections(
            host = { HomeSlots.connectionsChoice(prefs, slotLayout).let { ch -> if (ch == HomeSlots.CONN_NONE) null else HomeSlots.connectionsSlot(ch, HomeSlots.load(prefs, slotLayout, unavailable())) } },
            set = { HomeSlots.setConnectionsChoice(prefs, slotLayout, it ?: HomeSlots.CONN_NONE) })
        CardsEditor.show(this, slotLayout, frames.values.map { CardsEditor.Target(it.slot, it.box) }, unavailable(), dockView(), mapApp, conn) { applySlots() }
    }

    internal fun dockView(): View? {
        if (!Dock.vertical(this)) return b.dock
        val root = b.root as android.view.ViewGroup
        fun holds(v: View): Boolean { var p: android.view.ViewParent? = columnsRow; while (p != null) { if (p === v) return true; p = p.parent }; return false }
        return (0 until root.childCount).map { root.getChildAt(it) }.firstOrNull { !holds(it) }
    }

    internal fun panelOver(): Boolean = touchCoordinator.panelOver()
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean =
        touchCoordinator.dispatchTouchEvent(ev) { super.dispatchTouchEvent(it) }

    // ── Power & consumption card state ───────────────────────────────────────

    internal var powerBuilt = false
    internal var powerValue: TextView? = null
    internal var powerLabel: TextView? = null
    internal var powerAvg: TextView? = null
    internal var powerBar: app.mg4dash.ui.PowerBar? = null
    internal var powerFx: app.mg4dash.ui.PowerFx? = null
    internal var fxBoost = false
    internal var boostFrame: SlotFrame? = null
    internal var fxHost: View? = null
    internal var tripShown: String? = null
    internal var powerExtra: TextView? = null

    internal enum class ConsSource(val icon: Int, val label: Int) {
        CHARGE(R.drawable.ic_cons_charge, R.string.en_since_charge),
        TRIP(R.drawable.ic_cons_trip, R.string.en_trip),
        LAST_KM(R.drawable.ic_cons_live, R.string.cs_last_km),
        CAR(R.drawable.ic_cons_car, R.string.cs_car)
    }

    internal val consSource get() = ConsSource.entries.getOrElse(prefs.consSource) { ConsSource.TRIP }
    @Volatile internal var carCons: Float? = if (BuildConfig.MOCK) 15.6f else null
    internal val consShown = HashMap<ConsSource, Pair<Long, Float?>>()
    internal val consSince = HashMap<ConsSource, Long>()
    internal var sohAt = 0L
    internal var sohPercent: Float? = null
    internal val consIcons = HashMap<Int, android.graphics.drawable.Drawable>()
    internal var consPill: TextView? = null

    // ── Watching the data sources ────────────────────────────────────────────

    private fun followLook(): Boolean {
        val spec = buildSpec ?: return false
        if (isFinishing || app.mg4dash.ui.Themes.signature(this) == spec.themeSig || app.mg4dash.ui.Themes.changing || app.mg4dash.ui.Themes.popupOpen(this)) return false
        if (panelOver() || app.mg4dash.ui.ShortcutsPanel.covers(this)) return false
        app.mg4dash.ui.Themes.publish(this)
        if (app.mg4dash.system.Profiles.generation(this) != spec.generation) recreate() else app.mg4dash.ui.Themes.recreateSmooth(this)
        return true
    }

    private fun followTheme() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val t0 = android.os.SystemClock.elapsedRealtime()
                do delay(100) while (!app.mg4dash.car.CarProps.ready && android.os.SystemClock.elapsedRealtime() - t0 < 15_000)
                while (!isFinishing && !followLook()) delay(5_000)
            }
        }
    }

    private fun observe() {
        val owner: androidx.lifecycle.LifecycleOwner = pageDeck?.homeLifecycle ?: this
        owner.lifecycleScope.launch {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    var shown: VehicleState? = null
                    CarBridge.state.collect { s ->
                        val quiet = s.copy(speedKmh = null, odometerKm = null)
                        if (quiet != shown) { shown = quiet; renderClimate(s); energyPresenter.renderEnergy(s, ConsumptionEstimator.average.value); stackAuto(s) }
                    }
                }
                launch {
                    climateShown.collectLatest { on ->
                        if (on) app.mg4dash.climate.CabinTemp.follow(this@MainActivity) { insideText = it; renderClimate(CarBridge.state.value) }
                    }
                }
                launch { ConsumptionEstimator.average.collect { energyPresenter.renderEnergy(CarBridge.state.value, it) } }
                launch { app.mg4dash.energy.ChargeLog.live.collect { energyPresenter.renderCharge() } }
                launch {
                    try { homeCards.forEach { (c, h) -> if (h.pausesWithHome && isShown(c)) h.shown(true) }; kotlinx.coroutines.awaitCancellation() }
                    finally { homeCards.values.forEach { if (it.pausesWithHome) it.shown(false) } }
                }
                launch { CarBridge.driveRefused.collect { app.mg4dash.ui.Toasts.show(this@MainActivity, R.string.dv_not_confirmed) } }
                launch { MediaHub.now.collect { renderMedia(it) } }
                launch { mediaLyrics?.follow() }
                launch { LocationRepo.location.collect { renderLocation(it, CarBridge.state.value) } }
                launch { app.mg4dash.map.NavRepo.nav.collect { n -> navBanner?.show(app.mg4dash.ui.NavBanner.shown(n, isShown(Card.MAP), prefs.mapGuidance)) } }
                if (!simpleMode) launch { while (true) { powerSampler.updatePower(); delay(1_000) } }
                launch {
                    while (true) {
                        if (isFinishing) return@launch
                        refreshCards()
                        val recircNow = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            app.mg4dash.car.CarProps.readAny(354419976).let { v -> when (v) { "true", "1" -> true; "false", "0" -> false; else -> null } }
                        }
                        if (recircNow != actualRecirc) { actualRecirc = recircNow; renderClimate(CarBridge.state.value) }
                        delay(5_000)
                    }
                }
            }
        }
    }

    private fun warmUpStockLauncherIfNeeded() {
        if (BuildConfig.MOCK) return
        if (!HomeSwitcher.isStockEnabled(this)) return
        val bootCount = try { Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT) } catch (_: Exception) { -1 }
        val sp = prefs.raw
        if (bootCount >= 0 && sp.getInt("warmup_boot", -2) == bootCount) return
        sp.edit().putInt("warmup_boot", bootCount).apply()
        Log.i("Boot", "briefly opening the SAIC launcher (boot #$bootCount)")
        try {
            startActivity(Intent(Intent.ACTION_MAIN).setComponent(HomeSwitcher.STOCK).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Handler(Looper.getMainLooper()).postDelayed({
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }, 1500)
        } catch (e: Exception) {
            Log.w("Boot", "SAIC launcher not opened: ${e.message}")
        }
    }

    internal fun color(res: Int) = app.mg4dash.ui.Themes.color(this, res)
    internal fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    internal companion object {
        const val EXTRA_PAGE = "mg4dash.page"
        @Volatile var activeInlinePage: Dock.Page? = null
        private var aliveMainRef: java.lang.ref.WeakReference<MainActivity>? = null

        internal fun canRouteInline(page: Dock.Page): Boolean {
            val m = aliveMainRef?.get() ?: return false
            if (m.isFinishing || m.isDestroyed) return false
            return m.pageDeck != null && app.mg4dash.ui.PageDeck.canHostInline(m, page)
        }

        internal fun clearAliveForTest() {
            aliveMainRef = null
            activeInlinePage = null
        }

        internal fun standalonePageClass(page: Dock.Page): Class<out android.app.Activity>? = when (page) {
            Dock.Page.VEHICLE -> app.mg4dash.pages.VehicleActivity::class.java
            Dock.Page.ENERGY -> app.mg4dash.pages.EnergyActivity::class.java
            Dock.Page.CLIMATE -> ClimateActivity::class.java
            Dock.Page.PHONE -> PhoneActivity::class.java
            Dock.Page.SETTINGS -> SettingsActivity::class.java
            Dock.Page.HOME -> MainActivity::class.java
            Dock.Page.APPS -> null
            Dock.Page.RADIO -> null
        }

        internal fun openPage(activity: android.app.Activity, page: Dock.Page) {
            if (activity is MainActivity && activity.showPage(page)) return
            val target = standalonePageClass(page) ?: return
            activity.startActivity(Intent(activity, target))
        }

        internal fun restsUntilTouched(shown: Card?, direct: Boolean = false) = !direct && (shown == Card.WEB || shown == Card.MAP)
        private const val KEY_MAP_FULL = "map_full"
        private const val KEY_PAGE = "inline_page"
        private const val ACTION_OPEN_RADIO = "app.mg4dash.ACTION_OPEN_RADIO"
        internal const val CONS_ICON = 0.8f
        internal const val RANGE_ICON = 0.66f
        internal const val CONS_REFRESH_MS = 10_000L
        var mapFullOnRecreate = false
    }
}
