package app.mg4dash.car

import android.content.Context
import android.os.SystemClock
import app.mg4dash.BuildConfig
import app.mg4dash.system.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * HVAC set-point temperature range detection, learning from car replies, and active LO/HI limits probe FSM (#107).
 * Extracted from `CarBridge`.
 */
internal class HvacLimitsProber(
    private val scope: CoroutineScope,
    private val appContext: () -> Context?,
    private val adapter: () -> AdapterService?,
    private val hvac: () -> HvacService?,
    private val state: () -> VehicleState,
    private val clock: () -> Long,
    private val ownCommandAt: () -> Long,
    private val ownTempAt: () -> Long,
    private val writeHeldState: () -> Unit,
    private val refreshHvac: () -> Unit,
    private val mock: Boolean = BuildConfig.MOCK,
    private val wallClock: () -> Long = { System.currentTimeMillis() },
    private val modelAndNation: () -> Pair<Int?, Int?> = {
        val model = try { adapter()?.queryClient(2)?.let { ConfigService(it).carModelConfig } } catch (_: Exception) { null }
        val nation = try {
            appContext()?.getSystemService("CarConfigService")?.let { m -> m.javaClass.getMethod("getNationalCode").invoke(m) as? Int }
        } catch (_: Throwable) { null }
        model to nation
    },
) {
    private val detectLock = Any()
    private var lastDetectAt = Long.MIN_VALUE
    @Volatile private var tempRangeChecked = false
    @Volatile private var detectTries = 0
    @Volatile private var rangeLearned = false
    /** Last set point sent at a limit and when (to read the car's answer to it). */
    @Volatile private var edgeSent: Pair<Float, Long>? = null

    @Volatile private var probeTried = false
    @Volatile var probing = false
        private set
    @Volatile var probeShown: Float? = null
        private set
    @Volatile private var probeStartedAt = 0L

    private fun rangePrefs() = appContext()?.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE)
    private fun rangeName(low: Boolean?) = when (low) { true -> "16 to 30"; false -> "18 to 32"; null -> "16 to 32 until learned" }

    /** LO / HI sent for a range: 15.5 / 30.5 (16 to 30), 17.5 / 32.5 (18 to 32), 15.5 / 32.5 (16 to 32, not known yet). */
    private fun applyTempRange(low: Boolean?) {
        VehicleState.tempLo = if (low == false) 17.5f else 15.5f
        VehicleState.tempHi = if (low == true) 30.5f else 32.5f
    }

    /**
     * SWI69 (A9) set point range, as the stock climate app (HvacService / AppCache.isTempRange16to30CarModel): 16 to 30
     * (LO 15.5, HI 30.5) on the car models 132 (EU/UK MY24), 198 (Israel MY24), 200 (Turkey MY24) and on the model 69
     * sold in the EU / UK (nation 5, 8), Australia (24) or Israel (7); 18 to 32 (LO 17.5, HI 32.5) otherwise.
     */
    fun detectTempRange(): Unit = synchronized(detectLock) {
        if (tempRangeChecked || mock || probing) return
        probedLimits(legacy = false)?.let { (lo, hi) ->
            VehicleState.tempLo = lo; VehicleState.tempHi = hi
            rangeLearned = true; tempRangeChecked = true
            return
        }
        if (rangeLearned) { tempRangeChecked = true; return }
        val now = clock()
        if (detectTries > 0 && now - lastDetectAt < DETECT_RETRY_INTERVAL_MS) return
        lastDetectAt = now
        val (model, nation) = modelAndNation()
        // Learned from the car before (it always wins); otherwise the model and nation as the stock app, as a start;
        // otherwise 16 to 32 shown until the car's answers at a limit tell (owner's design)
        val learned = rangePrefs()?.getInt(PREF_TEMP_RANGE, 0) ?: 0
        if (learned != 0) rangeLearned = true
        val low = when (learned) {
            1 -> true
            2 -> false
            else -> if (START_FROM_MODEL) tempRange16to30(model, nation) else null
        }
        if (learned != 0 || low != null || detectTries == 0) applyTempRange(low)
        detectTries++
        // Only lock in once the range is known (learned or model+nation resolved), or after bounded retries
        // if CarConfigService genuinely isn't available yet at early boot (#279).
        if (learned != 0 || low != null || detectTries >= DETECT_MAX_TRIES) {
            tempRangeChecked = true
            Log.i(TAG, "set point range: model $model, nation $nation, learned $learned → ${rangeName(low)}")
        } else if (detectTries == 1) {
            Log.i(TAG, "set point range pending (model $model, nation $nation) → retrying")
        }
    }

    /**
     * The car's range from what it reports (raw, before any hold) and the last value sent at a limit: true 16 to 30,
     * false 18 to 32, null nothing new. Only values that exist in one range alone count: 16 or lower (15, 15.5, 16) is
     * 16 to 30, 32 or higher (32, 32.5, 33) is 18 to 32. A value sent below 16 the car keeps at 17 or more: 18 to 32;
     * a value sent above 31 it keeps at 31 or less: 16 to 30.
     */
    fun learnRange(reported: Float?, sent: Float?, sentAgoMs: Long): Boolean? {
        if (reported == null || reported.isNaN() || reported <= 0f) return null
        if (reported <= 16.25f) return true
        if (reported >= 31.75f) return false
        if (sent != null && sentAgoMs in 1_500..6_000) {
            if (sent < 16.25f && reported >= 16.75f) return false
            if (sent > 31.25f && reported <= 31.25f) return true
        }
        return null
    }

    fun learnFrom(reported: Float?) {
        if (probing || rangeLearned || mock) return
        val e = edgeSent
        val low = learnRange(reported, e?.first, e?.let { clock() - it.second } ?: -1) ?: return
        rangeLearned = true; edgeSent = null
        applyTempRange(low)
        val code = if (low) 1 else 2
        rangePrefs()?.let { if (it.getInt(PREF_TEMP_RANGE, 0) != code) it.edit().putInt(PREF_TEMP_RANGE, code).apply() }
        Log.i(TAG, "set point range learned: ${rangeName(low)} (car reported $reported)")
    }

    /** A set point sent: kept to read the car's answer if it is at a limit of the range not learned yet. */
    fun sentTemp(target: Float) {
        if (!rangeLearned && (target < 16.25f || target > 31.25f)) edgeSent = target to clock()
    }

    /** The A9 car model and nation code: true for the 16-to-30 range, false for 18 to 32, null if unknown. */
    fun tempRange16to30(model: Int?, nation: Int?): Boolean? = when {
        model == null || model <= 0 -> null
        model in listOf(132, 198, 200) -> true
        model == 69 -> nation?.takeIf { it > 0 }?.let { it in listOf(5, 8, 24, 7) }
        else -> false
    }

    /** The limits tested before on this path, or null. On A9, accepts only exact valid pairs (#279). */
    internal fun probedLimits(legacy: Boolean): Pair<Float, Float>? {
        val p = rangePrefs() ?: return null
        if (p.getString(PREF_PROBE_PATH, null) != if (legacy) "legacy" else "a9") return null
        val lo = p.getFloat(PREF_PROBE_LO, 0f); val hi = p.getFloat(PREF_PROBE_HI, 0f)
        if (!legacy) {
            val valid = (lo == 15.5f && hi == 30.5f) || (lo == 17.5f && hi == 32.5f)
            return if (valid) lo to hi else null
        }
        return if (lo > 0f && hi > lo) lo to hi else null
    }

    fun afterHvacRead(legacy: Boolean) {
        if (mock || probing) return
        probedLimits(legacy)?.let { (lo, hi) ->
            VehicleState.tempLo = lo; VehicleState.tempHi = hi; rangeLearned = true
            return
        }
        maybeProbe(legacy)
    }

    /**
     * Candidates from outside inwards: the first one the car keeps (within half a degree) is the limit.
     * On A9, only the real stock limits (15.5 / 17.5 and 32.5 / 30.5) are probed: cars read HI 30.5 back as 31.0
     * (and clamping ECUs would falsely match 14.5 / 33.5 within 0.5°), risking wrapping to LO (#279).
     */
    fun probeCandidates(legacy: Boolean, low: Boolean): List<Float> = when {
        legacy && low -> listOf(13f, 14f, 15f, 16f, 17f)
        legacy -> listOf(35f, 34f, 33f, 32f, 31f)
        low -> listOf(15.5f, 17.5f)
        else -> listOf(32.5f, 30.5f)
    }

    /** Plausible limits: a dozen to twenty degrees apart, LO under 20 and HI over 28. */
    fun plausibleLimits(lo: Float, hi: Float) = lo in 12f..20f && hi in 28f..36f && hi - lo in 12f..20f

    /** The set point limits test may start: the climate off and the car standing. */
    fun probeMayStart(hvacOn: Boolean?, speed: Float?): Boolean = hvacOn == false && speed != null && speed <= 1f

    /** At the end of the test, the climate switched off again ([on]: as read; [driverSince]: a command of the driver's since the start, kept). */
    fun probeSwitchesOff(on: Boolean?, driverSince: Boolean): Boolean = on == true && !driverSince

    /** Retries on next startup after failures, backing off to once a day after [PROBE_BACKOFF_AFTER] completed failures. */
    internal fun probeAllowedByBackoff(): Boolean {
        val p = rangePrefs() ?: return true
        if (p.getInt(PREF_PROBE_FAIL_VER, 0) != BuildConfig.VERSION_CODE) return true
        val fails = p.getInt(PREF_PROBE_FAILS, 0)
        if (fails < PROBE_BACKOFF_AFTER) return true
        val failAt = p.getLong(PREF_PROBE_FAIL_AT, 0L)
        return wallClock() - failAt >= PROBE_BACKOFF_MS
    }

    private fun maybeProbe(legacy: Boolean) {
        if (probeTried) return
        val s = state()
        val orig = s.driverTemp ?: return
        // Only with the climate off and the car standing: the set point really changes for a few seconds.
        // Retries once per startup if a previous probe failed, with daily backoff after repeated failures (#279).
        if (!probeMayStart(s.hvacOn, s.speedKmh)) return
        if (!probeAllowedByBackoff()) return
        probeTried = true
        probing = true; probeShown = orig; probeStartedAt = SystemClock.elapsedRealtime()
        writeHeldState()
        scope.launch {
            try { probe(legacy, orig) } catch (e: Exception) { Log.w(TAG, "set point limits test: ${e.message}") }
            finally { probing = false; probeShown = null; writeHeldState(); refreshHvac() }
        }
    }

    /** A climate command of MG4Dash's (the driver's) since the limits test began: the test stops, the driver's setting kept. */
    private class ProbeStopped : Exception("a command of the driver's: test stopped")
    private fun driverSinceProbe() = ownCommandAt() > probeStartedAt
    /** A set point of the driver's (through MG4Dash) since the test began: the car keeps it, nothing is put back. */
    private fun driverTempSinceProbe() = ownTempAt() > probeStartedAt

    /**
     * After the limits test, stopped or not (review 12/12): the set point the test began from is sent back when the car
     * still reads one of the test's own values and the driver set none since, so a fan or power touch during the test
     * never leaves 15.5 or 31.5 as the set point.
     */
    fun restoreAfterProbe(read: Float?, testValues: Collection<Float>, driverTemp: Boolean): Boolean =
        !driverTemp && read != null && testValues.any { Math.abs(read - it) <= 0.51f }

    /**
     * After the test, stopped or done: the driver's set point written again only when the car still reads one of the
     * test's values and not already the driver's own ([orig]). At a normal end the set point is back and the climate
     * switched off: nothing more is sent, so it is not switched on again.
     */
    fun putBackAfterProbe(read: Float?, orig: Float, tested: Collection<Float>, driverTemp: Boolean): Boolean =
        read != null && Math.abs(read - orig) > 0.51f && restoreAfterProbe(read, tested, driverTemp)

    private inline fun <T> safe(block: () -> T): T? = try { block() } catch (_: Exception) { null }

    private suspend fun probe(legacy: Boolean, orig: Float) {
        val tested = mutableListOf<Float>()
        fun write(v: Float) {
            try { if (legacy) LegacyCar.temp(Math.round(v)) else hvac()?.setDriverTemperature(v) }
            catch (e: Exception) { Log.i(TAG, "set point limits test: $v refused (${e.message})") }
        }
        fun send(v: Float) {
            if (driverSinceProbe()) throw ProbeStopped()
            tested += v
            write(v)
        }
        fun read(): Float? = if (legacy) LegacyCar.drvTempRaw()?.takeIf { it > 0 }?.toFloat()
            else safe { hvac()?.driverTemperature }?.takeIf { !it.isNaN() && it > 0f }
        try { probeSteps(legacy, orig, ::send, ::write, ::read) } finally {
            // Stopped or done: the driver's set point back unless the driver chose one meanwhile
            val r = read()
            if (putBackAfterProbe(r, orig, tested, driverTempSinceProbe())) { write(orig); Log.i(TAG, "set point limits test: $orig put back (read $r)") }
        }
    }

    private suspend fun probeSteps(legacy: Boolean, orig: Float, send: (Float) -> Unit, write: (Float) -> Unit, read: () -> Float?) {
        Log.i(TAG, "set point limits test (${if (legacy) "old SDK" else "A9"}), set point $orig")
        suspend fun limit(low: Boolean): Float? {
            // From a set point in the middle, so that any change read is the car's answer
            send(22f); delay(PROBE_WAIT_MS)
            if (read() != 22f) { Log.i(TAG, "set point limits test: 22 not taken (read ${read()})"); return null }
            for (c in probeCandidates(legacy, low)) {
                send(c); delay(PROBE_WAIT_MS)
                val r = read()
                Log.i(TAG, "set point limits test: sent $c, car keeps $r")
                // Only a value the car keeps (within half a degree: SWI69 reads its LO 15.5 back as 15 and its HI
                // 30.5 as 31). Out of its range it turns it into another one (14.5 read back as 31, 33.5 as 17).
                // The value sent is the limit kept, since it is the one to send for LO / HI
                if (r != null && Math.abs(r - c) <= 0.51f) return c
            }
            return null
        }
        val lo = limit(true)
        val hi = if (lo != null) limit(false) else null
        if (!driverSinceProbe()) write(orig)
        delay(PROBE_WAIT_MS)
        // A set point sent turns the climate on: off again, as before the test
        val on = if (legacy) LegacyCar.powerOn() else safe { hvac()?.hvacPowerStatus }
        if (probeSwitchesOff(on, driverSince = driverSinceProbe())) {
            try { if (legacy) LegacyCar.power(false) else hvac()?.switchHvacPowerStatus() } catch (e: Exception) { Log.w(TAG, "set point limits test: climate off: ${e.message}") }
            delay(PROBE_WAIT_MS)
            Log.i(TAG, "set point limits test: climate off again (read ${if (legacy) LegacyCar.powerOn() else safe { hvac()?.hvacPowerStatus }})")
        }
        Log.i(TAG, "set point limits test: back to $orig (read ${read()})")
        if (lo == null || hi == null || !plausibleLimits(lo, hi)) {
            rangePrefs()?.let { p ->
                val sameVer = p.getInt(PREF_PROBE_FAIL_VER, 0) == BuildConfig.VERSION_CODE
                val fails = if (sameVer) p.getInt(PREF_PROBE_FAILS, 0) + 1 else 1
                p.edit()
                    .putInt(PREF_PROBE_FAILS, fails)
                    .putLong(PREF_PROBE_FAIL_AT, wallClock())
                    .putInt(PREF_PROBE_FAIL_VER, BuildConfig.VERSION_CODE)
                    .apply()
            }
            Log.i(TAG, "set point limits test: no result (LO $lo, HI $hi), range kept as it was")
            return
        }
        val edit = rangePrefs()?.edit()
            ?.putFloat(PREF_PROBE_LO, lo)
            ?.putFloat(PREF_PROBE_HI, hi)
            ?.putString(PREF_PROBE_PATH, if (legacy) "legacy" else "a9")
            ?.remove(PREF_PROBE_FAILS)
            ?.remove(PREF_PROBE_FAIL_AT)
        if (!legacy) edit?.putInt(PREF_TEMP_RANGE, if (hi <= 31f) 1 else 2)
        edit?.apply()
        VehicleState.tempLo = lo; VehicleState.tempHi = hi; rangeLearned = true
        Log.i(TAG, "set point limits tested: LO $lo, HI $hi → ${VehicleState.tempFirst.toInt()} to ${VehicleState.tempLast.toInt()}, kept")
        refreshHvac()
    }

    companion object {
        private const val TAG = "Car"
        /** Use the model and nation as a starting point (false: 16 to 32 for everyone until learned). */
        private const val START_FROM_MODEL = true
        private const val PREF_TEMP_RANGE = "a9_temp_range"   // 0 unknown, 1 16 to 30, 2 18 to 32
        private const val PREF_PROBE_LO = "temp_probe_lo"
        private const val PREF_PROBE_HI = "temp_probe_hi"
        private const val PREF_PROBE_PATH = "temp_probe_path"   // "legacy" or "a9": the values are in that path's units
        private const val PREF_PROBE_FAILS = "temp_probe_fails"
        private const val PREF_PROBE_FAIL_AT = "temp_probe_fail_at"
        private const val PREF_PROBE_FAIL_VER = "temp_probe_fail_ver"
        private const val PROBE_WAIT_MS = 1_500L
        private const val PROBE_BACKOFF_AFTER = 5
        private const val PROBE_BACKOFF_MS = 24 * 3_600_000L
        private const val DETECT_RETRY_INTERVAL_MS = 5_000L
        private const val DETECT_MAX_TRIES = 12
    }
}
