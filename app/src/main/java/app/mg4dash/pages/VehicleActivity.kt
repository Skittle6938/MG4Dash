package app.mg4dash.pages

import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.system.Apps
import app.mg4dash.ui.Dock
import app.mg4dash.ui.PageActivity

/**
 * Vehicle page, redesign "Showroom" (26/11, v4 mock-up): thin Activity wrapper around [VehiclePage].
 */
class VehicleActivity : PageActivity() {
    companion object {
        internal const val GEAR_POLL_MS = 750L
        internal const val SIDE_LIGHTS = 557880099   // VEH_SIDE_LGHT
        /** The emulator's (and the screenshots') gear and lights. */
        @JvmField var MOCK_GEAR: Int? = 1
        @JvmField var MOCK_LIGHTS = false
        /** The emulator's (and the screenshots') windows (FL FR RL RR, 0 closed to 1 open) and doors. */
        @JvmField var MOCK_WINDOWS: List<Float?> = listOf(0f, 0f, 0f, 0f)
        @JvmField var MOCK_LOCKED: Boolean? = true
        /** The car's indicators, speed and brake pressure (the car card's reader; replaced in the tests). */
        @JvmField var motionReader: suspend () -> Triple<Int?, Float?, Int?> = { app.mg4dash.cards.CarCard.readMotionNow() }

        /** The car alive on this page: the car card's Animations option (one option for both), never in maintenance. */
        fun motionOn(ctx: android.content.Context): Boolean =
            app.mg4dash.cards.CardPrefs(ctx, app.mg4dash.ui.HomeSlots.Card.CAR).bool(app.mg4dash.cards.CarCard.ANIMATIONS, true) &&
                !app.mg4dash.system.Maintenance.on(ctx)

        private const val MG4_CONTROL_TTL_MS = 30_000L
        @Volatile private var mg4ControlCached: Boolean? = null
        @Volatile private var mg4ControlAt = 0L

        internal fun isMg4ControlInstalled(c: android.content.Context): Boolean {
            if (!app.mg4dash.BuildConfig.MOCK) {
                val now = android.os.SystemClock.elapsedRealtime()
                val at = mg4ControlAt
                val cached = mg4ControlCached
                if (cached != null && at > 0L && now - at in 0 until MG4_CONTROL_TTL_MS) return cached
            }
            return app.mg4dash.system.Firmware.installed(c, Apps.MG4_CONTROL.packageName).also {
                if (!app.mg4dash.BuildConfig.MOCK) {
                    mg4ControlCached = it
                    mg4ControlAt = android.os.SystemClock.elapsedRealtime()
                }
            }
        }
    }

    /** Laid out to the screen's size: not enlarged in Grand affichage (28/11). */
    override val enlargedWhenBig: Boolean get() = false
    override fun simpleLayout(prefs: app.mg4dash.system.Prefs) = prefs.simpleLayout(prefs.vehicleLayout)
    override val pageTitle get() = getString(R.string.title_vehicle)
    /** No text smaller than the drive modes' names (04/12). */
    override val minTextSp: Float get() = app.mg4dash.ui.MinText.PAGE_SP
    override val page = Dock.Page.VEHICLE

    private val controller by lazy { VehiclePage(this) }

    internal var simpleView: SimpleVehicle?
        get() = controller.simpleView
        set(value) { controller.simpleView = value }

    internal var doorToggleForTest: ((Boolean?) -> Unit)?
        get() = controller.doorToggleForTest
        set(value) { controller.doorToggleForTest = value }

    internal fun toggleDoors(locked: Boolean?) = controller.toggleDoors(locked)

    internal fun mg4ControlInstalled(c: android.content.Context): Boolean = isMg4ControlInstalled(c)

    override fun buildBody() = controller.buildBody()

    override fun render(s: VehicleState) = controller.render(s)

    override fun onResume() {
        super.onResume()
        controller.onResume()
    }

    override fun onStop() {
        super.onStop()
        controller.onStop()
    }
}
