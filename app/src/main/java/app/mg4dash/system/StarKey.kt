package app.mg4dash.system

import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.SaicHvacPage
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import app.mg4dash.media.MediaHub
import app.mg4dash.radio.RadioEngine
import app.mg4dash.climate.ClimatePopup
import app.mg4dash.climate.WheelCentre
import app.mg4dash.ui.PopupLeds

/**
 * Steering wheel "*" button set to the 360 camera (issue #33). The SAIC launcher's service does receive
 * the button, but opens the camera through its own home screen, missing when
 * MG4Dash replaces it: nothing happens. Listen to the same broadcast
 * (com.saic.keyevent.hardkey.report, code 5 = left "*") and start the camera service as
 * it would. The button's other functions (drive mode, regeneration…) stay with SAIC.
 */
object StarKey {
    private const val TAG = "StarKey"
    /** Beyond this, the camera is considered closed in another way (on-screen button, while driving). */
    private const val AVM_OPEN_MS = 3 * 60_000L
    private const val ACTION = "com.saic.keyevent.hardkey.report"
    private const val KEY_LEFT_STAR = 5
    /** Climate key under the screen, old firmwares (found in their SystemUI, #62). */
    private const val KEY_HVAC = 288
    /** Right joystick (codes found on SWI173, #33, and in MG4Control): 299 left, 300 right, 301 OK. */
    private const val JOY_LEFT = 299
    private const val JOY_RIGHT = 300
    private const val JOY_OK = 301
    /** Stock launcher's media keys (SwcManager): 88 previous, 87 next. */
    private const val KEY_MEDIA_PREVIOUS = 88
    private const val KEY_MEDIA_NEXT = 87
    /** Volume: joystick up / down (297 / 298) and Android volume keys (24 / 25). */
    private val VOLUME_KEYS = setOf(297, 298, 24, 25)
    private const val SWC_HEAD_UNIT = 0
    /** Settings.System: left "*" function; 3 = rear / 360 camera (SAIC CarHardKey). */
    private const val STAR_FUNCTION = "star_key_function"
    /** Same for the right "*". */
    private const val RIGHT_STAR_FUNCTION = "right_star_key_function"
    private const val KEY_LEFT_STAR_ALT = 17
    private const val KEY_RIGHT_STAR = 286
    private const val KEY_RIGHT_STAR_ALT = 18
    private const val FUNCTION_AVM = 3

    internal fun code(i: Intent) = i.getIntExtra("android.intent.extra.hardkey.keycode",
        i.getIntExtra("keycode", i.getIntExtra("keyCode", -1)))

    fun start(context: Context) {
        if (app.mg4dash.system.Maintenance.blocks(context, "StarKey")) return
        val app = context.applicationContext
        var radioWheelLongFired = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val code = code(i)
                // #179: the climate key under the screen pressed: the driver's choice, the climate put back stops
                if (code == KEY_HVAC) { ClimateAtStop.userTouched("climate key"); ClimatePopup.close("the climate key") }
                // The climate pop-up may come or go with a "*": its live lamps follow it (30/11)
                if (code == KEY_LEFT_STAR || code == KEY_LEFT_STAR_ALT || code == KEY_RIGHT_STAR || code == KEY_RIGHT_STAR_ALT)
                    PopupLeds.starPressed(c, code, i.getBooleanExtra("android.intent.extra.hardkey.down", false),
                        i.getBooleanExtra("android.intent.extra.hardkey.longpress", false))
                val side = WheelShortcuts.side(code, Firmware.gen)
                if (side != null && WheelShortcuts.assigned(app, side)) return
                val down = i.getBooleanExtra("android.intent.extra.hardkey.down", false)
                val long = i.getBooleanExtra("android.intent.extra.hardkey.longpress", false)
                // Diagnostic (#33): each wheel button received, visible in the settings log
                Log.i(TAG, "steering wheel button: code $code ${if (down) "pressed" else "released"}${if (long) " (long)" else ""}")
                // MG4Dash's climate pop-up is open and takes the joystick before the car hears of it: none of its keys come here (#255)
                if (code in WheelCentre.KEY_UP..WheelCentre.KEY_CENTRE && ClimatePopup.escaped(app, code, down, long)) return
                // Music from another app (SimpMusic…): the car does not send next / previous to
                // this app; pass them to the shown player (DiAuto only reads play / pause)
                // (left = previous, right = next, as for the other sources)
                // Wheel buttons assigned to the cluster or the quick climate window (#80): MG4Dash does not pass
                // them to the player, like the stock launcher, which only acts on function 0 "central screen"
                val function = if (code in JOY_LEFT..JOY_OK || code in VOLUME_KEYS) CarProps.getInt(CarProps.SWC_FUNCTION) else null
                if (function != null && function != SWC_HEAD_UNIT) {
                    if (down) Log.i(TAG, "steering wheel on the driver's display or climate window: button ignored")
                    // On the climate: the centre pressed again in AUTO goes back to manual, held switches it off (30/11)
                    WheelCentre.key(app, function, code, down, long)
                    return
                }
                // Radio Dash / integrated radio on old firmware (_P): right joystick, or media keys depending on wheel versions.
                // Never act during a BT call or while the 360 camera / call screen is on top (matches bridges/service/Keys.java).
                // Short prev/next acts on release so a long press (seek) never fires prev/next before seeking.
                if (code in setOf(JOY_LEFT, JOY_RIGHT, JOY_OK, KEY_MEDIA_PREVIOUS, KEY_MEDIA_NEXT) && MediaHub.radioDashNeedsWheelKeys()) {
                    if (isRadioWheelBlocked(app)) {
                        if (down) Log.i(TAG, "steering wheel button $code ignored (call or 360 camera active)")
                        return
                    }
                    if (code == JOY_OK) {
                        if (down && !long) {
                            Log.i(TAG, "steering wheel button $code sent to Radio")
                            MediaHub.playPause()
                        }
                        return
                    }
                    if (down && long) {
                        radioWheelLongFired = true
                        Log.i(TAG, "steering wheel button $code (long) -> Radio seek")
                        when (code) {
                            JOY_LEFT, KEY_MEDIA_PREVIOUS -> if (RadioEngine.isTunerActive()) RadioEngine.seek(false)
                            JOY_RIGHT, KEY_MEDIA_NEXT -> if (RadioEngine.isTunerActive()) RadioEngine.seek(true)
                        }
                        return
                    }
                    if (down) {
                        radioWheelLongFired = false
                        return
                    }
                    if (!long && !radioWheelLongFired) {
                        Log.i(TAG, "steering wheel button $code sent to Radio")
                        when (code) {
                            JOY_LEFT, KEY_MEDIA_PREVIOUS -> MediaHub.previous()
                            JOY_RIGHT, KEY_MEDIA_NEXT -> MediaHub.next()
                        }
                    }
                    radioWheelLongFired = false
                    return
                }
                if (code == JOY_OK && down && !long) {
                    MediaHub.wheelPlayPressed()
                    // Another app's player (web app…): the stock launcher sends play / pause to the radio,
                    // which takes the sound; the app is noted to give it back and toggle it (#36)
                    MediaHub.wheelPressed(null, playPause = true)
                }
                // Android Auto as the source: MG4Link skips the track itself (MG4Link #28), not twice
                if ((code == JOY_LEFT || code == JOY_RIGHT) && MediaHub.androidAutoPlaying()) {
                    if (down && !long) Log.i(TAG, "steering wheel button $code left to MG4Link (Android Auto source)")
                    return
                }
                if (code == JOY_LEFT || code == JOY_RIGHT) {
                    // From the press: the command goes to the app without waiting for the release
                    if (down && !long) { MediaHub.wheelPressed(code == JOY_RIGHT); if (MediaHub.wheelReleased(code == JOY_RIGHT)) return }
                }
                // Volume (wheel up / down): the stock launcher restarts the paused radio, MG4Dash
                // returns at once to the app that was playing
                if (down && code in VOLUME_KEYS) MediaHub.wheelPressed(null)
                // Climate key under the screen (288, old firmwares): SystemUI opens its climate page over
                // MG4Dash; dismiss it quickly and keep watching briefly, the previous screen stays shown (#62, #264)
                if (code == KEY_HVAC && ((!down && !long) || (down && long)) && Firmware.family != Firmware.Family.A9 && Prefs(app).hideSaicClimate) {
                    CarBridge.onPhysicalClimateKey(app, long = long)
                    return
                }
                if (!down || long) return
                // SWI173: the stock launcher keeps the camera state and drives it itself (LauncherLink, #78)
                if (Firmware.gen == Firmware.Gen.SWI173) return
                // "*" codes by firmware: 5 (left) on A9 launchers; 17 (left) and
                // 286 or 18 (right) on old firmwares, as in MG4Control
                val a9 = Firmware.family == Firmware.Family.A9
                val setting = when {
                    code == KEY_LEFT_STAR && a9 -> STAR_FUNCTION
                    code == KEY_LEFT_STAR_ALT && !a9 -> STAR_FUNCTION
                    (code == KEY_RIGHT_STAR || code == KEY_RIGHT_STAR_ALT) && !a9 -> RIGHT_STAR_FUNCTION
                    else -> return
                }
                val fn = try { android.provider.Settings.System.getInt(app.contentResolver, setting, -1) } catch (_: Exception) { -1 }
                Log.i(TAG, "\"*\" ($code) pressed, $setting = $fn")
                if (fn != FUNCTION_AVM || Prefs(app).valetMode) return
                starAvm(app)
            }
        }
        // Window and vehicle shortcuts accept only broadcasts from a platform input sender.
        val shortcuts = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val side = WheelShortcuts.side(code(i), Firmware.gen) ?: return
                if (WheelKeyFilter.routes(app, side)) return
                val down = i.getBooleanExtra("android.intent.extra.hardkey.down", false) || i.getBooleanExtra("down", false)
                val long = i.getBooleanExtra("android.intent.extra.hardkey.longpress", false) || i.getBooleanExtra("longpress", false)
                WheelShortcuts.report(app, side, down, long)
            }
        }
        app.registerReceiver(shortcuts, IntentFilter(ACTION), "android.permission.INJECT_EVENTS", null)
        WheelSide.values().forEach { WheelNative.sync(app, it) }
        SaicHvacPage.prepare(app)
        try { app.registerReceiver(receiver, IntentFilter(ACTION)); Log.i(TAG, "listening to steering wheel buttons") }
        catch (e: Exception) { Log.w(TAG, "listening failed: ${e.message}") }
    }

    /**
     * "*" set to the 360 camera: opens it, or closes it if already on screen (#33),
     * like the SAIC launcher (START_ENTER / STOP to the installed camera's service).
     */
    /** Time of the last opening by "*" (0 = closed): on some firmwares the camera
     *  shows on top without becoming the top task (#33), so the state is remembered. */
    @Volatile private var avmStartedAt = 0L

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private val RADIO_BLOCK_PKGS = setOf(
        "com.saicmotor.service.btcall",
        "com.saicmotor.hmi.btcall",
        "com.saicmotor.btphone",
        "com.saicmotor.hmi.aroundview",
        "com.saicmotor.avm",
    )

    internal fun isRadioWheelBlocked(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
        val mode = am?.mode ?: android.media.AudioManager.MODE_NORMAL
        if (mode == android.media.AudioManager.MODE_IN_CALL || mode == android.media.AudioManager.MODE_IN_COMMUNICATION) {
            return true
        }
        try {
            val svc = android.app.ActivityManager::class.java.getMethod("getService").invoke(null)
            val stacks = svc.javaClass.getMethod("getAllStackInfos").invoke(svc) as? List<*>
            if (stacks != null) {
                for (s in stacks) {
                    if (s == null) continue
                    val vis = s.javaClass.getField("visible").getBoolean(s)
                    val top = s.javaClass.getField("topActivity").get(s) as? ComponentName
                    if (vis && top != null && top.packageName in RADIO_BLOCK_PKGS) return true
                }
                return false
            }
        } catch (_: Throwable) {}
        return try {
            @Suppress("DEPRECATION")
            val top = (context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)
                ?.getRunningTasks(1)?.firstOrNull()?.topActivity?.packageName
            top != null && top in RADIO_BLOCK_PKGS
        } catch (_: Throwable) { false }
    }

    /** Camera installed and in the foreground (on some firmwares it does not show there, #33). */
    private fun avmTop(context: Context, pkg: String): Boolean = try {
        @Suppress("DEPRECATION")
        (context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager)
            .getRunningTasks(1).firstOrNull()?.topActivity?.packageName == pkg
    } catch (_: Exception) { false }

    /**
     * "*" set to the 360 camera: priority to the stock launcher, which can sometimes open it itself
     * (its home screen was created). The state is noted at the press, wait 0.7 s, and MG4Dash only acts if
     * nothing changed; otherwise it opened the camera then closed it at once over the launcher.
     */
    private fun starAvm(context: Context) {
        val pkg = Camera360.installed(context) ?: return
        val recent = recent(pkg)
        val topBefore = avmTop(context, pkg)
        val wasShown = topBefore || recent
        handler.postDelayed({
            val topNow = avmTop(context, pkg)
            when {
                !wasShown && topNow -> {
                    avmStartedAt = android.os.SystemClock.elapsedRealtime()
                    Log.i(TAG, "360 camera opened by the stock launcher")
                }
                wasShown && topBefore && !topNow -> {
                    avmStartedAt = 0L
                    Log.i(TAG, "360 camera closed by the stock launcher")
                }
                else -> toggleAvm(context)
            }
        }, 700)
    }

    /** Opened a short time ago. Not asked where the camera is a screen: it is the top task while shown, and the driver may have closed it since. */
    private fun recent(pkg: String) = !Camera360.shownAsScreen(pkg, Firmware.gen) &&
        avmStartedAt != 0L && android.os.SystemClock.elapsedRealtime() - avmStartedAt < AVM_OPEN_MS

    fun toggleAvm(context: Context): Boolean {
        val pkg = Camera360.installed(context) ?: return false
        val top = avmTop(context, pkg)
        val shown = top || recent(pkg)
        if (!shown && !Camera360.starAllowed(pkg, Firmware.gen) { app.mg4dash.car.CarBridge.run { readSpeed() ?: state.value.speedKmh } }) { Log.i(TAG, "360 camera: too fast, as the car's own key"); return false }
        if (shown) { avmStartedAt = 0L; return Camera360.close(context, pkg) }
        // Nothing opened: the next press opens, it does not close
        return Camera360.open(context, pkg).also { avmStartedAt = if (it) android.os.SystemClock.elapsedRealtime() else 0L }
    }
}
