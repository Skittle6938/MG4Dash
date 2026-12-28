package app.mg4dash.ui

import android.os.Bundle
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import kotlinx.coroutines.launch

/**
 * Secondary page (Climate, Vehicle…): "‹ Home | TITLE | actions" header + content,
 * full screen, refreshed at each vehicle state.
 */
abstract class PageActivity : AppCompatActivity(), PageHost {
    companion object {
        internal fun configSig(context: android.content.Context): Int {
            val p = app.mg4dash.system.Prefs(context)
            return listOf(
                app.mg4dash.system.AppLanguage.chosen(context),
                p.shortcutsMenu, p.connectionIcons, p.dockAaTarget, p.dockSlot,
                p.units, p.pressureUnit, p.clock12, p.heatedSeats, p.onePedalChoice,
                p.xpower, p.powerVa, p.chargeHistory, p.cabinTempSource,
                p.climateHoldEnabled, p.ownKeyboard, p.dockLongPress,
            ).hashCode()
        }
    }

    override val activity: AppCompatActivity get() = this
    override val pageLifecycle: LifecycleOwner get() = this
    override fun requestRebuild() {
        if (!isFinishing && !Themes.popupOpen(this)) Themes.recreateSmooth(this)
    }
    /** Grand affichage: this screen enlarged (BigDisplay), Android's own setting untouched. */
    override fun attachBaseContext(newBase: android.content.Context) =
        super.attachBaseContext(app.mg4dash.ui.BigDisplay.wrap(newBase, big = enlargedWhenBig && app.mg4dash.ui.BigDisplay.on(newBase) &&
            !simpleLayout(app.mg4dash.system.Prefs(newBase))))

    /**
     * Enlarged in Grand affichage. False for the pages laid out to the screen's exact size (Energy, Vehicle, Climate:
     * enlarged they went off the screen, the owner 28/11). A getter, read before the page's own fields are set.
     */
    protected open val enlargedWhenBig: Boolean get() = true
    private val edgeSwipe by lazy { EdgeSwipe(this) }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean =
        edgeSwipe.onTouch(ev, window.decorView.width) { super.dispatchTouchEvent(it) } || super.dispatchTouchEvent(ev)

    override lateinit var kit: Kit
        protected set
    override lateinit var header: LinearLayout
        protected set
    override lateinit var body: LinearLayout
        protected set
    private var themeSig = 0
    private var builtVertical = false
    private var builtConfigSig = 0
    /** Only the four main pages opt in. Their detail activities can share the same dock entry. */
    protected open fun simpleLayout(prefs: app.mg4dash.system.Prefs): Boolean = false
    override var simple = false
        internal set
    private fun wantsSimple() = simpleLayout(app.mg4dash.system.Prefs(this))
    private var builtRight = false
    private fun layoutChanged() = simple != wantsSimple() || (builtVertical && builtRight != Dock.rightSide(this))

    private fun pageConfigSig(): Int = configSig(this)

    /** Auto mode: day / night switch (lights) while the page is open. */
    private val themeWatch = object : Runnable {
        override fun run() {
            if ((Themes.signature(this@PageActivity) != themeSig || layoutChanged()) && !Themes.popupOpen(this@PageActivity)) { Themes.publish(this@PageActivity); Themes.recreateSmooth(this@PageActivity); return }
            body.postDelayed(this, 5000)
        }
    }

    /** The whole body scrolls in Grand affichage when it does not fit; false for a page that scrolls its own lists. */
    protected open val scrollsWhenBig: Boolean = true

    /** No text of the page under this size (sp), whatever builds it ([MinText]); null: no floor. */
    protected open val minTextSp: Float? = null
    /** The page's text floor, for whatever builds its texts ([MinText.floorOf]). */
    override val textFloor: Float? get() = minTextSp

    abstract val pageTitle: String
    abstract val page: Dock.Page
    abstract fun buildBody()
    abstract fun render(s: VehicleState)

    /** Closed at once in maintenance mode (its onCreate went no further). */
    override var closedForMaintenance = false
        protected set

    override fun onPause() {
        CallBanner.pause(this)
        super.onPause()
        if (!closedForMaintenance) body.removeCallbacks(themeWatch)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (app.mg4dash.system.Maintenance.closeIfOn(this)) { closedForMaintenance = true; return }
        simple = wantsSimple()
        val simpleRight = simple && Dock.rightSide(this)
        Themes.apply(this)
        themeSig = Themes.signature(this)
        builtConfigSig = pageConfigSig()
        kit = Kit(this)
        val root = kit.column().apply {
            setBackgroundResource(R.drawable.bg_root)
            setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
        }
        header = kit.row()
        // Top left corner left free: MG overlays the fog light button there.
        // (with the vertical bar, the button sits on the bar: no room to leave)
        header.addView(android.view.View(this), kit.lp(if (Dock.vertical(this)) kit.dp(4) else kit.dp(Kit.fogSafeDp(this)), 1))
        // Fixed height: the header keeps the same size on all pages.
        val title = kit.title(pageTitle).apply { textSize = 20f; gravity = android.view.Gravity.CENTER_VERTICAL }
        header.addView(title, kit.lp(0, kit.dp(52), 1f, l = 8))
        if (!simple) root.addView(header, kit.lp(-1, -2))
        body = kit.row().apply { isBaselineAligned = false }
        // Grand affichage: the panels that do not fit scroll, never cut (the page has 456 dp of height instead of 636),
        // unless the page scrolls its own lists
        if (simple) {
            root.setPadding(kit.dp(if (simpleRight) 12 else 16), kit.dp(12), kit.dp(if (simpleRight) 16 else 12), kit.dp(12))
            root.addView(body, kit.lp(-1, 0, 1f))
        } else if (BigDisplay.factor(this) > 1f && scrollsWhenBig) root.addView(android.widget.ScrollView(this).apply {
            isFillViewport = true; isVerticalScrollBarEnabled = true; overScrollMode = android.view.View.OVER_SCROLL_NEVER
            addView(body, android.widget.FrameLayout.LayoutParams(-1, -2))
        }, kit.lp(-1, 0, 1f, t = 8))
        else root.addView(body, kit.lp(-1, 0, 1f, t = 8))
        // Same dock as on home: move directly from one page to another.
        val dock = LinearLayout(this)   // appearance set by Dock.build(), as on home
        root.addView(dock, kit.lp(-1, kit.dp(84), t = 12))
        Dock.mount(this, root, dock, page, gapDp = if (simple) SimpleHome.GAP else 12)
        builtVertical = Dock.vertical(this)
        builtRight = builtVertical && Dock.rightSide(this)
        setContentView(root)
        buildBody()
        minTextSp?.let { MinText.keep(body, it); MinText.keep(header, it) }
        // Style body panels synchronously so standalone pages avoid a 2-frame unstyled flash (#40).
        FadeOutline.applyToSubtree(body)
        // Same panel outline as home, faded or full according to the setting (#40)
        FadeOutline.applyTo(root)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { CarBridge.state.collect { render(it) } }
        }
    }

    override fun onResume() {
        super.onResume()
        if (!app.mg4dash.BuildConfig.MOCK) CallBanner.attach(this)
        if (closedForMaintenance) return
        if (Themes.signature(this) != themeSig || Dock.vertical(this) != builtVertical || layoutChanged() || pageConfigSig() != builtConfigSig) { Themes.recreateSmooth(this); return }
        CarBridge.setForeground(true)
        body.postDelayed(themeWatch, 5000)
        Fullscreen.apply(this)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (Dock.isTopPage(this)) {
            startActivity(
                android.content.Intent(this, app.mg4dash.MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION)
                    .putExtra(app.mg4dash.MainActivity.EXTRA_PAGE, Dock.Page.HOME.name)
            )
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        if (closedForMaintenance) { super.onWindowFocusChanged(hasFocus); return }
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            CarBridge.onAppFocusChanged(this, true)
            Fullscreen.focusBack(this)
        } else {
            CarBridge.onAppFocusChanged(this, false)
            if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                CarBridge.onAppFocusLost(this)
            }
        }
    }
}
