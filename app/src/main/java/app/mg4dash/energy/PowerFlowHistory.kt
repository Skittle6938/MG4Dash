package app.mg4dash.energy

import android.os.SystemClock
import app.mg4dash.BuildConfig
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Continuous in-memory time-series ring buffer of drivetrain output (kW >= 0) and
 * regenerative braking (kW >= 0) for the Driver screen's Energy Flow & Mood card.
 *
 * Keeps up to 60 minutes at 1 Hz (3,600 samples, ~43 KB primitive arrays — zero GC churn).
 */
object PowerFlowHistory {

    enum class Window(val id: Int, val label: String, val durationMs: Long) {
        M5(0, "5m", 5 * 60_000L),
        M15(1, "15m", 15 * 60_000L),
        M30(2, "30m", 30 * 60_000L),
        TRIP(3, "Trip", 60 * 60_000L);

        companion object {
            fun of(id: Int): Window = entries.firstOrNull { it.id == id } ?: M15
        }
    }

    enum class Mood(val label: String, val color: Int, val bgAlpha: Int = 46) {
        RECOVERING("Recovering", 0xFF34D399.toInt()),
        CHILL("Chill", 0xFF38BDF8.toInt()),
        BALANCED("Balanced", 0xFF2DD4BF.toInt()),
        SPIRITED("Spirited", 0xFFF59E0B.toInt()),
        HUNGRY("Hungry", 0xFFF43F5E.toInt()),
    }

    data class Snapshot(
        val driveSeries: FloatArray,
        val regenSeries: FloatArray,
        val liveDriveKw: Float,
        val liveRegenKw: Float,
        val netKw: Float,
        val usedKwh: Float,
        val regenKwh: Float,
        val usedPct: Float,
        val spanMs: Long,
        val mood: Mood,
    )

    private const val CAPACITY = 3600
    private val lock = Any()
    private val tsMs = LongArray(CAPACITY)
    private val driveKwArr = FloatArray(CAPACITY)
    private val regenKwArr = FloatArray(CAPACITY)
    private var head = 0
    private var count = 0
    private var lastSampleMs = 0L
    private var tripStartMs = 0L
    private var mockSeeded = false

    /** Records a live pack power reading (kW > 0 = drivetrain out, kW < 0 = regen braking). */
    fun record(kw: Float, nowMs: Long = SystemClock.elapsedRealtime(), plugged: Boolean = false) {
        if (!kw.isFinite()) return
        synchronized(lock) {
            if (tripStartMs == 0L) tripStartMs = nowMs
            // Throttle to ~1 Hz so ring buffer always spans 60 minutes cleanly
            if (count > 0 && nowMs - lastSampleMs < 900L) {
                val lastIdx = (head - 1 + CAPACITY) % CAPACITY
                val d = if (!plugged && kw > 0f) kw.coerceAtMost(350f) else 0f
                val r = if (!plugged && kw < 0f) (-kw).coerceAtMost(120f) else 0f
                driveKwArr[lastIdx] = driveKwArr[lastIdx] * 0.55f + d * 0.45f
                regenKwArr[lastIdx] = regenKwArr[lastIdx] * 0.55f + r * 0.45f
                return
            }
            val d = if (!plugged && kw > 0f) kw.coerceAtMost(350f) else 0f
            val r = if (!plugged && kw < 0f) (-kw).coerceAtMost(120f) else 0f
            tsMs[head] = nowMs
            driveKwArr[head] = d
            regenKwArr[head] = r
            head = (head + 1) % CAPACITY
            if (count < CAPACITY) count++
            lastSampleMs = nowMs
        }
    }

    fun markTripStart(nowMs: Long = SystemClock.elapsedRealtime()) {
        synchronized(lock) { tripStartMs = nowMs }
    }

    /** Seeds a realistic 30-minute rolling drive curve on the emulator so the wave looks alive immediately. */
    fun ensureMockSeeded(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (!BuildConfig.MOCK) return
        synchronized(lock) {
            if (mockSeeded && count >= 120) return
            mockSeeded = true
            head = 0
            count = 0
            val totalSec = 30 * 60
            tripStartMs = nowMs - totalSec * 1000L
            for (s in totalSec downTo 1) {
                val t = (totalSec - s).toFloat()
                val base = 17f + 13f * sin(t * 0.011f) + 9f * sin(t * 0.029f + 1.1f) + 6f * cos(t * 0.0053f)
                val surge = if (sin(t * 0.017f - 0.5f) > 0.72f) 18f * sin(t * 0.06f).coerceAtLeast(0f) else 0f
                val brakingWave = sin(t * 0.021f + 2.2f)
                val drive = (base + surge).coerceIn(2f, 56f)
                val regen = if (brakingWave > 0.25f) {
                    ((brakingWave - 0.25f) / 0.75f * 26f + 4f * sin(t * 0.045f).coerceAtLeast(0f)).coerceIn(0f, 34f)
                } else {
                    (2.5f + 2.5f * sin(t * 0.035f + 0.7f)).coerceAtLeast(0f)
                }
                val sampleTime = nowMs - s * 1000L
                tsMs[head] = sampleTime
                driveKwArr[head] = drive
                regenKwArr[head] = regen
                head = (head + 1) % CAPACITY
                if (count < CAPACITY) count++
                lastSampleMs = sampleTime
            }
        }
    }

    /**
     * Produces a downsampled, smooth snapshot for [window] with [buckets] points from oldest -> NOW.
     */
    fun snapshot(
        window: Window,
        batteryCapacityKwh: Float = 64f,
        buckets: Int = 56,
        nowMs: Long = SystemClock.elapsedRealtime(),
    ): Snapshot {
        if (BuildConfig.MOCK) ensureMockSeeded(nowMs)

        val driveOut = FloatArray(buckets)
        val regenOut = FloatArray(buckets)
        val bucketCounts = IntArray(buckets)
        var usedKwh = 0f
        var regenKwh = 0f
        var liveDrive = 0f
        var liveRegen = 0f
        var spanMs = window.durationMs

        synchronized(lock) {
            if (count > 0) {
                val latestIdx = (head - 1 + CAPACITY) % CAPACITY
                val latestTs = tsMs[latestIdx].coerceAtLeast(nowMs - 2000L)
                liveDrive = driveKwArr[latestIdx]
                liveRegen = regenKwArr[latestIdx]

                val startTs = when (window) {
                    Window.TRIP -> {
                        val t0 = if (tripStartMs > 0L) tripStartMs else tsMs[(head - count + CAPACITY) % CAPACITY]
                        (latestTs - 60 * 60_000L).coerceAtLeast(t0)
                    }
                    else -> latestTs - window.durationMs
                }
                spanMs = (latestTs - startTs).coerceAtLeast(60_000L)

                var prevTs = 0L
                val oldestPos = (head - count + CAPACITY) % CAPACITY
                for (i in 0 until count) {
                    val idx = (oldestPos + i) % CAPACITY
                    val t = tsMs[idx]
                    if (t < startTs) continue
                    val dKw = driveKwArr[idx]
                    val rKw = regenKwArr[idx]
                    val frac = ((t - startTs).toFloat() / spanMs.toFloat()).coerceIn(0f, 0.9999f)
                    val b = (frac * buckets).toInt().coerceIn(0, buckets - 1)
                    driveOut[b] += dKw
                    regenOut[b] += rKw
                    bucketCounts[b]++

                    if (prevTs > 0L) {
                        val dtH = ((t - prevTs).coerceIn(0L, 10_000L)) / 3_600_000f
                        usedKwh += dKw * dtH
                        regenKwh += rKw * dtH
                    }
                    prevTs = t
                }
            }
        }

        // Average populated buckets and gently interpolate sparse gaps so spline stays silky
        var lastD = 0f
        var lastR = 0f
        var seenAny = false
        for (i in 0 until buckets) {
            if (bucketCounts[i] > 0) {
                driveOut[i] /= bucketCounts[i]
                regenOut[i] /= bucketCounts[i]
                lastD = driveOut[i]
                lastR = regenOut[i]
                seenAny = true
            } else if (seenAny) {
                driveOut[i] = lastD
                regenOut[i] = lastR
            }
        }
        if (seenAny) {
            driveOut[buckets - 1] = liveDrive
            regenOut[buckets - 1] = liveRegen
        }

        val netKwh = (usedKwh - regenKwh).coerceAtLeast(0f)
        val cap = batteryCapacityKwh.coerceIn(30f, 100f)
        val usedPct = (netKwh / cap) * 100f
        val netKw = liveDrive - liveRegen

        // Compute recent average net kW over the last ~20% of the window for stable mood classification
        val tailStart = (buckets * 4) / 5
        var tailNetSum = 0f
        var tailN = 0
        for (i in tailStart until buckets) {
            tailNetSum += (driveOut[i] - regenOut[i])
            tailN++
        }
        val recentNetKw = if (tailN > 0) tailNetSum / tailN else netKw
        val blendedKw = recentNetKw * 0.65f + netKw * 0.35f

        val mood = classifyMood(blendedKw, liveRegen, liveDrive)
        return Snapshot(
            driveSeries = driveOut,
            regenSeries = regenOut,
            liveDriveKw = liveDrive,
            liveRegenKw = liveRegen,
            netKw = netKw,
            usedKwh = netKwh,
            regenKwh = regenKwh,
            usedPct = usedPct,
            spanMs = spanMs,
            mood = mood,
        )
    }

    internal fun classifyMood(blendedNetKw: Float, liveRegenKw: Float, liveDriveKw: Float): Mood = when {
        blendedNetKw <= -1.5f || (liveRegenKw > liveDriveKw + 3f && liveRegenKw >= 5f) -> Mood.RECOVERING
        blendedNetKw < 12f -> Mood.CHILL
        blendedNetKw < 22f -> Mood.BALANCED
        blendedNetKw < 36f -> Mood.SPIRITED
        else -> Mood.HUNGRY
    }

    /** Convenience for mock/testing: appends a smooth live sample while the card is open. */
    fun tickMockLive(nowMs: Long = SystemClock.elapsedRealtime()) {
        if (!BuildConfig.MOCK) return
        ensureMockSeeded(nowMs)
        val t = (nowMs / 1000L).toFloat()
        val drive = (20f + 14f * sin(t * 0.08f) + 8f * cos(t * 0.037f)).coerceIn(3f, 54f)
        val regen = (9f + 8f * sin(t * 0.065f + 1.9f)).coerceIn(0f, 26f)
        synchronized(lock) {
            if (nowMs - lastSampleMs < 900L) return
            tsMs[head] = nowMs
            driveKwArr[head] = drive
            regenKwArr[head] = regen
            head = (head + 1) % CAPACITY
            if (count < CAPACITY) count++
            lastSampleMs = nowMs
        }
    }
}
