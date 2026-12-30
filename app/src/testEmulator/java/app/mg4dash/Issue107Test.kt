package app.mg4dash

import app.mg4dash.car.LegacyCar
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.energy.TripLog
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #107: a fan level the car gives for a moment in AUTO, and trip lengths across the car's clock being set. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class Issue107Test {
    @Test fun fanOutOfRangeKeepsTheLastValidLevel() {
        assertEquals("AUTO (15): the last manual level kept, − / + go on from it", 6, LegacyCar.validFan(LegacyCar.FAN_AUTO, 6))
        assertEquals(11, LegacyCar.validFan(11, 6))
        assertEquals("off", 0, LegacyCar.validFan(0, 6))
        assertEquals(null, LegacyCar.validFan(-1, null))
    }

    @Test fun tripLengthFromAClockThatDoesNotJump() {
        // 72 min later on the clock that does not jump
        EnergyMonitor.tripStartForTest(System.currentTimeMillis())
        val started = android.os.SystemClock.elapsedRealtime()
        val d = EnergyMonitor.tripDurationMs(started + 72 * 60_000L)
        org.junit.Assert.assertTrue("72 min, whatever the wall clock did", Math.abs(d - 72 * 60_000L) < 1_000L)
        EnergyMonitor.tripStartForTest(0L)
        assertEquals("no trip", 0L, EnergyMonitor.tripDurationMs())
    }

    @Test fun temperatureLimitsFromTheCar() {
        // SWI68 R67 / R73, recent SWI165: LO 15, HI 31, numbers 16 to 30
        assertEquals(15 to 31, LegacyCar.tempLimits(15, 31))
        assertEquals("R46", 17 to 33, LegacyCar.tempLimits(17, 33))
        assertEquals("not answered: the SWI165 stock app's values", 17 to 33, LegacyCar.tempLimits(null, null))
        assertEquals("implausible", 17 to 33, LegacyCar.tempLimits(-1, 0))
        val lo = app.mg4dash.car.VehicleState.tempLo; val hi = app.mg4dash.car.VehicleState.tempHi
        try {
            app.mg4dash.car.VehicleState.tempLo = 15f; app.mg4dash.car.VehicleState.tempHi = 31f
            assertEquals(16f, app.mg4dash.car.VehicleState.tempFirst)
            assertEquals(30f, app.mg4dash.car.VehicleState.tempLast)
            assertEquals("LO", app.mg4dash.car.VehicleState.tempLabel(15f))
            assertEquals("16°", app.mg4dash.car.VehicleState.tempLabel(16f))
            assertEquals("30°", app.mg4dash.car.VehicleState.tempLabel(30f))
            assertEquals("HI", app.mg4dash.car.VehicleState.tempLabel(31f))
        } finally { app.mg4dash.car.VehicleState.tempLo = lo; app.mg4dash.car.VehicleState.tempHi = hi }
        // SWI69: LO 17, HI 33, numbers 18 to 32, whole degrees only
        assertEquals("LO", app.mg4dash.car.VehicleState.tempLabel(17f))
        assertEquals("the car may report LO as 17.5", "LO", app.mg4dash.car.VehicleState.tempLabel(17.5f))
        assertEquals("no half degree shown", "22°", app.mg4dash.car.VehicleState.tempLabel(21.5f))
        assertEquals("18°", app.mg4dash.car.VehicleState.tempLabel(18f))
        assertEquals("HI", app.mg4dash.car.VehicleState.tempLabel(32.5f))
        assertEquals(18f, app.mg4dash.car.VehicleState.tempFirst)
        assertEquals(32f, app.mg4dash.car.VehicleState.tempLast)
    }

    /** SWI69 (A9): the range chosen as the stock climate app does (car model and nation). */
    @Test fun a9RangeFromTheCarModel() {
        val cb = app.mg4dash.car.CarBridge
        assertEquals("MG4 sold in France / EU", true, cb.tempRange16to30(69, 5))
        assertEquals("UK", true, cb.tempRange16to30(69, 8))
        assertEquals("Australia", true, cb.tempRange16to30(69, 24))
        assertEquals("EU/UK MY24", true, cb.tempRange16to30(132, null))
        assertEquals("another market", false, cb.tempRange16to30(69, 1))
        assertEquals("nation unknown: kept as it was", null, cb.tempRange16to30(69, null))
        assertEquals(null, cb.tempRange16to30(null, 5))
        val lo = app.mg4dash.car.VehicleState.tempLo; val hi = app.mg4dash.car.VehicleState.tempHi
        try {
            app.mg4dash.car.VehicleState.tempLo = 15.5f; app.mg4dash.car.VehicleState.tempHi = 30.5f
            assertEquals(16f, app.mg4dash.car.VehicleState.tempFirst)
            assertEquals(30f, app.mg4dash.car.VehicleState.tempLast)
            assertEquals("LO", app.mg4dash.car.VehicleState.tempLabel(15.5f))
            assertEquals("16°", app.mg4dash.car.VehicleState.tempLabel(16f))
            assertEquals("HI", app.mg4dash.car.VehicleState.tempLabel(30.5f))
        } finally { app.mg4dash.car.VehicleState.tempLo = lo; app.mg4dash.car.VehicleState.tempHi = hi }
    }

    @Test fun absurdSavedTripLengthsNotShown() {
        val day = 86_400_000L
        assertEquals(72L, TripLog.Trip(1_000_000L, 1_000_000L + 72 * 60_000L, 0, 10, 10f, 2f).minutes)
        // Started on 1 Jan 2019 (the clock not set yet), ended in 2026: not shown as years
        assertEquals(0L, TripLog.Trip(1_546_300_800_000L, 1_546_300_800_000L + 2_800 * day, 0, 10, 10f, 2f).minutes)
    }

    /** #279: A9 probe skips ambiguous half-degrees (14.5, 16.5, 31.5, 33.5) and checks only real stock limits. */
    @Test fun a9ProbeCandidatesExcludeAmbiguousHalfDegrees() {
        val cb = app.mg4dash.car.CarBridge
        assertEquals(listOf(15.5f, 17.5f), cb.probeCandidates(legacy = false, low = true))
        assertEquals(listOf(32.5f, 30.5f), cb.probeCandidates(legacy = false, low = false))
    }

    /** #279: SAIC sentinel values (<= 0) are treated as unknown so early boot retries instead of locking 18..32. */
    @Test fun a9SentinelModelAndNationReturnNull() {
        val cb = app.mg4dash.car.CarBridge
        assertEquals(null, cb.tempRange16to30(0, 5))
        assertEquals(null, cb.tempRange16to30(-1, 5))
        assertEquals(null, cb.tempRange16to30(69, 0))
        assertEquals(null, cb.tempRange16to30(69, -1))
    }

    /** #279: probedLimits rejects invalid A9 pairs; detectTempRange retries with throttle without clobbering probed limits. */
    @Test fun hvacProberValidationRetryAndBackoff() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val prefs = ctx.getSharedPreferences("mg4launcher", android.content.Context.MODE_PRIVATE)
        val loBefore = app.mg4dash.car.VehicleState.tempLo
        val hiBefore = app.mg4dash.car.VehicleState.tempHi
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        var mono = 10_000L
        var wall = 1_000_000_000L
        var modelNation: Pair<Int?, Int?> = -1 to -1
        fun prober() = app.mg4dash.car.HvacLimitsProber(
            scope = scope,
            appContext = { ctx },
            adapter = { null },
            hvac = { null },
            state = { app.mg4dash.car.VehicleState() },
            clock = { mono },
            ownCommandAt = { 0L },
            ownTempAt = { 0L },
            writeHeldState = {},
            refreshHvac = {},
            mock = false,
            wallClock = { wall },
            modelAndNation = { modelNation },
        )
        try {
            // 1. probedLimits accepts only exact valid A9 pairs
            val p = prober()
            for ((lo, hi, ok) in listOf(
                Triple(15.5f, 30.5f, true),
                Triple(17.5f, 32.5f, true),
                Triple(15.5f, 31.5f, false),
                Triple(16.5f, 30.5f, false),
                Triple(14.5f, 30.5f, false),
                Triple(15.5f, 32.5f, false),
            )) {
                prefs.edit().clear().putString("temp_probe_path", "a9").putFloat("temp_probe_lo", lo).putFloat("temp_probe_hi", hi).commit()
                assertEquals("A9 ($lo, $hi)", if (ok) lo to hi else null, p.probedLimits(legacy = false))
            }

            // 2. detectTempRange retries with 5s throttle when sentinel (-1, -1) is returned, then locks (69, 5) -> 15.5/30.5
            prefs.edit().clear().commit()
            val pRetry = prober()
            pRetry.detectTempRange()
            assertEquals("fallback wide range before learning", 15.5f to 32.5f, app.mg4dash.car.VehicleState.tempLo to app.mg4dash.car.VehicleState.tempHi)
            // Throttled inside 5s: even if service became ready, waits for retry window
            modelNation = 69 to 5
            mono += 1_000L
            pRetry.detectTempRange()
            assertEquals(15.5f to 32.5f, app.mg4dash.car.VehicleState.tempLo to app.mg4dash.car.VehicleState.tempHi)
            // After 5s: resolves to SWI69 EU 16..30 (LO 15.5, HI 30.5)
            mono += 5_000L
            pRetry.detectTempRange()
            assertEquals(15.5f to 30.5f, app.mg4dash.car.VehicleState.tempLo to app.mg4dash.car.VehicleState.tempHi)

            // 3. detectTempRange does NOT clobber valid probedLimits when PREF_TEMP_RANGE == 0
            prefs.edit().clear().putString("temp_probe_path", "a9").putFloat("temp_probe_lo", 15.5f).putFloat("temp_probe_hi", 30.5f).commit()
            modelNation = -1 to -1
            app.mg4dash.car.VehicleState.tempLo = 17.5f; app.mg4dash.car.VehicleState.tempHi = 32.5f
            val pProbed = prober()
            pProbed.detectTempRange()
            assertEquals(15.5f to 30.5f, app.mg4dash.car.VehicleState.tempLo to app.mg4dash.car.VehicleState.tempHi)
            pProbed.detectTempRange()
            assertEquals(15.5f to 30.5f, app.mg4dash.car.VehicleState.tempLo to app.mg4dash.car.VehicleState.tempHi)

            // 4. probeAllowedByBackoff: retries on failures 1..4, backs off after 5 within 24h, resets after 24h
            val ver = BuildConfig.VERSION_CODE
            prefs.edit().clear().putInt("temp_probe_fail_ver", ver).putInt("temp_probe_fails", 4).putLong("temp_probe_fail_at", wall).commit()
            org.junit.Assert.assertTrue(pProbed.probeAllowedByBackoff())
            prefs.edit().putInt("temp_probe_fails", 5).putLong("temp_probe_fail_at", wall).commit()
            org.junit.Assert.assertFalse(pProbed.probeAllowedByBackoff())
            wall += 24 * 3_600_000L + 1L
            org.junit.Assert.assertTrue(pProbed.probeAllowedByBackoff())
            // Old temp_probe_tries2 = 3 does not block probing
            prefs.edit().clear().putInt("temp_probe_tries2", 3).commit()
            org.junit.Assert.assertTrue(pProbed.probeAllowedByBackoff())
        } finally {
            prefs.edit().clear().commit()
            app.mg4dash.car.VehicleState.tempLo = loBefore
            app.mg4dash.car.VehicleState.tempHi = hiBefore
        }
    }

    /** #279: with SWI69 EU range (15.5..30.5), stepTemp(+1) from 30° sends 30.5 (HI), never 31.0. */
    @Test fun stepTempAt30SendsHi305Not31() {
        val loBefore = app.mg4dash.car.VehicleState.tempLo
        val hiBefore = app.mg4dash.car.VehicleState.tempHi
        try {
            app.mg4dash.car.VehicleState.tempLo = 15.5f
            app.mg4dash.car.VehicleState.tempHi = 30.5f
            val sent = mutableListOf<Float>()
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
            val cell = app.mg4dash.car.StateCell(app.mg4dash.car.VehicleState(driverTemp = 30f))
            val cmds = app.mg4dash.car.CarHvacCommands(
                scope = scope,
                stateCell = cell,
                appContext = { null },
                hvac = { null },
                useLegacy = { false },
                clock = { 0L },
                profileJob = { null },
                driveRequest = { null },
                ownCommand = {},
                onTempSent = {},
                onA9TempTarget = { sent += it },
                refreshHvac = {},
                hvacGuard = app.mg4dash.car.SaicHvacWindowGuard(scope, { null }, cell.flow, { 0L }),
                cycleSink = { null },
                legacy = { _, _ -> },
                command = { _, _ -> },
            )
            cmds.stepTemp(1)
            assertEquals(listOf(30.5f), sent)
            assertEquals("HI", app.mg4dash.car.VehicleState.tempLabel(cell.value.driverTemp))
        } finally {
            app.mg4dash.car.VehicleState.tempLo = loBefore
            app.mg4dash.car.VehicleState.tempHi = hiBefore
        }
    }
}
