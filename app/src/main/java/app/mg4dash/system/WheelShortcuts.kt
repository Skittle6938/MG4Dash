package app.mg4dash.system

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.apps.AppsActivity
import app.mg4dash.car.CarWindows
import app.mg4dash.climate.ClimatePopup
import app.mg4dash.pages.*
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.ui.Toasts

enum class WheelSide(val title: Int) { LEFT(R.string.wh_left), RIGHT(R.string.wh_right) }
enum class WheelPress(val title: Int) { SHORT(R.string.wh_short), LONG(R.string.wh_long), DOUBLE(R.string.wh_double) }

enum class WheelPage(val title: Int, val screen: Class<*>) {
    HOME(R.string.dock_home, MainActivity::class.java), VEHICLE(R.string.dock_vehicle, VehicleActivity::class.java),
    ENERGY(R.string.dock_energy, EnergyActivity::class.java), CLIMATE(R.string.dock_climate, ClimateActivity::class.java),
    PHONE(R.string.dock_phone, PhoneActivity::class.java), SOUND(R.string.title_sound, SoundActivity::class.java),
    TRIPS(R.string.title_trips, TripsActivity::class.java), APPS(R.string.apps_all, AppsActivity::class.java),
    SETTINGS(R.string.dock_settings, SettingsActivity::class.java)
}

/**
 * One recognizer per physical star. Repeated down and isolated up reports are harmless. [atPress]: the short press is the
 * star's only one, given at the press itself, nothing to wait for.
 */
internal class StarGestures(
    private val handler: Handler, private val doubleAssigned: () -> Boolean,
    private val emit: (WheelPress) -> Unit, private val atPress: () -> Boolean = { false }
) {
    private var pressed = false
    private var held = false
    private var second = false
    private var waiting = false
    private val short = Runnable { if (waiting) { waiting = false; emit(WheelPress.SHORT) } }
    private val long = Runnable {
        if (pressed && !held) {
            held = true
            if (second) { second = false; emit(WheelPress.SHORT) }
            emit(WheelPress.LONG)
        }
    }

    fun event(down: Boolean, nativeLong: Boolean) {
        if (down && !pressed) {
            pressed = true
            held = false
            second = waiting
            waiting = false
            handler.removeCallbacks(short)
            if (!second && atPress()) { held = true; emit(WheelPress.SHORT) }
            else handler.postDelayed(long, 500)
        }
        if (nativeLong && pressed) long.run()
        if (down || !pressed) return
        pressed = false
        handler.removeCallbacks(long)
        when {
            held -> Unit
            second -> emit(WheelPress.DOUBLE)
            doubleAssigned() -> { waiting = true; handler.postDelayed(short, 300) }
            else -> emit(WheelPress.SHORT)
        }
        second = false
    }

    fun reset() {
        handler.removeCallbacks(short); handler.removeCallbacks(long)
        pressed = false; held = false; waiting = false; second = false
    }
}

object WheelShortcuts {
    const val OPEN = "windows/open"
    const val CLOSE = "windows/close"
    const val STOP = "windows/stop"
    /** Short press only: the climate pop-up, MG4Dash's own ([ClimatePopup], #255) or, where it does not hold, the car's ([WheelNative]). */
    const val HVAC_POPUP = "native/hvac_popup"
    /** #207: what the bar's Android Auto button does (the phone's projection, MG4Link or the chosen app), any press. */
    const val PROJECTION = "open/projection"
    /** #274: cycle to the next profile in order (wrapping around to the first). */
    const val PROFILE_NEXT = "profiles/next"
    /** #262: any installed app assigned to a star button, toggling back to MG4Dash home when already in front. */
    const val APP_PREFIX = "app/"
    fun appTarget(cn: android.content.ComponentName): String = APP_PREFIX + cn.flattenToString()
    fun appComponent(target: String?): android.content.ComponentName? =
        target?.takeIf { it.startsWith(APP_PREFIX) }?.removePrefix(APP_PREFIX)?.let { android.content.ComponentName.unflattenFromString(it) }
    /** Heated seats and steering wheel (#162): commands, for equipped cars only ([app.mg4dash.car.CarBridge.heatingShown]). */
    const val SEAT_HEAT_L = "heat/seat_l"
    const val SEAT_HEAT_R = "heat/seat_r"
    const val WHEEL_HEAT = "heat/wheel"
    /** MG4Zorst's engine sound on / off (its issue #1), with MG4Zorst 0.2.10 or later; its answer told by a message. */
    const val ZORST = "zorst/toggle"
    /** #231: ACC and TJA in turn, and the next lane keeping mode; each tells the mode once the car confirms it. */
    const val CRUISE = "aid/cruise"
    const val LANE = "aid/lane"
    fun aid(target: String?): AidSwitch.Aid? = when (target) { CRUISE -> AidSwitch.Aid.CRUISE; LANE -> AidSwitch.Aid.LANE; else -> null }
    fun aidLabel(target: String?): Int? = when (target) { CRUISE -> R.string.wh_cruise; LANE -> R.string.wh_lane; else -> null }
    /** Offered once the car gives the aid's mode. */
    fun aidOffered(target: String?): Boolean = aid(target)?.read(app.mg4dash.car.CarBridge.state.value) != null
    /** The seats' commands where the car has the seats, the wheel's where it has the wheel. */
    fun heatOffered(c: android.content.Context, target: String?): Boolean = when (target) {
        SEAT_HEAT_L, SEAT_HEAT_R -> app.mg4dash.car.CarBridge.seatsShown(c)
        WHEEL_HEAT -> app.mg4dash.car.CarBridge.wheelShown(c)
        else -> false
    }
    fun heatLabel(target: String?): Int? = when (target) {
        SEAT_HEAT_L -> R.string.pf_seat_left; SEAT_HEAT_R -> R.string.pf_seat_right; WHEEL_HEAT -> R.string.sc_wheel_heat
        else -> null
    }
    /**
     * The pop-up, on every firmware (06/12: the same "*" setting on all of them); where MG4Dash cannot set the
     * car's function and read it back, the choice says to set it in the car's settings ([WheelNative.manual]).
     */
    fun popupOffered(press: WheelPress) = press == WheelPress.SHORT

    /**
     * What a press runs: nothing for the pop-up (opened by [ClimatePopup] or by the car), and no page while the pop-up is
     * shown, only profiles, commands and windows (30/11).
     */
    internal fun runs(target: String?, popupShown: Boolean): Boolean = when {
        target == null || target == HVAC_POPUP -> false
        popupShown && (target.startsWith("page/") || target.startsWith(APP_PREFIX) || target == PROJECTION) -> false
        else -> true
    }
    private fun popupShown() = ClimatePopup.shown ||
        app.mg4dash.car.CarProps.getInt(app.mg4dash.car.CarProps.SWC_FUNCTION) == app.mg4dash.climate.WheelCentre.CLIMATE
    private val main = Handler(Looper.getMainLooper())
    private val gestures = mutableMapOf<WheelSide, StarGestures>()
    private fun prefs(c: Context) = c.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE)
    private fun key(s: WheelSide, p: WheelPress) = "wheel_shortcut_${s.name}_${p.name}"
    fun action(c: Context, s: WheelSide, p: WheelPress) = prefs(c).getString(key(s, p), null)
    fun assigned(c: Context, s: WheelSide) = WheelPress.values().any { action(c, s, it) != null }
    fun set(c: Context, s: WheelSide, p: WheelPress, value: String?) {
        gestures.remove(s)?.reset()
        prefs(c).edit().putString(key(s, p), value).apply()
        // "None" on the short press: the car told once to do nothing; otherwise the usual sync
        if (p == WheelPress.SHORT && value == null) WheelNative.noneChosen(c, s) else WheelNative.sync(c, s)
        ClimatePopup.changed(c)
    }
    fun clear(c: Context, s: WheelSide) {
        gestures.remove(s)?.reset()
        prefs(c).edit().also { e -> WheelPress.values().forEach { e.remove(key(s, it)) } }.apply()
        WheelNative.sync(c, s)
        ClimatePopup.changed(c)
    }
    fun forgetProfile(c: Context, id: String) {
        for (s in WheelSide.values()) for (p in WheelPress.values())
            if (action(c, s, p) == "profile/$id") set(c, s, p, null)
    }
    // MG4Control's MG4ControlService documents 17 / 286 / 18. Dash's A9 launcher also reports left as 5.
    internal fun side(code: Int, gen: Firmware.Gen): WheelSide? = when {
        code == 17 -> WheelSide.LEFT
        code == 18 || code == 286 -> WheelSide.RIGHT
        code == 5 && Firmware.familyOf(gen) == Firmware.Family.A9 -> WheelSide.LEFT
        else -> null
    }

    fun report(c: Context, side: WheelSide, down: Boolean, long: Boolean) {
        if (!assigned(c, side) || Prefs(c).valetMode) { gestures[side]?.reset(); return }
        gestures.getOrPut(side) {
            val app = c.applicationContext
            StarGestures(main, { action(app, side, WheelPress.DOUBLE) != null },
                emit = { press -> if (!Prefs(app).valetMode) emitted(app, action(app, side, press)) },
                atPress = { popupAtPress(app, side) })
        }.event(down, long)
    }

    private fun emitted(app: Context, target: String?) {
        if (target == HVAC_POPUP) { if (ClimatePopup.own(app)) ClimatePopup.toggle(app); return }
        if (runs(target, popupShown())) run(app, target)
    }

    /** MG4Dash's climate pop-up at the press itself, as the car's, when the star has no other press to tell it from. */
    private fun popupAtPress(c: Context, s: WheelSide) = action(c, s, WheelPress.SHORT) == HVAC_POPUP &&
        action(c, s, WheelPress.LONG) == null && action(c, s, WheelPress.DOUBLE) == null && ClimatePopup.own(c)

    fun windowLabel(target: String?): Int? = when (target) {
        OPEN -> R.string.wh_open_windows; CLOSE -> R.string.wh_close_windows; STOP -> R.string.wh_stop_windows
        else -> null
    }
    fun label(c: Context, target: String?): String {
        Shortcuts.Slot.Ha.decode(target)?.let {
            val name = c.getString(R.string.du_ha) + " · " + it.label.ifBlank { it.entityId }
            return if (Shortcuts.asksFirst(Prefs(c), it)) name + " · " + c.getString(R.string.ha_confirm_short) else name
        }
        appComponent(target)?.let { return Shortcuts.appLabel(c, it) }
        if (target?.startsWith("profile/") == true)
            return Profiles.list(c).firstOrNull { it.id == target.substringAfter('/') }?.let { c.getString(R.string.pf_menu, it.name) } ?: c.getString(R.string.wh_none)
        if (target == PROFILE_NEXT) return c.getString(R.string.wh_profile_next)
        if (target == ZORST) return c.getString(R.string.zs_wheel)
        if (target == HVAC_POPUP) return c.getString(R.string.wh_hvac_popup)
        if (target == PROJECTION) return c.getString(R.string.wh_projection)
        return c.getString(WheelPage.values().find { target == "page/" + it.name }?.title ?: windowLabel(target) ?: heatLabel(target) ?: aidLabel(target) ?: R.string.wh_none)
    }

    /** The apps the Android Auto button can open: Android Auto (MG4Link), CarPlay and the app chosen for the button. */
    internal fun projectionPackages(c: Context): Set<String> = setOfNotNull(Apps.ANDROID_AUTO.packageName, Apps.CARPLAY.packageName,
        Prefs(c).dockAaTarget?.let { android.content.ComponentName.unflattenFromString(it)?.packageName })

    /** #207 toggle: one of the button's apps is the top task. */
    internal fun projectionInFront(top: String?, packages: Set<String>) = top != null && top in packages

    internal var topApp: (Context) -> String? = ::topPackage

    @Suppress("DEPRECATION")
    internal fun topPackage(c: Context): String? = try {
        (c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getRunningTasks(1).firstOrNull()?.topActivity?.packageName
    } catch (_: Exception) { null }

    internal fun run(c: Context, target: String?) {
        target ?: return
        when {
            target.startsWith("ha|") -> Shortcuts.Slot.Ha.decode(target)?.let { Shortcuts.runHa(c, it) }
            target == PROFILE_NEXT -> {
                val list = Profiles.list(c)
                val cur = Profiles.current(c)
                val nextId = Profiles.nextId(list.map { it.id }, cur.id)
                if (nextId == null) {
                    Toasts.show(c, c.getString(R.string.pf_switched, cur.name))
                } else {
                    val next = list.find { it.id == nextId } ?: return
                    if (!Profiles.switchTo(c, next.id, "wheel")) Toasts.show(c, c.getString(R.string.pf_switched, next.name))
                }
            }
            target.startsWith("profile/") -> {
                val id = target.substringAfter('/')
                val profile = Profiles.list(c).find { it.id == id } ?: return
                if (!Profiles.switchTo(c, id, "wheel")) Toasts.show(c, c.getString(R.string.pf_switched, profile.name))
            }
            target.startsWith("page/") -> {
                val page = WheelPage.values().find { it.name == target.substringAfter('/') } ?: return
                c.startActivity(Intent(c, page.screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
            appComponent(target) != null -> {
                val cn = appComponent(target)!!
                if (topApp(c) == cn.packageName) {
                    Log.i("WheelShortcuts", "star: ${cn.packageName} in front, back to MG4Dash's home")
                    c.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .setComponent(HomeSwitcher.ours(c)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
                } else {
                    if (Camera360.its(cn.packageName) && Camera360.open(c, cn.packageName)) return
                    CallScreenGuard.openedOnPurpose(cn.packageName)
                    try {
                        c.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(cn)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
                    } catch (e: Exception) {
                        Log.w("WheelShortcuts", "opening ${cn.flattenToShortString()}: ${e.message}")
                        Toasts.show(c, c.getString(R.string.app_unavailable, Shortcuts.appLabel(c, cn)))
                    }
                }
            }
            // A toggle: Android Auto in front goes back to MG4Dash's home (the app and its connection stay);
            // otherwise the bar's button through its invisible relay (a service has no activity to open it from)
            target == PROJECTION -> if (projectionInFront(topApp(c), projectionPackages(c))) {
                Log.i("WheelShortcuts", "star: Android Auto in front, back to MG4Dash's home")
                c.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setComponent(HomeSwitcher.ours(c)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            } else c.startActivity(Intent(c, app.mg4dash.ui.OpenProjectionActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            target == ZORST -> Zorst.wheel(c)
            aid(target) != null -> AidSwitch.step(c, aid(target)!!)
            // Set earlier on a car without them: nothing
            heatLabel(target) != null -> if (heatOffered(c, target)) when (target) {
                SEAT_HEAT_L -> app.mg4dash.car.CarBridge.stepSeatHeat(true)
                SEAT_HEAT_R -> app.mg4dash.car.CarBridge.stepSeatHeat(false)
                else -> app.mg4dash.car.CarBridge.toggleWheelHeat()
            }
            windowLabel(target) != null -> {
                if (!CarWindows.available) { Toasts.show(c, R.string.dv_unavailable); return }
                if (target == STOP) CarWindows.stopAll("wheel") else CarWindows.all(target == OPEN, "wheel")
            }
        }
    }
}
