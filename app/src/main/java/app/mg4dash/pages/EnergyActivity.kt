package app.mg4dash.pages

import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.ui.Dock
import app.mg4dash.ui.PageActivity

/**
 * Energy page: thin Activity wrapper around [EnergyPage].
 */
class EnergyActivity : PageActivity() {
    /** Laid out to the screen's size: not enlarged in Grand affichage (28/11). */
    override val enlargedWhenBig: Boolean get() = false
    override fun simpleLayout(prefs: app.mg4dash.system.Prefs) = prefs.simpleLayout(prefs.energyLayout)
    override val pageTitle get() = getString(R.string.title_energy)
    /** No text smaller than the Vehicle page's drive modes (04/12). */
    override val minTextSp: Float get() = app.mg4dash.ui.MinText.PAGE_SP
    override val page = Dock.Page.ENERGY

    private val controller by lazy { EnergyPage(this) }

    override fun buildBody() = controller.buildBody()

    override fun render(s: VehicleState) = controller.render(s)

    override fun onResume() {
        super.onResume()
        controller.onResume()
    }

    override fun onDestroy() {
        controller.onDestroy()
        super.onDestroy()
    }
}
