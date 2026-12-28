package app.mg4dash.radio.core

import android.content.Context
import android.provider.Settings
import app.mg4dash.system.Log
import java.util.TreeMap

/**
 * Automatic DAB+ -> FM fallback with periodic DAB+ return probes (MG4Radio #22).
 *
 * Pure state machine (`Machine`) + FM frequency lookup (`fallbackKhz`).
 * Off by default (`radiodash_dab_fallback` in Settings.Global).
 */
object DabFallback {
    private const val TAG = "DabFallback"
    const val KEY = "radiodash_dab_fallback"
    const val PENDING_KEY = "radiodash_dab_fallback_fm"

    const val SETTLE_MS = 8_000L
    const val LOST_MS = 4_000L
    const val GOOD_QUALITY = 90
    const val TRY_MS = 6_000L
    const val NO_FM_MS = 60_000L
    val RETRY_MS = longArrayOf(60_000L, 120_000L, 240_000L, 480_000L)

    const val NORMAL = 0
    const val ON_FM = 1
    const val TRYING = 2

    const val NONE = 0
    const val TO_FM = 1
    const val TRY_DAB = 2
    const val BACK_TO_FM = 3
    const val BACK_ON_DAB = 4

    fun enabled(value: String?): Boolean = value?.trim() == "1"

    fun isOn(context: Context): Boolean = try {
        enabled(Settings.Global.getString(context.contentResolver, KEY))
    } catch (_: Throwable) { false }

    fun setOn(context: Context, on: Boolean) {
        try {
            Settings.Global.putString(context.contentResolver, KEY, if (on) "1" else "0")
            Log.i(TAG, "Auto FM ${if (on) "enabled" else "disabled"}")
        } catch (t: Throwable) {
            Log.w(TAG, "setOn: ${t.message}")
        }
    }

    class Machine(private val retry: LongArray = RETRY_MS) {
        var state: Int = NORMAL
            private set
        var tries: Int = 0
            private set
        private var tunedAt: Long = Long.MIN_VALUE / 2
        private var lostSince: Long = -1L
        private var tryAt: Long = 0L
        private var nextTryAt: Long = 0L
        private var lostFrames: Int = 0
        private var noFmUntil: Long = Long.MIN_VALUE

        fun tuned(now: Long) {
            tunedAt = now
            lostSince = -1L
            noFmUntil = Long.MIN_VALUE
        }

        fun noFm(now: Long): Boolean = now < noFmUntil

        fun frame(quality: Int, status: Int, now: Long, playing: Boolean): Int {
            val lost = status == 2 || quality == 0
            return when (state) {
                NORMAL -> {
                    if (!playing || noFm(now) || now - tunedAt < SETTLE_MS || !lost) {
                        lostSince = -1L
                        NONE
                    } else {
                        if (lostSince < 0) lostSince = now
                        if (now - lostSince >= LOST_MS) TO_FM else NONE
                    }
                }
                TRYING -> {
                    if (quality >= GOOD_QUALITY && status == 0) {
                        state = NORMAL
                        tries = 0
                        lostSince = -1L
                        tunedAt = now
                        BACK_ON_DAB
                    } else if (status == 2 && ++lostFrames >= 2) {
                        fail(now)
                    } else NONE
                }
                else -> NONE
            }
        }

        fun tick(now: Long, playing: Boolean): Int {
            if (state == TRYING && now - tryAt >= TRY_MS) return fail(now)
            if (state == ON_FM && playing && retry.isNotEmpty() && now >= nextTryAt) {
                state = TRYING
                tryAt = now
                lostFrames = 0
                return TRY_DAB
            }
            return NONE
        }

        fun fellBack(now: Long) {
            state = ON_FM
            tries = 0
            nextTryAt = now + wait(0)
        }

        fun noFmAt(now: Long) {
            noFmUntil = now + NO_FM_MS
            lostSince = -1L
        }

        fun userTook() {
            state = NORMAL
            tries = 0
            lostSince = -1L
        }

        private fun fail(now: Long): Int {
            state = ON_FM
            tries++
            nextTryAt = now + wait(tries)
            return BACK_TO_FM
        }

        fun wait(n: Int): Long =
            if (retry.isEmpty()) Long.MAX_VALUE / 4 else retry[n.coerceAtMost(retry.size - 1)]
    }

    /**
     * Picks the best known FM frequency (kHz) matching a DAB+ station's PI key or brand name.
     * Prefers [preferKhz] when valid, then the most recently heard frequency.
     */
    fun fallbackKhz(
        ownKey: String?,
        brand: String?,
        index: Map<Int, String>?,
        names: Map<String, String>?,
        seen: Map<Int, Long>? = null,
        preferKhz: Int = 0,
    ): Int {
        if (index.isNullOrEmpty()) return 0
        val keys = HashSet<String>()
        if (ownKey != null && index.containsValue(ownKey)) {
            keys.add(ownKey)
        } else if (!brand.isNullOrEmpty() && names != null) {
            for ((k, v) in names) {
                if (brand == FmLogoBrands.brand(v)) keys.add(k)
            }
        }
        if (keys.isEmpty()) return 0
        if (preferKhz > 0 && FmLogoBrands.fmBand(preferKhz) && keys.contains(index[preferKhz])) return preferKhz
        var best = 0
        var bestSeen = Long.MIN_VALUE
        for ((khz, key) in TreeMap(index)) {
            if (!FmLogoBrands.fmBand(khz) || !keys.contains(key)) continue
            val whenSeen = seen?.get(khz) ?: -1L
            if (best == 0 || whenSeen > bestSeen) {
                best = khz
                bestSeen = whenSeen
            }
        }
        return best
    }
}
