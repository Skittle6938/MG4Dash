package app.mg4dash

import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargePoint
import app.mg4dash.energy.ChargeSession
import java.util.Random

/**
 * Sample charge sessions for the charge history's tests and screens (01/12/2026): the usual MG4 curves, a little uneven
 * like measured ones (a slow wobble, the same at every run), at places of their own.
 */
object ChargeSamples {
    const val MIN = 60_000L
    /** Mon 30 Nov 2026, 07:32 UTC: "now" for the samples. */
    const val NOW = 1_796_023_920_000L
    private const val NOV1 = NOW - 29 * 24 * 60 * MIN - (7 * 60 + 32) * MIN

    /** November 2026, [day] at [h]:[m] UTC. */
    fun nov(day: Int, h: Int, m: Int): Long = NOV1 + ((day - 1) * 24 * 60 + h * 60 + m) * MIN

    /** A slow wobble around 1 (± about [size]). */
    private class Wobble(seed: Long, private val size: Float) {
        private val r = Random(seed)
        private var v = 0f
        fun next(): Float { v = v * .85f + (r.nextFloat() - .5f) * size * .55f; return 1f + v }
    }

    /** A fast charge: ramp, plateau around 135 kW, then the taper; a point every quarter of a % (about 5 s). */
    fun dc(seed: Long, from: Float, to: Float, k: Float = 1f): List<ChargePoint> {
        val pts = mutableListOf<ChargePoint>(); var t = 0L; var e = 0f; var s = from
        val wob = Wobble(seed, .012f)
        fun p(s: Float): Float = when {
            s < 11 -> 60 + (s - 9) * 27; s < 16 -> 114 + (s - 11) * 4.8f; s < 34 -> 138 - (s - 16) * .25f; s < 46 -> 133.5f - (s - 34) * 1.6f
            s < 56 -> 114.3f - (s - 46) * 1.8f; s < 66 -> 96.3f - (s - 56) * 2; s < 74 -> 76.3f - (s - 66) * 2.2f; else -> 58.7f - (s - 74) * 2
        }
        while (s <= to + .001f) {
            val kw = (p(s) * k * wob.next()).coerceAtLeast(8f)
            val v = 338 + s * .95f
            pts += ChargePoint(t, s, kw, v, kw * 1000 / v, e)
            val de = .25f / 100f * 61.7f; e += de; t += (de / kw * 3_600_000f).toLong(); s += .25f
        }
        return pts
    }

    /** A slow charge at about 7 kW, tapering above 86 %; [sleepAt]: the screen slept there for 8 % (a dashed stretch). */
    fun ac(seed: Long, from: Float, to: Float, sleepAt: Float? = null): List<ChargePoint> {
        val pts = mutableListOf<ChargePoint>(); var t = 0L; var e = 0f; var s = from
        val wob = Wobble(seed, .006f)
        var gap = false
        while (s <= to + .001f) {
            val kw = (if (s < 86) 7.2f else 7.2f - (s - 86) * .95f) * wob.next()
            pts += ChargePoint(t, s, kw, 338 + s * .95f, kw * 1000 / 380f, e, gap = gap)
            gap = false
            val step = if (sleepAt != null && kotlin.math.abs(s - sleepAt) < .01f) { gap = true; 8f } else .5f
            val de = step / 100f * 61.7f; e += de; t += (de / kw * 3_600_000f).toLong(); s += step
        }
        return pts
    }

    /** V2L at a campsite: a fridge going on and off, a kettle then a heater; a point a minute. */
    fun v2l(seed: Long = 7): List<ChargePoint> {
        val r = Random(seed)
        val pts = mutableListOf<ChargePoint>(); var s = 80f; var e = 0f
        for (i in 0..150) {
            val fridge = if (i % 24 < 9) .32f else .07f
            val kw = fridge + (if (i in 30..52) 1.9f else 0f) + (if (i in 95..98) 2.1f else 0f) + r.nextFloat() * .03f
            pts += ChargePoint(i * MIN, s, kw, 370f, kw * 1000 / 370f, e)
            s -= kw / 60f / 61.7f * 100f; e += kw / 60f
        }
        return pts
    }

    fun session(start: Long, kind: ChargeKind, pts: List<ChargePoint>, name: String? = null, station: String? = null, address: String? = null,
                lat: Double = 47.0, lon: Double = 4.8, price: Float? = null, paid: Float? = null, free: Boolean = false, open: Boolean = false,
                limit: Int? = 80): ChargeSession {
        val last = pts.last()
        return ChargeSession(start, kind, start, start + last.t, name = name, station = station, address = address, lat = lat, lon = lon,
            socStart = pts.first().soc, socEnd = last.soc, kwh = last.kwh, kwMax = pts.maxOf { it.kw }, activeMs = last.t,
            rangeStart = (pts.first().soc * 3.4f).toInt(), rangeEnd = (last.soc * 3.4f).toInt(), limit = limit, v2lStop = if (kind == ChargeKind.V2L) 40 else null,
            price = price, paid = paid, free = free, open = open, partial = pts.any { it.gap }, points = pts)
    }

    // The places: home, work, a campsite, two motorway stations, a street in Dijon
    private const val HOME_LAT = 47.301; private const val HOME_LON = 5.062
    const val BEAUNE_LAT = 47.012; const val BEAUNE_LON = 4.851

    /** Seven sessions in November 2026, the newest first. */
    fun history(): List<ChargeSession> = listOf(
        session(nov(29, 22, 30), ChargeKind.AC, ac(1, 35f, 90f, sleepAt = 60f), name = "Maison", lat = HOME_LAT, lon = HOME_LON, price = .2516f),
        session(nov(28, 14, 5), ChargeKind.V2L, v2l(), name = "Camping", lat = 46.912, lon = 4.311),
        session(nov(26, 8, 41), ChargeKind.AC, ac(2, 41f, 78f), name = "Travail", lat = 47.335, lon = 5.004, free = true),
        session(nov(21, 16, 12), ChargeKind.DC, dc(3, 12f, 80f, .9f), station = "Fastned · A10", lat = 47.905, lon = 1.904, price = .59f),
        session(nov(20, 22, 30), ChargeKind.AC, ac(4, 30f, 100f), name = "Maison", lat = HOME_LAT, lon = HOME_LON, price = .2516f),
        session(nov(17, 7, 52), ChargeKind.DC, dc(5, 9f, 80f, .86f), station = "Ionity Aire de Beaune", lat = BEAUNE_LAT, lon = BEAUNE_LON, paid = 17.08f),
        session(nov(11, 13, 10), ChargeKind.AC, ac(6, 20f, 80f), address = "Rue de la Gare, Dijon", lat = 47.323, lon = 5.027, price = .35f),
    )

    /** A fast charge at Beaune in progress, at 49 %, since 07:20. */
    fun liveDc(): ChargeSession {
        val all = dc(11, 9f, 80f)
        val upTo = all.indexOfFirst { it.soc >= 49f }
        return session(NOW - all[upTo].t, ChargeKind.DC, all.take(upTo + 1), station = "Ionity Aire de Beaune", lat = BEAUNE_LAT, lon = BEAUNE_LON,
            open = true, price = .39f)
    }

    /** A slow charge at home in progress, at 65 %, limit 90 %. */
    fun liveAc(): ChargeSession = ac(12, 35f, 90f).let { a ->
        session(NOW - a[60].t, ChargeKind.AC, a.take(61), name = "Maison", lat = HOME_LAT, lon = HOME_LON, open = true, price = .2516f, limit = 90)
    }

    /** The slow charge at home stopped 10 min ago (Stop pressed, or its hours over), still plugged in. */
    fun liveAcPaused(): ChargeSession = liveAc().let { s ->
        val p = s.points.last()
        s.copy(end = s.end + 10 * MIN, points = s.points + ChargePoint(p.t + 3_000L, p.soc, 0f, p.volt, 0f, p.kwh) +
            ChargePoint(p.t + 10 * MIN, p.soc, 0f, p.volt, 0f, p.kwh))
    }

    /** V2L at the campsite for 70 min. */
    fun liveV2l(): ChargeSession = v2l().let { v -> session(NOW - v[70].t, ChargeKind.V2L, v.take(71), name = "Camping", lat = 46.912, lon = 4.311, open = true, limit = null) }
}
