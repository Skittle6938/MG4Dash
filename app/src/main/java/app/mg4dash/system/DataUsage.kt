package app.mg4dash.system

import android.content.Context
import android.net.TrafficStats
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import app.mg4dash.BuildConfig
import app.mg4dash.R
import java.util.Calendar

/**
 * Data used by MG4Dash on the car's 4G, by calendar month (02/12: MG's 1 GB a month starts again on the 1st, the
 * counter does too), by use; the previous months kept a year to look back.
 *
 * The car's 4G is not a "mobile" network for Android: it goes through the T-box interface (tbox0),
 * that Android records as ETHERNET (metered, roaming). The Wi-Fi client (wlan0) is WIFI: it is counted
 * apart, shown on demand in the detail, and never in the quota or the alert.
 * MG4Dash runs with the system uid, shared by about 60 packages: its own traffic is found by the tag
 * that each use puts on its connections ([tag], TrafficStats). MG4Dash Web has its own uid.
 * Android's counters (NetworkStatsService, read through its hidden interface: the public API
 * of Android 9 refuses ETHERNET) survive restarts, but per tag they are kept about 15 days:
 * the totals of each day are therefore copied here, the last days being read again at each poll.
 */
object DataUsage {
    private const val TAG = "Data"

    /** Uses, in the order of the screen. [tag]: 0 = counted by uid (MG4Dash Web). */
    enum class Use(val tag: Int, val label: Int, val colorRes: Int) {
        MAP(0x4D470001, R.string.du_map, R.color.accent_cold),
        UPDATES(0x4D470002, R.string.du_updates, R.color.accent_battery),
        WEB(0, R.string.du_web, R.color.accent_energy),
        WEATHER(0x4D470004, R.string.du_weather, R.color.accent_heat),
        HA(0x4D470005, R.string.du_ha, R.color.accent_action),
        OTHER(0x4D470006, R.string.du_other, R.color.text_title),
        /** Speed camera alerter (OpenStreetMap through Overpass); last, the days stored keep their order. */
        RADARS(0x4D470007, R.string.du_radars, R.color.text_sub),
        LYRICS(0x4D470008, R.string.du_lyrics, R.color.accent_battery),
        /**
         * MG4Link's own traffic (02/12: its updates mainly): it shares the system uid with MG4Dash, so it is told
         * apart only by this tag, which MG4Link puts on its connections ([MG4LINK_TAG], the contract between the two).
         */
        MG4LINK(MG4LINK_TAG, R.string.du_mg4link, R.color.accent_energy_light),
        /**
         * Radio Dash's own traffic (11/12: the FM station logos it fetches): it shares the system uid too, so it is
         * told apart only by this tag, which Radio Dash puts on its connections ([MG4RADIO_TAG], the contract between the
         * two). Last, the days stored before it keep their order and read 0 here.
         */
        MG4RADIO(MG4RADIO_TAG, R.string.du_mg4radio, R.color.du_radio),
        /** ABRP live telemetry uploads; last, the days stored keep their order. */
        ABRP(ABRP_TAG, R.string.du_abrp, R.color.du_abrp),
    }

    /** Whether [use]'s line is shown: MG4Radio's only when Radio Dash is installed or it has bytes this month; ABRP's when enabled or it has bytes. */
    fun shows(use: Use, bytes: Long, radioInstalled: Boolean, abrpEnabled: Boolean = false): Boolean = when (use) {
        Use.MG4RADIO -> radioInstalled || bytes > 0
        Use.ABRP -> abrpEnabled || bytes > 0
        else -> true
    }

    /** Months of history kept, the current one included. */
    const val MONTHS = 12
    /** MG's limit, about 1 GB a month. */
    const val MG_LIMIT = 1_000_000_000L
    /** Alert thresholds offered (bytes); 750 MB by default. */
    val THRESHOLDS = longArrayOf(250_000_000, 500_000_000, 750_000_000, 900_000_000, 1_000_000_000, 1_500_000_000, 2_000_000_000)
    const val DEFAULT_THRESHOLD = 750_000_000L
    /** The tag MG4Link puts on its internet connections (TrafficStats.setThreadStatsTag), counted as [Use.MG4LINK]. */
    const val MG4LINK_TAG = 0x4D470009
    /** The tag Radio Dash puts on its internet connections (TrafficStats.setThreadStatsTag), counted as [Use.MG4RADIO]. */
    const val MG4RADIO_TAG = 0x4D47000A
    /** The tag MG4Dash puts on ABRP telemetry uploads (TrafficStats.setThreadStatsTag), counted as [Use.ABRP]. */
    const val ABRP_TAG = 0x4D47000B
    /** Scale of the quota bar: 1 GB, then 2, 5 and 10 GB when it is exceeded. */
    fun scale(bytes: Long): Long = longArrayOf(1, 2, 5, 10, 20).map { it * 1_000_000_000L }.firstOrNull { bytes <= it } ?: 50_000_000_000L

    /** One day: its date (yyyymmdd) and the bytes of each use, in [Use] order, on the car's 4G and on Wi-Fi. */
    class Day(val date: Int, val bytes: LongArray, val wifi: LongArray = LongArray(bytes.size)) {
        /** 4G only (quota and alert). */
        val total: Long get() = bytes.sum()
        /** Bytes of each use on the networks shown: 4G, Wi-Fi or both. */
        fun of(g: Boolean, w: Boolean): LongArray = LongArray(bytes.size) { (if (g) bytes[it] else 0L) + (if (w) wifi[it] else 0L) }
        fun sum(g: Boolean, w: Boolean): Long = of(g, w).sum()
    }

    /**
     * One calendar month [month] (yyyymm), every day of it, oldest first (the days to come at 0). [available]: false if
     * this head unit cannot be read.
     */
    class Snapshot(val days: List<Day>, val available: Boolean, val month: Int = days.firstOrNull()?.date?.div(100) ?: 0) {
        /** 4G only (quota and alert). */
        val total: Long get() = days.sumOf { it.total }
        fun of(use: Use): Long = days.sumOf { it.bytes[use.ordinal] }
        fun total(g: Boolean, w: Boolean): Long = days.sumOf { it.sum(g, w) }
        fun of(use: Use, g: Boolean, w: Boolean): Long = days.sumOf { (if (g) it.bytes[use.ordinal] else 0L) + (if (w) it.wifi[use.ordinal] else 0L) }
    }

    // ── Tagging ──

    /** Runs [block] with the connections it opens counted for [use] (sockets take the thread's tag when created). */
    inline fun <T> tag(use: Use, block: () -> T): T {
        val before = TrafficStats.getThreadStatsTag()
        TrafficStats.setThreadStatsTag(use.tag)
        try { return block() } finally { TrafficStats.setThreadStatsTag(before) }
    }

    // ── Settings ──

    private fun sp(context: Context) = context.applicationContext.getSharedPreferences("data_usage", Context.MODE_PRIVATE)

    fun threshold(context: Context): Long = sp(context).getLong("threshold", DEFAULT_THRESHOLD)
    fun setThreshold(context: Context, v: Long) { sp(context).edit().putLong("threshold", v).apply(); checkAlert(context.applicationContext) }
    /** Popup message when the threshold is reached. */
    fun popup(context: Context): Boolean = sp(context).getBoolean("popup", true)
    fun setPopup(context: Context, v: Boolean) = sp(context).edit().putBoolean("popup", v).apply()
    /** Updates (startup check, check and download) only on Wi-Fi. */
    fun updatesWifiOnly(context: Context): Boolean = sp(context).getBoolean("updates_wifi_only", false)
    fun setUpdatesWifiOnly(context: Context, v: Boolean) { sp(context).edit().putBoolean("updates_wifi_only", v).apply(); publishWifiOnly(context) }

    /** Key in Settings.Global read by MG4Link, so its own updates follow this option: "1" Wi-Fi only, "0" Wi-Fi then T-box. */
    const val GLOBAL_WIFI_ONLY = "mg4dash_updates_wifi_only"

    /** Publishes the option for MG4Link (system uid required; no effect otherwise). At each start and each change. */
    fun publishWifiOnly(context: Context) {
        try {
            val next = if (updatesWifiOnly(context)) "1" else "0"
            if (android.provider.Settings.Global.getString(context.contentResolver, GLOBAL_WIFI_ONLY) != next) {
                android.provider.Settings.Global.putString(context.contentResolver, GLOBAL_WIFI_ONLY, next)
            }
        } catch (e: Exception) {
            Log.w("Update", "publishing Wi-Fi only for MG4Link failed: ${e.message}")
        }
    }

    /** Networks shown in the detail (rows and day bars): the car's 4G (on by default) and the Wi-Fi client. */
    fun show4g(context: Context): Boolean = sp(context).getBoolean("show_4g", true)
    fun showWifi(context: Context): Boolean = sp(context).getBoolean("show_wifi", false)
    fun setShown(context: Context, g: Boolean, w: Boolean) = sp(context).edit().putBoolean("show_4g", g).putBoolean("show_wifi", w).apply()

    /** True when the updates must wait for Wi-Fi now (option on and the car not on a Wi-Fi). */
    fun updatesBlocked(context: Context): Boolean = updatesWifiOnly(context) && !StatusMonitor.read(context).wifiConnected

    // ── Reading ──

    @Volatile var last: Snapshot? = null
        private set
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<(Snapshot) -> Unit>()
    /** Called on the main thread after each reading. */
    fun listen(l: (Snapshot) -> Unit) { listeners += l; last?.let(l) }
    fun unlisten(l: (Snapshot) -> Unit) { listeners -= l }

    private var worker: Handler? = null
    private val main = Handler(Looper.getMainLooper())
    private const val POLL_MS = 10 * 60 * 1000L

    /** Reads the counters now, then every 10 minutes. */
    fun start(context: Context) {
        if (app.mg4dash.system.Maintenance.blocks(context, "DataUsage")) return
        if (worker != null) return
        val app = context.applicationContext
        val t = HandlerThread("data-usage").apply { start() }
        worker = Handler(t.looper).also { h ->
            h.postDelayed(object : Runnable {
                override fun run() { poll(app); h.postDelayed(this, POLL_MS) }
            }, 20_000)
        }
    }

    /** New reading as soon as possible (settings tab opened). */
    fun refreshSoon(context: Context) {
        val app = context.applicationContext
        // Emulator and PC screenshots: simulated days, at once
        if (BuildConfig.MOCK) { poll(app); return }
        val h = worker ?: run { start(app); worker } ?: return
        h.post { poll(app) }
    }

    private fun poll(context: Context) {
        val s = try { read(context) } catch (e: Throwable) { Log.w(TAG, "reading: ${e.message}"); null } ?: return
        // In the log when the total changes by 1 MB or more (or the counters' state)
        val prev = last
        if (prev == null || prev.available != s.available || Math.abs(prev.total - s.total) >= 1_000_000L)
            Log.i(TAG, "4G, month ${s.month}: ${s.total / 1000} kB, today ${(s.days.firstOrNull { it.date == ymd(now()) }?.total ?: 0L) / 1000} kB " +
                Use.values().joinToString(" ", "(", ")") { "${it.name.lowercase()} ${s.of(it) / 1000}" } +
                ", Wi-Fi ${s.total(false, true) / 1000} kB" + if (s.available) "" else ", counters unavailable")
        last = s
        if (Looper.myLooper() == Looper.getMainLooper()) listeners.forEach { it(s) } else main.post { listeners.forEach { it(s) } }
        checkAlert(context)
    }

    /** Days kept by Android per tag (15) and read again at each poll: the older ones are frozen here. */
    private const val REREAD_DAYS = 8

    /** Today (replaced by the tests). */
    internal var now: () -> Calendar = { Calendar.getInstance() }

    /** yyyymm of [c]. */
    /**
     * Where a day's reading starts: a reset ([resetAt], 0 none) cuts only the days of its own month, so a reset on the
     * 3rd keeps the days of the month before.
     */
    internal fun readFrom(dayStart: Calendar, resetAt: Long): Long {
        if (resetAt <= 0L) return dayStart.timeInMillis
        val resetMonth = ym(Calendar.getInstance().apply { timeInMillis = resetAt })
        return if (ym(dayStart) == resetMonth) maxOf(dayStart.timeInMillis, resetAt) else dayStart.timeInMillis
    }

    fun ym(c: Calendar) = c.get(Calendar.YEAR) * 100 + (c.get(Calendar.MONTH) + 1)

    /** The days (yyyymmdd) of month [month] (yyyymm), the 1st first. */
    fun daysOf(month: Int): List<Int> {
        val c = Calendar.getInstance().apply { clear(); set(month / 100, month % 100 - 1, 1) }
        return (1..c.getActualMaximum(Calendar.DAY_OF_MONTH)).map { month * 100 + it }
    }

    /** [month] (yyyymm) moved by [by] months. */
    fun monthAdd(month: Int, by: Int): Int {
        val n = month / 100 * 12 + (month % 100 - 1) + by
        return n / 12 * 100 + n % 12 + 1
    }

    /** The months shown (yyyymm), the current one first: those of the kept year that have data, the current one always. */
    fun months(context: Context): List<Int> {
        val cur = ym(now())
        val oldest = monthAdd(cur, -(MONTHS - 1))
        if (BuildConfig.MOCK) return (0 until 3).map { monthAdd(cur, -it) }
        val withData = sp(context).all.keys.filter { isDayKey(it) }.map { it.drop(1).toInt() / 100 }.filter { it in oldest until cur }.toSet()
        return listOf(cur) + withData.sortedDescending()
    }

    /** A past month as stored (no reading of Android's counters); the current month is [last]. */
    fun month(context: Context, month: Int): Snapshot {
        if (BuildConfig.MOCK) return Snapshot(daysOf(month).mapIndexed { i, d -> if (d > ymd(now())) Day(d, LongArray(Use.values().size)) else mockDay(i, d) }, true, month)
        val sp = sp(context)
        fun stored(key: String): LongArray = parse(sp.getString(key, null))
        return Snapshot(daysOf(month).map { d -> Day(d, stored("d$d"), stored("w$d")) }, last?.available ?: true, month)
    }

    /**
     * A stored day ("12,0,3…", [Use] order) as one value per use: a day stored before a use was added is shorter,
     * the uses after its end read 0; a missing day reads 0 everywhere.
     */
    internal fun parse(stored: String?): LongArray {
        val v = stored?.split(',')?.map { it.toLongOrNull() ?: 0L }
        return LongArray(Use.values().size) { v?.getOrNull(it) ?: 0L }
    }

    /** Days kept: those of the last [MONTHS] months (the current one included). */
    internal fun keeps(ymd: Int, current: Int): Boolean = ymd / 100 >= monthAdd(current, -(MONTHS - 1))

    private fun read(context: Context): Snapshot {
        val sp = sp(context)
        val today = now()
        val month = ym(today)
        if (BuildConfig.MOCK) return month(context, month)
        val resetAt = sp.getLong("reset_at", 0L)
        val available = try {
            Stats(context).use { stats ->
                val e = sp.edit()
                var changed = false
                val webUid = try { context.packageManager.getPackageUid(WebViewer.PKG, 0) } catch (_: Exception) { -1 }
                for (back in 0 until REREAD_DAYS) {
                    val start = dayStart(today, -back)
                    val from = readFrom(start, resetAt)
                    val to = dayStart(today, -back + 1).timeInMillis
                    for ((prefix, net) in listOf("d" to stats.mobile, "w" to stats.wifi)) {
                        val bytes = LongArray(Use.values().size)
                        if (from < to) for (u in Use.values()) {
                            bytes[u.ordinal] = when {
                                u.tag != 0 -> stats.bytes(net, android.os.Process.myUid(), u.tag, from, to)
                                webUid >= 0 -> stats.bytes(net, webUid, 0, from, to)
                                else -> 0L
                            }
                        }
                        val key = prefix + ymd(start)
                        val encoded = bytes.joinToString(",")
                        val prev = sp.getString(key, null)
                        if (prev == encoded) continue
                        if (back == 0 && prev != null && resetAt <= from) {
                            val prevTotal = parse(prev).sum()
                            if (Math.abs(bytes.sum() - prevTotal) < 50_000L) continue
                        }
                        e.putString(key, encoded)
                        changed = true
                    }
                }
                // Days older than the kept year: no longer needed
                sp.all.keys.filter { isDayKey(it) && !keeps(it.drop(1).toIntOrNull() ?: 0, month) }.forEach {
                    e.remove(it)
                    changed = true
                }
                if (changed) e.apply()
            }
            true
        } catch (t: Throwable) {
            Log.w(TAG, "counters unavailable: ${t.javaClass.simpleName} ${t.message}")
            false
        }
        fun stored(key: String): LongArray = parse(sp.getString(key, null))
        val days = daysOf(month).map { d -> Day(d, stored("d$d"), stored("w$d")) }
        return Snapshot(days, available, month)
    }

    /** Counter back to zero: what was used before now this month is no longer counted (the previous months stay). */
    fun reset(context: Context) {
        val sp = sp(context)
        val month = ym(now())
        val e = sp.edit().putLong("reset_at", System.currentTimeMillis()).putInt("alert_level", 0)
        sp.all.keys.filter { isDayKey(it) && (it.drop(1).toIntOrNull() ?: 0) / 100 == month }.forEach { e.remove(it) }
        e.apply()
        refreshSoon(context)
    }

    /** "d20261106" (4G) and "w20261106" (Wi-Fi). */
    private fun isDayKey(k: String) = (k.startsWith("d") || k.startsWith("w")) && k.length == 9 && k.drop(1).all { it.isDigit() }

    private fun dayStart(today: Calendar, offset: Int): Calendar = (today.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_MONTH, offset)
    }

    fun ymd(c: Calendar) = c.get(Calendar.YEAR) * 10000 + (c.get(Calendar.MONTH) + 1) * 100 + c.get(Calendar.DAY_OF_MONTH)
    fun calendarOf(ymd: Int): Calendar = Calendar.getInstance().apply {
        clear(); set(ymd / 10000, ymd / 100 % 100 - 1, ymd % 100)
    }

    /** Emulator and PC screenshots: a plausible month (map most days, three updates). */
    private fun mockDay(i: Int, date: Int): Day {
        val r = java.util.Random(i * 7919L + 13)  // mobsf-ignore: android_kotlin_insecure_random (screenshot data only)
        val drive = r.nextFloat() < 0.72f
        val mb = 1_000_000L
        val upd = when (i) { 6 -> 34; 13 -> 38; 22 -> 30; 27 -> 16; else -> 0 }
        return Day(date, longArrayOf(
            if (drive) ((2 + r.nextFloat() * 11) * mb).toLong() else 0L, upd * mb,
            if (drive) ((0.5f + r.nextFloat() * 3) * mb).toLong() else 0L, 370_000L, 300_000L, 200_000L, if (drive) 400_000L else 0L, 0L,
            if (i == 9) 12 * mb else 0L, if (drive) 60_000L else 0L, 0L),
            longArrayOf((r.nextFloat() * 4 * mb).toLong(), if (i % 9 == 4) 36 * mb else 0L, (r.nextFloat() * 6 * mb).toLong(), 200_000L, 900_000L, 100_000L, 0L, 0L, 0L, 0L, 0L))
    }

    /**
     * Android's network counters, through the hidden service interface (allowed to MG4Dash, signed with
     * the platform key): ETHERNET template for the T-box's 4G, WIFI for the Wi-Fi client.
     */
    private class Stats(context: Context) : java.io.Closeable {
        private val session: Any
        val mobile: Any
        val wifi: Any
        private val history: java.lang.reflect.Method
        private val values: java.lang.reflect.Method

        init {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "netstats") as IBinder
            val svc = Class.forName("android.net.INetworkStatsService\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
            // FLAG_POLL_ON_OPEN (1): the service reads the interfaces' counters before answering
            session = Class.forName("android.net.INetworkStatsService")
                .getMethod("openSessionForUsageStats", Int::class.javaPrimitiveType, String::class.java).invoke(svc, 1, context.packageName)!!
            val tc = Class.forName("android.net.NetworkTemplate")
            mobile = tc.getMethod("buildTemplateEthernet").invoke(null)!!
            wifi = tc.getMethod("buildTemplateWifiWildcard").invoke(null)!!
            val ip = Int::class.javaPrimitiveType
            history = Class.forName("android.net.INetworkStatsSession").getMethod("getHistoryForUid", tc, ip, ip, ip, ip)
            val lp = Long::class.javaPrimitiveType
            values = Class.forName("android.net.NetworkStatsHistory")
                .getMethod("getValues", lp, lp, Class.forName("android.net.NetworkStatsHistory\$Entry"))
        }

        /** Received + sent bytes of [uid] with [tag] (0: all of the uid) between [from] and [to], on [template]. */
        fun bytes(template: Any, uid: Int, tag: Int, from: Long, to: Long): Long {
            // set = SET_ALL (-1), fields = FIELD_ALL (-1)
            val h = history.invoke(session, template, uid, -1, tag, -1) ?: return 0L
            val e = values.invoke(h, from, to, null) ?: return 0L
            val c = e.javaClass
            return c.getField("rxBytes").getLong(e) + c.getField("txBytes").getLong(e)
        }

        override fun close() {
            try { Class.forName("android.net.INetworkStatsSession").getMethod("close").invoke(session) } catch (_: Throwable) {}
        }
    }

    // ── Alert ──

    /** Alert to show (level: 1 threshold reached, 2 MG's limit exceeded); null when none is waiting. */
    @Volatile var pendingAlert: Int? = null
    private val alertListeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun onAlert(l: () -> Unit) { alertListeners += l }
    fun offAlert(l: () -> Unit) { alertListeners -= l }

    /**
     * Once per crossing: the threshold, then MG's limit if the threshold is below it. The message comes
     * back only after the total went under the threshold again, or in a new month (the counter starts again on the 1st).
     */
    private fun checkAlert(context: Context) {
        val s = last ?: return
        if (!s.available) return
        val sp = sp(context)
        if (sp.getInt("alert_month", 0) != s.month) sp.edit().putInt("alert_month", s.month).putInt("alert_level", 0).apply()
        val total = s.total; val thr = threshold(context)
        val level = when {
            total >= MG_LIMIT && thr < MG_LIMIT -> 2
            total >= thr -> 1
            else -> 0
        }
        val before = sp.getInt("alert_level", 0)
        if (level == before) return
        sp.edit().putInt("alert_level", level).apply()
        if (level > before && popup(context)) {
            Log.i(TAG, "alert level $level: ${total / 1_000_000} MB in month ${s.month} (threshold ${thr / 1_000_000} MB)")
            pendingAlert = level
            main.post { alertListeners.forEach { it() } }
        }
    }

    // ── Text ──

    /** 412 Mo, 1,27 Go… */
    fun format(context: Context, bytes: Long): String {
        val loc = java.util.Locale.getDefault()
        return when {
            bytes >= 1_000_000_000L -> context.getString(R.string.du_gb, String.format(loc, if (bytes >= 10_000_000_000L) "%.1f" else "%.2f", bytes / 1e9))
            bytes >= 10_000_000L -> context.getString(R.string.du_mb, String.format(loc, "%d", Math.round(bytes / 1e6)))
            else -> context.getString(R.string.du_mb, String.format(loc, "%.1f", bytes / 1e6))
        }
    }

    /** Thresholds and scale ends: 750 Mo, 1 Go, 1,5 Go. */
    fun formatRound(context: Context, bytes: Long): String {
        val loc = java.util.Locale.getDefault()
        return if (bytes >= 1_000_000_000L) {
            val g = bytes / 1e9
            context.getString(R.string.du_gb, if (g % 1.0 == 0.0) String.format(loc, "%d", g.toLong()) else String.format(loc, "%.1f", g))
        } else context.getString(R.string.du_mb, String.format(loc, "%d", bytes / 1_000_000L))
    }
}
