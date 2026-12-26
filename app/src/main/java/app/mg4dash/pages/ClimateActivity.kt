package app.mg4dash.pages

import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.ui.Dock
import app.mg4dash.ui.PageActivity

/** Climate page: thin Activity wrapper around [ClimatePage]. */
class ClimateActivity : PageActivity() {
    /** Laid out to the screen's size: not enlarged in Grand affichage (28/11). */
    override val enlargedWhenBig: Boolean get() = false
    override fun simpleLayout(prefs: app.mg4dash.system.Prefs) = prefs.simpleLayout(prefs.climateLayout)
    override val pageTitle get() = getString(R.string.title_climate)
    override val page = Dock.Page.CLIMATE

    private val controller by lazy { ClimatePage(this) }

    @androidx.annotation.VisibleForTesting internal var forceShot: Boolean
        get() = controller.forceShot
        set(value) { controller.forceShot = value }

    override fun buildBody() = controller.buildBody()

    override fun render(s: VehicleState) = controller.render(s)

    override fun onResume() {
        super.onResume()
        controller.onResume()
    }

    override fun onPause() {
        super.onPause()
        controller.onPause()
    }

    override fun onDestroy() {
        controller.onDestroy()
        super.onDestroy()
    }
}

/** The cabin's paint patch seen in the rear-view mirror (cabin.json's "_b" file, whatever its format). */
internal fun cabinMirrorPatch(file: String) = file.substringBeforeLast('.').endsWith("_b")
