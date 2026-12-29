package app.mg4dash.ui

import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.pages.ClimatePage
import app.mg4dash.pages.EnergyPage
import app.mg4dash.pages.PhonePage
import app.mg4dash.pages.VehiclePage
import app.mg4dash.system.Prefs
import kotlinx.coroutines.launch

/** Lifecycle owner scoped to one slot inside PageDeck, clamped by the host Activity's lifecycle. */
internal class SlotLifecycle(private val host: LifecycleOwner) : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    private var active = false
    private var destroyed = false

    private val observer = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_DESTROY) destroy() else sync()
    }

    override val lifecycle: Lifecycle get() = registry

    init {
        registry.currentState = Lifecycle.State.CREATED
        host.lifecycle.addObserver(observer)
    }

    fun setActive(on: Boolean) {
        if (destroyed) return
        active = on
        sync()
    }

    fun sync() {
        if (destroyed) return
        val hostState = host.lifecycle.currentState
        if (hostState == Lifecycle.State.DESTROYED) {
            destroy()
            return
        }
        val target = if (!active) {
            Lifecycle.State.CREATED
        } else if (hostState.isAtLeast(Lifecycle.State.CREATED)) {
            hostState
        } else {
            Lifecycle.State.CREATED
        }
        if (registry.currentState != target && registry.currentState != Lifecycle.State.DESTROYED) {
            registry.currentState = target
        }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        host.lifecycle.removeObserver(observer)
        if (registry.currentState != Lifecycle.State.DESTROYED) {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }
}

/**
 * Single-activity page switcher mounted inside MainActivity's content area so the shared Dock stays on screen
 * and switching between Home, Vehicle, Energy, Climate and Phone happens instantaneously without recreating Activities.
 */
internal class PageDeck(
    private val activity: AppCompatActivity,
    private val root: LinearLayout,
    private val homeContent: View,
    private val onLeaveHome: () -> Unit,
    private val onEnterHome: () -> Unit,
    private val onPageChanged: (Dock.Page) -> Unit,
) {
    private data class Slot(
        val page: Dock.Page,
        val root: FrameLayout,
        val host: PageHost,
        val content: PageContent,
        val lifecycle: SlotLifecycle,
        val builtSimple: Boolean,
        val builtConfigSig: Int,
        val builtLayoutChoice: Int,
    )

    private val container = FrameLayout(activity)
    private val homeBackground: Drawable? = root.background
    private val slots = mutableMapOf<Dock.Page, Slot>()

    val homeLifecycle = SlotLifecycle(activity).apply { setActive(true) }

    var currentPage: Dock.Page = Dock.Page.HOME
        private set

    internal fun slotView(page: Dock.Page): View? = slots[page]?.root
    internal fun slotContent(page: Dock.Page): PageContent? = slots[page]?.content

    init {
        val parent = homeContent.parent as ViewGroup
        val index = parent.indexOfChild(homeContent)
        val lp = homeContent.layoutParams
        parent.removeViewAt(index)
        container.addView(homeContent, FrameLayout.LayoutParams(-1, -1))
        parent.addView(container, index, lp)
    }

    companion object {
        private fun layoutChoice(prefs: Prefs, page: Dock.Page): Int = when (page) {
            Dock.Page.VEHICLE -> prefs.vehicleLayout
            Dock.Page.ENERGY -> prefs.energyLayout
            Dock.Page.CLIMATE -> prefs.climateLayout
            Dock.Page.PHONE -> prefs.phoneLayout
            Dock.Page.RADIO -> prefs.radioLayout
            else -> 0
        }

        private fun wantsSimple(prefs: Prefs, page: Dock.Page): Boolean = when (page) {
            Dock.Page.VEHICLE, Dock.Page.ENERGY, Dock.Page.CLIMATE, Dock.Page.PHONE, Dock.Page.RADIO ->
                prefs.simpleLayout(layoutChoice(prefs, page))
            else -> false
        }

        /** True when [page] can be hosted inline inside MainActivity's current dock orientation and display scale. */
        fun canHostInline(activity: AppCompatActivity, page: Dock.Page): Boolean {
            if (page == Dock.Page.RADIO) return true
            if (page !in setOf(Dock.Page.VEHICLE, Dock.Page.ENERGY, Dock.Page.CLIMATE, Dock.Page.PHONE)) return false
            val prefs = Prefs(activity)
            val simple = wantsSimple(prefs, page)
            val wantsVertical = simple || prefs.verticalDock || prefs.homeStyle == 1 || BigDisplay.on(activity)
            val wantsBig = BigDisplay.on(activity) && !simple && page == Dock.Page.PHONE
            val hostIsBig = BigDisplay.factor(activity) > 1f
            val hostVertical = (activity as? app.mg4dash.MainActivity)?.mountedVertical ?: Dock.vertical(activity)
            return wantsVertical == hostVertical && wantsBig == hostIsBig
        }
    }

    private fun isStale(slot: Slot): Boolean {
        val prefs = Prefs(activity)
        return slot.builtSimple != wantsSimple(prefs, slot.page) ||
            slot.builtConfigSig != PageActivity.configSig(activity) ||
            slot.builtLayoutChoice != layoutChoice(prefs, slot.page) ||
            (slot.content as? VehiclePage)?.simpleView?.needsRebuild() == true
    }

    private fun destroySlot(page: Dock.Page) {
        val slot = slots.remove(page) ?: return
        slot.content.onPause()
        slot.content.onStop()
        slot.content.onDestroy()
        slot.lifecycle.destroy()
        container.removeView(slot.root)
    }

    fun show(page: Dock.Page, forceResumed: Boolean = false): Boolean {
        if (page == currentPage) return true
        if (page != Dock.Page.HOME && !canHostInline(activity, page)) return false

        // Deactivate outgoing slot
        val outgoing = currentPage
        if (outgoing == Dock.Page.HOME) {
            onLeaveHome()
            homeLifecycle.setActive(false)
            homeContent.visibility = View.GONE
        } else {
            slots[outgoing]?.let { slot ->
                slot.content.onPause()
                slot.content.onStop()
                slot.lifecycle.setActive(false)
                slot.root.visibility = View.GONE
            }
        }

        // Rebuild stale target slot before showing
        if (page != Dock.Page.HOME) {
            slots[page]?.let { existing ->
                if (isStale(existing)) destroySlot(page)
            }
        }

        val hostResumed = forceResumed || activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        // Activate incoming slot
        if (page == Dock.Page.HOME) {
            root.background = homeBackground
            homeContent.visibility = View.VISIBLE
            currentPage = Dock.Page.HOME
            homeLifecycle.setActive(true)
            if (hostResumed) onEnterHome()
            onPageChanged(Dock.Page.HOME)
        } else {
            val slot = slots.getOrPut(page) { buildSlot(page) }
            root.setBackgroundResource(R.drawable.bg_root)
            slot.root.visibility = View.VISIBLE
            currentPage = page
            slot.lifecycle.setActive(true)
            if (hostResumed) slot.content.onResume()
            onPageChanged(page)
        }
        return true
    }

    private fun buildSlot(page: Dock.Page): Slot {
        val prefs = Prefs(activity)
        val simple = wantsSimple(prefs, page)
        val kit = Kit(activity)
        val slotRoot = FrameLayout(activity).apply { visibility = View.GONE }
        val col = kit.column()
        val header = kit.row()
        val pageTitle = activity.getString(
            when (page) {
                Dock.Page.VEHICLE -> R.string.title_vehicle
                Dock.Page.ENERGY -> R.string.title_energy
                Dock.Page.CLIMATE -> R.string.title_climate
                Dock.Page.PHONE -> R.string.title_phone
                else -> R.string.dock_home
            }
        )
        // Match PageActivity header layout (fog light safe corner + 20sp title); Radio uses the full height in both modes
        header.addView(View(activity), kit.lp(if (Dock.vertical(activity)) kit.dp(4) else kit.dp(Kit.fogSafeDp(activity)), 1))
        val title = kit.title(pageTitle).apply { textSize = 20f; gravity = Gravity.CENTER_VERTICAL }
        header.addView(title, kit.lp(0, kit.dp(52), 1f, l = 8))
        val showHeader = !simple && page != Dock.Page.RADIO
        if (showHeader) col.addView(header, kit.lp(-1, -2))

        val body = kit.row().apply { isBaselineAligned = false }
        val scrollsWhenBig = page != Dock.Page.PHONE
        if (!showHeader) {
            col.addView(body, kit.lp(-1, 0, 1f))
        } else if (BigDisplay.factor(activity) > 1f && scrollsWhenBig) {
            col.addView(ScrollView(activity).apply {
                isFillViewport = true
                isVerticalScrollBarEnabled = true
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(body, FrameLayout.LayoutParams(-1, -2))
            }, kit.lp(-1, 0, 1f, t = 8))
        } else {
            col.addView(body, kit.lp(-1, 0, 1f, t = 8))
        }
        slotRoot.addView(col, FrameLayout.LayoutParams(-1, -1))
        container.addView(slotRoot, FrameLayout.LayoutParams(-1, -1))

        val slotLifecycle = SlotLifecycle(activity)
        val textFloor: Float? = when (page) {
            Dock.Page.VEHICLE, Dock.Page.ENERGY -> MinText.PAGE_SP
            else -> null
        }

        val host = object : PageHost {
            override val activity: AppCompatActivity get() = this@PageDeck.activity
            override val pageLifecycle: LifecycleOwner get() = slotLifecycle
            override val kit: Kit get() = kit
            override val header: LinearLayout get() = header
            override val body: LinearLayout get() = body
            override val simple: Boolean get() = simple
            override val closedForMaintenance: Boolean get() = false
            override val textFloor: Float? get() = textFloor
            override val backdropLayer: ViewGroup get() = slotRoot
            override fun requestRebuild() {
                if (activity.isFinishing || Themes.popupOpen(activity)) return
                val wasActive = currentPage == page
                destroySlot(page)
                if (wasActive) {
                    val rebuilt = buildSlot(page)
                    slots[page] = rebuilt
                    rebuilt.root.visibility = View.VISIBLE
                    rebuilt.lifecycle.setActive(true)
                    if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) rebuilt.content.onResume()
                }
            }
        }

        val content: PageContent = when (page) {
            Dock.Page.VEHICLE -> VehiclePage(host)
            Dock.Page.ENERGY -> EnergyPage(host)
            Dock.Page.CLIMATE -> ClimatePage(host)
            Dock.Page.PHONE -> PhonePage(host)
            Dock.Page.RADIO -> app.mg4dash.radio.RadioPage(host)
            else -> error("Unsupported inline page: $page")
        }

        content.buildBody()
        textFloor?.let { MinText.keep(body, it); MinText.keep(header, it) }
        FadeOutline.applyToSubtree(slotRoot)

        slotLifecycle.lifecycleScope.launch {
            slotLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                CarBridge.state.collect { content.render(it) }
            }
        }

        return Slot(
            page = page,
            root = slotRoot,
            host = host,
            content = content,
            lifecycle = slotLifecycle,
            builtSimple = simple,
            builtConfigSig = PageActivity.configSig(activity),
            builtLayoutChoice = layoutChoice(prefs, page),
        )
    }

    fun onHostResume() {
        homeLifecycle.sync()
        if (currentPage == Dock.Page.HOME) return
        val page = currentPage
        val slot = slots[page] ?: return
        if (!canHostInline(activity, page)) {
            show(Dock.Page.HOME, forceResumed = true)
            return
        }
        if (isStale(slot)) {
            destroySlot(page)
            val rebuilt = buildSlot(page)
            slots[page] = rebuilt
            rebuilt.root.visibility = View.VISIBLE
            rebuilt.lifecycle.setActive(true)
            rebuilt.content.onResume()
            return
        }
        slot.lifecycle.sync()
        slot.content.onResume()
    }

    fun onHostPause() {
        homeLifecycle.sync()
        if (currentPage != Dock.Page.HOME) {
            slots[currentPage]?.let {
                it.content.onPause()
                it.lifecycle.sync()
            }
        }
    }

    fun onHostStop() {
        homeLifecycle.sync()
        if (currentPage != Dock.Page.HOME) {
            slots[currentPage]?.let {
                it.content.onStop()
                it.lifecycle.sync()
            }
        }
    }

    fun onHostDestroy() {
        slots.values.toList().forEach { slot ->
            slot.content.onStop()
            slot.content.onDestroy()
            slot.lifecycle.destroy()
            container.removeView(slot.root)
        }
        slots.clear()
        homeLifecycle.destroy()
    }
}
