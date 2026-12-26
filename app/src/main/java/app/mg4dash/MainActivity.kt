package app.mg4dash

import app.mg4dash.ui.CardsEditor
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.HomeSlots.Card
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.location.Location
import app.mg4dash.map.LocationRepo
import app.mg4dash.map.MapCard
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.PhoneActivity
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.Dock
import app.mg4dash.ui.SimpleHome
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.titleSpacing
import app.mg4dash.ui.put
import app.mg4dash.ui.putImage
import app.mg4dash.ui.putTint
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.databinding.ActivityMainBinding
import app.mg4dash.energy.ConsumptionEstimator
import app.mg4dash.media.MediaHub
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.system.Apps
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.weather.WeatherRepo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale

class MainActivity : AppCompatActivity(), app.mg4dash.ui.Tutorial.Places {
    /** Grand affichage: this screen enlarged (BigDisplay), Android's own setting untouched. */
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(app.mg4dash.ui.BigDisplay.wrap(newBase))

    private lateinit var b: ActivityMainBinding
    private lateinit var prefs: Prefs
    private lateinit var mapCard: MapCard
    private var simpleMode = false
    private var mapLayout = false
    private var themeSig = 0
    private var simple: SimpleHome? = null
    internal var pageDeck: app.mg4dash.ui.PageDeck? = null
        private set
    val currentPage: Dock.Page get() = pageDeck?.currentPage ?: Dock.Page.HOME
    internal val mountedVertical: Boolean get() = builtVertical
    fun showPage(page: Dock.Page): Boolean = pageDeck?.show(page) ?: (page == Dock.Page.HOME)
    private val handler = Handler(Looper.getMainLooper())

    /** Closed at once in maintenance mode (19/11): nothing of home runs then. */
    private var closedForMaintenance = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.mg4dash.system.StartTimes.mark("app start to home")
        if (!BuildConfig.MOCK && app.mg4dash.system.Maintenance.closeIfOn(this)) { closedForMaintenance = true; return }
        // #193 trials (-PcrashTest, never published): home's main thread blocked before its first frame, or a minute after it
        // "freezeboot": the same, only within 5 minutes of the car's start (so it can be made the home first)
        if (BuildConfig.CRASH_TEST == "freezeboot" && android.os.SystemClock.elapsedRealtime() < 300_000) { app.mg4dash.system.Log.e("CrashTest", "freeze before the first frame, after boot"); while (true) Thread.sleep(60_000) }
        if (BuildConfig.CRASH_TEST == "freezestart") { app.mg4dash.system.Log.e("CrashTest", "freeze before the first frame"); while (true) Thread.sleep(60_000) }
        if (BuildConfig.CRASH_TEST == "freeze") handler.postDelayed({ app.mg4dash.system.Log.e("CrashTest", "freeze"); while (true) Thread.sleep(60_000) }, 60_000)
        // MG4Dash Rescue's sign of life: once this screen is drawn, the code really loads
        app.mg4dash.system.Rescue.aliveAtFirstFrame(this)
        prefs = Prefs(this)
        // A chrono run cut short (MG4Dash killed): its drive mode and climate put back
        app.mg4dash.chrono.ChronoEngine.restorePending(this)
        // A voice memo cut short (power cut): made an .m4a and kept
        app.mg4dash.memo.MemoRecorder.recover(this)
        app.mg4dash.ui.Themes.apply(this)
        // The car's bars hidden before the first frame: a rebuilt home (profile switch) no longer shows the side bar
        // for a moment (28/11)
        Fullscreen.apply(this)
        themeSig = app.mg4dash.ui.Themes.signature(this)
        builtGeneration = app.mg4dash.system.Profiles.generation(this)
        // Heated seats read after the screen was built (app restart): rebuild
        // to show their buttons, instead of waiting for a return to the home screen (#19).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                CarBridge.state.collect { if (CarBridge.heatingKey(this@MainActivity) != builtHeating) recreate() }
            }
        }
        followTheme()
        if (prefs.homeStyle == 1) {
            // Simple home: same HOME activity, other content
            simpleMode = true
            builtVertical = Dock.vertical(this)
            builtRight = Dock.rightSide(this)
            builtShortcuts = prefs.shortcutsMenu
            builtHideTitles = prefs.hideTitles
            builtHeating = CarBridge.heatingKey(this)
            builtConnections = prefs.connectionIcons
            builtDockLongPress = prefs.dockLongPress
            val sh = SimpleHome(this)
            simple = sh
            setContentView(sh.root)
            homePicture(sh.root)
            app.mg4dash.ui.FadeOutline.applyTo(sh.root)
            mountPageDeck(sh.root, sh.content)
            sh.start(pageDeck!!.homeLifecycle)
            restoreOrOpenPage(savedInstanceState, intent)
            warmUpStockLauncherIfNeeded()
            if (savedInstanceState == null) {
                app.mg4dash.sound.SoundTrigger.onBootOrAppStart(this)
            }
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
        // Touched or slid along: that fan level, sent once when lifted
        b.fanGauge.onSegmentPick = { CarBridge.setFanLevel(it + 1) }
        // Held still on the fan's levels (20/11): the climate's settings, as on the temperature; a touch or a slide still sets the fan
        b.fanGauge.onPickHold = { climateSettings() }
        b.kersGauge.segments = 4
        b.kersGauge.onColor = color(R.color.accent_energy)
        // Touch a segment = regeneration level; long press = one-pedal driving
        b.kersGauge.onSegmentTap = { CarBridge.setRegenLevel(it) }
        b.kersGauge.onLongTap = { CarBridge.toggleOnePedal() }
        // Eight layouts (#38): the Full layout keeps its tightened cards, the others are built as the Map layout was
        slotLayout = HomeSlots.layoutOf(prefs)
        mapLayout = slotLayout != HomeSlots.Layout.FULL
        builtCardPower = cardPower
        builtCardsOff = prefs.cardsOff
        builtPowerVa = prefs.powerVa; builtXpower = prefs.xpower; builtHeatedSeats = prefs.heatedSeats
        if (cardPower) buildPowerEnergyCard()
        else if (!mapLayout && !Dock.vertical(this)) compactEnergyCard()
        if (!mapLayout && !Dock.vertical(this)) compactClimateCard(b.climateCard)
        // Places of the layout (#97), then the cards that go in them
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
        setupConnections()
        wireClimate()
        wireMedia()
        mediaStyle = app.mg4dash.ui.MediaStyle.apply(this, b)
        mediaLyrics = mediaStyle?.let { app.mg4dash.cards.MediaLyrics(this, it) }
        wireCards()
        applySlots()
        // Web app detached over home before: detached again once the cards are laid out
        if (prefs.webFloat && prefs.webFloating && HomeSlots.load(prefs, slotLayout, unavailable()).slotOf(Card.WEB) != null) detachWhenLaidOut(0) { detachWeb() }
        if (prefs.mapFloat && prefs.mapFloating && HomeSlots.load(prefs, slotLayout, unavailable()).slotOf(Card.MAP) != null) detachWhenLaidOut(0) { detachMap() }
        observe()
        restoreOrOpenPage(savedInstanceState, intent)
        warmUpStockLauncherIfNeeded()
        // Map (or map app) in full screen before a rebuild (day / night theme…):
        // it stays there; only Home and the enlarge / reduce button bring it back to the widget
        if (savedInstanceState?.getBoolean(KEY_MAP_FULL) == true || mapFullOnRecreate) b.mapCard.post { setMapFullscreen(true) }
        mapFullOnRecreate = false
        // Gesture tutorial: once after a first install, or when asked from the settings
        openTour(savedInstanceState == null)
        // Cards' edit mode asked from Settings › Home (#97)
        if (savedInstanceState == null && intent?.getBooleanExtra(app.mg4dash.ui.CardsEditor.EXTRA_EDIT, false) == true) b.root.post { editCards() }
        // Layout changed in the edit mode (#38): back in it over the new grid
        if (CardsEditor.reopen) { CardsEditor.reopen = false; b.root.post { editCards() } }

        // Play the startup sound as soon as the app appears.
        if (savedInstanceState == null) {
            app.mg4dash.sound.SoundTrigger.onBootOrAppStart(this)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (closedForMaintenance) { super.onSaveInstanceState(outState); return }
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_MAP_FULL, hiddenForMap != null)
        if (currentPage != Dock.Page.HOME) outState.putString(KEY_PAGE, currentPage.name)
        if (isChangingConfigurations && hiddenForMap != null) mapFullOnRecreate = true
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

    private var pendingDetachWeb = false
    private var pendingDetachMap = false
    private var pendingRebuildMapApp = false

    private fun leaveHome() {
        setAwake(null)
        if (!simpleMode) {
            setMapFullscreen(false)
            mapCard.onPause()
            webCard?.pause()
            floatWeb?.setHostVisible(false)
            floatMap?.setHostVisible(false)
            mapAppView?.let { app.mg4dash.ui.EmbeddedApp.surfaceShown(it, false) }
        }
        handler.removeCallbacksAndMessages(null)
    }

    private fun restoreHomeOverlays() {
        floatWeb?.setHostVisible(true)
        floatMap?.setHostVisible(true)
        mapAppView?.let { app.mg4dash.ui.EmbeddedApp.surfaceShown(it, isShown(Card.MAP) || mapDetached) }
        if (pendingDetachWeb && currentPage == Dock.Page.HOME) detachWhenLaidOut(0) { detachWeb() }
        if (pendingDetachMap && currentPage == Dock.Page.HOME) detachWhenLaidOut(0) { detachMap() }
        if (pendingRebuildMapApp && currentPage == Dock.Page.HOME) b.mapCard.post { rebuildMapApp() }
    }

    private fun enterHome() {
        activeInlinePage = if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) Dock.Page.HOME else null
        if (simpleMode) {
            simple?.onResume()
        } else {
            mapCard.onResume()
            if (isShown(Card.WEB) || webDetached) webCard?.show()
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
        if (aliveMainRef?.get() === this) {
            aliveMainRef = null
            activeInlinePage = null
        }
        pageDeck?.onHostDestroy()
        try { unregisterReceiver(callChanged) } catch (_: Exception) {}
        if (isChangingConfigurations && hiddenForMap != null) mapFullOnRecreate = true
        super.onDestroy()
    }

    // ── Places of the home screen (#97) ──────────────────────────────────────

    /**
     * The layout's places (HomeSlots): each one shows the climate, the media or cards in turn, chosen
     * in the edit mode. Full: three medium places on top, three small ones below. Map (a user's proposal,
     * issue #6): small places on top, medium ones below, the map at full height on the right.
     */
    private lateinit var slotLayout: HomeSlots.Layout
    private val frames = LinkedHashMap<String, SlotFrame>()
    /** View of each card; the climate and the media apart. */
    private val panels = HashMap<Card, View>()
    private lateinit var climatePanel: View
    private lateinit var mediaPanel: View
    /** Row of the three columns: the full screen map hides everything else up to it. */
    private lateinit var columnsRow: LinearLayout
    /** The cards built through the card contract ([app.mg4dash.cards.HomeCards]). */
    private val homeCards = LinkedHashMap<Card, app.mg4dash.cards.HomeCard>()
    private lateinit var shortcutsHolder: LinearLayout

    /** Trip energy, power and phone cards: same frame, title, page dots and content. */
    private class Secondary(val title: TextView, val dots: TextView, val grid: LinearLayout)
    private val secondary = HashMap<Card, Secondary>()
    /** The weather cards' content (moved clear of MG's fog light button). */
    private val weathers get() = homeCards.values.filterIsInstance<app.mg4dash.ui.WeatherCard>().associate { it.card to it.weather }

    /** A place on screen: its frame (swipes, and the outline of a web page or an app awake) and what it shows. */
    private inner class SlotFrame(val slot: HomeSlots.Slot) {
        val box = app.mg4dash.ui.SwipeBox(this@MainActivity) { dir -> swipeSlot(this, dir) }
        var fill: HomeSlots.Fill = HomeSlots.Fill.Cards(emptyList())
        /** Cards shown here in turn (the power left out when it is in the energy card). */
        var cards: List<Card> = emptyList()
        var current: Card? = null
        /** Shown for a while instead: consumption while the map is offline, power at full power. */
        var instead: Card? = null
        val shown: Card? get() = instead ?: current

        init {
            box.active = { slotSwipes(this) }
        }
    }

    /**
     * The places of the layout (their cards come later), on the shared grid of three equal columns (#38): in columns,
     * or in rows for the bands. A place two columns wide is one gap plus two shares wide, so that it lines up with
     * two places side by side.
     */
    private fun buildSlots() {
        columnsRow = b.climateCard.parent.parent as LinearLayout
        val lines = (0 until columnsRow.childCount).map { columnsRow.getChildAt(it) as LinearLayout }
        lines.forEach { it.removeAllViews() }
        val gap = resources.getDimensionPixelSize(R.dimen.gap)
        val rows = slotLayout.rows
        columnsRow.orientation = if (rows) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        lines.forEachIndexed { li, holder ->
            val line = slotLayout.lines.getOrNull(li)
            holder.visibility = if (line == null) View.GONE else View.VISIBLE
            holder.orientation = if (rows) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            val lp = holder.layoutParams as LinearLayout.LayoutParams
            if (rows) {
                lp.width = -1; lp.height = 0; lp.weight = line?.weight ?: 0f
                lp.leftMargin = 0; lp.rightMargin = 0; lp.topMargin = if (li > 0) gap else 0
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
    }

    /** One view per card, placed later in its place; a card left out keeps its view, out of the screen. */
    private fun buildPanels() {
        climatePanel = b.climateCard
        // Over a home picture the media card is see-through like the others without a cover (#36): with one, its
        // player's frame covers the whole card (MediaStyle), so it is not marked opaque
        // Media: vertical swipe = source (issue #6), left / right = next / previous track, like the buttons
        mediaPanel = app.mg4dash.ui.SwipeBox(this, vertical = true, horizontal = false) { MediaHub.cycleSource(it) }.apply {
            onHorizontal = { if (it > 0) MediaHub.next() else MediaHub.previous() }
            addView(b.mediaCard, android.widget.FrameLayout.LayoutParams(-1, -1))
        }
        // Filled to its edges, drawn like the map card (rounded corners, outline over it): as when
        // these cards were pages of the map card
        fun frame(content: View) = (layoutInflater.inflate(R.layout.card_frame, null, false) as android.widget.FrameLayout).apply {
            addView(content, android.widget.FrameLayout.LayoutParams(-1, -1))
            tag = app.mg4dash.ui.FadeOutline.FRONT
        }
        b.mapCard.tag = app.mg4dash.ui.FadeOutline.FRONT
        // The map's own clip at the cards' corners: rounder (20 dp), it showed under the card's outline and differed
        // from its detached window (#15)
        b.mapHolder.radiusDp = app.mg4dash.ui.FadeOutline.radiusDp(this)
        shortcutsHolder = LinearLayout(this, null, 0, R.style.Panel).apply { orientation = LinearLayout.VERTICAL; background = null; elevation = 0f }
        // Web app (#97): the page itself is only loaded when shown
        val web = app.mg4dash.ui.WebCard(this).also { webCard = it }
        web.keyboardSpan = { webKeyboardSpan(it) }
        web.visibility = View.GONE
        val secondaries = mapOf(Card.TRIP to R.string.sw_energy, Card.POWER to R.string.sw_power, Card.PHONE to R.string.sw_phone).mapValues { (card, title) ->
            val v = layoutInflater.inflate(R.layout.card_secondary, null, false)
            if (card != Card.TRIP) v.id = View.NO_ID   // the tutorial points at the trip card
            val s = Secondary(v.findViewById(R.id.secondaryTitle), v.findViewById(R.id.secondaryDots), v.findViewById(R.id.secondaryGrid))
            s.title.text = getString(title)
            secondary[card] = s
            // A touch: the next card of its place
            v.setOnClickListener { frameOf(card)?.let { swipeSlot(it, 1) } }
            v
        }
        // Every card from the card list (app.mg4dash.cards): those of the card contract built by their own code, those
        // still drawn by the home screen ([HostCard], exception) from its layout; in the list's order
        homeCards.clear()
        fun host(card: Card, view: View, framed: Boolean, shown: (Boolean) -> Unit = {}, options: ((app.mg4dash.ui.OptionsPopup) -> app.mg4dash.ui.OptionsPopup)? = null, closed: () -> Unit = {}) =
            app.mg4dash.cards.HostCard(card, view, framed, shown, options, closed)
        Card.entries.forEach { card ->
            val h = app.mg4dash.cards.HomeCards.create(card, this) ?: when (card) {
                // The climate (pinch mode v2): a card like the others, swiped with the other cards of its place
                Card.CLIMATE -> host(card, climatePanel, false, { climateShown.value = it; if (it) renderClimate(CarBridge.state.value) }, ::climateOptions, ::climateOptionsClosed)
                Card.MAP -> host(card, b.mapCard, false, { on ->
                    if (!on) setMapFullscreen(false)
                    applyMapApp(on)
                    navBanner?.show(app.mg4dash.ui.NavBanner.shown(app.mg4dash.map.NavRepo.nav.value, on, prefs.mapGuidance))
                    if (on) renderLocation(LocationRepo.location.value, CarBridge.state.value)
                })
                Card.SHORTCUTS -> host(card, shortcutsHolder, true, { if (it) renderShortcuts() }, ::shortcutsOptions)
                Card.WEB -> host(card, web, true, { on -> web.visibility = if (on) View.VISIBLE else View.GONE; if (on) web.show() else web.pause() })
                // Its own options in a popup (17/11): a long press on the card
                Card.ENERGY -> host(card, b.energyCard, false, {}, ::energyOptions, ::energyOptionsClosed)
                Card.TRIP -> host(card, secondaries.getValue(card), false, { if (it) renderTripEnergy() })
                Card.POWER -> host(card, secondaries.getValue(card), false, { on ->
                    if (on) { if (!powerBuilt) buildPower(); ensurePowerFx(); lifecycleScope.launch { updatePower() } } else if (!cardPower) dropPowerFx()
                }, ::powerOptions, ::powerOptionsClosed)
                Card.PHONE -> host(card, secondaries.getValue(card), false, { if (it) renderPhoneFavs() })
                else -> error("card ${card.id} has no builder: add it to HomeCards")
            }
            homeCards[card] = h
            // Its options on a long press, in the standard window
            if (h.options(app.mg4dash.ui.OptionsPopup(this, getString(card.label), card.icon)) != null) h.view.setOnLongClickListener {
                h.options(app.mg4dash.ui.OptionsPopup(this, getString(card.label), card.icon))?.show { h.optionsClosed() }; true
            }
            panels[card] = if (h.framed) frame(h.view) else h.view
            // Another app's content or a picture: an opaque background over a home picture (images-fond)
            if (card in app.mg4dash.ui.FadeOutline.OPAQUE) panels[card]?.let { app.mg4dash.ui.FadeOutline.opaque(it) }
        }
        webPanel = panels[Card.WEB]
    }

    /** Titles hidden (less busy, always), and the Map layout's finish. */
    private fun layoutLook() {
        b.climHeader.visibility = if (mapLayout || Dock.vertical(this)) View.GONE else View.INVISIBLE
        (b.energyCard.getChildAt(0) as LinearLayout).getChildAt(0).visibility = View.INVISIBLE
        secondary.values.forEach { it.title.visibility = View.INVISIBLE }
        // Map: speed, heading and altitude in place of the "Position" title (issue #6)
        (0 until b.mapCard.childCount).map { b.mapCard.getChildAt(it) }
            .filter { it is TextView && it.text?.toString() == getString(R.string.title_position) }
            .forEach { b.mapCard.removeView(it) }
        // Bottom of the Climate and Media cards aligned with the vertical bar and the map (#38): the outline
        // fades downwards, their buttons mark the edge (only with the faded outline)
        if (mapLayout && prefs.panelOutline == 0) listOf(b.climateCard, b.mediaCard).forEach { it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, dp(2)) }
    }

    private fun frameOf(card: Card): SlotFrame? = frames.values.firstOrNull { card in it.cards }

    /**
     * MG4Dash's keyboard for the web app's page (#98): over the two columns on the driver's side, as on the phone
     * page, or over the two others if the card is in the way, so that the field stays in sight. The card above
     * the keyboard, in full screen or in the middle column: the driver's side.
     */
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

    /**
     * Gesture tour (#97): each step points at the place its widget has now. The trip, power and phone
     * step goes to their place if it has several cards, otherwise to another place with several (not the map's).
     */
    /**
     * The gesture tour asked from the settings, or still to see ([fresh]: home opened, not rebuilt). On a new install the
     * choice of the home screen comes first, and comes back when home is rebuilt under it.
     */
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

    private fun isShown(card: Card) = frameOf(card)?.shown == card

    /** Power shown in the energy card (#29): no Power card. */
    private fun unavailable(): Set<Card> = (if (cardPower) setOf(Card.POWER) else emptySet()) + HomeSlots.switchedOff(prefs)

    /** What each place shows: at start, and at once after each change in the edit mode. */
    private fun applySlots() {
        setMapFullscreen(false)
        val out = unavailable()
        val config = HomeSlots.load(prefs, slotLayout, out)
        HomeSlots.save(prefs, config)
        hostWeb()
        hostMap()
        frames.values.forEach { f ->
            f.fill = config.fill(f.slot.id)
            // The web app detached over home: its place goes on with its other cards
            f.cards = config.cards(f.slot.id).filter { it !in out && !(it == Card.WEB && webDetached) && !(it == Card.MAP && mapDetached) }
            f.instead = null
        }
        val want = HashMap<View, SlotFrame>()
        frames.values.forEach { f ->
            when (f.fill) {
                HomeSlots.Fill.Media -> want[mediaPanel] = f
                is HomeSlots.Fill.Cards -> f.cards.forEach { c -> panels[c]?.let { want[it] = f } }
            }
        }
        // An app or a page embedded in a card that changes place goes with its old frame: started again in the new one
        if (floatMap == null && b.mapCard.parent !== want[b.mapCard]?.box) dropMapApp()
        panels[Card.WEB]?.let { if (floatWeb == null && it.parent !== want[it]?.box) webCard?.reset() }
        (panels.values + mediaPanel).forEach { v ->
            val target = want[v]?.box
            if (v.parent !== target) {
                (v.parent as? android.view.ViewGroup)?.removeView(v)
                target?.addView(v, 0, android.widget.FrameLayout.LayoutParams(-1, -1))
            }
        }
        frames.values.forEach { f ->
            f.current = HomeSlots.current(prefs, slotLayout, f.slot.id, f.cards)
        }
        // Smaller versions in a small place: consumption, map without + and −, one row of shortcuts
        // The contract's cards: their place, in one common shape
        homeCards.forEach { (c, h) -> frameOf(c)?.slot?.size?.let { h.place(app.mg4dash.cards.CardPlace(it)) } }
        applyMapButtons()
        placeMapInfo()
        applyFog()
        applyBigForms()
        frames.values.forEach { showFrame(it) }
        syncMapPan()
        // Cards left out: nothing of theirs runs
        Card.entries.filter { frameOf(it) == null && !(it == Card.WEB && webDetached) && !(it == Card.MAP && mapDetached) }.forEach { cardShown(it, false) }
    }

    /** Shows [f]'s card (or the climate, the media), and runs what the cards shown or hidden need. */
    private fun showFrame(f: SlotFrame) {
        f.instead = insteadOf(f)
        val shown = f.shown
        f.cards.forEach { c -> panels[c]?.visibility = if (c == shown) View.VISIBLE else View.INVISIBLE }
        if (f.fill == HomeSlots.Fill.Media) mediaPanel.visibility = View.VISIBLE
        f.cards.forEach { cardShown(it, it == shown) }
        // A window docked in this place shows or hides with its card at once (#15)
        floatMap?.sync(); floatWeb?.sync()
        // Page dots of the trip, power and phone cards (Full layout, as before), only among themselves:
        // elsewhere they would not fall in the same place from one card to the next
        val dots = !mapLayout && f.cards.size > 1 && f.cards.all { it == Card.TRIP || it == Card.POWER || it == Card.PHONE }
        f.cards.forEach { c -> secondary[c]?.dots?.text = if (dots) f.cards.joinToString(" ") { if (it == shown) "●" else "○" } else "" }
        updateToggle(f)
        placeConnections()
    }

    /** Consumption instead of the map with no connection and no tiles (#15), the power at full power (#29). */
    private fun insteadOf(f: SlotFrame): Card? = when {
        fxBoost && boostFrame === f -> Card.POWER
        else -> offlineInstead(f, f.current)
    }

    /** Consumption shown instead of [card] in [f] while offline: the map without tiles, the web app (#44). */
    private fun offlineInstead(f: SlotFrame, card: Card?): Card? = when {
        card != Card.MAP && card != Card.WEB -> null
        Card.CONSUMPTION !in f.cards || !prefs.mapOfflineSwitch || !offline() -> null
        card == Card.MAP && mapCard.hasCachedTiles(LocationRepo.location.value) -> null
        else -> Card.CONSUMPTION
    }

    /** A card shown or hidden: what it starts or stops. */
    private fun cardShown(card: Card, on: Boolean) {
        // The cards of the contract run only while shown and home in sight (see observe()); those drawn by the home
        // screen itself as before
        val h = homeCards[card] ?: return
        h.shown(on && (!h.pausesWithHome || lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)))
    }

    /** Swipe or touch on a place: its next card, kept for the next time. */
    private fun swipeSlot(f: SlotFrame, dir: Int) {
        if (f.cards.size < 2) return
        cancelBoost(f)   // the driver changes card: no going back after the full power
        // Offline, the map and the web app give way to consumption, which has its own turn: skipped, or the
        // swipe would land on consumption again and never reach the cards beyond (shortcuts, 16/11)
        val next = HomeSlots.next(f.cards, f.shown, dir) { offlineInstead(f, it) != null } ?: return
        f.current = next
        HomeSlots.setCurrent(prefs, slotLayout, f.slot.id, next)
        showFrame(f)
    }

    /** A place's own swipes: not in full screen, nor over a web page or an app (at rest, [restTouch] takes them). */
    private fun slotSwipes(f: SlotFrame) = f.cards.size >= 2 && hiddenForMap == null && f.shown != Card.WEB && f.shown != Card.MAP

    /** Card alone in its place with direct touches on (#259): touches go straight to the app or map without waking it first. */
    private fun directTouch(f: SlotFrame) = f.cards.size == 1 && when (f.shown) {
        Card.MAP -> prefs.mapDirectTouch
        Card.WEB -> prefs.webDirectTouch
        else -> false
    }

    /**
     * A web page, an app or the map fills the card and takes its touches once woken (#41, #97, #98): at rest a
     * one-finger swipe changes card, a touch wakes it. The map too (14/11), as the web app and the apps:
     * no more two fingers to move it.
     */
    private fun covering(f: SlotFrame) = restsUntilTouched(f.shown, directTouch(f))

    /** The page or the app of [f] gone (another card shown): it is at rest again. */
    private fun updateToggle(f: SlotFrame) {
        if (awake === f && !covering(f)) setAwake(null)
    }

    // ── Web page or app at rest (#98) ────────────────────────────────────────
    //
    // At rest, a web page or an app in a card is handled like the other cards: a one-finger swipe changes
    // card, a double tap goes full screen and back; the page sees none of it. A touch wakes it: it then takes
    // the touches as in a browser, its outline lit, until it is left alone for the time set in the edit mode.

    /** Card whose page or app is awake (one at a time). */
    private var awake: SlotFrame? = null
    private val sleep = Runnable { if (awake?.shown == Card.WEB && webCard?.typing == true) awake?.let { setAwake(it) } else setAwake(null) }
    /** Gesture started at rest on this card, followed up to its end. */
    private var restFrame: SlotFrame? = null
    private var restX = 0f; private var restY = 0f; private var restMulti = false
    /** First touch of a possible double tap, and the wake it delays. */
    private var tapFrame: SlotFrame? = null
    private var tapAt = 0L
    private val wakeTapped = Runnable { tapFrame?.let { if (covering(it)) setAwake(it) }; tapFrame = null }

    private fun setAwake(f: SlotFrame?) {
        handler.removeCallbacks(sleep)
        if (awake !== f) {
            awake?.box?.foreground = null
            f?.box?.foreground = app.mg4dash.ui.FadeOutline.Awake(resources.displayMetrics.density, color(R.color.accent_action), dp(3).toFloat(), radius = app.mg4dash.ui.FadeOutline.radius(this))
            awake = f
            floatWeb?.dockOutline(f?.shown == Card.WEB)
            // The App card's window in its card (#98): its outline lit as the web app's, and the map moved with one finger while awake
            floatMap?.takeIf { !it.floating }?.dockOutline(f?.shown == Card.MAP)
            syncMapPan()
            app.mg4dash.system.Log.i("Rest", if (f == null) "page or app at rest" else "${f.shown} awake")
        }
        if (f != null) handler.postDelayed(sleep, prefs.webWakeSeconds * 1000L)
    }

    private fun inBox(f: SlotFrame, ev: android.view.MotionEvent): Boolean {
        val r = android.graphics.Rect(); f.box.getGlobalVisibleRect(r)
        return r.contains(ev.rawX.toInt(), ev.rawY.toInt())
    }

    // Long press on the web app, at rest or awake (#98): a small menu with Back and the addresses of the edit mode.
    private var pressFrame: SlotFrame? = null
    private var pressX = 0f; private var pressY = 0f
    /** The menu opened: the rest of the gesture goes nowhere. */
    private var pressTaken = false
    private val longPressed = Runnable {
        val f = pressFrame ?: return@Runnable
        pressFrame = null
        if (f.shown != Card.WEB && f.shown != Card.MAP || app.mg4dash.ui.CardsEditor.isOpen(this)) return@Runnable
        pressTaken = true
        // At rest no tap must follow; awake, the page lets go of the touch it had
        tapFrame = null; handler.removeCallbacks(wakeTapped); restFrame = null
        val now = android.os.SystemClock.uptimeMillis()
        android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_CANCEL, pressX, pressY, 0).also { super.dispatchTouchEvent(it); it.recycle() }
        app.mg4dash.system.Log.i("Rest", "${f.shown} menu")
        if (f.shown == Card.WEB) webCard?.menu() else mapMenu(null)
    }

    /** True while a long press opened the menu, up to the end of its gesture. */
    private fun longPress(ev: android.view.MotionEvent): Boolean {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                pressTaken = false
                handler.removeCallbacks(longPressed)
                pressFrame = frames.values.firstOrNull { (it.shown == Card.WEB || it.shown == Card.MAP) && inBox(it, ev) }
                pressX = ev.rawX; pressY = ev.rawY
                if (pressFrame != null) handler.postDelayed(longPressed, android.view.ViewConfiguration.getLongPressTimeout().toLong())
            }
            android.view.MotionEvent.ACTION_MOVE -> if (pressFrame != null) {
                val slop = dp(16)
                if (Math.abs(ev.rawX - pressX) > slop || Math.abs(ev.rawY - pressY) > slop) { pressFrame = null; handler.removeCallbacks(longPressed) }
            }
            android.view.MotionEvent.ACTION_POINTER_DOWN, android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                pressFrame = null; handler.removeCallbacks(longPressed)
            }
        }
        return pressTaken.also { if (ev.actionMasked == android.view.MotionEvent.ACTION_UP || ev.actionMasked == android.view.MotionEvent.ACTION_CANCEL) pressTaken = false }
    }

    /**
     * One finger moves the map while it is awake, in full screen or in its window over home; at rest its
     * touches are taken by [restTouch] (swipe between cards, a touch wakes it).
     */
    private fun syncMapPan() {
        mapCard.oneFingerPan = frameOf(Card.MAP)?.let(::directTouch) == true || awake?.shown == Card.MAP || hiddenForMap != null || floatMap?.floating == true
    }

    /** The map's recentre button, which works at rest too. */
    private fun onMapButton(ev: android.view.MotionEvent): Boolean {
        if (b.mapButtons.visibility != View.VISIBLE || !b.mapButtons.isShown) return false
        val r = android.graphics.Rect(); b.mapButtons.getGlobalVisibleRect(r)
        return r.contains(ev.rawX.toInt(), ev.rawY.toInt())
    }

    /** Touches on a page, an app or the map at rest: true when taken here, the page seeing none of them. */
    private fun restTouch(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            restFrame = frames.values.firstOrNull { covering(it) && it !== awake && inBox(it, ev) }?.takeUnless { it.shown == Card.MAP && onMapButton(ev) }
            restX = ev.rawX; restY = ev.rawY; restMulti = false
            // Awake: each touch keeps it awake
            awake?.let { if (inBox(it, ev)) setAwake(it) }
        }
        val f = restFrame ?: return false
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_POINTER_DOWN -> restMulti = true
            android.view.MotionEvent.ACTION_UP -> {
                restFrame = null
                if (restMulti) return true
                val dx = ev.rawX - restX; val dy = ev.rawY - restY; val slop = dp(24)
                // As on the other cards: left or up = next card, right or down = previous
                if (Math.abs(dx) > slop || Math.abs(dy) > slop) {
                    tapFrame = null; handler.removeCallbacks(wakeTapped)
                    val dir = if (Math.abs(dx) > Math.abs(dy)) (if (dx < 0) 1 else -1) else (if (dy < 0) 1 else -1)
                    if (f.cards.size >= 2 && hiddenForMap == null) swipeSlot(f, dir)
                } else if (Math.abs(dx) < slop && Math.abs(dy) < slop) {
                    if (tapFrame === f && ev.eventTime - tapAt < android.view.ViewConfiguration.getDoubleTapTimeout()) {
                        tapFrame = null; handler.removeCallbacks(wakeTapped)
                        // Web app: detached over home instead, if chosen in the edit mode
                        if (f.shown == Card.WEB && floatWeb != null) detachWeb()
                        else if (f.shown == Card.MAP && floatMap != null) detachMap()
                        else setMapFullscreen(hiddenForMap == null, web = f.shown == Card.WEB)
                    } else {
                        tapFrame = f; tapAt = ev.eventTime
                        handler.removeCallbacks(wakeTapped)
                        handler.postDelayed(wakeTapped, android.view.ViewConfiguration.getDoubleTapTimeout().toLong())
                    }
                }
            }
            android.view.MotionEvent.ACTION_CANCEL -> restFrame = null
        }
        return true
    }

    /**
     * MG's fog light button covers the top left corner (#38): what the top left place shows leaves room
     * for it, unless the vertical bar is there.
     */

    private fun applyFog() {
        val tl = frames["tl"]
        // The vertical bar takes the button's place only on the left; on the right (right-hand drive, #108) the button
        // still sits in the top left corner, over the top left place
        // The shortcuts menu hides the button: no room to keep
        val fog = if (!Dock.fogShown(this) || Dock.fogOnBar(Dock.vertical(this), Dock.rightSide(this))) 0 else dp(64)
        (b.climHeader.getChildAt(0).layoutParams as LinearLayout.LayoutParams).leftMargin =
            if (tl != null && Card.CLIMATE in tl.cards) fog else 0
        weathers.forEach { (c, w) -> w.setLeftInset(if (tl != null && c in tl.cards) fog else 0) }
        fun pad(v: View, on: Boolean) {
            val base = basePad.getOrPut(v) { v.paddingLeft }
            v.setPadding(if (on) maxOf(base, fog) else base, v.paddingTop, v.paddingRight, v.paddingBottom)
        }
        listOf(Card.ENERGY, Card.TRIP, Card.POWER, Card.PHONE, Card.CONSUMPTION, Card.SHORTCUTS, Card.WEB, Card.TRIPS, Card.DRIVING, Card.RADAR, Card.NAV).forEach { c ->
            panels[c]?.let { pad(it, tl != null && c in tl.cards) }
        }
        // The media card keeps its full width (15/11, #118): its cover goes to the edge, under the button if any
        pad(b.mediaCard, false)
    }
    private val basePad = HashMap<View, Int>()

    /** Speed and guidance banner of the map: at the top left on the tall map of the Map layout (#6), otherwise at the bottom left. */
    private fun placeMapInfo() {
        val f = frameOf(Card.MAP)
        val top = mapLayout && f?.slot?.size?.form.let { it == HomeSlots.Size.TALL || it == HomeSlots.Size.LARGE }
        val pill = b.mapSpeed.parent as View
        (pill.layoutParams as android.widget.FrameLayout.LayoutParams).gravity = if (top) Gravity.TOP or Gravity.START else Gravity.BOTTOM or Gravity.LEFT
        pill.requestLayout()
        navBanner?.let { nb ->
            (nb.layoutParams as? android.widget.FrameLayout.LayoutParams)?.let { lp ->
                lp.topMargin = dp(if (top) 76 else 12)
                lp.leftMargin = if (f != null && f === frames["tl"] && !Dock.vertical(this)) dp(64) else dp(12)
                nb.layoutParams = lp
            }
        }
    }

    /** Every 5 s: the map gives way to consumption with no connection, the trip and consumption cards follow (the
     *  card contract's cards refresh themselves). */
    private fun refreshCards() {
        frames.values.forEach { f -> if (insteadOf(f) != f.instead) showFrame(f) }
        if (isShown(Card.TRIP)) renderTripEnergy()
    }

    private var lastPlugged: Boolean? = null
    private var navBanner: app.mg4dash.ui.NavBanner? = null

    private var builtCardPower = false
    private var builtCardsOff: Set<String> = emptySet()

    /** "Power" energy card (#29): the Power card is no longer among the cards. */
    private val cardPower: Boolean get() = prefs.energyCardPower && !simpleMode

    /** Auto stack: when the car has just been plugged in, the energy card comes back in its place. */
    private fun stackAuto(s: VehicleState) {
        val plugged = VehicleState.isPlugged(s.chargeStatus)
        if (prefs.stackAuto && plugged && lastPlugged == false) frameOf(Card.ENERGY)?.takeIf { it.cards.size > 1 }?.let { f ->
            f.current = Card.ENERGY
            HomeSlots.setCurrent(prefs, slotLayout, f.slot.id, Card.ENERGY)
            showFrame(f)
        }
        lastPlugged = plugged
    }

    // ── Grand affichage (step 3): the cards take the shape of their place, a quarter, a half or a band ──

    /** The climate card's lines as built (view, its layout), to put them back after a band. */
    private var climateLines: List<Pair<View, android.view.ViewGroup.LayoutParams>>? = null
    private var climateBand: List<LinearLayout>? = null
    private var climatePlus: TextView? = null
    /** Energy card's own text sizes (sp) and gauge height (px), before a quarter shrinks them. */
    private var energyBase: FloatArray? = null

    /**
     * Each card in the form of its place (study v4, "card by card"), applied again at each change of the edit mode.
     * Climate: in a quarter the essentials (temperature, fan, on, A/C, AUTO) and "More" for the rest, in a band two
     * lines, in a half the whole card. Media: no album line in a quarter. Energy: its compact numbers in a quarter.
     * Weather: tight in a quarter or a band.
     */
    private fun applyBigForms() {
        if (!slotLayout.big) return
        climateForm(frameOf(Card.CLIMATE)?.slot?.size)
        val media = frames.values.firstOrNull { it.fill == HomeSlots.Fill.Media }?.slot?.size
        b.mediaAlbum.visibility = if (media == HomeSlots.Size.QUARTER) View.GONE else View.VISIBLE
        // A quarter (20/11): the title on one line, so a long title and its artist never push the buttons out of the place
        b.mediaTitle.maxLines = if (media == HomeSlots.Size.QUARTER) 1 else 2
        mediaQuarter(media == HomeSlots.Size.QUARTER)
        energyForm(frameOf(Card.ENERGY)?.slot?.size == HomeSlots.Size.QUARTER)
    }

    private fun climateForm(size: HomeSlots.Size?) {
        val card = b.climateCard
        val dirRow = b.climDirRow
        val powerRow = b.climPower.parent as LinearLayout
        val tempRow = b.tempDown.parent as LinearLayout
        val fanRow = b.fanDown.parent as LinearLayout
        if (climateLines == null) climateLines = (0 until card.childCount).map { card.getChildAt(it).let { v -> v to v.layoutParams } }
        // Back to the card as built
        climateBand?.forEach { line -> line.removeAllViews(); card.removeView(line) }
        climateBand = null
        if ((0 until card.childCount).map { card.getChildAt(it) } != climateLines!!.map { it.first }) {
            // The band's own spaces go too
            card.removeAllViews()
            climateLines!!.forEach { (v, _) -> (v.parent as? android.view.ViewGroup)?.removeView(v) }
            climateLines!!.forEach { (v, lp) -> card.addView(v, lp) }
        }
        val quarter = size == HomeSlots.Size.QUARTER
        dirRow.visibility = if (quarter) View.GONE else View.VISIBLE
        b.chipEco.visibility = if (quarter || !CarBridge.ecoShown) View.GONE else View.VISIBLE
        // In a quarter, the heated seats are on the climate page ("More")
        if (CarBridge.heatingShown(this)) b.climHeader.visibility = if (size == HomeSlots.Size.HALF || size == null) View.VISIBLE else View.GONE
        val plus = climatePlus ?: TextView(this).apply {
            text = getString(R.string.big_more); gravity = Gravity.CENTER; isAllCaps = !Soft.on(context)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, b.chipAc.textSize); typeface = b.chipAc.typeface
            setTextColor(b.chipAc.textColors); background = b.chipAc.background.constantState?.newDrawable()?.mutate()
            letterSpacing = b.chipAc.letterSpacing
            setOnClickListener { startActivity(Intent(this@MainActivity, ClimateActivity::class.java)) }
            powerRow.addView(this, LinearLayout.LayoutParams(b.chipAc.layoutParams as LinearLayout.LayoutParams))
            val side = (10 * resources.displayMetrics.density).toInt(); setPadding(side, 0, side, 0)   // a long word never touches the edges
            climatePlus = this; Soft.button(this)
            app.mg4dash.ui.FitText.together(listOf(b.chipAc, b.chipAuto, b.chipEco, this))
        }
        plus.visibility = if (quarter) View.VISIBLE else View.GONE
        // ECO and "More" took each other's place: one size again for those shown
        app.mg4dash.ui.FitText.refit(b.chipAc)
        if (size != HomeSlots.Size.BAND) return
        // A band: temperature and fan on the first line, the eight buttons on the second
        val spaces = climateLines!!.map { it.first }.filter { it is android.widget.Space }
        spaces.forEach { card.removeView(it) }
        listOf(tempRow, fanRow, dirRow, powerRow).forEach { card.removeView(it) }
        fun line(vararg parts: View, gap: Int) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            parts.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, (v.layoutParams?.height ?: -2).let { if (it > 0) it else -2 }, 1f).apply { if (i > 0) leftMargin = gap }) }
        }
        val gap = dp(24)
        val top = line(tempRow, fanRow, gap = gap)
        val bottom = line(dirRow, powerRow, gap = dp(8))
        (dirRow.layoutParams as LinearLayout.LayoutParams).topMargin = 0
        (powerRow.layoutParams as LinearLayout.LayoutParams).topMargin = 0
        card.addView(android.widget.Space(this), LinearLayout.LayoutParams(-1, 0, 1f))
        card.addView(top, LinearLayout.LayoutParams(-1, -2))
        card.addView(android.widget.Space(this), LinearLayout.LayoutParams(-1, 0, 1f))
        card.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        climateBand = listOf(top, bottom)
    }

    /** The media card's own sizes (title sp, play button height px, controls' top padding px), before a quarter tightens them. */
    private var mediaBase: FloatArray? = null

    /** The media in a quarter: a smaller title and play button, the buttons closer, so that they never leave the place. */
    private fun mediaQuarter(on: Boolean) {
        val sp = resources.displayMetrics.scaledDensity
        val base = mediaBase ?: floatArrayOf(b.mediaTitle.textSize / sp, b.mediaPlay.layoutParams.height.toFloat(), b.mediaControls.paddingTop.toFloat())
            .also { mediaBase = it }
        b.mediaTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (on) minOf(22f, base[0]) else base[0])
        val h = if (on) minOf(dp(58).toFloat(), base[1]) else base[1]
        if (b.mediaPlay.layoutParams.height != h.toInt()) b.mediaPlay.layoutParams = b.mediaPlay.layoutParams.apply { height = h.toInt() }
        // Its icon as big as before: less padding in the lower button
        val pad = (h * 14f / 72f).toInt()
        b.mediaPlay.setPadding(pad, pad, pad, pad)
        b.mediaControls.setPadding(b.mediaControls.paddingLeft, if (on) dp(4) else base[2].toInt(), b.mediaControls.paddingRight, b.mediaControls.paddingBottom)
    }

    private fun energyForm(quarter: Boolean) {
        val sp = resources.displayMetrics.scaledDensity
        val base = energyBase ?: floatArrayOf(b.battery.textSize / sp, b.range.textSize / sp, b.consumption.textSize / sp,
            b.consAvgLabel.textSize / sp, b.batteryGauge.layoutParams.height.toFloat()).also { energyBase = it }
        // The compact numbers of the bottom bar's energy card (#43), never bigger than the card's own
        val want = if (quarter) floatArrayOf(minOf(46f, base[0]), minOf(25f, base[1]), minOf(25f, base[2]), minOf(16f, base[3]),
            if (base[4] > 0) minOf(52 * resources.displayMetrics.density, base[4]) else base[4]) else base
        b.battery.setTextSize(TypedValue.COMPLEX_UNIT_SP, want[0])
        b.range.setTextSize(TypedValue.COMPLEX_UNIT_SP, want[1])
        b.consumption.setTextSize(TypedValue.COMPLEX_UNIT_SP, want[2])
        b.consAvgLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, want[3])
        if (base[4] > 0) b.batteryGauge.layoutParams = b.batteryGauge.layoutParams.apply { height = want[4].toInt() }
    }

    /** Bottom bar (#88): the climate card is shorter, its buttons were cut at the bottom. */
    private fun compactClimateCard(v: View) {
        val d = resources.displayMetrics.density
        (v.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
            if (lp.height == (68 * d).toInt()) lp.height = (60 * d).toInt()
            if (lp.height == (48 * d).toInt()) lp.height = (42 * d).toInt()
        }
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) compactClimateCard(v.getChildAt(i))
    }

    private var builtConnections = false
    private var connections: View? = null

    /** Connection icons (#86): at the top right of the weather, to the right of the city; they follow the weather card shown. */
    private fun setupConnections() {
        HomeSlots.migrateConnections(prefs)
        builtConnections = prefs.connectionIcons
        if (!builtConnections) return
        connections = app.mg4dash.ui.ConnectionRow(this)
        placeConnections()
    }

    /** The frame whose cards make room at their top for the connection bar (a place other than the weather's). */
    private var connFrame: SlotFrame? = null
    /** Height of the bar's line (its icons and their frame). */
    private val connBarDp = 34
    /** Each card's own top padding, before the bar's room is added. */
    private val baseTopPad = HashMap<View, Int>()

    /**
     * Connection icons (#86): in the weather by default (to the right of the city, following the weather card shown),
     * or at the top of the place chosen in the edit mode (17/11): centred, at the height of the weather's line.
     * The bar belongs to the place: every card shown there in turn makes room for it inside, its frame unchanged.
     * Hidden when chosen so.
     */
    private fun placeConnections() {
        val row = connections ?: return
        val choice = if (simpleMode) null else HomeSlots.connectionsChoice(prefs, slotLayout)
        val host = choice?.let { HomeSlots.connectionsSlot(it, HomeSlots.load(prefs, slotLayout, unavailable())) }
        val f = host?.let { frames[it] }
        // In the weather (default, or the place chosen showing the weather now): to the right of the city
        val inWeather = choice == null || (f != null && (f.shown == Card.HOURLY || f.shown == Card.DAILY))
        val strip = if (inWeather || choice == HomeSlots.CONN_NONE) null else f
        if (connFrame != null && connFrame !== strip) { reserveConnections(connFrame!!, false); connFrame = null }
        when {
            choice == HomeSlots.CONN_NONE || (choice != null && f == null) -> (row.parent as? android.view.ViewGroup)?.removeView(row)
            // On the weather shown: at the top of its place as on the other cards, over the weather, which keeps its
            // whole height (19/11: its layout leaves that room); no weather shown, no bar
            inWeather -> {
                val card = listOf(Card.HOURLY, Card.DAILY).firstOrNull { isShown(it) }
                val wf = card?.let { frameOf(it) }
                if (wf == null) (row.parent as? android.view.ViewGroup)?.removeView(row) else attachConnections(row, wf)
            }
            strip != null -> {
                attachConnections(row, strip)
                reserveConnections(strip, true); connFrame = strip
            }
        }
        // A station logo on the right of the media card starts below the bar there (#230)
        mediaStyle?.bar = if (connFrame?.fill == HomeSlots.Fill.Media && row.parent != null) row else null
        // The energy card's charge line follows the bar (#29)
        placeChargeOnBar(VehicleState.isPlugged(CarBridge.state.value.chargeStatus))
    }

    /** The bar at the top of [f]'s place, centred: the same place, size and margin on every card. */
    private fun attachConnections(row: View, f: SlotFrame) {
        if (row.parent !== f.box) {
            (row.parent as? android.view.ViewGroup)?.removeView(row)
            f.box.addView(row, android.widget.FrameLayout.LayoutParams(-2, dp(connBarDp), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                .apply { topMargin = resources.getDimensionPixelSize(R.dimen.panel_pad) })
        }
        row.bringToFront()
    }

    /** The climate card's warm / cold animation (#122), made when first needed. */
    private var climateFx: app.mg4dash.ui.ClimateFx.Effect? = null

    /**
     * The climate card heats or cools (#122): its animation, as strong as the set point is far from the outside, by the
     * shortcut tile's own mode; none with the climate off, the option off or no outside temperature.
     */
    /** The home climate card's air tone, kept for its margin (#34). */
    private var homeAirTone: app.mg4dash.climate.AirTone? = null

    private fun renderClimateFx(s: VehicleState) {
        // The chrono armed or measuring: its own animation only
        val shown = if (!prefs.climateFx || s.hvacOn != true || app.mg4dash.chrono.ChronoEngine.busy || app.mg4dash.chrono.ChronoScreen.showing) null
            else app.mg4dash.ui.ShortcutTiles.climate(this, s).takeIf { it.inverted && (it.level == 1 || it.level == 2) }
        // The set point as shown (with the calibration) against the outside (04/12)
        val set = app.mg4dash.climate.AirTone.setPoint(s.driverTemp); val out = s.outsideTemp?.takeIf { it > -60f && it < 70f }
        // Neutral air (#34: set point close to outside, or below it with the A/C off): no warm or cold effect
        homeAirTone = app.mg4dash.climate.AirTone.of(set, out, s.acOn, homeAirTone)
        val k = if (shown == null || set == null || out == null ||
            app.mg4dash.climate.AirTone.shown(homeAirTone!!, prefs.airNeutral) == app.mg4dash.climate.AirTone.NEUTRAL) 0f
            else app.mg4dash.ui.ClimateFx.intensity(set - out)
        if (k <= 0f && climateFx == null) return
        val fx = climateFx ?: app.mg4dash.ui.ClimateFx.Effect(resources.displayMetrics.density,
            app.mg4dash.ui.FadeOutline.radius(this),
            if (app.mg4dash.ui.Themes.isLight(this)) 1f else 0.75f).also { climateFx = it; b.climateCard.foreground = it }
        fx.set(shown?.level == 1, k)
    }

    /** The OpenStreetMap map's options (17/11, once in Settings › Home): zoom, colours, energy when offline. */
    private fun mapOptions() {
        val zoom = prefs.mapZoom; val theme = prefs.mapTheme
        app.mg4dash.ui.OptionsPopup(this, getString(R.string.st_style_map), R.drawable.ic_map)
            .stepper(getString(R.string.st_map_zoom), null, app.mg4dash.ui.Stepper(this, prefs.MAP_ZOOMS.first, prefs.MAP_ZOOMS.last,
                label = { "$it" }, typedTitle = getString(R.string.st_map_zoom), valueMinDp = 72,
                get = { prefs.mapZoom }, set = { prefs.mapZoom = it }))
            .choice(getString(R.string.st_map_theme), null, listOf(R.string.st_mode_auto, R.string.st_mode_light, R.string.st_mode_dark).map { getString(it) }, { prefs.mapTheme }) { prefs.mapTheme = it }
            .toggle(getString(R.string.st_map_offline_switch).trimEnd(' ', ':', ' ', ' '), getString(R.string.st_map_offline_switch_desc), { prefs.mapOfflineSwitch }) { prefs.mapOfflineSwitch = it }
            .toggle(getString(R.string.st_map_radar), getString(R.string.st_map_radar_desc), { prefs.mapRadar }) { prefs.switchRadar(it); mapCard.applyRadar() }
            .toggle(getString(R.string.st_map_guidance), getString(R.string.st_map_guidance_desc), { prefs.mapGuidance }) {
                prefs.mapGuidance = it
                navBanner?.show(app.mg4dash.ui.NavBanner.shown(app.mg4dash.map.NavRepo.nav.value, isShown(Card.MAP), it))
            }
            .show { if (prefs.mapZoom != zoom || prefs.mapTheme != theme) app.mg4dash.ui.Themes.recreateSmooth(this) else refreshCards() }
    }

    /** What the energy and power cards were built with: the volts and amps, the power's scale. */
    private var builtPowerVa = false
    private var builtXpower = false

    private fun energyOptions(popup: app.mg4dash.ui.OptionsPopup) =
        app.mg4dash.cards.CardWindows.energy(this, popup, power = cardPower) { renderCharge() }

    /** The card is built with these: rebuilt at once when one changed (21/11: V / A did not show until home was built again). */
    private fun energyOptionsClosed() {
        if (prefs.energyCardPower != builtCardPower || prefs.powerVa != builtPowerVa || prefs.xpower != builtXpower) app.mg4dash.ui.Themes.recreateSmooth(this)
    }

    /**
     * The content of [f]'s cards starts below the bar ([on]) or where it was: a top padding inside each card, so the
     * cards keep their frame (17/11: the places do not move).
     */
    private fun reserveConnections(f: SlotFrame, on: Boolean) {
        val room = resources.getDimensionPixelSize(R.dimen.panel_pad) + dp(connBarDp + 6)
        // The media keeps its whole frame: the bar sits over the top of its cover, in the middle, clear of its title on the left
        val views = f.cards.mapNotNull { panels[it] }
        views.forEach { v -> run {
            val base = baseTopPad.getOrPut(v) { v.paddingTop }
            val top = if (on) maxOf(base, room) else base
            if (v.paddingTop != top) v.setPadding(v.paddingLeft, top, v.paddingRight, v.paddingBottom)
        } }
    }

    /** Called by the dock when the clock / Wi-Fi slot changes. */
    /** The profiles' generation this home was built with. */
    private var builtGeneration: Any? = null

    /** A profile switch: the new layout at once, not at the next 5 s check, without the fade (28/11). */
    private val onProfileSwitch: (app.mg4dash.system.Profiles.Profile) -> Unit = {
        runOnUiThread {
            // Only the home in front (a popup open over it: the 5 s check takes over). Not on the emulator build, whose
            // unit tests keep earlier screens registered across tests
            if (!BuildConfig.MOCK && !isFinishing && !isDestroyed && hasWindowFocus() && app.mg4dash.ui.Themes.signature(this) != themeSig && !app.mg4dash.ui.Themes.popupOpen(this)) {
                // Straight to the new layout, no fade (28/11: faster)
                app.mg4dash.ui.Themes.publish(this); recreate()
            } else if (!isFinishing && !isDestroyed && app.mg4dash.ui.Themes.signature(this) == themeSig) {
                // Same dashboard (06/12): no rebuild, what shows the driver refreshed in place (the profile tile, the
                // trips of the driver)
                if (currentPage == Dock.Page.HOME) {
                    if (isShown(Card.SHORTCUTS)) renderShortcuts()
                    homeCards.forEach { (c, h) -> if (isShown(c)) h.shown(true) }
                }
            }
        }
    }

    override fun onResume() {
        // hmi.btcall firmwares: a way back to the call screen while a call lasts, maintenance included (#213)
        if (!BuildConfig.MOCK) app.mg4dash.ui.CallBanner.attach(this)
        if (closedForMaintenance) { super.onResume(); return }
        super.onResume()
        app.mg4dash.system.StartPage.homeShown(this)
        app.mg4dash.system.Profiles.onSwitch(onProfileSwitch)
        CarBridge.setForeground(true)
        // The speed camera alerter, on every home style: this profile's switch (its card no longer decides)
        app.mg4dash.radar.RadarWarner.sync(this)
        // As the stock launcher: back in front (Home), the SAIC phone's call shrinks to its floating card (#93)
        if (!BuildConfig.MOCK) app.mg4dash.system.SaicPhone.onHome(this)
        // "policy_control" merged again with MG4Control's apps (#248), CarPlay taken out (#104)
        app.mg4dash.ui.EmbeddedApp.refreshImmersive(this)
        // MG4Dash had not started and the rescue app stepped in: say so once
        app.mg4dash.system.Rescue.notice?.let { app.mg4dash.system.Rescue.notice = null; app.mg4dash.ui.Toasts.show(this, it, long = true) }
        // #196: SAIC home just replaced, MG4Dash still to confirm as the home
        app.mg4dash.system.HomeConfirm.show(this)
        // Home layout changed in the settings: rebuild the screen
        if ((prefs.homeStyle == 1) != simpleMode || (!simpleMode && HomeSlots.layoutOf(prefs) != slotLayout) || Dock.vertical(this) != builtVertical || (builtVertical && Dock.rightSide(this) != builtRight) || prefs.shortcutsMenu != builtShortcuts || prefs.hideTitles != builtHideTitles ||
            CarBridge.heatingKey(this) != builtHeating || (!simpleMode && cardPower != builtCardPower) || (!simpleMode && prefs.cardsOff != builtCardsOff) ||
            (!simpleMode && (prefs.powerVa != builtPowerVa || prefs.xpower != builtXpower)) ||
            prefs.connectionIcons != builtConnections ||
            prefs.dockLongPress != builtDockLongPress ||
            app.mg4dash.ui.Themes.signature(this) != themeSig) { app.mg4dash.ui.Themes.recreateSmooth(this); return }
        // Map app uninstalled in the meantime (#54): back to the OpenStreetMap map
        mapAppCn?.let { if (!mapAppInstalled(it)) refreshMap() }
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
                if (isShown(Card.WEB) || webDetached) webCard?.show()
                if (isShown(Card.SHORTCUTS)) renderShortcuts()
                restoreHomeOverlays()
            }
        }
        Fullscreen.apply(this)
    }

    /** The driver's own picture behind home (images-fond), for the look shown; else the theme's colours. */
    private fun homePicture(root: View) {
        app.mg4dash.system.Backgrounds.homeDrawable(this, app.mg4dash.ui.Themes.isLight(this))?.let { root.background = it }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        if (closedForMaintenance) { super.onConfigurationChanged(newConfig); return }
        super.onConfigurationChanged(newConfig)
        // Car day / night change (auto mode): redraw with the other theme
        if (app.mg4dash.ui.Themes.signature(this) != themeSig) { app.mg4dash.ui.Themes.publish(this); app.mg4dash.ui.Themes.recreateSmooth(this) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (closedForMaintenance) { super.onWindowFocusChanged(hasFocus); return }
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) { Fullscreen.focusBack(this); Fullscreen.homeFocused(this) }
    }


    override fun onPause() {
        app.mg4dash.ui.CallBanner.pause(this)
        if (closedForMaintenance) { super.onPause(); return }
        super.onPause()
        activeInlinePage = null
        pageDeck?.onHostPause()
        app.mg4dash.system.Profiles.offSwitch(onProfileSwitch)
        setAwake(null)
        app.mg4dash.ui.DataAlert.detach(this)
        CarBridge.setForeground(false)
        // (the map's full screen is no longer left here: the bar does it when opening a page, and
        // a rebuild (theme) or the map app taking over must not leave it)
        if (!simpleMode) mapCard.onPause()
        webCard?.pauseHome()
        handler.removeCallbacksAndMessages(null)
    }

    /** Home no longer in sight (a page, another app): the keyboard over it for the web app's page goes too. */
    override fun onStop() {
        if (closedForMaintenance) { super.onStop(); return }
        pageDeck?.onHostStop()
        // The detached window rests only when home is out of sight: home pauses as soon as its page is touched
        floatWeb?.rest()
        webCard?.closeKeyboard()
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // The microphone asked by the voice memos card on its first recording
        if (requestCode == app.mg4dash.memo.MemoRecorder.PERMISSION_REQUEST)
            app.mg4dash.memo.MemoRecorder.permissionResult(this, grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }

    /** HOME pressed while already home: nothing is recreated, the map goes back to its widget size. */
    override fun onNewIntent(intent: Intent?) {
        if (closedForMaintenance) { super.onNewIntent(intent); return }
        super.onNewIntent(intent)
        val wantsPage = intent?.getStringExtra(EXTRA_PAGE) != null
        // Home key or inline page routing: close open overlays, dialogs and edit mode
        if (intent?.hasCategory(Intent.CATEGORY_HOME) == true || wantsPage) {
            app.mg4dash.ui.ShortcutsPanel.closeAll()
            // Every settings window, popup and menu closes too (24/11), and a chrono run stops as with Cancel
            app.mg4dash.ui.Dialogs.closeAll()
            app.mg4dash.chrono.ChronoEngine.home()
            // The edit mode closes as with Done (29/11), unless this intent opens it
            if (intent?.getBooleanExtra(app.mg4dash.ui.CardsEditor.EXTRA_EDIT, false) != true) app.mg4dash.ui.CardsEditor.finish(this)
            if (!wantsPage) showPage(Dock.Page.HOME)
        }
        if (!simpleMode) setMapFullscreen(false)
        val wantsTour = intent?.getBooleanExtra(app.mg4dash.ui.Tutorial.EXTRA_SHOW, false) == true
        val wantsEdit = intent?.getBooleanExtra(app.mg4dash.ui.CardsEditor.EXTRA_EDIT, false) == true
        if (wantsTour || wantsEdit) showPage(Dock.Page.HOME)
        openRequestedPage(intent)
        if (wantsTour) window.decorView.post { app.mg4dash.ui.Tutorial.show(this) }
        if (wantsEdit) {
            if (simpleMode && prefs.homeStyle != 1) app.mg4dash.ui.CardsEditor.reopen = true
            else window.decorView.post { editCards() }
        }
    }

    // The home never closes: back returns to Home from an inline page, or does nothing on Home
    @Deprecated("Accueil : retour sans effet")
    @android.annotation.SuppressLint("MissingSuperCall")
    override fun onBackPressed() {
        if (!closedForMaintenance && currentPage != Dock.Page.HOME) { showPage(Dock.Page.HOME); return }
    }

    // ── Carte ────────────────────────────────────────────────────────────────

    private fun renderLocation(loc: Location?, s: VehicleState) {
        b.mapEmpty.visibility = if (isShown(Card.MAP) && (loc == null || !mapCard.available)) View.VISIBLE else View.GONE
        if (!mapCard.available) b.mapEmpty.text = getString(R.string.map_unavailable)
        val speed = s.speedKmh?.takeIf { it >= 0f } ?: loc?.takeIf { it.hasSpeed() }?.speed?.times(3.6f)
        b.mapSpeed.put(speed?.let { app.mg4dash.system.Units.speedText(this, it) } ?: "— ${app.mg4dash.system.Units.speedUnit(this)}")
        b.mapInfo.put(listOfNotNull(
            loc?.takeIf { it.hasBearing() }?.let { getString(R.string.heading, LocationRepo.cardinal(it.bearing)) },
            loc?.takeIf { it.hasAltitude() }?.let { getString(R.string.altitude, Math.round(it.altitude).toInt()) },
        ).joinToString(" · "))
        loc?.let { mapCard.update(it) }
    }

    // ── Dock ─────────────────────────────────────────────────────────────────

    private fun buildDock() {
        // Vertical bar (option, all screens): the fog light button sits on it,
        // the top left widgets no longer need to leave room for it.
        if (Dock.vertical(this)) {
            columnsRow.let { row ->
                (row.layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
            }
        }
        Dock.mount(this, b.root as LinearLayout, b.dock, Dock.Page.HOME)
        builtVertical = Dock.vertical(this)
        builtRight = Dock.rightSide(this)
        builtShortcuts = prefs.shortcutsMenu
        builtHideTitles = prefs.hideTitles
        builtHeating = CarBridge.heatingKey(this)
        builtDockLongPress = prefs.dockLongPress
    }

    private var builtVertical = false
    /** Side of the vertical bar and shortcuts menu setting the screen was built with (a change in the settings rebuilds it). */
    private var builtRight = false
    private var builtShortcuts = true
    private var builtHideTitles = false
    private var builtHeating = 0
    private var builtDockLongPress = true


    // ── Clim ─────────────────────────────────────────────────────────────────

    private var heatSeatL: android.widget.FrameLayout? = null
    private var heatSeatR: android.widget.FrameLayout? = null
    private var heatWheel: android.widget.FrameLayout? = null

    /**
     * Heated seats and steering wheel (equipped versions): three buttons centred on the top line of the
     * climate widget, which no longer has a title. Seat: a touch = next level; wheel: on / off.
     */
    private fun buildHeating() {
        if (!CarBridge.heatingShown(this)) return
        val header = b.climHeader
        header.visibility = View.VISIBLE
        (header.getChildAt(0)).visibility = View.GONE   // titre
        header.gravity = Gravity.CENTER
        val d = resources.displayMetrics.density
        fun chip(icon: Int, mirror: Boolean, onClick: () -> Unit) = android.widget.FrameLayout(this).apply {
            // Soft: heating is lit in its own warm colour
            val soft = Soft.on(context)
            setBackgroundResource(if (soft) R.drawable.bg_chip_heat else R.drawable.bg_chip); isClickable = true; isFocusable = true
            addView(ImageView(this@MainActivity).apply {
                setImageResource(icon); isDuplicateParentStateEnabled = true; if (mirror) scaleX = -1f
                imageTintList = androidx.core.content.ContextCompat.getColorStateList(this@MainActivity, if (soft) R.color.chip_text_heat else R.color.chip_text)
            }, android.widget.FrameLayout.LayoutParams((36 * d).toInt(), (36 * d).toInt(), Gravity.CENTER))
            // Seat level (1 to 3), small, at the top right
            addView(TextView(this@MainActivity).apply {
                tag = "level"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); setTextColor(color(R.color.lit_icon))
                typeface = app.mg4dash.ui.Fonts.medium
            }, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { rightMargin = (8 * d).toInt() })
            setOnClickListener { onClick() }
        }
        // Only what the car has (a wheel without seats, seats without a wheel)
        val seats = CarBridge.seatsShown(this); val wheel = CarBridge.wheelShown(this)
        heatSeatL = if (seats) chip(R.drawable.ic_seat_heat_0, false) { CarBridge.stepSeatHeat(true) } else null
        heatWheel = if (wheel) chip(R.drawable.ic_wheel_heat, false) { CarBridge.toggleWheelHeat() } else null
        heatSeatR = if (seats) chip(R.drawable.ic_seat_heat_0, true) { CarBridge.stepSeatHeat(false) } else null
        listOfNotNull(heatSeatL, heatWheel, heatSeatR).forEachIndexed { i, v ->
            header.addView(v, LinearLayout.LayoutParams((96 * d).toInt(), (40 * d).toInt()).apply { if (i > 0) leftMargin = (10 * d).toInt() })
        }
    }

    private fun renderHeating(s: VehicleState) {
        fun paint(v: android.widget.FrameLayout?, level: Int?, showLevel: Boolean) {
            v ?: return
            v.isSelected = (level ?: 0) > 0
            // Seat: 0 to 3 heat waves drawn above the seat according to the level
            if (showLevel) (v.getChildAt(0) as? ImageView)?.putImage(when (level) { 1 -> R.drawable.ic_seat_heat_1; 2 -> R.drawable.ic_seat_heat_2; 3 -> R.drawable.ic_seat_heat_3; else -> R.drawable.ic_seat_heat_0 })
        }
        paint(heatSeatL, s.seatHeatL, true); paint(heatSeatR, s.seatHeatR, true); paint(heatWheel, s.wheelHeat, false)
    }

    private fun wireClimate() {
        buildHeating()
        b.climPower.setOnClickListener { CarBridge.togglePower() }
        // Long press: keep climate on, if enabled in the settings
        b.climPower.setOnLongClickListener { if (prefs.climateHoldEnabled) { app.mg4dash.climate.ClimateHoldPanel.show(this); true } else false }
        repeatOnHold(b.tempDown) { CarBridge.stepTemp(-1) }
        // Fan centred between the temperature − / + buttons and the air flow (#34): the
        // temperature row is taller than its buttons (large number + outside); the extra below the buttons
        // is added above the air flow for equal gaps from button to button
        (b.tempDown.parent as View).addOnLayoutChangeListener { row, _, top, _, bottom, _, _, _, _ ->
            // In a band (Grand affichage) the air flow is on its own line below: no extra
            val extra = if (climateBand != null) 0 else ((bottom - top - b.tempDown.height) / 2).coerceAtLeast(0)
            val lp = b.climDirRow.layoutParams as android.widget.LinearLayout.LayoutParams
            if (lp.topMargin != extra) row.post { lp.topMargin = extra; b.climDirRow.layoutParams = lp }
        }
        repeatOnHold(b.tempUp) { CarBridge.stepTemp(1) }
        // Fan: below speed 1 the climate stops; long press − = minimum, long press + = maximum
        b.fanDown.setOnClickListener {
            val s = CarBridge.state.value
            // Climate off: − does nothing (lowering the speed turned it back on, #34)
            if (s.hvacOn != true) return@setOnClickListener
            if (s.autoOn != true && (s.fanSpeed ?: 0) <= VehicleState.FAN_MIN) CarBridge.togglePower()
            else CarBridge.stepFan(-1)
        }
        b.fanUp.setOnClickListener { CarBridge.stepFan(1) }
        b.fanDown.setOnLongClickListener { if (CarBridge.state.value.hvacOn == true) CarBridge.stepFan(VehicleState.FAN_MIN - (CarBridge.state.value.fanSpeed ?: VehicleState.FAN_MIN)); true }
        b.fanUp.setOnLongClickListener {
            val cur = CarBridge.state.value.fanSpeed ?: VehicleState.FAN_MIN
            CarBridge.stepFan(VehicleState.FAN_MAX - cur); true
        }
        b.chipAuto.setOnClickListener { CarBridge.toggleAuto() }
        app.mg4dash.climate.AutoAirVolume.attach(this, b.chipAuto)
        app.mg4dash.climate.AcCycle.attach(b.chipAc)
        b.chipEco.setOnClickListener { CarBridge.toggleEco() }
        if (!CarBridge.ecoShown) b.chipEco.visibility = View.GONE
        b.chipRecirc.setOnClickListener { CarBridge.toggleRecirc() }
        // Air direction: windscreen, face and feet combine (at least one outlet stays active)
        listOf(b.chipFace to 0, b.chipFeet to 1, b.chipScreen to 2).forEach { (chip, i) ->
            chip.setOnClickListener {
                val parts = VehicleState.flowParts(CarBridge.state.value.fanDirection)?.copyOf() ?: booleanArrayOf(false, false, false)
                parts[i] = !parts[i]
                VehicleState.flowDirection(parts)?.let { CarBridge.setFanDirection(it) }
            }
        }
        // The whole temperature area between − and + (20/11: not only the number), its full height: a touch opens the
        // climate page, a long press the climate's settings (calibration of the displayed temperature)
        val tempZone = b.temp.parent as LinearLayout
        tempZone.minimumHeight = b.tempDown.layoutParams.height
        listOf<View>(tempZone, b.temp, b.climInside, b.climOutside).forEach { v ->
            v.setOnClickListener { startActivity(Intent(this, ClimateActivity::class.java)) }
            v.setOnLongClickListener { climateSettings(); true }
        }
        // The fan's icon and number below it too
        listOf<View>(b.fanIcon, b.fanValue).forEach { it.setOnLongClickListener { climateSettings(); true } }
    }

    /** The climate's settings: the calibration of the displayed temperature. */
    /** A long press on the temperature or the fan: the climate card's options, as a long press on the card. */
    private fun climateSettings() {
        homeCards[Card.CLIMATE]?.let { h -> h.options(app.mg4dash.ui.OptionsPopup(this, getString(Card.CLIMATE.label), Card.CLIMATE.icon))?.show { h.optionsClosed() } }
    }

    private fun powerOptions(popup: app.mg4dash.ui.OptionsPopup) = app.mg4dash.cards.CardWindows.power(this, popup)

    /** XPower changes the power's scale: the card is built again. */
    private fun powerOptionsClosed() { if (prefs.xpower != builtXpower) app.mg4dash.ui.Themes.recreateSmooth(this) }

    /** The media card's options, here and on the Simple home. */
    internal fun mediaOptions() = app.mg4dash.cards.CardWindows.media(this,
        changed = { if (simpleMode) simple?.renderMedia(MediaHub.now.value) else renderMedia(MediaHub.now.value) },
        lyrics = { if (simpleMode) simple?.mediaLyrics?.refresh() else mediaLyrics?.refresh() })

    /** The shortcuts card's options (24/11): Home Assistant, which its shortcuts use. */
    private fun shortcutsOptions(popup: app.mg4dash.ui.OptionsPopup): app.mg4dash.ui.OptionsPopup =
        popup.action(getString(R.string.st_ha_settings), getString(R.string.st_ha_desc), getString(R.string.opt_open)) {
            app.mg4dash.settings.SettingsActivity.openHa(this)
        }

    private fun climateOptions(popup: app.mg4dash.ui.OptionsPopup) = app.mg4dash.cards.CardWindows.climate(this, popup) { renderClimate(CarBridge.state.value) }

    /** The seats' and wheel's buttons follow the setting at once. */
    private fun climateOptionsClosed() { if (prefs.heatedSeats != builtHeatedSeats) app.mg4dash.ui.Themes.recreateSmooth(this) }
    private var builtHeatedSeats = 0

    /** Press = one step; hold = repeat every 350 ms. */
    private fun repeatOnHold(view: View, action: () -> Unit) {
        val repeat = object : Runnable {
            override fun run() { action(); handler.postDelayed(this, 350) }
        }
        view.setOnTouchListener { v, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { v.isPressed = true; action(); handler.postDelayed(repeat, 500) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; handler.removeCallbacks(repeat) }
            }
            true
        }
    }

    private fun renderClimate(s: VehicleState) {
        renderHeating(s)
        val on = s.hvacOn == true
        val known = s.connected && s.hvacOn != null
        b.climPower.isSelected = on
        b.climPower.putTint(color(if (on) R.color.lit_icon else R.color.idle_icon))
        b.temp.put(if (on || s.driverTemp != null) VehicleState.tempLabel(s.driverTemp) else getString(R.string.no_data))
        b.temp.setTextColor(color(if (on) R.color.text_value else R.color.text_disabled))
        renderClimateFx(s)
        // The temperature inside, if a source was chosen for it (#251): a line of its own where the card has the height,
        // else before the outside one, both in short words
        val inside = insideText.takeIf { !s.calibrating }
        val joined = inside != null && !insideOwnLine()
        b.climInside.visibility = if (inside != null && !joined) View.VISIBLE else View.GONE
        b.climInside.put(inside?.let { getString(R.string.cl_inside, it) })
        b.climOutside.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (joined) 22f else 24f)
        val dot = if (joined) " · " else "  ·  "
        // With the outside temperature, the mode as the shortcut tile shows it: heating or cooling (#122)
        val mode = if (s.calibrating) null else app.mg4dash.ui.ShortcutTiles.climateMode(this, s)
        val outsideText = when {
            s.calibrating -> getString(R.string.cl_calibrating)
            joined -> listOfNotNull(getString(R.string.cl_in, inside), s.outsideTemp?.let { getString(R.string.cl_out, "${Math.round(it)}°") }).joinToString(dot)
            else -> s.outsideTemp?.let { getString(R.string.cl_outside, Math.round(it)) } ?: ""
        }
        b.climOutside.put(if (mode == null) outsideText else android.text.TextUtils.concat(outsideText, if (outsideText.isEmpty()) "" else dot,
            app.mg4dash.ui.ShortcutTiles.modeText(this, mode, b.climOutside.currentTextColor, b.climOutside.textSize.toInt())))
        // In AUTO mode the car reports a meaningless speed (often the maximum):
        // show "AUTO" and a greyed gauge rather than a misleading level.
        val auto = on && s.autoOn == true
        // Neutral air shown (the option, or close to outside): the fan bar in its colour, not blue (05/12)
        val shownTone = homeAirTone?.let { app.mg4dash.climate.AirTone.shown(it, prefs.airNeutral) }
            ?: app.mg4dash.climate.AirTone.NEUTRAL.takeIf { prefs.airNeutral }
        val neutralAir = app.mg4dash.climate.AirTone.fanBarNeutral(shownTone)
        val neutralColour = app.mg4dash.showroom.AirFlow.colour(app.mg4dash.climate.AirTone.NEUTRAL, app.mg4dash.ui.Themes.isLight(this))
        b.fanGauge.onColor = when {
            auto -> color(R.color.text_disabled)
            neutralAir -> neutralColour
            else -> color(R.color.fan)
        }
        // The spinning fan beside it too (05/12)
        b.fanIcon.imageTintList = android.content.res.ColorStateList.valueOf(if (neutralAir) neutralColour else color(R.color.fan_icon))
        b.fanGauge.value = if (on && !auto) (s.fanSpeed ?: 0) else 0
        spinFan(on && (auto || (s.fanSpeed ?: 0) > 0))
        // In AUTO the gauge gives way to "AUTO · flow" centred between the fan and the + (#34): "AUTO"
        // next to an empty gauge touched the + on the car
        b.fanGauge.visibility = if (auto) View.GONE else View.VISIBLE
        // AUTO: "fan AUTO · flow" grouped and centred between − and + (#34, idea from mquiambao00)
        b.fanSpaceL.visibility = if (auto) View.VISIBLE else View.GONE
        b.fanSpaceR.visibility = if (auto) View.VISIBLE else View.GONE
        (b.fanIcon.layoutParams as android.widget.LinearLayout.LayoutParams).let { lp ->
            val m = ((if (auto) 0 else 20) * resources.displayMetrics.density).toInt()
            if (lp.leftMargin != m) { lp.leftMargin = m; b.fanIcon.layoutParams = lp }
        }
        (b.fanValue.layoutParams as android.widget.LinearLayout.LayoutParams).let { lp ->
            val w = if (auto) android.widget.LinearLayout.LayoutParams.WRAP_CONTENT else (48 * resources.displayMetrics.density).toInt()
            val ml = ((if (auto) 10 else 0) * resources.displayMetrics.density).toInt()
            if (lp.width != w || lp.leftMargin != ml) { lp.width = w; lp.leftMargin = ml; b.fanValue.layoutParams = lp }
        }
        b.fanValue.gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
        // Automatic text size unusable with a free width: off in AUTO
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeWithDefaults(b.fanValue,
            if (auto) androidx.core.widget.TextViewCompat.AUTO_SIZE_TEXT_TYPE_NONE else androidx.core.widget.TextViewCompat.AUTO_SIZE_TEXT_TYPE_UNIFORM)
        b.fanValue.put(when {
            !on -> "0"   // like the empty gauge (#34)
            auto -> listOfNotNull(getString(R.string.chip_auto), s.autoAirVolume?.let { getString(listOf(R.string.cl_level_high, R.string.cl_level_medium, R.string.cl_level_low)[it.coerceIn(0, 2)]) })
                .joinToString("  ·  ")
            else -> s.fanSpeed?.toString() ?: "—"
        })
        b.fanValue.setTextColor(color(if (auto) R.color.fan else if (on) R.color.text_value else R.color.text_disabled))
        b.fanValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (auto) 20f else if (!on) 16f else 20f)
        b.chipAuto.isSelected = s.autoOn == true
        // AUTO flow shows on the fan line: no more bars in the button (#34)
        getString(R.string.chip_auto).let { w -> if (b.chipAuto.text.toString() != w) b.chipAuto.text = w }
        b.chipAc.isSelected = s.acOn == true
        app.mg4dash.climate.AcCycle.paint(b.chipAc)
        // Recirculation: 0 = recirculated, 1 = outside, 2 = auto (the car chooses; real state read separately if it exists)
        val autoRecirc = s.recirc == 2
        val inner = if (autoRecirc) actualRecirc else s.recirc == 0
        b.chipRecirc.isSelected = autoRecirc   // highlighted only in auto mode; no blinking during the change
        b.chipRecircIcon.putImage(if (inner == true) R.drawable.ic_air_recirc else R.drawable.ic_air_outside)
        b.chipRecircAuto.visibility = if (autoRecirc) View.VISIBLE else View.GONE
        // Air direction; in AUTO mode the car chooses it
        b.chipEco.isSelected = s.ecoOn == true
        val parts = VehicleState.flowParts(s.fanDirection)
        // Climate off: the car keeps the last direction, but nothing blows (#34)
        b.chipFace.isSelected = on && parts?.get(0) == true
        b.chipFeet.isSelected = on && parts?.get(1) == true
        b.chipScreen.isSelected = on && parts?.get(2) == true
        listOf(b.tempDown, b.tempUp, b.fanDown, b.fanUp, b.chipAuto, b.chipAc, b.chipEco, b.chipRecirc,
            b.chipFace, b.chipFeet, b.chipScreen, b.climPower)
            .forEach { it.isEnabled = known }
        b.climateCard.alpha = if (known) 1f else 0.6f
    }


    /** The temperature inside as written ("21°"); null: no source chosen for it, nothing shown (#251). */
    private var insideText: String? = null
    /** The climate card in sight on this home: what starts and stops the readings of the temperature inside. */
    private val climateShown = MutableStateFlow(false)

    /**
     * Height for a third line under the set temperature: not in Grand affichage, nor with the bottom bar, the heated
     * seats' line or the connection icons in the card.
     */
    private fun insideOwnLine() = !slotLayout.big && builtVertical && !CarBridge.heatingShown(this) && connFrame?.cards?.contains(Card.CLIMATE) != true

    /** Recirculation really active (HVAC_RECIRC_ON), read every 5 s; null if the car does not provide it. */
    @Volatile private var actualRecirc: Boolean? = null

    // ── Energy ───────────────────────────────────────────────────────────────

    /** Height of the power card's battery bar, unplugged (start marker included). */
    private var gaugeHeight = 0

    private fun renderEnergy(s: VehicleState, avg: Float?) {
        // The % shown (true SOC with its option on), the trip's start in the same scale
        val shown = app.mg4dash.system.TrueSocStore.shown(s)
        val batteryText = VehicleState.socLabel(s) ?: "— %"
        b.batteryGauge.currentBubble = false   // the large % is just above
        b.batteryGauge.soc = shown ?: 0f
        b.batteryGauge.tripStart = app.mg4dash.system.TrueSocStore.tripStart()
        b.batteryGauge.charging = VehicleState.isCharging(s.chargeStatus)
        blinkPlug(app.mg4dash.system.TrueSocStore.shownPercent(s))
        val rangeText = s.rangeKm?.let { app.mg4dash.system.Units.distText(this, it.toFloat()) } ?: "— ${app.mg4dash.system.Units.distUnit(this)}"
        // Power card (#29): units half the size of the numbers
        b.battery.put(if (cardPower) halfUnit(batteryText) else batteryText)
        // Power card (#29): range from the consumption chosen with a tap on the kWh/100
        b.range.put(if (cardPower) powerRange(s) else rangeText)
        b.consumption.put(avg?.let { app.mg4dash.system.Units.consText(this, it) } ?: "—")
        b.consAvgLabel.put(getString(if (app.mg4dash.system.Units.miles(this)) R.string.cons_avg_mi else R.string.cons_avg))
        b.driveMode.put(VehicleState.driveModeLabel(s.driveMode))
        b.kersGauge.value = if (s.onePedal == 1) 4 else VehicleState.regenGauge(s.regenLevel)
        b.kersLabel.put(VehicleState.regenLabel(s.regenLevel, s.onePedal))
        // Charge state: values found in the stock launcher, not yet confirmed on the
        // vehicle; only "charging" is shown when a remaining time is provided.
        val remain = s.chargeRemainMin
        val discharge = VehicleState.isDischargeMode(s.chargeStatus)
        b.chargeState.put(when {
            !VehicleState.isPlugged(s.chargeStatus) -> ""
            VehicleState.isCharging(s.chargeStatus) && remain != null && remain in 1..2000 ->
                getString(R.string.charging_eta, remain / 60, remain % 60)
            else -> VehicleState.chargeStatusLabel(s.chargeStatus)
        })
        b.chargeState.setTextColor(color(if (discharge) R.color.accent_heat else R.color.accent_energy))
        // Button as on the stock launcher: inactive with the cable unplugged, and switches
        // automatically to "V2L" when a discharge adapter is plugged in.
        b.chargeAction.isEnabled = VehicleState.isPlugged(s.chargeStatus)
        // "Power" card: the charge / V2L line only appears with the cable plugged in (#29)
        if (cardPower) {
            val plugged = VehicleState.isPlugged(s.chargeStatus)
            (b.chargeState.parent as View).visibility = if (plugged) View.VISIBLE else View.GONE
            // Cable plugged in: the charge line takes the place, the plug under the km disappears
            b.rangePlug.visibility = View.GONE
            // ... and so does the trip start marker: the bar moves up under the numbers, the km
            // stay aligned with the % without the charge button pushing them (#29)
            if (plugged) b.batteryGauge.tripStart = null
            val lp = b.batteryGauge.layoutParams as LinearLayout.LayoutParams
            if (gaugeHeight == 0) gaugeHeight = lp.height
            val want = if (plugged) (26 * resources.displayMetrics.density).toInt() else gaugeHeight
            if (lp.height != want) { lp.height = want; b.batteryGauge.layoutParams = lp }
        }
        b.chargeAction.visibility = if (CarBridge.chargeControl) View.VISIBLE else View.GONE
        b.chargeAction.setBackgroundResource(if (discharge) R.drawable.bg_chip_heat else R.drawable.bg_chip)
        b.chargeAction.setTextColor(androidx.core.content.ContextCompat.getColorStateList(this, if (discharge) R.color.chip_text_heat else R.color.chip_text))
        b.chargeAction.isSelected = app.mg4dash.ui.ChargeButton.stops(s)
        b.chargeAction.put(app.mg4dash.ui.ChargeButton.label(this, s))
        placeChargeOnBar(VehicleState.isPlugged(s.chargeStatus))
        renderCharge(s)
    }

    /** The energy card during a charge or V2L (design A1, 01/12/2026): the live curve in place of its rows. */
    private var chargeMount: app.mg4dash.ui.ChargeCardMount? = null
    private fun renderCharge(s: VehicleState = CarBridge.state.value) {
        if (simpleMode) return
        val m = chargeMount ?: app.mg4dash.ui.ChargeCardMount(this, b.energyCard) { listOf(chargeOverlay) }.also { chargeMount = it }
        val was = m.active
        m.update(app.mg4dash.energy.ChargeLog.live.value, s)
        // Back to the card as it was: drawn again from the car's state
        if (was && !m.active) renderEnergy(s, ConsumptionEstimator.average.value)
    }

    /**
     * The charge line on the bar's own line (#29): the time on the left of the icons, on two lines when one is too
     * wide, the button on the right. Room short (every icon shown): both go over the icons, the time on a solid
     * background. The card never moves down, so the trip start marker stays under the battery bar.
     */
    private var chargeOverlay: LinearLayout? = null
    private fun placeChargeOnBar(plugged: Boolean) {
        val ev = panels[Card.ENERGY] ?: return
        val bar = connections
        val f = connFrame
        val on = cardPower && plugged && f != null && f.shown == Card.ENERGY && bar != null && bar.parent === f.box &&
            f.slot.size.form == HomeSlots.Size.SMALL   // only the small places: the others have room under the bar (#29, 23/11)
        val rowV = b.chargeState.parent.let { if (it === chargeOverlay) chargeRow!! else it as LinearLayout }
        chargeRow = rowV
        val title = rowV.getChildAt(0)
        if (on) {
            if (bar!!.width == 0 || ev.width == 0) { ev.post { renderEnergy(CarBridge.state.value, ConsumptionEstimator.average.value) }; return }
            if (!chargeOnBar) chargeTitleVis = title.visibility
            chargeOnBar = true
            // The card exactly as unplugged (23/11): the same room kept for the bar, the emptied charge row gone,
            // so the %, the km and the battery bar never move when plugging in
            reserveConnections(f!!, true)
            title.visibility = View.GONE
            val btnH = b.chargeAction.layoutParams.height
            rowV.visibility = View.GONE
            // The room under the bar kept: the trip start marker stays (#29, 23/11)
            b.batteryGauge.tripStart = app.mg4dash.system.TrueSocStore.tripStart()
            (b.batteryGauge.layoutParams as LinearLayout.LayoutParams).let { g -> if (gaugeHeight != 0 && g.height != gaugeHeight) { g.height = gaugeHeight; b.batteryGauge.layoutParams = g } }
            // Over the bar: an overlay in the place, above the icons
            val box = f!!.box
            val ov = chargeOverlay ?: LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }.also { chargeOverlay = it }
            if (b.chargeState.parent !== ov) {
                (b.chargeState.parent as? android.view.ViewGroup)?.removeView(b.chargeState)
                (b.chargeAction.parent as? android.view.ViewGroup)?.removeView(b.chargeAction)
                ov.removeAllViews()
                ov.addView(b.chargeState, LinearLayout.LayoutParams(-2, -2))
                ov.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                ov.addView(b.chargeAction, LinearLayout.LayoutParams(-2, btnH))
            }
            if (ov.parent !== box) { (ov.parent as? android.view.ViewGroup)?.removeView(ov); box.addView(ov) }
            ov.elevation = bar.elevation + dp(1)
            val barTop = (bar.layoutParams as android.widget.FrameLayout.LayoutParams).topMargin
            ov.layoutParams = android.widget.FrameLayout.LayoutParams(-1, btnH, Gravity.TOP).apply {
                topMargin = barTop - (btnH - dp(connBarDp)) / 2
                leftMargin = ev.left + ev.paddingLeft; rightMargin = box.width - ev.right + ev.paddingRight
            }
            // One line if it fits left of the icons, else two; still too wide: over the icons, on a solid background
            val st = b.chargeState
            st.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
            val full = st.text.toString().replace("\n", " · ")
            val room = bar.left - ev.left - ev.paddingLeft - dp(10)
            val p = android.graphics.Paint(st.paint)
            fun w(t: String, sp: Float) = t.split("\n").maxOf { p.apply { textSize = sp * resources.displayMetrics.scaledDensity }.measureText(it) }
            val split = full.replace(" · ", "\n").replace(", ", ",\n").replace(" : ", " :\n").replace(": ", ":\n")
            // No natural break: at the space nearest the middle
            val two = if ("\n" in split || ' ' !in full) split
                else full.indices.filter { full[it] == ' ' }.minBy { kotlin.math.abs(it - full.length / 2) }.let { full.substring(0, it) + "\n" + full.substring(it + 1) }
            val (text, sp) = when {
                w(full, 19f) <= room -> full to 19f
                w(two, 17f) <= room -> two to 17f
                else -> two to 16f
            }
            if (st.text.toString() != text) st.text = text
            st.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            st.maxLines = 2; st.setLineSpacing(0f, 0.92f)
            st.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            val over = w(text, sp) > room
            st.background = if (!over) null else android.graphics.drawable.GradientDrawable().apply {
                setColor(app.mg4dash.ui.Themes.attr(this@MainActivity, R.attr.mgPanel, 0xFF000000.toInt())); cornerRadius = dp(8).toFloat()
            }
            st.setPadding(0, 0, if (over) dp(10) else 0, 0)
        } else if (chargeOnBar) {
            chargeOnBar = false
            chargeOverlay?.let { ov ->
                ov.removeAllViews(); (ov.parent as? android.view.ViewGroup)?.removeView(ov)
                rowV.addView(b.chargeState, 1, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_VERTICAL; rightMargin = dp(10) })
                rowV.addView(b.chargeAction, 2, LinearLayout.LayoutParams(-2, b.chargeAction.layoutParams?.height ?: dp(44)))
            }
            title.visibility = chargeTitleVis
            rowV.visibility = if (cardPower && !plugged) View.GONE else View.VISIBLE
            b.chargeState.background = null; b.chargeState.setPadding(0, 0, 0, 0); b.chargeState.maxLines = 1
            b.chargeState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            if (f != null) reserveConnections(f, true)
        }
    }
    private var chargeRow: LinearLayout? = null
    private var chargeOnBar = false
    private var chargeTitleVis = View.VISIBLE

    private fun onChargeAction() = app.mg4dash.ui.ChargeButton.press()

    // ── Media ────────────────────────────────────────────────────────────────

    private var mediaStyle: app.mg4dash.ui.MediaStyle? = null
    /** The media card's lyrics button (an option). */
    private var mediaLyrics: app.mg4dash.cards.MediaLyrics? = null
    private var shownArt: android.graphics.Bitmap? = null

    private fun wireMedia() {
        b.mediaPlay.setOnClickListener { MediaHub.playPause() }
        // Long press on play / pause: sound settings (Sound page)
        b.mediaPlay.setOnLongClickListener { startActivity(android.content.Intent(this, app.mg4dash.pages.SoundActivity::class.java)); true }
        b.mediaNext.setOnClickListener { MediaHub.next() }
        b.mediaPrev.setOnClickListener { MediaHub.previous() }
        // The chips switch the displayed source; the app only opens by touching the cover / info.
        // Source at the top left ("Radio ▾"): a touch opens the list of available sources
        listOf(b.srcRadio, b.srcMedia, b.srcAa).forEach { it.visibility = View.GONE }
        app.mg4dash.ui.SourceMenu.attach(this, b.mediaSource)
        // Its options on a long press, as the other cards (28/11): the start source and playback, from Settings
        listOf(b.mediaCard, b.mediaInfo).forEach { it.setOnLongClickListener { mediaOptions(); true } }
        b.mediaInfo.setOnClickListener {
            if (MediaHub.openCarPlayNowPlaying() || MediaHub.openServiceMediaApp()) return@setOnClickListener
            when (val t = MediaHub.tapTarget()) {
                is MediaHub.Tap.Open -> Apps.open(this, t.cn, "Media")
                MediaHub.Tap.Radio -> Apps.open(this, Apps.RADIO, "Radio")
                MediaHub.Tap.Web -> showWebPage()
                MediaHub.Tap.Nothing -> app.mg4dash.system.Log.i("Media", "media card touched: no app to open for this source")
            }
        }
    }

    private fun renderMedia(m: MediaHub.NowPlaying) {
        if (!m.available) {
            b.mediaSource.put(getString(R.string.title_media) + "  ▾")
            b.mediaTitle.put(getString(R.string.no_media))
            b.mediaArtist.put(getString(R.string.media_hint))
            b.mediaAlbum.put("")
        } else {
            b.mediaSource.put(m.source.ifEmpty { getString(R.string.title_media) } + "  ▾")
            b.mediaTitle.put(m.title.ifEmpty { m.source })
            b.mediaArtist.put(m.artist)
            b.mediaAlbum.put(m.album)
        }
        // The card's option (#36, 05/12): no cover, the card see-through as without one, title and artist kept
        val art = m.art.takeUnless { prefs.mediaHideArt }
        if (shownArt !== art) { shownArt = art; b.mediaArt.setImageBitmap(art) }
        mediaStyle?.update(art, m.packageName == "com.saicmotor.radio", m.artLogo)
        mediaStyle?.radioLines(m.analog, m.radioText)
        b.mediaArtPlaceholder.visibility = if (art == null) View.VISIBLE else View.INVISIBLE
        b.mediaPlay.putImage(if (m.playing) R.drawable.ic_pause else R.drawable.ic_play)
        // Without a picture the texts are centred: the missing bar must not keep its place
        b.mediaProgress.visibility = if (m.durationMs > 0) View.VISIBLE else if (m.art == null) View.GONE else View.INVISIBLE
        if (m.durationMs > 0) b.mediaProgress.progress = (m.positionMs * 1000 / m.durationMs).toInt()
        val controls = m.available
        b.mediaPlay.isEnabled = controls; b.mediaNext.isEnabled = controls; b.mediaPrev.isEnabled = controls
    }

    // ── Weather ──────────────────────────────────────────────────────────────


    // ── Cards ────────────────────────────────────────────────────────────────

    private fun wireCards() {
        // No Energy page on a tap (the bar has its button): it opened by mistake when aiming at the card's own touches
        b.chargeAction.setOnClickListener { onChargeAction() }
        // Hidden buttons (#15): each press restarts the 6 s display
        b.mapCenter.setOnClickListener { mapCard.recenter(LocationRepo.location.value); tintMapCenter() }
        tintMapCenter()
        // Double tap: full screen and back (#98), as over a web page or an app; no more zoom or full screen buttons
        mapCard.onDoubleTap = { if (floatMap != null) { if (mapDetached) attachMap() else detachMap() } else setMapFullscreen(hiddenForMap == null) }
        applyMapButtons()
    }

    // ── Map or shortcuts ─────────────────────────────────────────────────────

    private var shortcutsPage = 0

    /** Fan running: the icon turns slowly, whatever the speed (#34). */
    private var fanSpin: android.animation.ObjectAnimator? = null
    private fun spinFan(on: Boolean) {
        if (on == (fanSpin != null)) return
        if (on) fanSpin = android.animation.ObjectAnimator.ofFloat(b.fanIcon, View.ROTATION, 0f, 360f).apply {
            duration = 3000; repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator(); start()
        } else { fanSpin?.cancel(); fanSpin = null; b.fanIcon.rotation = 0f }
    }

    /** Plug icon under the range: blinks gently below 30 %, faster below 15 % (#29). */
    private var plugBlink: android.animation.ObjectAnimator? = null
    private var plugBlinkMs = 0L
    private fun blinkPlug(soc: Int?) {
        val ms = when { soc == null -> 0L; soc < 15 -> 500L; soc < 30 -> 1400L; else -> 0L }
        if (ms == plugBlinkMs) return
        plugBlinkMs = ms
        val plug: View = b.rangePlug
        plugBlink?.cancel(); plugBlink = null; plug.alpha = 1f
        if (ms > 0) plugBlink = android.animation.ObjectAnimator.ofFloat(plug, View.ALPHA, 1f, 0.15f).apply {
            duration = ms; repeatCount = android.animation.ValueAnimator.INFINITE; repeatMode = android.animation.ValueAnimator.REVERSE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator(); start()
        }
    }

    /** The heading button alone, in the top right corner (#98): the map zooms with two fingers, a double tap is full screen. */
    private fun applyMapButtons() {
        listOf(b.mapZoomIn, b.mapZoomOut, b.mapFullscreen).forEach { it.visibility = View.GONE }
        (b.mapCenter.layoutParams as android.widget.LinearLayout.LayoutParams).let { it.topMargin = 0; b.mapCenter.layoutParams = it }
        (b.mapButtons.layoutParams as android.widget.FrameLayout.LayoutParams).let {
            it.gravity = Gravity.TOP or Gravity.RIGHT; it.topMargin = dp(14); b.mapButtons.layoutParams = it
        }
    }

    /** "Recentre" button green when the map follows the car's heading, button colour when north is up. */
    private fun tintMapCenter() {
        b.mapCenter.setColorFilter(color(if (mapCard.headingUp) R.color.accent_energy else R.color.accent_action))
    }

    /** Without a data connection, the map (online tiles) gives way to consumption. */
    private fun offline(): Boolean {
        // Same signal as the weather widget (#15): no weather, or last request failed;
        // Android's "internet available" stayed true without real access.
        val w = WeatherRepo.weather.value
        return w == null || WeatherRepo.offline ||
            !app.mg4dash.system.StatusMonitor.hasInternet(this) && System.currentTimeMillis() - w.updatedAt > 3600_000L
    }

    /** Views hidden by the full screen map, with their previous visibility (null: map as a widget). */
    private var hiddenForMap: List<Pair<View, Int>>? = null
    /** Gaps above the map's place, taken off in full screen. */
    private var fullMargins: List<Pair<android.view.ViewGroup.MarginLayoutParams, Int>> = emptyList()
    /** Gaps before a place along its row (the bands, #38), taken away in full screen. */
    private val leftMargins = mutableListOf<Pair<android.view.ViewGroup.MarginLayoutParams, Int>>()
    /** Screen margins and bar margins before full screen (top, bottom), put back after. */
    private var barAlign: IntArray? = null
    /** The card's place changed with the bar's alignment, for the embedded page's layer. */
    private var barMoved = false

    /**
     * Full screen with the vertical bar (#98): the card takes the bar's height, same top and same bottom
     * (on the left, the bar rises a little higher, under MG's fog light button). The screen margin shrinks
     * by the difference and the bar's margin grows as much, so the bar stays where it is.
     */
    private fun alignToBar() {
        val bar = findViewById<View>(R.id.dock) ?: return
        val root = b.root
        if (!Dock.vertical(this) || bar.height == 0 || columnsRow.height == 0) return
        val blp = bar.layoutParams as? LinearLayout.LayoutParams ?: return
        val a = IntArray(2).also { bar.getLocationInWindow(it) }[1]
        val r = IntArray(2).also { columnsRow.getLocationInWindow(it) }[1]
        val up = (r - a).coerceIn(0, root.paddingTop)
        val down = ((a + bar.height) - (r + columnsRow.height)).coerceIn(0, root.paddingBottom)
        app.mg4dash.system.Log.i("FullScreen", "bar $a..${a + bar.height}, cards $r..${r + columnsRow.height}: up $up, down $down")
        if (up == 0 && down == 0) return
        barMoved = true
        barAlign = intArrayOf(root.paddingTop, root.paddingBottom, blp.topMargin, blp.bottomMargin)
        root.setPadding(root.paddingLeft, root.paddingTop - up, root.paddingRight, root.paddingBottom - down)
        blp.topMargin += up; blp.bottomMargin += down
        bar.layoutParams = blp
    }

    private fun unalignFromBar() {
        val m = barAlign ?: return
        barAlign = null
        barMoved = true
        val root = b.root
        root.setPadding(root.paddingLeft, m[0], root.paddingRight, m[1])
        val bar = findViewById<View>(R.id.dock) ?: return
        (bar.layoutParams as? LinearLayout.LayoutParams)?.let { it.topMargin = m[2]; it.bottomMargin = m[3]; bar.layoutParams = it }
    }

    /** Called by the bar: each of its buttons brings the map back to its widget size. */
    fun exitMapFullscreen() = setMapFullscreen(false)

    /**
     * Full screen map (issue #4): the other widgets disappear, the bar (vertical or bottom)
     * stays. HOME, a bar button or the same button bring the map back to its widget size.
     */
    private fun setMapFullscreen(on: Boolean, web: Boolean = false) {
        if (simpleMode || on == (hiddenForMap != null)) return
        // The web page (#98), otherwise the map (or its app)
        val from: View = if (web) panels[Card.WEB] ?: return else panels[Card.MAP] ?: b.mapCard
        if (on && !isShown(if (web) Card.WEB else Card.MAP)) return
        if (on) {
            // Walk up from the card to the column row, hiding everything around it
            val hidden = mutableListOf<Pair<View, Int>>()
            val margins = mutableListOf<Pair<android.view.ViewGroup.MarginLayoutParams, Int>>()
            var child: View = from
            while (child !== columnsRow) {
                val parent = child.parent as? android.view.ViewGroup ?: break
                for (i in 0 until parent.childCount) {
                    val v = parent.getChildAt(i)
                    if (v !== child && v.visibility != View.GONE) { hidden += v to v.visibility; v.visibility = View.GONE }
                }
                // A place lower down its column (or further along its row): no gap before it in full screen
                val lp = child.layoutParams as? android.view.ViewGroup.MarginLayoutParams
                if (lp != null && lp.topMargin != 0) { margins += lp to lp.topMargin; lp.topMargin = 0; child.layoutParams = lp }
                if (lp != null && slotLayout.rows && lp.leftMargin != 0 && parent !== columnsRow) { leftMargins += lp to lp.leftMargin; lp.leftMargin = 0; child.layoutParams = lp }
                child = parent
            }
            hiddenForMap = hidden
            fullMargins = margins
            alignToBar()
        } else {
            hiddenForMap?.forEach { (v, vis) -> v.visibility = vis }
            hiddenForMap = null
            fullMargins.forEach { (lp, m) -> lp.topMargin = m }
            fullMargins = emptyList()
            leftMargins.forEach { (lp, m) -> lp.leftMargin = m }
            leftMargins.clear()
            unalignFromBar()
            columnsRow.requestLayout()
        }
        syncMapPan()
        // The card's top moves with the bar's (#98): an embedded page or app gets its layer again at the new place,
        // once the new size's surface is made (on the car, the layer stayed lower than the bar's top)
        if (barMoved) {
            barMoved = false
            b.root.postDelayed({
                if (web) webCard?.moved() else mapAppView?.let { app.mg4dash.ui.EmbeddedApp.moved(it) }
            }, 600)
        }
        // App that sets its size at launch (wireless CarPlay MG4CPlay / DiPlay: the video stayed at
        // the map's size in full screen, #52): relaunch it at the new size
        if (mapAppCn?.let { relaunchOnResize(it.packageName) } == true) b.mapCard.post { rebuildMapApp() }
    }

    private fun relaunchOnResize(pkg: String) = pkg.startsWith("com.shihab.diplay")

    private fun rebuildMapApp() {
        if (currentPage != Dock.Page.HOME) { pendingRebuildMapApp = true; return }
        pendingRebuildMapApp = false
        dropMapApp()
        applyMapApp(isShown(Card.MAP) || mapDetached)
        frameOf(Card.MAP)?.let { updateToggle(it) }
    }

    /** The map's app leaves (its virtual display with it); [applyMapApp] starts it again. */
    private fun dropMapApp() {
        mapAppView?.let { app.mg4dash.ui.EmbeddedApp.release(it); b.mapCard.removeView(it) }
        mapAppView = null; mapAppCn = null
    }

    /** Map app chosen, gone or failed: the map card follows. */
    private fun refreshMap() {
        frameOf(Card.MAP)?.let { showFrame(it) } ?: applyMapApp(false)
    }

    /** Web app card (#97). */
    private var webCard: app.mg4dash.ui.WebCard? = null

    // ── Web app detached over home (trial) ──────────────────────────────

    /** The web app's panel itself, and its placeholder in a card while it lives over home ("Detached window" chosen). */
    private var webPanel: View? = null
    private val webHole by lazy { android.widget.FrameLayout(this) }
    /** "Detached window" chosen for a double tap in the edit mode: the web app's panel over home, docked or detached. */
    private var floatWeb: app.mg4dash.ui.FloatWindow? = null
    private val webDetached get() = floatWeb?.floating == true

    /** The cards' area, in the content's coordinates: where the window may go, the bar left free. */
    private fun cardsArea(): android.graphics.Rect {
        val content = findViewById<View>(android.R.id.content)
        val a = IntArray(2).also { columnsRow.getLocationInWindow(it) }
        val c = IntArray(2).also { content.getLocationInWindow(it) }
        val l = a[0] - c[0]; val t = a[1] - c[1]
        return android.graphics.Rect(l, t, l + columnsRow.width, t + columnsRow.height)
    }

    /**
     * The web app's panel where the edit mode's choice wants it: in its card (fixed full screen, as before), or over home
     * ([app.mg4dash.ui.FloatWindow]) with a placeholder in its card, so that detaching it and putting it back never
     * takes the page off the window (it went on loading again, ~10 s of black on the car). The page starts again
     * only when the choice changes.
     */
    private fun hostWeb() {
        val panel = webPanel ?: return
        val w = webCard ?: return
        val want = prefs.webFloat && !simpleMode
        if (want && floatWeb == null) {
            w.reset()
            floatWeb = app.mg4dash.ui.FloatWindow(this, panel, webHole, bounds = { cardsArea() }, onAttach = { attachWeb() },
                onMenu = { w.menu(onMove = { floatWeb?.startMoving() }) }, onMoved = { w.moved() }, keepAwake = { w.typing },
                cards = { frames.values.map { it.box } + listOfNotNull(dockView(), floatMap?.takeIf { it.floating }?.frameView) },
                onTouched = { floatMap?.front(false); floatWeb?.front(true); webInFront = true }).also { it.open() }
            panels[Card.WEB] = webHole
        } else if (!want && floatWeb != null) {
            w.reset()
            floatWeb?.close(); floatWeb = null
            prefs.webFloating = false
            (webHole.parent as? android.view.ViewGroup)?.removeView(webHole)
            panels[Card.WEB] = panel
        }
    }

    private fun detachWhenLaidOut(n: Int, detach: () -> Unit) {
        columnsRow.postDelayed({
            if (currentPage != Dock.Page.HOME) { detach(); return@postDelayed }
            if (columnsRow.width > 0 && columnsRow.height > 0) detach() else if (n < 20) detachWhenLaidOut(n + 1, detach)
        }, if (n == 0) 0L else 250L)
    }

    /**
     * The media card touched while MG4Dash's web app plays (#36: Radio Dash opened): its page. Its window over home when
     * it is detached, else its card brought to the front of its place as a swipe would; nothing if it is nowhere.
     */
    internal fun showWebPage() {
        val fw = floatWeb
        if (fw != null && fw.floating) { floatMap?.front(false); fw.front(true); webInFront = true; return }
        val f = frames.values.firstOrNull { Card.WEB in it.cards }
        if (f == null) { app.mg4dash.system.Log.i("Media", "media card touched, web app playing: no web card on home"); return }
        if (f.shown == Card.WEB) return
        f.current = Card.WEB
        HomeSlots.setCurrent(prefs, slotLayout, f.slot.id, Card.WEB)
        showFrame(f)
    }

    /** Double tap on the web app: it leaves its card for a window over home; its place shows its other cards meanwhile. */
    private fun detachWeb() {
        if (currentPage != Dock.Page.HOME) { pendingDetachWeb = true; return }
        pendingDetachWeb = false
        val fw = floatWeb ?: return
        if (fw.floating || CardsEditor.isOpen(this)) return
        setMapFullscreen(false)
        setAwake(null)
        prefs.webFloating = true
        fw.setFloating(true)
        // Just detached: in front of the other window, for its touches too
        floatMap?.front(false); fw.front(true); webInFront = true
        applySlots()
        webCard?.let { it.visibility = View.VISIBLE; it.show() }
    }

    /** Back in its card (double tap on the window, the edit mode), shown there; its window's place is kept. */
    private fun attachWeb() {
        val fw = floatWeb ?: return
        if (!fw.floating) return
        prefs.webFloating = false
        fw.setFloating(false)
        HomeSlots.load(prefs, slotLayout, unavailable()).slotOf(Card.WEB)?.let { HomeSlots.setCurrent(prefs, slotLayout, it, Card.WEB) }
        applySlots()
    }

    // ── Map card detached over home (#98), exactly as the web app ───────────

    /** Its placeholder in a card while the map card lives over home ("Detached window" chosen for it). */
    private val mapHole by lazy { android.widget.FrameLayout(this) }
    private var floatMap: app.mg4dash.ui.FloatWindow? = null
    private val mapDetached get() = floatMap?.floating == true
    /** The web app's window was the last touched of the two (it is in front). */
    private var webInFront = true

    /** The map card (the map or the app shown in it) where the edit mode's choice wants it, as [hostWeb]. */
    private fun hostMap() {
        val want = prefs.mapFloat && !simpleMode
        if (want && floatMap == null) {
            dropMapApp()
            floatMap = app.mg4dash.ui.FloatWindow(this, b.mapCard, mapHole, bounds = { cardsArea() }, onAttach = { attachMap() },
                onMenu = { mapMenu { floatMap?.startMoving() } }, onMoved = { mapAppView?.let { app.mg4dash.ui.EmbeddedApp.moved(it) } },
                keepAwake = { false },
                cards = { frames.values.map { it.box } + listOfNotNull(dockView(), floatWeb?.takeIf { it.floating }?.frameView) },
                savedRect = { prefs.mapFloatRect }, keepRect = { prefs.mapFloatRect = it },
                onTouched = { floatWeb?.front(false); floatMap?.front(true); webInFront = false }).also { it.open() }
            panels[Card.MAP] = mapHole
        } else if (!want && floatMap != null) {
            dropMapApp()
            floatMap?.close(); floatMap = null
            prefs.mapFloating = false
            (mapHole.parent as? android.view.ViewGroup)?.removeView(mapHole)
            panels[Card.MAP] = b.mapCard
        }
    }

    /** Double tap on the map card: a window over home, as the web app; its place shows its other cards meanwhile. */
    private fun detachMap() {
        if (currentPage != Dock.Page.HOME) { pendingDetachMap = true; return }
        pendingDetachMap = false
        val fw = floatMap ?: return
        if (fw.floating || CardsEditor.isOpen(this)) return
        setMapFullscreen(false)
        setAwake(null)
        prefs.mapFloating = true
        fw.setFloating(true)
        floatWeb?.front(false); fw.front(true); webInFront = false
        applySlots()
        syncMapPan()
        cardShown(Card.MAP, true)
    }

    /** Back in its card; its window's place is kept. */
    private fun attachMap() {
        val fw = floatMap ?: return
        if (!fw.floating) return
        prefs.mapFloating = false
        fw.setFloating(false)
        fw.front(false)
        syncMapPan()
        HomeSlots.load(prefs, slotLayout, unavailable()).slotOf(Card.MAP)?.let { HomeSlots.setCurrent(prefs, slotLayout, it, Card.MAP) }
        applySlots()
    }

    /**
     * Long press on the map card (#98), as on the web app: Back (to the app shown), Move / resize when detached
     * ([onMove]), then what it shows: the OpenStreetMap map or one of the last 3 apps chosen, the one shown ticked
     * (touched again: it starts again), and Other app…, the edit mode's app picker.
     */
    private fun mapMenu(onMove: (() -> Unit)?) {
        val cn = prefs.mapApp?.let { android.content.ComponentName.unflattenFromString(it) }
        fun changed() { if (mapDetached) applyMapApp(true) else refreshMap() }
        fun use(target: android.content.ComponentName?) {
            app.mg4dash.system.Log.i("MapApp", "menu: ${target?.packageName ?: "OpenStreetMap"}")
            prefs.mapApp = target?.flattenToString(); changed()
        }
        val rows = mutableListOf<app.mg4dash.ui.CardMenu.Row>()
        val view = mapAppView
        if (cn != null && view != null) rows += app.mg4dash.ui.CardMenu.Row("←", getString(R.string.wc_web_back), null, false) {
            app.mg4dash.ui.EmbeddedApp.back(view)
        }
        if (onMove != null) rows += app.mg4dash.ui.CardMenu.Row("✥", getString(R.string.wc_web_move), null, false) { onMove() }
        rows += app.mg4dash.ui.CardMenu.Row(if (cn == null) "◉" else "○", getString(R.string.map_app_osm), null, cn == null, settings = { mapOptions() }) {
            if (cn == null) mapCard.recenter(LocationRepo.location.value) else use(null)
        }
        prefs.mapAppsRecent.mapNotNull { android.content.ComponentName.unflattenFromString(it) }.filter { mapAppInstalled(it) }.forEach { c ->
            val on = c == cn
            rows += app.mg4dash.ui.CardMenu.Row(if (on) "◉" else "○", app.mg4dash.shortcuts.Shortcuts.appLabel(this, c), null, on) {
                if (on) { app.mg4dash.system.Log.i("MapApp", "menu: ${c.packageName} again"); rebuildMapApp() } else use(c)
            }
        }
        rows += app.mg4dash.ui.CardMenu.Row("＋", getString(R.string.wc_other_app), null, false) {
            app.mg4dash.shortcuts.Shortcuts.pickApp(this, getString(R.string.map_app_pick), getString(R.string.map_app_osm)) { picked -> use(picked) }
        }
        app.mg4dash.ui.CardMenu.show(this, rows, getString(Card.MAP.label))
    }

    /** App embedded in the map widget (#41, trial) and its component. */
    private var mapAppView: android.view.ViewGroup? = null
    private var mapAppCn: android.content.ComponentName? = null

    /** If the map's app came in front of the home screen (on the main screen), bring home back in front. */
    private fun reclaimFromApp(pkg: String) {
        try {
            val am = getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager
            @Suppress("DEPRECATION")
            val top = am.getRunningTasks(1).firstOrNull() ?: return
            if (top.topActivity?.packageName == pkg && top.id != taskId) {
                am.moveTaskToFront(taskId, 0)
                app.mg4dash.system.Log.i("MapApp", "$pkg came in front of home: home brought back to front")
            }
        } catch (e: Throwable) { app.mg4dash.system.Log.w("MapApp", "reclaim: ${e.message}") }
    }

    /** One finger in from the left or right edge: the phone's projection (MG4Link). */
    private val edgeSwipe by lazy { app.mg4dash.ui.EdgeSwipe(this) }

    /**
     * Pinch on the home screen: edit mode of the cards (#97), except where the pinch zooms: the map,
     * and an app or a web page, wherever they are.
     */
    private val pinchToEdit by lazy {
        app.mg4dash.ui.PinchToEdit(this, excluded = { x, y ->
            frames.values.any { f ->
                val zooms = f.shown == Card.MAP || f.shown == Card.WEB
                val at = IntArray(2).also { f.box.getLocationInWindow(it) }
                zooms && x >= at[0] && x < at[0] + f.box.width && y >= at[1] && y < at[1] + f.box.height
            }
        }) { editCards() }
    }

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
        // The connection bar's place, when the icons are on
        val conn = if (!prefs.connectionIcons) null else CardsEditor.Connections(
            host = { HomeSlots.connectionsChoice(prefs, slotLayout).let { ch -> if (ch == HomeSlots.CONN_NONE) null else HomeSlots.connectionsSlot(ch, HomeSlots.load(prefs, slotLayout, unavailable())) } },
            set = { HomeSlots.setConnectionsChoice(prefs, slotLayout, it ?: HomeSlots.CONN_NONE) })
        CardsEditor.show(this, slotLayout, frames.values.map { CardsEditor.Target(it.slot, it.box) }, unavailable(), dockView(), mapApp, conn) { applySlots() }
    }

    /** The bar (at the bottom, or the vertical one): the edit mode puts its buttons there. */
    private fun dockView(): View? {
        if (!Dock.vertical(this)) return b.dock
        val root = b.root as android.view.ViewGroup
        fun holds(v: View): Boolean { var p: android.view.ViewParent? = columnsRow; while (p != null) { if (p === v) return true; p = p.parent }; return false }
        return (0 until root.childCount).map { root.getChildAt(it) }.firstOrNull { !holds(it) }
    }

    /** A touch outside the page or app awake put it at rest: the rest of that gesture goes nowhere (#98). */
    private var restingTouch = false

    /**
     * A touch anywhere outside the web page or the app awake (in its card, or its window over home) puts it at rest at
     * once (#98), instead of waiting for the time set. That touch does nothing else: what is under it is not pressed,
     * as a first tap outside a menu closes it. Not while typing in the page (its keyboard is outside it).
     */
    private fun outsideRest(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            restingTouch = false
            if (webCard?.typing == true) return false
            val awakeWindows = listOfNotNull(floatWeb, floatMap).filter { it.floating && it.awake && !it.moving }
            val windows = awakeWindows.filterNot { it.holds(ev) }
            val docked = awake?.takeIf { !inBox(it, ev) }
            if (windows.isEmpty() && docked == null) return false
            windows.forEach { it.rest() }
            if (docked != null) setAwake(null)
            app.mg4dash.system.Log.i("Rest", "touch outside: at rest")
            // On the other page or app awake: that touch is its own, it goes on to it
            restingTouch = awakeWindows.none { it.holds(ev) } && awake?.let { inBox(it, ev) } != true
        }
        if (!restingTouch) return false
        if (ev.actionMasked == android.view.MotionEvent.ACTION_UP || ev.actionMasked == android.view.MotionEvent.ACTION_CANCEL) restingTouch = false
        return true
    }

    /** The gesture started on a window over home, or while one is moved: not for the cards under it. */
    private var onWindow = false

    /**
     * A panel over the whole of home (Keep the climate on, an alert, the update prompt): its touches are its own (#26:
     * home took the taps on its buttons over the map and web app cards as touches on those cards, by position, before
     * the panel had them). The views marked [R.id.home_panel] over home's layout (not the map's and web app's windows).
     */
    internal fun panelOver(): Boolean {
        val content = findViewById<android.view.ViewGroup>(android.R.id.content) ?: return false
        // The Simple home has no card binding (25/11: every touch with a menu open crashed it)
        val home: View? = if (simpleMode) simple?.root else b.root
        for (i in content.childCount - 1 downTo 0) {
            val v = content.getChildAt(i)
            if (v === home) return false
            if (v.visibility == View.VISIBLE && v.getTag(R.id.home_panel) == true) return true
        }
        return false
    }

    /** The gesture started on a panel laid on the window itself, over home's layout: that panel's until its end. */
    private var onWindowPanel = false

    /**
     * A visible panel laid on the window itself (the call banner, the chrono's full screen) under this touch: over the
     * map and web app cards, home took its first tap as a touch on the card. Marked [R.id.home_panel] as the others.
     */
    private fun windowPanelAt(ev: android.view.MotionEvent): Boolean {
        val decor = window.decorView as? android.view.ViewGroup ?: return false
        for (i in 0 until decor.childCount) {
            val v = decor.getChildAt(i)
            if (v.visibility == View.VISIBLE && v.getTag(R.id.home_panel) == true &&
                ev.x >= v.x && ev.x < v.x + v.width && ev.y >= v.y && ev.y < v.y + v.height) return true
        }
        return false
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        app.mg4dash.system.StartPage.homeTouched()
        if (currentPage != Dock.Page.HOME) {
            if (edgeSwipe.onTouch(ev, window.decorView.width) { super.dispatchTouchEvent(it) }) return true
            return super.dispatchTouchEvent(ev)
        }
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) onWindowPanel = windowPanelAt(ev)
        if (onWindowPanel || panelOver() || app.mg4dash.ui.ShortcutsPanel.covers(this)) {
            // The card gestures under it end there
            if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) { pressFrame = null; handler.removeCallbacks(longPressed); restFrame = null }
            return super.dispatchTouchEvent(ev)
        }
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN)
            onWindow = listOfNotNull(floatWeb, floatMap).any { it.floating && (it.moving || it.holds(ev)) }
        if (!app.mg4dash.ui.CardsEditor.isOpen(this) && outsideRest(ev)) return true
        // The windows over home (web app, map): at rest their gestures, awake straight to their page; the front one first
        if (!app.mg4dash.ui.CardsEditor.isOpen(this)) {
            for (fw in if (webInFront) listOfNotNull(floatWeb, floatMap) else listOfNotNull(floatMap, floatWeb)) {
                if (fw.onTouch(ev)) return true
                if (fw.through) return super.dispatchTouchEvent(ev)
            }
        }
        if (edgeSwipe.onTouch(ev, window.decorView.width) { super.dispatchTouchEvent(it) }) return true
        if (!simpleMode && !app.mg4dash.ui.CardsEditor.isOpen(this) && pinchToEdit.onTouch(ev) { super.dispatchTouchEvent(it) }) return true
        // A window over home moved (its OK) or touched: the card at rest under it takes none of that gesture
        if (onWindow) return super.dispatchTouchEvent(ev)
        if (!app.mg4dash.ui.CardsEditor.isOpen(this) && longPress(ev)) return true
        if (!app.mg4dash.ui.CardsEditor.isOpen(this) && restTouch(ev)) return true
        return super.dispatchTouchEvent(ev)
    }

    /**
     * Chosen app that does not fit in the map (Camera…): it closes at once or never
     * starts, and the map stayed black (#66). 6 s after launch, with no task of this app, go
     * back to the OpenStreetMap map.
     */
    private fun checkMapAppAlive(cn: android.content.ComponentName) {
        b.mapCard.postDelayed({
            if (mapAppCn != cn || mapAppView?.isAttachedToWindow != true) return@postDelayed
            val alive = try {
                @Suppress("DEPRECATION")
                (getSystemService(ACTIVITY_SERVICE) as android.app.ActivityManager).getRunningTasks(50)
                    .any { it.baseActivity?.packageName == cn.packageName || it.topActivity?.packageName == cn.packageName }
            } catch (_: Throwable) { true }
            if (!alive) {
                app.mg4dash.system.Log.i("MapApp", "${cn.packageName} not running in the map card: back to the map")
                app.mg4dash.ui.Toasts.show(this, R.string.map_app_failed, long = true)
                prefs.mapApp = null
                refreshMap()
            }
        }, 6_000)
    }

    /** Map app still installed? (uninstalled, the map stayed black with no long press, #54) */
    private fun mapAppInstalled(cn: android.content.ComponentName): Boolean =
        try { packageManager.getActivityInfo(cn, 0); true } catch (_: Exception) { false }

    private fun applyMapApp(show: Boolean) {
        var cn = prefs.mapApp?.let { android.content.ComponentName.unflattenFromString(it) }
        if (cn != null && !mapAppInstalled(cn)) {
            app.mg4dash.system.Log.i("MapApp", "${cn.packageName} uninstalled: back to the map")
            app.mg4dash.ui.Toasts.show(this, R.string.map_app_unavailable, long = true)
            prefs.mapApp = null; cn = null
        }
        if (cn != mapAppCn) {
            mapAppView?.let { b.mapCard.removeView(it) }
            mapAppView = null; mapAppCn = null
        }
        app.mg4dash.ui.EmbeddedApp.immersive(this, cn?.packageName)
        if (cn == null) { pendingRebuildMapApp = false; frameOf(Card.MAP)?.let { updateToggle(it) }; return }
        if (mapAppView == null) {
            // Brought back to the map's size only a few seconds after the actual launch
            // (at car start, the virtual display sometimes takes more than 10 s to be ready)
            var created: View? = null
            val relaunches = relaunchOnResize(cn.packageName)
            val v = app.mg4dash.ui.EmbeddedApp.create(this, cn) {
                if (!relaunches) created?.let { av -> av.postDelayed({ if (av.isAttachedToWindow) av.layoutParams = android.widget.FrameLayout.LayoutParams(-1, -1) }, 5000) }
                checkMapAppAlive(cn)
            }
            if (v == null) {
                app.mg4dash.ui.Toasts.show(this, R.string.map_app_unavailable, long = true)
                prefs.mapApp = null; return
            }
            // Above the map and its buttons, under the switch button
            // Created first at screen width (then brought back to the map): Android sets the size of
            // the app's surface from its virtual display at creation; created at the size
            // of the map, the app then stayed cut off on the right in full screen
            val screenW = resources.displayMetrics.widthPixels
            b.mapCard.addView(v, android.widget.FrameLayout.LayoutParams(if (relaunches) -1 else screenW, -1))
            created = v
            mapAppView = v; mapAppCn = cn
            // Home rebuilt (day / night theme…): the old virtual display disappears and Android
            // brings the app to the foreground, in full screen. Take back control: the new map
            // can then get it back.
            for (delay in longArrayOf(800, 1800, 3000, 4500)) v.postDelayed({ reclaimFromApp(cn.packageName) }, delay)
        }
        mapAppView?.visibility = if (show) View.VISIBLE else View.GONE
        // Its SurfaceView too (30/11): on Android 9 it follows only its own visibility, so the hidden app's surface came
        // through the card shown at the same place (the Android Auto card); the app keeps running on its virtual display
        mapAppView?.let { app.mg4dash.ui.EmbeddedApp.surfaceShown(it, show && currentPage == Dock.Page.HOME) }
        // At rest, the swipes over an embedded app change card (#44)
        frameOf(Card.MAP)?.let { updateToggle(it) }
    }

    private fun renderShortcuts() {
        // Grid by the size of the place (#97) and the size step chosen there (Shortcuts.grid)
        app.mg4dash.shortcuts.Shortcuts.render(this, shortcutsHolder, shortcutsPage, frameOf(Card.SHORTCUTS)?.slot?.size) { p ->
            shortcutsPage = p; renderShortcuts()
        }
    }

    // Trip energy, live power and phone cards (a touch: the next card of their place)
    private var powerBuilt = false
    private var powerValue: TextView? = null
    private var powerLabel: TextView? = null
    private var powerAvg: TextView? = null
    private var powerBar: app.mg4dash.ui.PowerBar? = null
    private var powerFx: app.mg4dash.ui.PowerFx? = null
    private var xpowerHits = 0

    /** Removes the full power animation (Power card hidden, or home rebuilt). */
    private fun dropPowerFx() {
        powerFx?.let { fxHost?.overlay?.remove(it); it.onBadge = null; it.stop() }
        powerFx = null; fxHost = null
    }

    // Full power while the Power card is not shown: shown in its place for the time of the
    // animation and peak, then back to the card shown before (Full and Map layouts).
    private var fxBoost = false
    private var boostFrame: SlotFrame? = null
    private var fxHost: View? = null

    private fun startBoost() {
        if (fxBoost) return
        val f = frameOf(Card.POWER) ?: return
        fxBoost = true
        boostFrame = f
        app.mg4dash.system.Log.i("Power", "full power: Power card shown during the animation")
        showFrame(f)
    }

    private fun endBoost() {
        if (!fxBoost) return
        fxBoost = false
        val f = boostFrame
        boostFrame = null
        f?.let { showFrame(it) }
    }

    /** The driver changes the card of the Power card's place: no going back. */
    private fun cancelBoost(f: SlotFrame) {
        if (boostFrame !== f) return
        fxBoost = false
        boostFrame = null
    }

    private fun statColumn(title: String, value: String, valueSp: Float = 28f, valueColor: Int = color(R.color.text_value)) =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            addView(TextView(this@MainActivity).apply {
                text = value; setTextColor(valueColor); setTextSize(TypedValue.COMPLEX_UNIT_SP, valueSp)
                fontFeatureSettings = "tnum"; maxLines = 1; gravity = Gravity.CENTER
            })
            addView(TextView(this@MainActivity).apply {
                text = title; setTextColor(color(R.color.text_title)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                titleSpacing = 0.12f; maxLines = 1; gravity = Gravity.CENTER; Soft.words(this)
            })
        }

    private fun kwh(v: Float) = String.format(Locale.getDefault(), "%.1f", v)

    /** Energy since start, split as on the Energy page (MG4Dash measurements). */
    private var tripShown: String? = null

    private fun renderTripEnergy() {
        val g = secondary[Card.TRIP]?.grid ?: return
        val t = app.mg4dash.energy.EnergyMonitor.sinceStart.value
        val ok = t.outKwh > 0f
        val key = "$ok ${t.driveKwh} ${t.climKwh} ${t.heatKwh} ${t.accKwh} ${t.outKwh}"
        if (key == tripShown && g.childCount > 0) return
        tripShown = key
        g.removeAllViews()
        g.orientation = LinearLayout.VERTICAL
        // Readable at a glance: a big coloured bar and the percentages; the detail is on the Energy page.
        val d = resources.displayMetrics.density
        val parts = listOfNotNull(
            Triple(R.string.sw_drive, t.driveKwh, color(R.color.accent_energy)),
            Triple(R.string.sw_clim, t.climKwh, color(R.color.accent_cold)),
            Triple(R.string.sw_batt, t.heatKwh, color(R.color.accent_battery)).takeIf { t.heatKwh >= app.mg4dash.energy.EnergyMonitor.HEAT_SHOWN_KWH },
            Triple(R.string.sw_acc, t.accKwh, color(R.color.accent_heat)),
        )
        g.addView(app.mg4dash.ui.StackedBar(this).apply {
            this.parts = if (ok) parts.map { app.mg4dash.ui.StackedBar.Part(it.second, it.third) } else emptyList()
        }, LinearLayout.LayoutParams(-1, (34 * d).toInt()).apply { marginStart = (8 * d).toInt(); marginEnd = (8 * d).toInt() })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        parts.forEach { (label, v, c) ->
            row.addView(statColumn(getString(label), if (ok) "${Math.round(v / t.outKwh * 100)} %" else "—", 38f, c),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        g.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * d).toInt() })
    }

    private fun buildPower() {
        val g = secondary[Card.POWER]?.grid ?: return
        powerBuilt = true
        g.removeAllViews()
        g.orientation = LinearLayout.VERTICAL
        val d = resources.displayMetrics.density
        // Same presentation as trip energy: big bar, then the large numbers
        powerBar = app.mg4dash.ui.PowerBar(this).apply {
            // Scale by model (motor power: 51 kWh 170 hp / 125 kW, 64 kWh 204 hp / 150 kW,
            // 77 kWh 245 hp / 180 kW), plus a margin for losses; it widens by itself if the
            // car draws more (XPower 435 hp / 320 kW), in 50 kW steps, and remembers it.
            configureFor(prefs.batteryModel, prefs.xpower)
            maxDrawKw = maxOf(maxDrawKw, prefs.raw.getFloat("power_scale_kw", 0f))
            onScale = { prefs.raw.edit().putFloat("power_scale_kw", it).apply() }
        }
        g.addView(powerBar, LinearLayout.LayoutParams(-1, (40 * d).toInt()).apply { marginStart = (8 * d).toInt(); marginEnd = (8 * d).toInt() })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = statColumn(getString(R.string.sw_drawn), "—", 38f)
        powerValue = left.getChildAt(0) as TextView; powerLabel = left.getChildAt(1) as TextView
        // A long label ("INSTANT CONSUMPTION", #224) smaller rather than cut
        powerLabel?.let { it.layoutParams = LinearLayout.LayoutParams(-1, -2); app.mg4dash.ui.FitText.apply(it, 18f, 14f) }
        val right = statColumn(getString(R.string.sw_trip_avg), "—", 38f)
        powerAvg = right.getChildAt(0) as TextView
        row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        g.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * d).toInt() })
        // Detail: voltage, current (green when recovering), centred in the space left under the numbers
        powerExtra = TextView(this).apply {
            setTextColor(color(R.color.text_sub)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
        }
        g.addView(powerExtra, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    /** Full power animation (settings) of the Power card: the peak replaces the voltage · current line. */
    private fun ensurePowerFx() {
        if (cardPower || powerFx != null) return
        powerFx = app.mg4dash.ui.PowerFx(this).also { fx ->
            // The peak is at the top of the screen, the widget's own line stays (06/12); at the end, back to the
            // card shown before (not while the animation is drawing)
            fx.onBadge = { on -> if (!on) b.root.post { endBoost() } }
        }
    }

    private var powerExtra: TextView? = null

    /**
     * "Power" energy card (#29, setting): no drive mode, KERS or average consumption at
     * the top; the range moves to the right, the live power bar under the battery one,
     * then kW on the left, voltage · current in the centre, kWh/100 on the right. It takes the place of
     * the scrolling widget's Power page, full power animation included.
     */
    /** Bottom bar (Full layout): the energy card is shorter, smaller numbers (#43). */
    private fun compactEnergyCard() {
        val d = resources.displayMetrics.density
        b.battery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 46f)
        b.range.setTextSize(TypedValue.COMPLEX_UNIT_SP, 25f)
        b.consumption.setTextSize(TypedValue.COMPLEX_UNIT_SP, 25f)
        b.consAvgLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        b.rangePlug.layoutParams = b.rangePlug.layoutParams.apply { height = (18 * d).toInt() }
        b.batteryGauge.layoutParams = b.batteryGauge.layoutParams.apply { height = (52 * d).toInt() }
    }


    private fun buildPowerEnergyCard() {
        val d = resources.displayMetrics.density
        (b.driveMode.parent as View).visibility = View.GONE
        (b.consumption.parent as View).visibility = View.GONE
        (b.range.parent as LinearLayout).gravity = Gravity.END
        (b.chargeState.parent as View).visibility = View.GONE
        // More vertical room: slightly smaller numbers, lower battery bar
        // % and km at the same size, units at half size, pin at the numbers' height (#29)
        b.battery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f)
        b.range.setTextSize(TypedValue.COMPLEX_UNIT_SP, 44f); b.range.typeface = b.battery.typeface
        // Numbers close to the bar (#29), solid plug with a lightning bolt, more readable marks
        (b.battery.parent as LinearLayout).gravity = Gravity.BOTTOM
        // Solid plug with a lightning bolt, reduced so km + plug match the % height (#29)
        // Long thick cable, under the full width of the km; same gap with the bar as the % (#29)
        b.rangePlug.setImageResource(R.drawable.ic_range_plug_bolt_long)
        b.rangePlug.layoutParams = (b.rangePlug.layoutParams as LinearLayout.LayoutParams).apply {
            width = (110 * d).toInt(); height = (20 * d).toInt(); topMargin = (2 * d).toInt(); bottomMargin = (9 * d).toInt()
        }
        b.batteryGauge.smallSp = 16f; b.batteryGauge.tickSp = 15f
        // No icon before the km (#29)
        b.rangePlug.visibility = View.GONE
        // The km always on the % line (23/11): with little height both texts are cut to the row, and the km's
        // logo moved its line down; its baseline is set on the %'s after each layout
        (b.battery.parent as View).addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignRange() }
        b.range.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignRange() }
        (b.batteryGauge.layoutParams as LinearLayout.LayoutParams).apply { height = (62 * d).toInt(); bottomMargin = (-2 * d).toInt() }
        val card = b.energyCard
        val at = card.indexOfChild(b.batteryGauge) + 1
        powerBar = app.mg4dash.ui.PowerBar(this).apply {
            configureFor(prefs.batteryModel, prefs.xpower)
            maxDrawKw = maxOf(maxDrawKw, prefs.raw.getFloat("power_scale_kw", 0f))
            onScale = { prefs.raw.edit().putFloat("power_scale_kw", it).apply() }
            labelSp = 15f
        }
        card.addView(powerBar, at, LinearLayout.LayoutParams(-1, (42 * d).toInt()).apply { topMargin = (4 * d).toInt() })
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun tv(sp: Float, colorRes: Int, g: Int) = TextView(this).apply {
            setTextColor(color(colorRes)); setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); gravity = g; maxLines = 1; fontFeatureSettings = "tnum"
        }
        powerValue = tv(26f, R.color.text_value, Gravity.START)
        // V · A on one line, 50 % larger than before (#29), reduced only if room is short
        powerExtra = tv(22f, R.color.text_value, Gravity.CENTER).apply {
            maxLines = 1
            setAutoSizeTextTypeUniformWithConfiguration(12, 22, 1, TypedValue.COMPLEX_UNIT_SP)
        }
        powerAvg = tv(26f, R.color.text_value, Gravity.END)
        // A tap anywhere on the card changes the consumption, and the range with it (#29); a long press anywhere opens
        // its options (21/11: before, only the right half took the tap, and there the long press was lost)
        card.setOnClickListener { nextConsSource() }
        powerLabel = null
        row.addView(powerValue, LinearLayout.LayoutParams(-2, -2))
        row.addView(powerExtra, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(powerAvg, LinearLayout.LayoutParams(-2, -2))
        card.addView(row, at + 1, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * d).toInt() })
        // V / A optional (#29): without them, kW and average consumption take the space and grow
        val va = prefs.powerVa
        if (!va) { powerExtra?.visibility = View.INVISIBLE; powerValue?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f); powerAvg?.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f) }
        else row.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or_, _ -> if (r - l != or_ - ol && r > l) v.post { fixVaSize(r - l) } }
        powerFx = app.mg4dash.ui.PowerFx(this)
        // Bottom bar (Full layout): shorter card, everything tightened (#43)
        if (!mapLayout && !Dock.vertical(this)) {
            b.battery.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            b.range.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            b.rangePlug.layoutParams = (b.rangePlug.layoutParams as LinearLayout.LayoutParams).apply { height = (16 * d).toInt(); bottomMargin = (6 * d).toInt() }
            b.batteryGauge.layoutParams = (b.batteryGauge.layoutParams as LinearLayout.LayoutParams).apply { height = (50 * d).toInt() }
            powerBar?.layoutParams = (powerBar?.layoutParams as LinearLayout.LayoutParams).apply { height = (36 * d).toInt(); topMargin = 0 }
            (row.layoutParams as LinearLayout.LayoutParams).topMargin = (2 * d).toInt()
            b.chargeAction.layoutParams = b.chargeAction.layoutParams.apply { height = (36 * d).toInt() }
            val sz = if (va) 22f else 28f
            powerValue?.setTextSize(TypedValue.COMPLEX_UNIT_SP, sz); powerAvg?.setTextSize(TypedValue.COMPLEX_UNIT_SP, sz)
        }
    }

    /** The km's baseline on the %'s (power card): a shift only, the row's layout untouched. */
    private fun alignRange() {
        val r = b.range; val p = r.parent as? View ?: return
        if (b.battery.height == 0 || r.height == 0) return
        val want = b.battery.top + b.battery.baseline
        val has = p.top + r.top + r.baseline
        val dy = (want - has).toFloat()
        if (r.translationY != dy) r.translationY = dy
    }

    /**
     * Fixed size V / A line (#29): kW and average consumption take the width of their longest
     * values, and V / A the size that fits its longest line in what remains. It no longer
     * shrinks when the numbers change.
     */
    private fun fixVaSize(rowW: Int) {
        val pv = powerValue ?: return; val pa = powerAvg ?: return; val ex = powerExtra ?: return
        val unit = android.graphics.Paint(pv.paint).apply { textSize = (powerBar?.labelSp ?: 15f) * resources.displayMetrics.scaledDensity }
        val wv = (pv.paint.measureText("188.8") + unit.measureText(" kW")).toInt() + 2
        // With the logo of the consumption shown (#29)
        val wa = (pa.textSize * CONS_ICON + pa.paint.measureText(" 88.8") + unit.measureText(" kWh/100")).toInt() + 2
        (pv.layoutParams as LinearLayout.LayoutParams).width = wv
        (pa.layoutParams as LinearLayout.LayoutParams).width = wa
        ex.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
        val room = rowW - wv - wa - (12 * resources.displayMetrics.density)
        val probe = android.graphics.Paint(ex.paint).apply { textSize = 22f * resources.displayMetrics.scaledDensity }
        val worst = probe.measureText("888 V  ·  888 min   |   888.8 A  ·  888.8 max")
        val sp = (22f * minOf(1f, room / worst)).coerceAtLeast(12f)
        ex.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        pv.requestLayout()
    }

    /** kW and kWh/100 units at the size of the power bar's marks (#29). */
    private fun scaleUnit(t: CharSequence): CharSequence {
        val i = t.lastIndexOf(' ').takeIf { it > 0 } ?: return t
        val sp = powerBar?.labelSp ?: 15f
        return android.text.SpannableString(t).apply { setSpan(android.text.style.AbsoluteSizeSpan(sp.toInt(), true), i, t.length, 0) }
    }

    /** Unit (after the last space) at half size: "79.7 %", "347 km". */
    private fun halfUnit(t: CharSequence): CharSequence {
        val i = t.lastIndexOf(' ').takeIf { it > 0 } ?: return t
        return android.text.SpannableString(t).apply { setSpan(android.text.style.RelativeSizeSpan(0.5f), i, t.length, 0) }
    }

    // ── Consumption of the power card (#29) ──────────────────────────────────

    /** Where the power card's kWh/100 comes from; the range is computed with it, except the car's own. */
    private enum class ConsSource(val icon: Int, val label: Int) {
        CHARGE(R.drawable.ic_cons_charge, R.string.en_since_charge),
        TRIP(R.drawable.ic_cons_trip, R.string.en_trip),
        LAST_KM(R.drawable.ic_cons_live, R.string.cs_last_km),
        CAR(R.drawable.ic_cons_car, R.string.cs_car)
    }

    private val consSource get() = ConsSource.entries.getOrElse(prefs.consSource) { ConsSource.TRIP }

    /** The car's recent consumption (kWh/100 km), read with the power. */
    @Volatile private var carCons: Float? = if (BuildConfig.MOCK) 15.6f else null

    /** kWh/100 km of [src] now; null while unknown (under 0.5 km, no km driven yet). */
    private fun consNow(src: ConsSource): Float? = when (src) {
        ConsSource.CHARGE -> app.mg4dash.energy.EnergyMonitor.sinceCharge.value.per100
        ConsSource.TRIP -> app.mg4dash.energy.EnergyMonitor.sinceStart.value.per100
        ConsSource.LAST_KM -> app.mg4dash.energy.EnergyMonitor.lastKm.value
        ConsSource.CAR -> carImpliedCons() ?: carCons
    }?.takeIf { it in 3f..60f }

    /** Shown values (#29): read again every 10 s, the car's (SAIC) at once; a value appearing shows at once. */
    private val consShown = HashMap<ConsSource, Pair<Long, Float?>>()

    /** kWh/100 km of [src] as shown on the card, and the range with it. */
    private fun consOf(src: ConsSource): Float? {
        if (src == ConsSource.CAR) return consNow(src)
        val now = android.os.SystemClock.elapsedRealtime()
        val held = consShown[src]
        if (held != null && held.second != null && now - held.first < CONS_REFRESH_MS) return held.second
        // Within ±0.5 kWh/100 of the one shown, the shown one stays, and the range computed from it (#29),
        // but for 1 min at most: then the fresh one shows even if closer
        val since = consSince[src] ?: now
        val fresh = consNow(src)
        return app.mg4dash.energy.ConsHold.held(held?.second, fresh, now - since).also {
            if (it == fresh) consSince[src] = now
            consShown[src] = now to it
        }
    }

    /** When each shown value last changed (#29), for [app.mg4dash.energy.ConsHold.MAX_HOLD_MS]. */
    private val consSince = HashMap<ConsSource, Long>()

    /**
     * The car's consumption: the one its range assumes, energy left ÷ range announced by the car, so that the
     * SAIC logo's kWh/100 and km agree. Its own "recent consumption" property is only kept while either is unknown.
     */
    private fun carImpliedCons(): Float? {
        val s = CarBridge.state.value
        val km = s.rangeKm?.takeIf { it > 5 } ?: return null
        // The car's range counts on the car's %
        val left = energyLeft(s, shown = false) ?: return null
        return left / km * 100f
    }

    private var sohAt = 0L
    private var sohPercent: Float? = null

    /**
     * Energy left (kWh): charge level × estimated health × new usable capacity, as on the Vehicle page. The level
     * [shown] (the true SOC with its option on) for MG4Dash's own range, the car's for what the car's range assumes.
     */
    private fun energyLeft(s: VehicleState, shown: Boolean = true): Float? {
        val soc = (if (shown) app.mg4dash.system.TrueSocStore.shown(s) else app.mg4dash.system.TrueSocStore.car(s)) ?: return null
        val now = android.os.SystemClock.uptimeMillis()
        if (sohAt == 0L || now - sohAt > 60_000L) { sohAt = now; sohPercent = app.mg4dash.energy.BatteryCapacity.health(this)?.percent }
        return soc / 100f * (sohPercent ?: 100f) / 100f * app.mg4dash.energy.BatteryCapacity.nominal(this)
    }

    /** Range of the power card: from the chosen consumption; the car's with SAIC, or while that consumption is unknown. */
    private fun powerRange(s: VehicleState): CharSequence {
        val src = consSource
        val cons = consOf(src)?.takeIf { src != ConsSource.CAR }
        val left = energyLeft(s)
        val from = if (cons != null && left != null) src else ConsSource.CAR
        val km = if (from == src && cons != null && left != null) left / cons * 100f else s.rangeKm?.toFloat()
        val text = km?.let { app.mg4dash.system.Units.distText(this, it) } ?: "— ${app.mg4dash.system.Units.distUnit(this)}"
        return withConsIcon(from, halfUnit(text), b.range.textSize, RANGE_ICON)
    }

    /** kWh/100 of the power card, after its logo; TalkBack says which consumption it is. */
    private fun putPowerCons() {
        val tv = powerAvg ?: return
        val src = consSource
        val text = consOf(src)?.let { "${app.mg4dash.system.Units.consText(this, it)} ${if (app.mg4dash.system.Units.miles(this)) "mi/kWh" else "kWh/100"}" }
        tv.put(withConsIcon(src, text?.let { scaleUnit(it) } ?: "—", tv.textSize, CONS_ICON))
        tv.contentDescription = getString(R.string.cd_cons_source, getString(src.label), text ?: "—")
    }

    private val consIcons = HashMap<Int, android.graphics.drawable.Drawable>()

    /** [text] after the logo of [src], the logo's bottom on the numbers' baseline (its viewport ends at the drawing). */
    private fun withConsIcon(src: ConsSource, text: CharSequence, textPx: Float, scale: Float): CharSequence {
        val w = (textPx * scale).toInt().coerceAtLeast(1)
        val d = consIcons.getOrPut(src.ordinal * 10_000 + w) {
            ContextCompat.getDrawable(this, src.icon)!!.mutate().apply {
                setBounds(0, 0, w, w * intrinsicHeight / intrinsicWidth)
                setTint(color(R.color.text_sub))
            }
        }
        // One character per logo: the text changes with the logo, even with the same numbers
        return android.text.SpannableStringBuilder((0xE000 + src.ordinal).toChar().toString()).apply {
            setSpan(android.text.style.ImageSpan(d, android.text.style.DynamicDrawableSpan.ALIGN_BASELINE), 0, 1, 0)
            append(" ").append(text)
        }
    }

    /**
     * Tap on the kWh/100: next consumption, known or not yet (#29). While unknown, "—" with its logo and the car's
     * range; its value and range come by themselves once known.
     */
    private fun nextConsSource() {
        val all = ConsSource.entries
        val next = all[(consSource.ordinal + 1) % all.size]
        prefs.consSource = next.ordinal
        putPowerCons()
        b.range.put(powerRange(CarBridge.state.value))
        showConsPill(next)
    }

    private var consPill: TextView? = null

    /** Name of the consumption, with its logo, for 2 s above the kWh/100: the logos are learnt without a legend. */
    private fun showConsPill(src: ConsSource) {
        val card = b.energyCard; val anchor = powerAvg ?: return
        val d = resources.displayMetrics.density
        val pill = consPill ?: TextView(this).apply {
            setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = app.mg4dash.ui.Fonts.medium
            gravity = Gravity.CENTER_VERTICAL; maxLines = 1
            setPadding((10 * d).toInt(), 0, (14 * d).toInt(), 0)
            compoundDrawablePadding = (7 * d).toInt()
            background = android.graphics.drawable.GradientDrawable().apply {
                corners(this@MainActivity, 17 * d); setColor(color(R.color.button_idle)); edge(this@MainActivity, (1.5f * d).toInt(), color(R.color.panel_border))
            }
        }.also { consPill = it }
        pill.animate().cancel()
        card.overlay.remove(pill)
        pill.text = getString(src.label)
        val icon = ContextCompat.getDrawable(this, src.icon)!!.mutate().apply {
            val w = (20 * d).toInt(); setBounds(0, 0, w, w * intrinsicHeight / intrinsicWidth); setTint(color(R.color.text_sub))
        }
        pill.setCompoundDrawables(icon, null, null, null)
        pill.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.makeMeasureSpec((34 * d).toInt(), View.MeasureSpec.EXACTLY))
        // Right edge with the kWh/100's, just above it
        val r = android.graphics.Rect(); anchor.getDrawingRect(r); card.offsetDescendantRectToMyCoords(anchor, r)
        val right = r.right.coerceAtMost(card.width); val bottom = r.top - (2 * d).toInt()
        pill.layout(right - pill.measuredWidth, bottom - pill.measuredHeight, right, bottom)
        card.overlay.add(pill)
        pill.alpha = 0f
        pill.animate().alpha(1f).setStartDelay(0).setDuration(150).withEndAction {
            pill.animate().alpha(0f).setStartDelay(2000).setDuration(300).withEndAction { card.overlay.remove(pill) }.start()
        }.start()
    }

    /** Lowest voltage and highest current of the trip (#29), reset at each start. */
    private var minVolts: Float? = if (BuildConfig.MOCK) 325f else null
    private var maxAmps: Float? = if (BuildConfig.MOCK) 150.6f else null
    private var minMaxTrip = -1
    /** Highest charge current since plugging in (#29), shown instead of the highest drawn while charging. */
    private var maxChargeAmps: Float? = null
    private var wasCharging = false

    /** The instant consumption's last seconds (#224). */
    private val instantCons = app.mg4dash.energy.InstantCons()

    /** Battery power (voltage × current): positive = drawn, negative = recovered. */
    private suspend fun updatePower() {
        if (simpleMode) return
        var volts: Float? = null; var amps: Float? = null
        val kw = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val v = app.mg4dash.car.CarProps.getFloat(app.mg4dash.car.CarProps.BMS_PACK_VOL)
            val i = app.mg4dash.car.CarProps.getFloat(app.mg4dash.car.CarProps.BMS_PACK_CRNT)
            volts = v?.takeIf { it in 100f..900f }; amps = i
            if (cardPower) {
                carCons = app.mg4dash.car.CarProps.getFloat(app.mg4dash.car.CarProps.ELEC_CSUMP_PERKM)?.takeIf { it in 3f..60f }
                app.mg4dash.energy.ChargeSpeed.updateCarCons(carCons)
            }
            if (v != null && i != null && v in 100f..900f) v * i / 1000f else null
        }
        val plugged = VehicleState.isCharging(CarBridge.state.value.chargeStatus)
        // XPower: the car does not give its version; two measurements in a row above 350 hp give it away
        // Only while driving and not charging: an aberrant reading when stopped or charging (old
        // firmwares, issue #28) must not make the car pass for an XPower
        val rolling = (CarBridge.state.value.speedKmh ?: 0f) > 5f && !VehicleState.isPlugged(CarBridge.state.value.chargeStatus)
        xpowerHits = if (rolling && !plugged && kw != null && kw >= app.mg4dash.ui.PowerBar.XPOWER_DETECT_KW && kw < 400f) xpowerHits + 1 else 0
        if (xpowerHits >= 2 && !prefs.xpower) {
            prefs.xpower = true
            app.mg4dash.system.Log.i("Power", "MG4 XPower detected (${kw} kW): max 320 kW, animation at 80 %")
            powerBar?.let { val keep = it.maxDrawKw; it.configureFor(prefs.batteryModel, true); it.maxDrawKw = maxOf(keep, it.maxDrawKw) }
        }
        if (!cardPower && !isShown(Card.POWER)) {
            val peak = app.mg4dash.ui.PowerBar.peakFor(prefs.batteryModel, prefs.xpower)
            if (prefs.powerFxSet.isEmpty() || plugged || kw == null || kw < peak * 0.8f) return
            if (app.mg4dash.chrono.ChronoEngine.busy || app.mg4dash.chrono.ChronoScreen.showing) return
            startBoost()
            if (!isShown(Card.POWER)) return
        }
        val regen = kw != null && kw < -0.05f && !plugged
        // Instant consumption instead of the power, when chosen (#224): above 10 km/h only, the power below
        val cons = if (!prefs.instantCons || plugged) { instantCons.clear(); null }
            else instantCons.add(android.os.SystemClock.elapsedRealtime(), kw, app.mg4dash.energy.InstantCons.speedNow())
        val shown = cons?.let { app.mg4dash.energy.InstantCons.text(it, app.mg4dash.system.Units.miles(this)) }
            ?: kw?.let { String.format(Locale.getDefault(), "%.1f kW", kotlin.math.abs(it)) }
        powerValue?.put(shown?.let { if (cardPower) scaleUnit(it) else it } ?: "—")
        powerValue?.setTextColor(color(if (regen) R.color.accent_energy else R.color.text_value))
        powerLabel?.put(getString(when { plugged -> R.string.sw_charging; cons != null -> R.string.sw_instant; regen -> R.string.sw_recovering; else -> R.string.sw_drawn }))
        powerBar?.kw = if (plugged) 0f else kw ?: 0f
        val bar = powerBar; val under = powerExtra
        if (bar != null && under != null) powerFx?.let { fx ->
            // Random: new draw as long as nothing plays, kept during the animation
            if (!fx.isActive) fx.style = app.mg4dash.ui.PowerFx.pick(prefs.powerFxSet)
            // Across the screen: the rocket arrives from the left edge, lightning and flames cover the home screen
            val wide = fx.style != app.mg4dash.ui.PowerFx.NONE
            val host: View = if (wide) window.decorView else if (cardPower) b.energyCard else panels[Card.POWER] ?: b.root
            if (fxHost !== host) {
                fxHost?.overlay?.remove(fx)
                host.overlay.add(fx); fxHost = host
                fx.corner = if (wide) 0f else app.mg4dash.ui.FadeOutline.radius(this)
                fx.attach(host, bar, under)
                fx.shake = b.root
            }
            // The chrono's run: no power animation over it (0 kW: nothing starts)
            val chrono = app.mg4dash.chrono.ChronoEngine.busy || app.mg4dash.chrono.ChronoScreen.showing
            fx.update(if (plugged || chrono) 0f else kw ?: 0f, bar.peakKw * 0.8f, bar.peakKw)
        }
        val avg = app.mg4dash.energy.EnergyMonitor.sinceStart.value.per100
        if (cardPower) putPowerCons()
        else powerAvg?.put(avg?.let { "${app.mg4dash.system.Units.consText(this, it)} ${if (app.mg4dash.system.Units.miles(this)) "mi/kWh" else "kWh/100"}" } ?: "—")
        if (cardPower) powerExtra?.let { tv ->
            val trip = app.mg4dash.energy.EnergyMonitor.tripSeq
            if (trip != minMaxTrip) { if (minMaxTrip >= 0) { minVolts = null; maxAmps = null }; minMaxTrip = trip }
            volts?.let { v -> minVolts = minOf(minVolts ?: v, v) }
            amps?.let { a -> if (a > 0f) maxAmps = maxOf(maxAmps ?: a, a) }
            if (plugged && !wasCharging) maxChargeAmps = null
            wasCharging = plugged
            amps?.let { a -> if (plugged && a < 0f) maxChargeAmps = maxOf(maxChargeAmps ?: -a, -a) }
            val shownMax = if (plugged) maxChargeAmps else maxAmps
            // One line: voltage · lowest voltage | current · highest current (lowest and highest slightly dimmed, #29)
            val dim = color(R.color.text_sub)
            fun line(now: CharSequence?, extreme: String?): CharSequence = android.text.SpannableStringBuilder().apply {
                append(now ?: "—")
                extreme?.let { val st = length; append(" $it"); setSpan(android.text.style.ForegroundColorSpan(dim), st, length, 0)
                    setSpan(android.text.style.RelativeSizeSpan(0.7f), st + it.lastIndexOf(' ') + 2, length, 0) }
            }
            // V and A units at half size, like kW and kWh/100 (#29)
            fun half(t: String): android.text.SpannableString = android.text.SpannableString(t).apply {
                setSpan(android.text.style.RelativeSizeSpan(0.7f), t.lastIndexOf(' ') + 1, t.length, 0)
            }
            val ampsTxt = amps?.let { a ->
                half(String.format(Locale.getDefault(), "%.1f A", kotlin.math.abs(a))).apply {
                    if (a < -0.5f) setSpan(android.text.style.ForegroundColorSpan(color(R.color.accent_energy)), 0, length, 0)
                }
            }
            tv.put(android.text.SpannableStringBuilder()
                .append(line(volts?.let { half(String.format(Locale.getDefault(), "%.0f V", it)) }, minVolts?.let { String.format(Locale.getDefault(), "%.0f min", it) }))
                .append(android.text.SpannableString("   |   ").apply { setSpan(android.text.style.ForegroundColorSpan(color(R.color.text_disabled)), 0, length, 0) })
                .append(ampsTxt ?: "—").append(shownMax?.let { m ->
                    android.text.SpannableString(String.format(Locale.getDefault(), " %.1f max", m)).apply { setSpan(android.text.style.ForegroundColorSpan(dim), 0, length, 0); setSpan(android.text.style.RelativeSizeSpan(0.7f), length - 3, length, 0) }
                } ?: ""))
        } else powerExtra?.let { tv ->
            val parts = mutableListOf<CharSequence>()
            volts?.let { parts.add(String.format(Locale.getDefault(), "%.0f V", it)) }
            amps?.let { a ->
                val txt = String.format(Locale.getDefault(), "%.1f A", kotlin.math.abs(a))
                parts.add(if (a < -0.5f) android.text.SpannableString(txt).apply {
                    setSpan(android.text.style.ForegroundColorSpan(color(R.color.accent_energy)), 0, txt.length, 0)
                } else txt)
            }
            tv.put(android.text.TextUtils.join(if (cardPower) " · " else "   ·   ", parts))
        }
    }

    /** Three favourite contacts, chosen from the phone book; touch = call, long press = change. */
    private fun renderPhoneFavs() {
        val g = secondary[Card.PHONE]?.grid ?: return
        g.removeAllViews()
        // 2 or 3 shortcuts on one line, 4, 6 or 8 on two lines; icon and name reduced on two lines
        val n = app.mg4dash.shortcuts.PhoneFavorites.count(prefs)
        val cols = app.mg4dash.shortcuts.PhoneFavorites.columns(n)
        val twoRows = n > 3
        g.orientation = if (twoRows) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        val d = resources.displayMetrics.density
        val refresh = { renderPhoneFavs() }
        var line: LinearLayout? = null
        for (i in 0 until n) {
            val target = if (!twoRows) g else {
                if (i % cols == 0) line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }.also {
                    g.addView(it, LinearLayout.LayoutParams(-1, 0, 1f))
                }
                line!!
            }
            val fav = app.mg4dash.shortcuts.PhoneFavorites.get(prefs, i)
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding((8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
                setBackgroundResource(R.drawable.bg_dock_item)
                isClickable = true; isFocusable = true
                setOnClickListener {
                    if (fav == null) app.mg4dash.shortcuts.PhoneFavorites.edit(this@MainActivity, i, refresh)
                    else PhoneActivity.placeCall(this@MainActivity, fav.number)
                }
                setOnLongClickListener { app.mg4dash.shortcuts.PhoneFavorites.edit(this@MainActivity, i, refresh); true }
            }
            val icon = when { !twoRows && n == 2 -> 64; !twoRows -> 56; cols <= 2 -> 40; else -> 34 }
            val textSp = when { !twoRows -> 24f; cols <= 2 -> 21f; cols == 3 -> 19f; else -> 17f }
            if (twoRows) cell.setPadding((6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt(), (4 * d).toInt())
            cell.addView(ImageView(this).apply {
                setImageResource(if (fav == null) R.drawable.ic_plus else R.drawable.ic_phone)
                setColorFilter(color(if (fav == null) R.color.text_title else R.color.accent_energy))
            }, LinearLayout.LayoutParams((icon * d).toInt(), (icon * d).toInt()))
            if (fav != null) cell.addView(TextView(this).apply {
                text = app.mg4dash.system.PhoneNumbers.name(this@MainActivity, fav.name, fav.number); maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
                setTextColor(color(R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, textSp)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ((if (twoRows) 4 else 8) * d).toInt() })
            target.addView(cell, LinearLayout.LayoutParams(0, -1, 1f).apply {
                marginStart = (4 * d).toInt(); marginEnd = (4 * d).toInt(); topMargin = ((if (twoRows) 4 else 6) * d).toInt()
            })
        }
    }

    // ── Watching the data sources ────────────────────────────────────────────

    /** The look changed (day / night, a profile): this screen built again, unless a window is open over it. True if so. */
    private fun followLook(): Boolean {
        if (isFinishing || app.mg4dash.ui.Themes.signature(this) == themeSig || app.mg4dash.ui.Themes.changing || app.mg4dash.ui.Themes.popupOpen(this)) return false
        // A panel drawn in home's own window (climate hold, an alert, the tutorial, the shortcuts menu) would go with it
        if (panelOver() || app.mg4dash.ui.ShortcutsPanel.covers(this)) return false
        app.mg4dash.ui.Themes.publish(this)
        // A profile switch goes straight to the new layout; a theme change (day / night) keeps its fade
        if (app.mg4dash.system.Profiles.generation(this) != builtGeneration) recreate() else app.mg4dash.ui.Themes.recreateSmooth(this)
        return true
    }

    /** Day / night followed while home is in sight, whichever home it is (Standard or Simple). */
    private fun followTheme() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                // Startup (#64): home is built with the last known theme; as soon as the car answers, the lights state is
                // read and the theme changed at once, without waiting for the 5 s loop. Never at once: coming back to home
                // is onResume's, and each request builds the screen again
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
                        // Speed and odometer keep changing while driving, and these cards do not show them
                        val quiet = s.copy(speedKmh = null, odometerKm = null)
                        if (quiet != shown) { shown = quiet; renderClimate(s); renderEnergy(s, ConsumptionEstimator.average.value); stackAuto(s) }
                    }
                }
                // The temperature inside: read only while the climate card is in sight, and only if a source was chosen (#251)
                launch {
                    climateShown.collectLatest { on ->
                        if (on) app.mg4dash.climate.CabinTemp.follow(this@MainActivity) { insideText = it; renderClimate(CarBridge.state.value) }
                    }
                }
                launch { ConsumptionEstimator.average.collect { renderEnergy(CarBridge.state.value, it) } }
                launch { app.mg4dash.energy.ChargeLog.live.collect { renderCharge() } }
                // The card contract's cards: shown while home is in sight, stopped when it goes
                launch {
                    try { homeCards.forEach { (c, h) -> if (h.pausesWithHome && isShown(c)) h.shown(true) }; kotlinx.coroutines.awaitCancellation() }
                    finally { homeCards.values.forEach { if (it.pausesWithHome) it.shown(false) } }
                }
                // Driving choices (#38): one the car did not take is said, discreetly
                launch { CarBridge.driveRefused.collect { app.mg4dash.ui.Toasts.show(this@MainActivity, R.string.dv_not_confirmed) } }
                launch { MediaHub.now.collect { renderMedia(it) } }
                launch { mediaLyrics?.follow() }
                launch { LocationRepo.location.collect { renderLocation(it, CarBridge.state.value) } }
                // DiAuto guidance: banner on the map (not on the shortcuts)
                launch { app.mg4dash.map.NavRepo.nav.collect { n -> navBanner?.show(app.mg4dash.ui.NavBanner.shown(n, isShown(Card.MAP), prefs.mapGuidance)) } }
                launch { while (true) { updatePower(); delay(1_000) } }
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

    // ── Startup: let the SAIC launcher register its interface ────────────────

    /**
     * The SAIC launcher's service (camera, audio sources, SystemUI commands) only receives
     * its callback interface once its home screen is created. Once per car
     * start, it is therefore opened briefly, then we come back here.
     */
    private fun warmUpStockLauncherIfNeeded() {
        if (BuildConfig.MOCK) return
        if (!HomeSwitcher.isStockEnabled(this)) return   // SAIC home disabled (replaced by MG4Dash)
        val bootCount = try { Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT) } catch (_: Exception) { -1 }
        val sp = prefs.raw
        if (bootCount >= 0 && sp.getInt("warmup_boot", -2) == bootCount) return
        sp.edit().putInt("warmup_boot", bootCount).apply()
        Log.i("Boot", "briefly opening the SAIC launcher (boot #$bootCount)")
        try {
            startActivity(Intent(Intent.ACTION_MAIN).setComponent(HomeSwitcher.STOCK).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            // Separate Handler: the activity's one is emptied in onPause, which happens right here.
            Handler(Looper.getMainLooper()).postDelayed({
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }, 1500)
        } catch (e: Exception) {
            Log.w("Boot", "SAIC launcher not opened: ${e.message}")
        }
    }

    private fun color(res: Int) = app.mg4dash.ui.Themes.color(this, res)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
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
        }

        internal fun openPage(activity: android.app.Activity, page: Dock.Page) {
            if (activity is MainActivity && activity.showPage(page)) return
            val target = standalonePageClass(page) ?: return
            activity.startActivity(Intent(activity, target))
        }

        /** What waits for a touch before taking the touches: the web app, an app and the map (14/11). */
        internal fun restsUntilTouched(shown: Card?, direct: Boolean = false) = !direct && (shown == Card.WEB || shown == Card.MAP)
        private const val KEY_MAP_FULL = "map_full"
        private const val KEY_PAGE = "inline_page"
        /** Width of the consumption's logo, in text sizes: before the kWh/100, before the km (#29). */
        private const val CONS_ICON = 0.8f
        private const val RANGE_ICON = 0.66f
        /** The card's kWh/100 read again every 10 s, as the owner of #29 asked: steady while driving. */
        private const val CONS_REFRESH_MS = 10_000L
        /** Map full screen to restore after a recreation (in addition to the saved state). */
        var mapFullOnRecreate = false
    }
}
