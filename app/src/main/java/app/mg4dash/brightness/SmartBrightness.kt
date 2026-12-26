package app.mg4dash.brightness

import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.Settings
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs

/**
 * Smart automatic brightness (20/11), next to Android's own automatic mode ("D'origine", unchanged): the screen
 * set from the light outside (estimated: [LightEstimator], [SkyForecast]) through a curve learnt from the driver's
 * corrections ([BrightnessCurve]), one per profile and per light / dark look. Off by default.
 *
 * MG4Dash then sets the brightness itself (screen_brightness, the system's automatic mode off): every minute, and within
 * about 2 s when the position lights change; each change a ramp of about 3 s. The slider of the shortcuts menu adds a
 * point: once let go and left alone [STABLE_MS], the value is learnt. 0 % is the system's own minimum (10 of 255 on the
 * car): the screen is never off.
 */
object SmartBrightness {
    private const val TAG = "SmartBrightness"
    /** The mode chosen (Settings), personal: it follows the profile. */
    const val KEY_ON = "bright_smart"
    /** The learnt curves, personal: "bright_curve_dark", "bright_curve_light". */
    const val KEY_CURVE = "bright_curve_"
    /** A correction is learnt once the slider is left alone this long. */
    const val STABLE_MS = 4_000L
    /** The target is computed again this often. */
    const val TICK_MS = 60_000L
    /** The lights read this often, a change kept once read twice in a row (about 2 s). */
    const val LIGHTS_MS = 1_000L
    /** A change: over this long, in steps of [STEP_MS]; less than [MIN_CHANGE] of the range is not done. */
    const val RAMP_MS = 3_000L
    const val STEP_MS = 100L
    private const val MAX_RAMP_STEPS = 8
    const val MIN_CHANGE = 0.02
    /** On a change of the lights: the ramp starts at once and lasts this long. */
    const val LIGHTS_RAMP_MS = 1_000L

    private const val SIDE_LIGHTS = 557880099   // VEH_SIDE_LGHT: 0 off, 3 on
    /**
     * The car's own floor (20/11, checked on the screen): below 16 of 255 nothing changes, the display stays at 16.
     * The curve's 0 is that floor, its 1 the top: 0 % of the curve is the dimmest the screen can really be.
     */
    const val FLOOR = 16
    private const val TOP = 255

    @Volatile private var ctx: Context? = null
    private val worker: Handler by lazy { Handler(HandlerThread("smart-brightness").apply { start() }.looper) }

    /** On by default (24/11): a choice made in Settings (on or off) is kept as it is. */
    fun enabled(c: Context): Boolean = Prefs(c).raw.getBoolean(KEY_ON, true)

    /** The mode chosen in Settings: on, MG4Dash sets the brightness; off, Android's automatic mode is put back. */
    fun setEnabled(c: Context, on: Boolean) {
        Prefs(c).raw.edit().putBoolean(KEY_ON, on).apply()
        Log.i(TAG, if (on) "smart brightness on" else "smart brightness off: Android's automatic mode")
        if (on) { start(c); worker.post { retarget(LIGHTS_RAMP_MS) } }
        else try { Settings.System.putInt(c.contentResolver, "screen_brightness_mode", 1) } catch (_: Exception) {}
    }

    /** Maintenance mode: the car's automatic brightness given back if MG4Dash had taken it (the setting kept). */
    fun releaseForMaintenance(c: Context) {
        // Nothing more written from now on, whatever was queued (a late tick could set manual brightness again)
        halted = true
        rampToken = Any()
        worker.removeCallbacksAndMessages(null)
        if (!enabled(c)) return
        try { Settings.System.putInt(c.contentResolver, "screen_brightness_mode", 1); Log.i(TAG, "maintenance mode: Android's automatic brightness back") }
        catch (e: Exception) { Log.w(TAG, "maintenance: ${e.message}") }
    }

    /** The curve of the current look (light or dark) of the current profile. */
    fun curveKey(c: Context): String = curveKey(app.mg4dash.ui.Themes.isLight(c))
    fun curve(c: Context): BrightnessCurve = BrightnessCurve.decode(Prefs(c).raw.getString(curveKey(c), null))

    /** The light or dark look's curve, whichever is shown (Settings, Sombre | Clair). */
    fun curveKey(light: Boolean): String = KEY_CURVE + if (light) "light" else "dark"
    fun curve(c: Context, light: Boolean): BrightnessCurve = BrightnessCurve.decode(Prefs(c).raw.getString(curveKey(light), null))
    fun isLight(c: Context): Boolean = app.mg4dash.ui.Themes.isLight(c)

    /** The [light] look's curve forgotten (the long press's "Cette courbe"). */
    fun resetLook(c: Context, light: Boolean) {
        Prefs(c).raw.edit().remove(curveKey(light)).apply()
        Log.i(TAG, "learning reset (${curveKey(light)})")
        worker.post { retarget(LIGHTS_RAMP_MS) }
    }

    /** Learning forgotten: this curve (current profile and look), or [all] of the current profile's (light and dark; 20/11). */
    fun reset(c: Context, all: Boolean) {
        val raw = Prefs(c).raw
        if (all) raw.edit().apply { raw.all.keys.filter { it.startsWith(KEY_CURVE) }.forEach { remove(it) } }.apply()
        else raw.edit().remove(curveKey(c)).apply()
        Log.i(TAG, "learning reset (${if (all) "all" else curveKey(c)})")
        worker.post { retarget(LIGHTS_RAMP_MS) }
    }

    /**
     * The curve edited by hand (Settings): kept for this profile and look, the screen follows at once, in a single
     * write (#165: on SWI68 every write goes round the car's services; a ramp per point was ten).
     */
    fun save(c: Context, curve: BrightnessCurve, light: Boolean = isLight(c)) {
        Prefs(c).raw.edit().putString(curveKey(light), curve.encode()).apply()
        ctx = c.applicationContext
        userUntil = 0L
        worker.post { retarget(STEP_MS) }
    }

    /**
     * The light now on the curve's scale (log10 lux), for the "now" marker; null if it cannot be told. Drawn on the
     * main thread at every move of the finger: the lights as last read by the loop, never asked to the car here (#165,
     * a slow or refused read froze the settings).
     */
    fun levelNow(c: Context): Double? = try {
        val now = System.currentTimeMillis()
        LightEstimator.level(lightNow(now, app.mg4dash.system.SunTimes.position(c), lights ?: lightsRead, SkyForecast.at(now)))
    } catch (_: Exception) { null }

    /** The screen set from the curve again at once (AUTO touched, a profile or a look changed). */
    fun refresh(c: Context) {
        ctx = c.applicationContext
        userUntil = 0L
        worker.post { retarget(LIGHTS_RAMP_MS) }
    }

    // ── The light now ──

    /** The car's clock is believable (set from the GPS): before that, the lights alone. */
    internal fun clockOk(now: Long) = now > 1_700_000_000_000L

    /** The light (lux) at [now], at [pos] (null: unknown), the lights [lights], the sky [sky] (radiation, cloud). */
    internal fun lightNow(now: Long, pos: Pair<Double, Double>?, lights: Boolean?, sky: Pair<Double?, Double?>?): Double {
        if (!clockOk(now) || pos == null) return if (lights == true) LightEstimator.LIGHTS_LUX else 10_000.0
        val elevation = LightEstimator.sunElevation(pos.first, pos.second, now)
        return LightEstimator.estimate(elevation, sky?.first, sky?.second, lights)
    }

    /** The brightness (0 to 255) the curve gives for [lux]. */
    internal fun target(curve: BrightnessCurve, lux: Double): Int = toSetting(curve.valueAt(LightEstimator.level(lux)))

    /** The curve's 0 to 1 as the setting: [FLOOR] to 255. */
    internal fun toSetting(value: Double): Int = (FLOOR + Math.round(value.coerceIn(0.0, 1.0) * (TOP - FLOOR))).toInt()
    /** The setting as the curve's 0 to 1 (below the floor: 0). */
    internal fun fromSetting(v: Int): Double = ((v - FLOOR).toDouble() / (TOP - FLOOR)).coerceIn(0.0, 1.0)

    private fun readLights(): Boolean? = try {
        val v = app.mg4dash.car.CarProps.readAny(SIDE_LIGHTS)
        if (v.isEmpty()) null else v != "0" && v != "false"
    } catch (_: Exception) { null }

    // ── The loop ──

    @Volatile private var started = false
    private var lights: Boolean? = null
    private var lightsRead: Boolean? = null
    private var lightsCount = 0
    /** The value last written by this mode (0 to 255), to tell our own writes from the driver's. */
    @Volatile var written = -1
        private set
    /** Until then the driver is moving the slider: no change of ours. */
    @Volatile private var userUntil = 0L

    fun start(context: Context) {
        if (app.mg4dash.system.Maintenance.blocks(context, "SmartBrightness")) return
        ctx = context.applicationContext
        if (started) return
        started = true
        SkyForecast.load(context.filesDir)
        worker.post(object : Runnable {
            override fun run() { tick(); worker.postDelayed(this, TICK_MS) }
        })
        worker.post(object : Runnable {
            override fun run() { lightsTick(); worker.postDelayed(this, LIGHTS_MS) }
        })
    }

    private fun tick() = retarget(RAMP_MS)

    /** Maintenance mode: the brightness is the car's, MG4Dash writes nothing. */
    @Volatile private var halted = false
    internal fun stopped(c: Context): Boolean = halted || app.mg4dash.system.Maintenance.on(c)
    /** Tests only: leaving maintenance restarts the process, which clears [halted]. */
    internal fun resumeForTest() { halted = false }

    private fun lightsTick() {
        val c = ctx ?: return
        if (!enabled(c) || stopped(c)) return
        val l = readLights()
        if (l == lightsRead) lightsCount++ else { lightsRead = l; lightsCount = 1 }
        if (lightsCount == 2 && l != lights) {
            val first = lights == null
            lights = l
            if (!first) Log.i(TAG, "lights ${if (l == true) "on" else "off"}: the brightness follows")
            retarget(LIGHTS_RAMP_MS)
        }
    }

    /** The target computed again and reached over [rampMs]. */
    private fun retarget(rampMs: Long) {
        val c = ctx ?: return
        if (!enabled(c) || stopped(c) || SystemClock.uptimeMillis() < userUntil) return
        val now = System.currentTimeMillis()
        val lux = lightNow(now, app.mg4dash.system.SunTimes.position(c), lights ?: readLights(), SkyForecast.at(now))
        val to = target(curve(c), lux)
        val from = current(c)
        if (Math.abs(to - from) < MIN_CHANGE * 255 && written >= 0) return
        ramp(c, from, to, rampMs)
    }

    private fun current(c: Context): Int = try { Settings.System.getInt(c.contentResolver, "screen_brightness") } catch (_: Exception) { 128 }

    @Volatile private var rampToken = Any()

    /** From [from] to [to] over [ms], in [STEP_MS] steps: no jump, no flicker. */
    internal fun ramp(c: Context, from: Int, to: Int, ms: Long) {
        if (stopped(c)) return
        val token = Any().also { rampToken = it }
        if (from != written) written = -1
        val span = Math.abs(to - from)
        if (span == 0) {
            if (written != to) write(c, to)
            return
        }
        val steps = minOf((ms / STEP_MS).toInt().coerceAtLeast(1), span, MAX_RAMP_STEPS)
        val stepDelay = (ms / steps).coerceAtLeast(STEP_MS)
        try { if (Settings.System.getInt(c.contentResolver, "screen_brightness_mode", 0) != 0) Settings.System.putInt(c.contentResolver, "screen_brightness_mode", 0) } catch (_: Exception) {}
        for (k in 1..steps) worker.postDelayed({
            if (rampToken !== token || stopped(c) || SystemClock.uptimeMillis() < userUntil) return@postDelayed
            val v = from + Math.round((to - from) * k / steps.toFloat())
            write(c, v)
        }, k * stepDelay)
    }

    private fun write(c: Context, v: Int) {
        if (v == written) return
        written = v
        try { Settings.System.putInt(c.contentResolver, "screen_brightness", v) } catch (e: Exception) { Log.w(TAG, "brightness: ${e.message}") }
    }

    // ── The driver's corrections ──

    private val learn = Runnable { learnNow() }
    @Volatile private var pending = -1
    @Volatile private var pendingFor: Pair<String, String>? = null

    /** The slider moved to [value] (0 to 255), [final] once let go: learnt when left alone [STABLE_MS]. */
    fun userSet(c: Context, value: Int, final: Boolean) {
        ctx = c.applicationContext
        if (!enabled(c)) return
        rampToken = Any()   // any change of ours stops
        userUntil = SystemClock.uptimeMillis() + STABLE_MS + 500
        worker.removeCallbacks(learn)
        pending = value
        // Learnt for the profile and the look of the release: a switch before it is learnt drops the point
        pendingFor = app.mg4dash.system.Profiles.current(c).id to curveKey(c)
        if (final) worker.postDelayed(learn, STABLE_MS)
    }

    private fun learnNow() {
        val c = ctx ?: return
        val v = pending.takeIf { it >= 0 } ?: return
        pending = -1
        val key = curveKey(c)
        if (pendingFor != app.mg4dash.system.Profiles.current(c).id to key) { Log.i(TAG, "not learnt: profile or look changed since the release"); return }
        val now = System.currentTimeMillis()
        val lux = lightNow(now, app.mg4dash.system.SunTimes.position(c), lights ?: readLights(), SkyForecast.at(now))
        val lightsOn = lights == true
        // Read and written on the main thread, where a profile switch replaces the curves: never one profile's
        // curve written into another's
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            if (pendingFor != app.mg4dash.system.Profiles.current(c).id to curveKey(c)) { Log.i(TAG, "not learnt: profile or look changed since the release"); return@post }
            val cur = curve(c)
            // Only a correction: a value the curve already gives is not a point
            if (Math.abs(target(cur, lux) - v) < MIN_CHANGE * 255) { written = v; return@post }
            val next = cur.with(LightEstimator.level(lux), lightsOn, fromSetting(v), now)
            Prefs(c).raw.edit().putString(key, next.encode()).apply()
            written = v
            Log.i(TAG, "learnt: ${Math.round(lux)} lux${if (lightsOn) ", lights on" else ""} → ${Math.round(fromSetting(v) * 100)} % (${next.points.size} points)")
        }
    }
}
