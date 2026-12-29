package app.mg4dash.home

import app.mg4dash.MainActivity
import app.mg4dash.car.CarBridge
import app.mg4dash.system.Profiles
import app.mg4dash.ui.Dock
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.Themes

/** Immutable snapshot of the configuration a [MainActivity] instance was built with. */
internal data class HomeBuildSpec(
    val simpleMode: Boolean,
    val slotLayout: HomeSlots.Layout?,
    val vertical: Boolean,
    val right: Boolean,
    val shortcutsMenu: Boolean,
    val hideTitles: Boolean,
    val heatingKey: Int,
    val cardPower: Boolean,
    val cardsOff: Set<String>,
    val powerVa: Boolean,
    val xpower: Boolean,
    val heatedSeats: Int,
    val connectionIcons: Boolean,
    val dockLongPress: Boolean,
    val themeSig: Int,
    val generation: Any?,
) {
    /** True when current settings or theme differ from this build and require recreating the screen. */
    fun needsRecreate(now: HomeBuildSpec): Boolean =
        now.simpleMode != simpleMode ||
            (!simpleMode && now.slotLayout != slotLayout) ||
            now.vertical != vertical ||
            (vertical && now.right != right) ||
            now.shortcutsMenu != shortcutsMenu ||
            now.hideTitles != hideTitles ||
            now.heatingKey != heatingKey ||
            (!simpleMode && now.cardPower != cardPower) ||
            (!simpleMode && now.cardsOff != cardsOff) ||
            (!simpleMode && (now.powerVa != powerVa || now.xpower != xpower)) ||
            now.connectionIcons != connectionIcons ||
            now.dockLongPress != dockLongPress ||
            now.themeSig != themeSig

    companion object {
        fun capture(
            host: MainActivity,
            simpleMode: Boolean = host.prefs.homeStyle == 1,
            slotLayout: HomeSlots.Layout? = if (simpleMode) null else HomeSlots.layoutOf(host.prefs),
            cardPower: Boolean = host.prefs.energyCardPower && !simpleMode,
        ): HomeBuildSpec = HomeBuildSpec(
            simpleMode = simpleMode,
            slotLayout = slotLayout,
            vertical = Dock.vertical(host),
            right = Dock.rightSide(host),
            shortcutsMenu = host.prefs.shortcutsMenu,
            hideTitles = host.prefs.hideTitles,
            heatingKey = CarBridge.heatingKey(host),
            cardPower = cardPower,
            cardsOff = if (simpleMode) emptySet() else host.prefs.cardsOff,
            powerVa = host.prefs.powerVa,
            xpower = host.prefs.xpower,
            heatedSeats = host.prefs.heatedSeats,
            connectionIcons = host.prefs.connectionIcons,
            dockLongPress = host.prefs.dockLongPress,
            themeSig = Themes.signature(host),
            generation = Profiles.generation(host),
        )
    }
}
