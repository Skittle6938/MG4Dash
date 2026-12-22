package app.mg4dash.system

import android.content.Context
import android.os.Handler
import android.os.Looper
import app.mg4dash.BuildConfig
import app.mg4dash.car.CarBridge
import app.mg4dash.climate.ClimatePopup
import java.util.concurrent.Executors

/**
 * The car's own function of each "*", set from the short press chosen in MG4Dash's wheel shortcuts (30/11), the
 * only press the car acts on:
 * - "Climate pop-up": no function (22/12, #255), MG4Dash opens its own ([app.mg4dash.climate.ClimatePopup]); where that
 *   does not hold, the car's Climate function (0), so the car puts the wheel on the climate and SystemUI opens its popup
 *   natively;
 * - another MG4Dash action: no function (-1, read back as 255), so the car no longer acts on the press;
 * - "None" picked on the short press: no function (-1) written once, when picked, so the car really does nothing
 *   (06/12); never written again at the starts;
 * - nothing on the short press otherwise (never set): the car's value is left as it is (set in the car's own settings).
 * No original value is kept nor put back any more (the "Restore" buttons are gone). In maintenance mode and at
 * MG4Dash's uninstall, only a "*" on the climate pop-up opens the car's own again ([giveBack]).
 *
 * Written where the car's own settings write it (06/12, every firmware): ICarIpkService on the A9 family (SWI69 tried,
 * SWI173 same service and codes), VehicleSettingManager on the older firmwares, where "no function" has another value
 * ([noFunction]). A value counts only
 * once read back; where it cannot be written or is not read back, nothing more is written and the choice says to set
 * the "*" in the car's settings ([manual]).
 */
internal object WheelNative {
    /** The car's Climate function: the wheel on the climate and SystemUI's popup. */
    const val CLIMATE_POPUP = 0
    /** No function: the car does nothing on the press (the owner's value; tried on the left, SWI69 R45, 30/11). The car keeps one byte: it reads back 255. */
    const val NONE = -1
    /**
     * The value that makes the car do nothing on a press; null where it is not known (then nothing is written). Never -1 on
     * the older firmwares: their service takes it for an invalid value and answers the function it had, or after a restart
     * its own default, regeneration (left) or drive mode (right), and SystemUI asks it at each press. There, 1: accepted,
     * and SystemUI does nothing for it on either "*" (SWI68 R67, R46 and R73, SWI133 R42, SWI165, read on 22/12).
     */
    internal fun noFunction(gen: Firmware.Gen): Int? = when (Firmware.familyOf(gen)) {
        Firmware.Family.A9 -> NONE
        Firmware.Family.LEGACY -> 1
        Firmware.Family.UNKNOWN -> null
    }
    /** [want] as this firmware writes it. */
    internal fun carValue(want: Int, gen: Firmware.Gen): Int? = if (want == NONE) noFunction(gen) else want
    /** Write tries before giving up (the car's services may connect late after a start). */
    private const val TRIES = 5
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** Where each "*" stands: its function confirmed by the car, or to be set by hand in the car's settings. */
    enum class Car { UNKNOWN, CONFIRMED, MANUAL }
    private val status = java.util.EnumMap<WheelSide, Car>(WheelSide::class.java)
    /** Called on the main thread when a "*" status changes (the wheel shortcuts window repaints). */
    @Volatile var onStatus: (() -> Unit)? = null

    /** The "*" must be set by hand in the car's settings (Climate pop-up chosen but not set by MG4Dash). */
    fun manual(side: WheelSide): Boolean = synchronized(status) { status[side] == Car.MANUAL }

    private fun mark(side: WheelSide, car: Car) {
        val changed = synchronized(status) { (status.put(side, car) ?: Car.UNKNOWN) != car }
        if (changed) main.post { onStatus?.invoke() }
    }

    /** The car function wanted for this short press target; null: left as it is. [own]: MG4Dash opens the climate pop-up itself. */
    internal fun desired(shortTarget: String?, valet: Boolean, own: Boolean = false): Int? = when {
        valet || shortTarget == null -> null
        shortTarget == WheelShortcuts.HVAC_POPUP && !own -> CLIMATE_POPUP
        else -> NONE
    }

    /** Reads and writes one "*" function on this firmware; null where the car's settings path is not there. */
    internal interface Switch { fun read(): Int?; fun write(v: Int) }

    private fun switchFor(side: WheelSide): Switch? {
        val right = side == WheelSide.RIGHT
        return when (Firmware.family) {
            Firmware.Family.A9 -> CarBridge.ipkStar()?.let { ipk -> object : Switch {
                override fun read() = if (right) ipk.hvacCustomSwitch() else ipk.leftCustomSwitch()
                override fun write(v: Int) { if (right) ipk.setHvacCustomSwitch(v) else ipk.setLeftCustomSwitch(v) }
            } }
            Firmware.Family.LEGACY -> object : Switch {
                override fun read() = app.mg4dash.car.LegacyCar.starFunction(right)
                override fun write(v: Int) { app.mg4dash.car.LegacyCar.setStarFunction(right, v) }
            }
            else -> null
        }
    }

    /**
     * The originals kept before 30/11 ("original_<gen>_<side>") removed, once. The same file holds the keys the
     * accessibility service learnt ("input_<gen>_<side>", [WheelKeyFilter]): those always stay (06/12 review).
     */
    internal fun forgetOriginals(sp: android.content.SharedPreferences) {
        if (sp.getBoolean(ORIGINALS_GONE, false)) return
        val e = sp.edit()
        sp.all.keys.filter { it.startsWith("original_") }.forEach { e.remove(it) }
        e.putBoolean(ORIGINALS_GONE, true).apply()
    }
    private const val ORIGINALS_GONE = "originals_forgotten"

    /** "None" just picked on the short press: -1 written once, with the same read back, tries and line ([sync]). */
    fun noneChosen(context: Context, side: WheelSide) {
        if (Prefs(context).valetMode) return
        writtenOnce?.invoke(side, NONE)
        sync(context, side, once = NONE)
    }
    /** Tests only: told of each one-time write asked. */
    @Volatile internal var writtenOnce: ((WheelSide, Int) -> Unit)? = null

    /** [once]: a function written this time only (the "None" choice), whatever the short press now says. */
    fun sync(context: Context, side: WheelSide, attempt: Int = 0, once: Int? = null) {
        if (BuildConfig.MOCK) return
        val c = context.applicationContext
        // The originals kept by the earlier versions (before 30/11) are forgotten, nothing is written for them
        if (attempt == 0) forgetOriginals(c.getSharedPreferences("mg4_wheel_hardware", Context.MODE_PRIVATE))
        val target = WheelShortcuts.action(c, side, WheelPress.SHORT)
        val want = once ?: desired(target, Prefs(c).valetMode, ClimatePopup.own(c))
        if (want == null) { mark(side, Car.UNKNOWN); return }
        io.execute {
            val ok = try { reconcile(side, want, attempt) } catch (e: Exception) { Log.w("StarKey", "factory button: ${e.message}"); false }
            when {
                ok -> mark(side, Car.CONFIRMED)
                attempt + 1 < TRIES -> main.postDelayed({ sync(c, side, attempt + 1, once) }, 1_500L * (attempt + 1))
                // The car answers but keeps its function: its own pop-up would open under MG4Dash's at each press
                want == NONE && once == null && target == WheelShortcuts.HVAC_POPUP && read(side) != null ->
                    ClimatePopup.fail(c, "the ${side.name.lowercase()} star keeps its function in the car")
                else -> {
                    // Given up: nothing more written; the climate pop-up choice tells to set it in the car
                    Log.i("StarKey", "${side.name.lowercase()} star on ${Firmware.gen}: function $want not set and read back by MG4Dash, to set in the car's settings")
                    mark(side, Car.MANUAL)
                }
            }
        }
    }

    private fun read(side: WheelSide): Int? = try { switchFor(side)?.read() } catch (_: Exception) { null }

    /**
     * Maintenance mode or MG4Dash's uninstall: the "*" that opened MG4Dash's climate pop-up opens the car's own again. The
     * others stay as they are: one the driver cut is never set back to Climate (06/12). Quick tries, [awaitWrites] waits for them.
     */
    fun giveBack(context: Context) {
        val c = context.applicationContext
        WheelSide.values().filter { WheelShortcuts.action(c, it, WheelPress.SHORT) == WheelShortcuts.HVAC_POPUP }.forEach { side ->
            givenBack?.invoke(side)
            if (BuildConfig.MOCK) return@forEach
            io.execute {
                for (attempt in 0 until 3) {
                    if (attempt > 0) Thread.sleep(150)
                    if (try { reconcile(side, CLIMATE_POPUP, attempt) } catch (e: Exception) { Log.w("StarKey", "given back: ${e.message}"); false }) break
                }
            }
        }
    }
    /** Tests only: told of each "*" given back. */
    @Volatile internal var givenBack: ((WheelSide) -> Unit)? = null

    /** Waits for the writes already asked, [ms] at most: MG4Dash is about to stop. */
    fun awaitWrites(ms: Long) {
        if (BuildConfig.MOCK) return
        try { io.submit(Runnable {}).get(ms, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: Exception) { Log.w("StarKey", "stars' writes not waited for: ${e.message}") }
    }

    /** The car keeps the function in one byte: -1 reads back as 255. */
    internal fun same(current: Int?, want: Int) = current != null && (current and 0xFF) == (want and 0xFF)

    /** True once the car has [want] (read back); otherwise writes it, the next pass reads it back. */
    private fun reconcile(side: WheelSide, asked: Int, attempt: Int): Boolean {
        val want = carValue(asked, Firmware.gen) ?: return false
        val sw = switchFor(side) ?: return false
        val current = sw.read()
        if (same(current, want)) return true
        // Untried firmwares: each write in the log, to follow a first try
        val untried = Firmware.gen != Firmware.Gen.SWI69
        Log.i("StarKey", "${side.name.lowercase()} star: car function $current → $want${if (untried) " (${Firmware.gen}, untried, attempt ${attempt + 1})" else ""}")
        sw.write(want)
        return false
    }
}
