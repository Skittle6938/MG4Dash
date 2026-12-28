package app.mg4dash.radio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import android.provider.Settings
import android.util.LruCache
import app.mg4dash.BuildConfig
import app.mg4dash.system.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Binder client for MG4Radio's BridgeService (`com.saicmotor.radio/app.mg4dash.radiodash.BridgeService`).
 * Stays warm in the background so MG4Dash's integrated Radio page opens in < 100 ms with live station,
 * lists, favorites, and cached logos already in memory.
 */
object RadioBridgeClient {
    private const val TAG = "RadioBridgeClient"

    const val ACTION_OPEN_RADIO = "app.mg4dash.ACTION_OPEN_RADIO"
    const val INTEGRATED_KEY = "mg4dash_radio_integrated"

    const val RADIO_PACKAGE = "com.saicmotor.radio"
    const val SERVICE_CLASS = "app.mg4dash.radiodash.BridgeService"
    const val MAIN_ACTIVITY = "com.saicmotor.radio.view.RadioMainActivity"
    private const val DESCRIPTOR = "app.mg4dash.radiodash.Bridge"
    private const val EVENTS_DESCRIPTOR = "app.mg4dash.radiodash.BridgeEvents"
    private const val VERSION = 1

    // Transaction codes (matching BridgeProtocol.java)
    private const val TX_HELLO = 1
    private const val TX_STATE = 2
    private const val TX_LAST = 3
    private const val TX_LIST = 4
    private const val TX_LOGO = 5
    private const val TX_COMMAND = 6
    private const val TX_TILE_LOGO = 7
    private const val TX_EVENT = 1

    // List types
    const val TYPE_AM = 1
    const val TYPE_FM = 2
    const val TYPE_COLLECTION = 3
    const val TYPE_DAB = 4
    const val TYPE_AM_ALL = 11
    const val TYPE_FM_ALL = 12
    const val TYPE_DAB_ALL = 14
    const val TYPE_AM_FAVS = 21
    const val TYPE_FM_FAVS = 22
    const val TYPE_DAB_FAVS = 24

    const val STATE_LOADING = 0
    const val STATE_PLAYING = 1
    const val STATE_STOPPED = 2

    // Bands
    const val BAND_AM = 0
    const val BAND_FM = 1
    const val BAND_DAB = 4

    // Bundle keys
    private const val K_TYPE = "type"
    private const val K_BAND = "band"
    private const val K_KHZ = "khz"
    private const val K_NAME = "name"
    private const val K_RT = "rt"
    private const val K_STATE = "state"
    private const val K_SID = "sid"
    private const val K_EID = "eid"
    private const val K_INDEX = "index"
    private const val K_ENSEMBLE = "ensemble"
    private const val K_FAVORITE = "favorite"
    private const val K_PI = "pi"
    private const val K_LOGO_KEY = "logoKey"
    private const val K_ORDER_KEY = "orderKey"
    private const val K_OTHER_CITY = "otherCity"
    private const val K_ART_IS_LOGO = "artIsLogo"
    private const val K_FAV_ONLY = "favOnly"
    private const val K_SCANNING = "scanning"
    private const val K_SIGNAL_STATE = "signalState"
    private const val K_SIGNAL_BARS = "signalBars"
    private const val K_BANDS = "bands"
    private const val K_SOURCE = "source"
    private const val K_FORWARD = "forward"
    private const val K_OK = "ok"
    private const val K_ORDER_KEYS = "orderKeys"
    private const val K_STOP = "stop"
    private const val K_ACTIVE = "active"
    private const val K_KEY = "key"
    private const val K_VALUE = "value"

    // Events
    private const val EV_STATION = "station"
    private const val EV_LIST = "list"
    private const val EV_LOGO = "logo"

    data class StationItem(
        val type: Int = TYPE_FM,
        val band: Int = BAND_FM,
        val khz: Int = 0,
        val name: String = "",
        val rt: String = "",
        val sid: Long = 0L,
        val eid: Int = 0,
        val index: Int = 0,
        val ensemble: String = "",
        val favorite: Boolean = false,
        val pi: Int = 0,
        val logoKey: String = "",
        val orderKey: Long = 0L,
        val otherCity: Boolean = false,
    ) {
        fun matchesCurrent(s: RadioUiState): Boolean = when (band) {
            BAND_DAB -> s.band == BAND_DAB && sid > 0L && sid == s.sid
            else -> s.band == band && khz > 0 && khz == s.khz
        }
    }

    data class RadioUiState(
        val connected: Boolean = false,
        val type: Int = 0,
        val band: Int = BAND_FM,
        val khz: Int = 0,
        val name: String = "",
        val rt: String = "",
        val playing: Boolean = false,
        val sid: Long = 0L,
        val eid: Int = 0,
        val index: Int = 0,
        val ensemble: String = "",
        val favorite: Boolean = false,
        val logoKey: String = "",
        val artIsLogo: Boolean = true,
        val favOnly: Boolean = true,
        val scanning: Boolean = false,
        val signalState: Int = -1,
        val signalBars: Int = -1,
        val bands: List<Int> = listOf(BAND_DAB, BAND_FM),
        val source: Boolean = false,
        val logo: Bitmap? = null,
        val lists: Map<Int, List<StationItem>> = emptyMap(),
    ) {
        fun currentList(): List<StationItem> = lists[listTypeFor(band, favOnly)] ?: emptyList()
        fun favListForBand(b: Int = band): List<StationItem> = lists[listTypeFor(b, true)] ?: emptyList()
    }

    data class TileArt(val bitmap: Bitmap, val isLogo: Boolean)

    fun listTypeFor(band: Int, favOnly: Boolean): Int = when (band) {
        BAND_DAB -> if (favOnly) TYPE_DAB_FAVS else TYPE_DAB_ALL
        BAND_AM -> if (favOnly) TYPE_AM_FAVS else TYPE_AM_ALL
        else -> if (favOnly) TYPE_FM_FAVS else TYPE_FM_ALL
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val logoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(RadioUiState())
    val state: StateFlow<RadioUiState> = _state.asStateFlow()

    private val tileLogoCache = object : LruCache<String, TileArt>(48) {}
    private val logoWaitersLock = Any()
    private val logoWaiters = HashMap<String, MutableList<(TileArt?) -> Unit>>()

    internal const val MAX_RETRY_DELAY_MS = 15_000L
    internal const val MAX_STATE_RETRIES = 6
    internal const val MAX_SYNC_RETRIES = 3

    /** Exponential backoff: 1 s, 2 s, 4 s, 8 s, capped at 15 s. */
    internal fun retryDelayMs(attempt: Int): Long {
        val shift = (attempt - 1).coerceIn(0, 4)
        return (1_000L shl shift).coerceAtMost(MAX_RETRY_DELAY_MS)
    }

    @Volatile private var appContext: Context? = null
    @Volatile private var started = false
    @Volatile private var integrated = false
    @Volatile private var remote: IBinder? = null
    @Volatile private var bound = false
    @Volatile private var reconnectJob: Job? = null
    @Volatile private var stateRetryJob: Job? = null
    @Volatile private var syncRetryJob: Job? = null
    private var reconnectAttempts = 0
    @Volatile private var viewingActive = false
    @Volatile internal var sleepForRetry: suspend (Long) -> Unit = { delay(it) }

    private val lock = Any()

    /** True when MG4Radio's BridgeService is present on this device (or in MOCK builds). */
    fun isBridgeInstalled(context: Context): Boolean {
        if (BuildConfig.MOCK) return true
        val intent = Intent().setComponent(ComponentName(RADIO_PACKAGE, SERVICE_CLASS))
        return try {
            context.packageManager.resolveService(intent, 0) != null
        } catch (_: Throwable) {
            false
        }
    }

    /** True when MG4Dash's integrated Radio page should handle Radio opens. */
    fun isIntegrated(context: Context): Boolean {
        if (BuildConfig.MOCK) return true
        if (integrated) return true
        if (app.mg4dash.system.Maintenance.on(context)) return false
        return isBridgeInstalled(context) && try {
            Settings.Global.getInt(context.contentResolver, INTEGRATED_KEY, 0) == 1
        } catch (_: Throwable) {
            false
        }
    }

    /** Opens standalone Radio Dash bypassing redirectToDashIfIntegrated() so it can never loop. */
    fun openStandalone(context: Context): Boolean = try {
        val i = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(RADIO_PACKAGE, MAIN_ACTIVITY)
            putExtra("rd_standalone", true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(i)
        true
    } catch (_: Throwable) {
        false
    }

    /** Sets or clears `Settings.Global.mg4dash_radio_integrated` so MG4Radio redirects cleanly. */
    fun setIntegratedFlag(context: Context, on: Boolean) {
        integrated = on
        if (BuildConfig.MOCK) return
        try {
            val want = if (on) 1 else 0
            val cur = Settings.Global.getInt(context.contentResolver, INTEGRATED_KEY, -1)
            if (cur != want) Settings.Global.putInt(context.contentResolver, INTEGRATED_KEY, want)
        } catch (t: Throwable) {
            Log.w(TAG, "setIntegratedFlag($on): ${t.message}")
        }
    }

    /** Starts the background bridge connection (idempotent). */
    fun start(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (BuildConfig.MOCK) {
            if (!started) {
                started = true
                integrated = true
                initMockState()
            }
            return
        }
        if (app.mg4dash.system.Maintenance.on(ctx)) {
            stop(ctx)
            return
        }
        val available = isBridgeInstalled(ctx)
        if (!available) {
            setIntegratedFlag(ctx, false)
            Log.i(TAG, "BridgeService absent on $RADIO_PACKAGE: integrated radio disabled")
            return
        }
        synchronized(lock) {
            if (started) {
                if (remote == null && !bound) {
                    reconnectJob?.cancel()
                    reconnectJob = null
                    bindLocked(ctx)
                }
                return
            }
            reconnectAttempts = 0
            started = true
            bindLocked(ctx)
        }
    }

    /** Called on package install/update/removal of com.saicmotor.radio. */
    fun onRadioPackageChanged(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (BuildConfig.MOCK) return
        if (app.mg4dash.system.Maintenance.on(ctx)) {
            stop(ctx)
            return
        }
        val available = isBridgeInstalled(ctx)
        if (!available) setIntegratedFlag(ctx, false)
        synchronized(lock) {
            reconnectAttempts = 0
            if (!available) {
                started = false
                reconnectJob?.cancel()
                reconnectJob = null
                unbindLocked(ctx)
                setIntegratedFlag(ctx, false)
                _state.value = RadioUiState(connected = false)
            } else {
                reconnectJob?.cancel()
                reconnectJob = null
                unbindLocked(ctx)
                started = true
                bindLocked(ctx)
            }
        }
    }

    fun stop(context: Context) {
        val ctx = context.applicationContext
        synchronized(lock) {
            stopLocked(ctx)
        }
    }

    private fun stopLocked(ctx: Context) {
        started = false
        reconnectAttempts = 0
        reconnectJob?.cancel()
        reconnectJob = null
        unbindLocked(ctx)
        setIntegratedFlag(ctx, false)
        _state.value = RadioUiState(connected = false)
    }

    private fun stopIfCurrent(ctx: Context, binder: IBinder) {
        synchronized(lock) {
            if (started && remote === binder) stopLocked(ctx)
        }
    }

    private fun bindLocked(ctx: Context) {
        if (bound) return
        val intent = Intent().setComponent(ComponentName(RADIO_PACKAGE, SERVICE_CLASS))
        try {
            val ok = ctx.bindService(intent, connection, Context.BIND_AUTO_CREATE)
            bound = ok
            if (!ok) {
                Log.w(TAG, "bindService returned false for $SERVICE_CLASS")
                scheduleReconnect(ctx)
            }
        } catch (t: Throwable) {
            bound = false
            Log.w(TAG, "bindService failed: ${t.message}")
            scheduleReconnect(ctx)
        }
    }

    private fun cancelRetryJobsLocked() {
        stateRetryJob?.cancel()
        stateRetryJob = null
        syncRetryJob?.cancel()
        syncRetryJob = null
    }

    private fun unbindLocked(ctx: Context) {
        cancelRetryJobsLocked()
        remote = null
        if (bound) {
            try { ctx.unbindService(connection) } catch (_: Throwable) {}
            bound = false
        }
    }

    private fun scheduleReconnect(ctx: Context) {
        synchronized(lock) { scheduleReconnectLocked(ctx) }
    }

    private fun scheduleReconnectLocked(ctx: Context) {
        if (!started || BuildConfig.MOCK || remote != null) return
        reconnectJob?.cancel()
        val delayMs = retryDelayMs(++reconnectAttempts)
        var job: Job? = null
        job = scope.launch {
            sleepForRetry(delayMs)
            synchronized(lock) {
                if (reconnectJob !== job || !started || remote != null) {
                    if (reconnectJob === job) reconnectJob = null
                    return@launch
                }
                reconnectJob = null
                unbindLocked(ctx)
                bindLocked(ctx)
            }
        }
        reconnectJob = job
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service == null) return
            synchronized(lock) {
                if (!started) return
                cancelRetryJobsLocked()
                remote = service
                reconnectJob?.cancel()
                reconnectJob = null
            }
            Log.i(TAG, "connected to $SERVICE_CLASS")
            scope.launch { onConnected(service) }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.w(TAG, "disconnected from $SERVICE_CLASS")
            synchronized(lock) {
                cancelRetryJobsLocked()
                remote = null
                _state.update { it.copy(connected = false) }
                appContext?.let { scheduleReconnectLocked(it) }
            }
        }

        override fun onBindingDied(name: ComponentName?) {
            Log.w(TAG, "binding died for $SERVICE_CLASS")
            val ctx = appContext ?: return
            synchronized(lock) {
                unbindLocked(ctx)
                _state.update { it.copy(connected = false) }
                scheduleReconnectLocked(ctx)
            }
        }
    }

    private val eventsBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(EVENTS_DESCRIPTOR)
                return true
            }
            if (code != TX_EVENT) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(EVENTS_DESCRIPTOR)
            val name = data.readString() ?: return true
            val args = data.readBundle(RadioBridgeClient::class.java.classLoader) ?: Bundle()
            handleEvent(name, args)
            return true
        }
    }

    private fun handleEvent(name: String, args: Bundle) {
        if (!started || remote == null) return
        when (name) {
            EV_STATION -> {
                var prevBand = BAND_FM
                var nextBand = BAND_FM
                val updated = synchronized(lock) {
                    if (!started || remote == null) return@synchronized false
                    _state.update { cur ->
                        prevBand = cur.band
                        val next = parseStation(args, cur)
                        nextBand = next.band
                        next
                    }
                    if (nextBand != prevBand) {
                        syncRetryJob?.cancel()
                        syncRetryJob = null
                    }
                    true
                }
                if (updated && nextBand != prevBand) {
                    scope.launch { refreshBandLists(nextBand) }
                }
            }
            EV_LIST -> {
                val type = args.getInt(K_TYPE, 0)
                if (type > 0) {
                    scope.launch { fetchList(type) }
                }
            }
            EV_LOGO -> {
                scope.launch { fetchLogo() }
            }
        }
    }

    internal fun onConnected(binder: IBinder) {
        if (!started || remote !== binder) return
        val helloOk = callHello(binder)
        if (!helloOk) {
            dropAndReconnect(binder)
            return
        }
        loadInitialState(binder, attempt = 0)
    }

    private fun dropAndReconnect(binder: IBinder) {
        val ctx = appContext
        synchronized(lock) {
            if (remote !== binder) return
            if (ctx != null) unbindLocked(ctx) else {
                cancelRetryJobsLocked()
                remote = null
            }
            _state.update { it.copy(connected = false) }
            if (ctx != null) scheduleReconnectLocked(ctx)
        }
    }

    internal fun loadInitialState(binder: IBinder, attempt: Int) {
        if (!started || remote !== binder) return
        val ctx = appContext
        val stBundle = callBundle(binder, TX_STATE)
        if (!started || remote !== binder) return
        if (stBundle == null) {
            if (binder.isBinderAlive && attempt < MAX_STATE_RETRIES) {
                val delayMs = retryDelayMs(attempt + 1)
                synchronized(lock) {
                    if (started && remote === binder) {
                        stateRetryJob?.cancel()
                        var job: Job? = null
                        job = scope.launch {
                            sleepForRetry(delayMs)
                            val proceed = synchronized(lock) {
                                if (stateRetryJob !== job || !started || remote !== binder) return@synchronized false
                                stateRetryJob = null
                                true
                            }
                            if (proceed) loadInitialState(binder, attempt + 1)
                        }
                        stateRetryJob = job
                    }
                }
                return
            }
            dropAndReconnect(binder)
            return
        }
        synchronized(lock) {
            if (remote !== binder) return
            reconnectAttempts = 0
            stateRetryJob = null
        }
        val supportsExtended = stBundle.containsKey(K_BANDS) || stBundle.containsKey(K_FAV_ONLY)
        if (!supportsExtended) {
            Log.i(TAG, "BridgeService does not expose extended MG4Dash protocol: keeping standalone Radio Dash")
            if (ctx != null) stopIfCurrent(ctx, binder)
            return
        }
        if (ctx != null) {
            val maint = app.mg4dash.system.Maintenance.on(ctx)
            synchronized(lock) {
                if (!started || remote !== binder) return
                if (!maint) setIntegratedFlag(ctx, true)
            }
        }
        val initBundle = if (stBundle.getInt(K_TYPE, 0) != 0) {
            stBundle
        } else {
            val last = callBundle(binder, TX_LAST)
            if (last != null) {
                Bundle(stBundle).apply {
                    putAll(last)
                    if (!last.containsKey(K_BAND)) {
                        when (last.getInt(K_TYPE, 0)) {
                            TYPE_DAB -> putInt(K_BAND, BAND_DAB)
                            TYPE_AM -> putInt(K_BAND, BAND_AM)
                            TYPE_FM -> putInt(K_BAND, BAND_FM)
                        }
                    }
                }
            } else stBundle
        }
        var targetBand = BAND_FM
        synchronized(lock) {
            if (!started || remote !== binder) return
            _state.update { cur ->
                val next = parseStation(initBundle, cur.copy(connected = true))
                targetBand = next.band
                next
            }
        }
        if (!started || remote !== binder) return
        val logoOk = fetchLogo(binder)
        if (!started || remote !== binder) return
        val missingLists = refreshBandLists(targetBand, binder)
        if (!started || remote !== binder) return
        if (viewingActive) {
            callCommand(binder, "viewing", Bundle().apply { putBoolean(K_ACTIVE, true) })
        }
        if (!logoOk || missingLists.isNotEmpty()) {
            synchronized(lock) {
                if (started && remote === binder && binder.isBinderAlive && _state.value.band == targetBand) {
                    scheduleSyncRetryLocked(binder, targetBand, needLogo = !logoOk, missingLists = missingLists, attempt = 1)
                }
            }
        }
    }

    private fun scheduleSyncRetryLocked(
        binder: IBinder,
        targetBand: Int,
        needLogo: Boolean,
        missingLists: List<Int>,
        attempt: Int,
    ) {
        if (!started || remote !== binder || !binder.isBinderAlive || _state.value.band != targetBand) return
        val delayMs = retryDelayMs(attempt)
        syncRetryJob?.cancel()
        var job: Job? = null
        job = scope.launch {
            sleepForRetry(delayMs)
            val active = synchronized(lock) {
                if (syncRetryJob !== job || !started || remote !== binder || _state.value.band != targetBand) {
                    if (syncRetryJob === job) syncRetryJob = null
                    false
                } else true
            }
            if (!active) return@launch
            val stillNeedLogo = if (needLogo) !fetchLogo(binder) else false
            val stillOk = synchronized(lock) {
                syncRetryJob === job && started && remote === binder && _state.value.band == targetBand
            }
            if (!stillOk) {
                synchronized(lock) { if (syncRetryJob === job) syncRetryJob = null }
                return@launch
            }
            val stillMissing = mutableListOf<Int>()
            for (type in missingLists) {
                val keep = synchronized(lock) {
                    syncRetryJob === job && started && remote === binder && _state.value.band == targetBand
                }
                if (!keep) {
                    synchronized(lock) { if (syncRetryJob === job) syncRetryJob = null }
                    return@launch
                }
                if (!fetchList(type, binder)) stillMissing += type
            }
            synchronized(lock) {
                if (syncRetryJob !== job || !started || remote !== binder ||
                    !binder.isBinderAlive || _state.value.band != targetBand
                ) {
                    if (syncRetryJob === job) syncRetryJob = null
                } else if ((stillNeedLogo || stillMissing.isNotEmpty()) && attempt < MAX_SYNC_RETRIES) {
                    scheduleSyncRetryLocked(binder, targetBand, stillNeedLogo, stillMissing, attempt + 1)
                } else {
                    syncRetryJob = null
                }
            }
        }
        syncRetryJob = job
    }

    private fun refreshBandLists(band: Int, expectedBinder: IBinder? = null): List<Int> {
        val binder = expectedBinder ?: remote ?: return emptyList()
        val favType = listTypeFor(band, true)
        val allType = listTypeFor(band, false)
        val missing = mutableListOf<Int>()
        if (!started || remote !== binder) return emptyList()
        if (!fetchList(favType, binder)) missing += favType
        if (!started || remote !== binder) return emptyList()
        if (!fetchList(allType, binder)) missing += allType
        return missing
    }

    fun refreshActiveLists() {
        if (BuildConfig.MOCK) return
        scope.launch {
            val s = _state.value
            refreshBandLists(s.band)
        }
    }

    // ── Low-level Binder calls (IO thread only) ──────────────────────────────

    private fun callHello(binder: IBinder): Boolean {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(VERSION)
            data.writeStrongBinder(eventsBinder)
            binder.transact(TX_HELLO, data, reply, 0)
            reply.readException()
            val serverVer = reply.readInt()
            Log.i(TAG, "HELLO ok (server v$serverVer)")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "HELLO failed: ${t.message}")
            false
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun callBundle(binder: IBinder, tx: Int): Bundle? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            binder.transact(tx, data, reply, 0)
            reply.readException()
            reply.readBundle(RadioBridgeClient::class.java.classLoader)
        } catch (t: Throwable) {
            Log.w(TAG, "tx $tx failed: ${t.message}")
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    private fun fetchLogo(expectedBinder: IBinder? = null): Boolean {
        val binder = expectedBinder ?: remote ?: return false
        if (!started || remote !== binder) return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        var ok = false
        val bmp = try {
            data.writeInterfaceToken(DESCRIPTOR)
            binder.transact(TX_LOGO, data, reply, 0)
            reply.readException()
            ok = true
            if (reply.readInt() == 1) Bitmap.CREATOR.createFromParcel(reply) else null
        } catch (t: Throwable) {
            Log.w(TAG, "LOGO failed: ${t.message}")
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
        if (!ok) return false
        synchronized(lock) {
            if (!started || remote !== binder) return false
            _state.update { it.copy(logo = bmp) }
        }
        return true
    }

    private fun fetchList(type: Int, expectedBinder: IBinder? = null): Boolean {
        val binder = expectedBinder ?: remote ?: return false
        if (!started || remote !== binder) return false
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        val raw: ArrayList<Bundle>? = try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(type)
            binder.transact(TX_LIST, data, reply, 0)
            reply.readException()
            reply.createTypedArrayList(Bundle.CREATOR)
        } catch (t: Throwable) {
            Log.w(TAG, "LIST($type) failed: ${t.message}")
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
        if (raw == null) return false
        val items = raw.map { parseItem(it, type) }
        synchronized(lock) {
            if (!started || remote !== binder) return false
            _state.update { cur ->
                val nextLists = cur.lists.toMutableMap()
                nextLists[type] = items
                cur.copy(lists = nextLists)
            }
        }
        return true
    }

    private fun callCommand(binder: IBinder, name: String, args: Bundle = Bundle()): Bundle? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(name)
            data.writeBundle(args)
            binder.transact(TX_COMMAND, data, reply, 0)
            reply.readException()
            reply.readBundle(RadioBridgeClient::class.java.classLoader)
        } catch (t: Throwable) {
            Log.w(TAG, "CMD($name) failed: ${t.message}")
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    // ── Tile logos (async with LRU cache) ────────────────────────────────────

    fun cachedTileLogo(item: StationItem): TileArt? {
        val key = tileCacheKey(item)
        return if (key.isEmpty()) null else tileLogoCache.get(key)
    }

    fun loadTileLogo(item: StationItem, onLoaded: (TileArt?) -> Unit) {
        val key = tileCacheKey(item)
        if (key.isEmpty()) return
        tileLogoCache.get(key)?.let { onLoaded(it); return }
        if (BuildConfig.MOCK) return
        val shouldFetch = synchronized(logoWaitersLock) {
            val existing = logoWaiters[key]
            if (existing != null) {
                existing.add(onLoaded)
                false
            } else {
                logoWaiters[key] = mutableListOf(onLoaded)
                true
            }
        }
        if (!shouldFetch) return
        logoScope.launch {
            var art: TileArt? = null
            try {
                val binder = remote
                if (binder != null) {
                    art = callTileLogo(binder, item)
                    if (art != null) tileLogoCache.put(key, art)
                }
            } finally {
                val callbacks = synchronized(logoWaitersLock) { logoWaiters.remove(key) } ?: emptyList()
                if (callbacks.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        for (cb in callbacks) cb(art)
                    }
                }
            }
        }
    }

    private fun tileCacheKey(item: StationItem): String {
        if (item.logoKey.isNotEmpty()) return item.logoKey
        return when (item.band) {
            BAND_DAB -> if (item.sid > 0L) "dab:${item.sid}" else ""
            BAND_FM -> if (!item.otherCity && item.khz > 0) "fm:${item.khz}" else if (item.pi > 0) "pi:${item.pi}" else ""
            else -> ""
        }
    }

    private fun callTileLogo(binder: IBinder, item: StationItem): TileArt? {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeInt(item.band)
            data.writeInt(if (item.otherCity) 0 else item.khz)
            data.writeLong(item.sid)
            data.writeInt(item.pi)
            binder.transact(TX_TILE_LOGO, data, reply, 0)
            reply.readException()
            if (reply.readInt() == 1) {
                val isLogo = reply.readInt() == 1
                val bmp = Bitmap.CREATOR.createFromParcel(reply)
                if (bmp != null) TileArt(bmp, isLogo) else null
            } else null
        } catch (_: RemoteException) {
            null
        } catch (_: Throwable) {
            null
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    // ── Public commands (fire-and-forget on IO, or suspend for RDS) ──────────

    private fun sendCmd(name: String, args: Bundle = Bundle()) {
        if (BuildConfig.MOCK) {
            handleMockCommand(name, args)
            return
        }
        scope.launch {
            val binder = remote ?: return@launch
            callCommand(binder, name, args)
        }
    }

    fun next() = sendCmd("next")
    fun previous() = sendCmd("previous")
    fun play() = sendCmd("play")
    fun pause() = sendCmd("pause")
    fun toggle() = sendCmd("toggle")
    fun seek(forward: Boolean) = sendCmd("seek", Bundle().apply { putBoolean(K_FORWARD, forward) })

    fun tune(band: Int, khz: Int) {
        val type = if (band == BAND_AM) TYPE_AM else TYPE_FM
        sendCmd("tune", Bundle().apply {
            putInt(K_TYPE, type)
            putInt(K_KHZ, khz)
        })
    }

    fun tuneDab(sid: Long, eid: Int, index: Int = 0) {
        sendCmd("tuneDab", Bundle().apply {
            putLong(K_SID, sid)
            putInt(K_EID, eid)
            putInt(K_INDEX, index)
        })
    }

    fun setBand(band: Int) {
        sendCmd("setBand", Bundle().apply { putInt(K_BAND, band) })
        if (!BuildConfig.MOCK) {
            scope.launch { refreshBandLists(band) }
        }
    }

    fun toggleFavorite(band: Int, khz: Int = 0, sid: Long = 0L, eid: Int = 0, favorite: Boolean? = null) {
        sendCmd("toggleFavorite", Bundle().apply {
            putInt(K_BAND, band)
            if (khz > 0) putInt(K_KHZ, khz)
            if (sid > 0L) putLong(K_SID, sid)
            if (eid != 0) putInt(K_EID, eid)
            if (favorite != null) putBoolean(K_FAVORITE, favorite)
        })
    }

    fun setFavOnly(favOnly: Boolean) {
        _state.update { it.copy(favOnly = favOnly) }
        sendCmd("setFavOnly", Bundle().apply { putBoolean(K_FAV_ONLY, favOnly) })
    }

    fun reorderFavorites(band: Int, orderKeys: LongArray) {
        sendCmd("reorderFavorites", Bundle().apply {
            putInt(K_BAND, band)
            putLongArray(K_ORDER_KEYS, orderKeys)
        })
    }

    fun scan(band: Int, stop: Boolean = false) {
        sendCmd("scan", Bundle().apply {
            putInt(K_BAND, band)
            putBoolean(K_STOP, stop)
        })
    }

    fun step(band: Int, forward: Boolean) {
        sendCmd("step", Bundle().apply {
            putInt(K_BAND, band)
            putBoolean(K_FORWARD, forward)
        })
    }

    fun setAmName(khz: Int, name: String) {
        sendCmd("setAmName", Bundle().apply {
            putInt(K_KHZ, khz)
            putString(K_NAME, name)
        })
    }

    fun viewing(active: Boolean) {
        viewingActive = active
        sendCmd("viewing", Bundle().apply { putBoolean(K_ACTIVE, active) })
    }

    suspend fun rdsGet(): Bundle? = withContext(Dispatchers.IO) {
        if (BuildConfig.MOCK) return@withContext Bundle().apply {
            putBoolean(K_OK, true)
            putBoolean("af", mockRds["af"] ?: true)
            putBoolean("ta", mockRds["ta"] ?: false)
            putBoolean("reg", mockRds["reg"] ?: false)
            putBoolean("dabFollow", mockRds["dabFollow"] ?: true)
            putBoolean("dabFallback", mockRds["dabFallback"] ?: true)
            putBoolean("fmLogos", mockRds["fmLogos"] ?: true)
        }
        val binder = remote ?: return@withContext null
        callCommand(binder, "rdsGet")
    }

    suspend fun rdsSet(key: String, value: Boolean): Boolean = withContext(Dispatchers.IO) {
        if (BuildConfig.MOCK) {
            mockRds[key] = value
            return@withContext true
        }
        val binder = remote ?: return@withContext false
        val r = callCommand(binder, "rdsSet", Bundle().apply {
            putString(K_KEY, key)
            putBoolean(K_VALUE, value)
        })
        r?.getBoolean(K_OK, false) == true
    }

    // ── Parsing ──────────────────────────────────────────────────────────────

    private fun parseStation(b: Bundle, prev: RadioUiState): RadioUiState {
        val rawBands = b.getIntArray(K_BANDS)?.toList()?.takeIf { it.isNotEmpty() } ?: prev.bands
        val band = when {
            b.containsKey(K_BAND) -> b.getInt(K_BAND)
            b.containsKey(K_TYPE) -> when (b.getInt(K_TYPE)) {
                TYPE_DAB -> BAND_DAB
                TYPE_AM -> BAND_AM
                TYPE_FM -> BAND_FM
                else -> prev.band
            }
            else -> prev.band
        }
        return prev.copy(
            connected = true,
            type = b.getInt(K_TYPE, prev.type),
            band = band,
            khz = b.getInt(K_KHZ, 0),
            name = b.getString(K_NAME, "") ?: "",
            rt = b.getString(K_RT, "") ?: "",
            playing = b.getInt(K_STATE, STATE_STOPPED) == STATE_PLAYING,
            sid = b.getLong(K_SID, 0L),
            eid = b.getInt(K_EID, 0),
            index = b.getInt(K_INDEX, 0),
            ensemble = b.getString(K_ENSEMBLE, "") ?: "",
            favorite = b.getBoolean(K_FAVORITE, false),
            logoKey = b.getString(K_LOGO_KEY, "") ?: "",
            artIsLogo = b.getBoolean(K_ART_IS_LOGO, true),
            favOnly = if (b.containsKey(K_FAV_ONLY)) b.getBoolean(K_FAV_ONLY) else prev.favOnly,
            scanning = b.getBoolean(K_SCANNING, false),
            signalState = b.getInt(K_SIGNAL_STATE, -1),
            signalBars = if (b.containsKey(K_SIGNAL_BARS)) b.getInt(K_SIGNAL_BARS) else -1,
            bands = rawBands,
            source = b.getBoolean(K_SOURCE, prev.source),
        )
    }

    private fun parseItem(b: Bundle, listType: Int): StationItem {
        val fallbackBand = when (listType) {
            TYPE_DAB, TYPE_DAB_ALL, TYPE_DAB_FAVS -> BAND_DAB
            TYPE_AM, TYPE_AM_ALL, TYPE_AM_FAVS -> BAND_AM
            else -> BAND_FM
        }
        val band = if (b.containsKey(K_BAND)) b.getInt(K_BAND) else fallbackBand
        val type = b.getInt(K_TYPE, when (band) { BAND_DAB -> TYPE_DAB; BAND_AM -> TYPE_AM; else -> TYPE_FM })
        return StationItem(
            type = type,
            band = band,
            khz = b.getInt(K_KHZ, 0),
            name = b.getString(K_NAME, "") ?: "",
            rt = b.getString(K_RT, "") ?: "",
            sid = b.getLong(K_SID, 0L),
            eid = b.getInt(K_EID, 0),
            index = b.getInt(K_INDEX, 0),
            ensemble = b.getString(K_ENSEMBLE, "") ?: "",
            favorite = b.getBoolean(K_FAVORITE, false),
            pi = b.getInt(K_PI, 0),
            logoKey = b.getString(K_LOGO_KEY, "") ?: "",
            orderKey = b.getLong(K_ORDER_KEY, 0L),
            otherCity = b.getBoolean(K_OTHER_CITY, false),
        )
    }

    // ── Mock mode (emulator & Robolectric tests) ─────────────────────────────

    private val mockRds = mutableMapOf(
        "af" to true, "ta" to false, "reg" to false,
        "dabFollow" to true, "dabFallback" to true, "fmLogos" to true,
    )

    private fun initMockState() {
        val dabAll = listOf(
            StationItem(TYPE_DAB, BAND_DAB, 218640, "FRANCE INTER", "Matinale", 0xF201L, 0xF001, 0, "METROPOLITAIN 2", true, orderKey = 0xF201L),
            StationItem(TYPE_DAB, BAND_DAB, 218640, "FIP", "Miles Davis - So What", 0xF204L, 0xF001, 0, "METROPOLITAIN 2", true, orderKey = 0xF204L),
            StationItem(TYPE_DAB, BAND_DAB, 218640, "FRANCEINFO", "Morning news", 0xF206L, 0xF001, 0, "METROPOLITAIN 2", true, orderKey = 0xF206L),
            StationItem(TYPE_DAB, BAND_DAB, 202928, "RTL", "Talk show", 0xF211L, 0xF002, 1, "METROPOLITAIN 1", false, orderKey = 0xF211L),
            StationItem(TYPE_DAB, BAND_DAB, 202928, "EUROPE 1", "Culture show", 0xF213L, 0xF002, 1, "METROPOLITAIN 1", false, orderKey = 0xF213L),
            StationItem(TYPE_DAB, BAND_DAB, 202928, "NOSTALGIE", "Queen - Bohemian Rhapsody", 0xF218L, 0xF002, 1, "METROPOLITAIN 1", true, orderKey = 0xF218L),
        )
        val fmAll = listOf(
            StationItem(TYPE_FM, BAND_FM, 87800, "FRANCE INTER", "", favorite = true, orderKey = 87800L),
            StationItem(TYPE_FM, BAND_FM, 104300, "RTL", "", favorite = true, orderKey = 104300L),
            StationItem(TYPE_FM, BAND_FM, 105500, "FRANCEINFO", "", favorite = false, orderKey = 105500L),
            StationItem(TYPE_FM, BAND_FM, 90400, "NOSTALGIE", "", favorite = false, orderKey = 90400L),
        )
        val amAll = listOf(
            StationItem(TYPE_AM, BAND_AM, 864, "France Bleu", "", favorite = true, orderKey = 864L),
            StationItem(TYPE_AM, BAND_AM, 1206, "", "", favorite = false, orderKey = 1206L),
        )
        _state.value = RadioUiState(
            connected = true,
            type = TYPE_DAB,
            band = BAND_DAB,
            khz = 218640,
            name = "FIP",
            rt = "Miles Davis - So What",
            playing = true,
            sid = 0xF204L,
            eid = 0xF001,
            ensemble = "METROPOLITAIN 2",
            favorite = true,
            artIsLogo = true,
            favOnly = true,
            scanning = false,
            signalState = 1,
            signalBars = 4,
            bands = listOf(BAND_DAB, BAND_FM, BAND_AM),
            source = true,
            lists = mapOf(
                TYPE_DAB_ALL to dabAll,
                TYPE_DAB_FAVS to dabAll.filter { it.favorite },
                TYPE_FM_ALL to fmAll,
                TYPE_FM_FAVS to fmAll.filter { it.favorite },
                TYPE_AM_ALL to amAll,
                TYPE_AM_FAVS to amAll.filter { it.favorite },
            ),
        )
    }

    private fun handleMockCommand(name: String, args: Bundle) {
        val cur = _state.value
        when (name) {
            "toggle" -> _state.value = cur.copy(playing = !cur.playing)
            "play" -> _state.value = cur.copy(playing = true)
            "pause" -> _state.value = cur.copy(playing = false)
            "setBand" -> {
                val b = args.getInt(K_BAND, BAND_FM)
                val first = cur.lists[listTypeFor(b, cur.favOnly)]?.firstOrNull()
                    ?: cur.lists[listTypeFor(b, false)]?.firstOrNull()
                _state.value = cur.copy(
                    band = b,
                    type = when (b) { BAND_DAB -> TYPE_DAB; BAND_AM -> TYPE_AM; else -> TYPE_FM },
                    khz = first?.khz ?: if (b == BAND_AM) 864 else 87800,
                    name = first?.name ?: "",
                    rt = first?.rt ?: "",
                    sid = first?.sid ?: 0L,
                    eid = first?.eid ?: 0,
                    ensemble = first?.ensemble ?: "",
                    favorite = first?.favorite ?: false,
                    signalBars = if (b == BAND_DAB) 4 else -1,
                )
            }
            "tune" -> {
                val t = args.getInt(K_TYPE, TYPE_FM)
                val k = args.getInt(K_KHZ, 0)
                val b = if (t == TYPE_AM) BAND_AM else BAND_FM
                val hit = cur.lists[listTypeFor(b, false)]?.firstOrNull { it.khz == k }
                _state.value = cur.copy(
                    band = b, type = t, khz = k,
                    name = hit?.name ?: "", rt = hit?.rt ?: "",
                    favorite = hit?.favorite ?: false, playing = true,
                    signalBars = -1,
                )
            }
            "tuneDab" -> {
                val sid = args.getLong(K_SID, 0L)
                val hit = cur.lists[TYPE_DAB_ALL]?.firstOrNull { it.sid == sid } ?: return
                _state.value = cur.copy(
                    band = BAND_DAB, type = TYPE_DAB, khz = hit.khz,
                    name = hit.name, rt = hit.rt, sid = hit.sid, eid = hit.eid,
                    ensemble = hit.ensemble, favorite = hit.favorite, playing = true,
                    signalBars = 4,
                )
            }
            "next", "previous" -> {
                val list = cur.currentList().takeIf { it.isNotEmpty() } ?: return
                val idx = list.indexOfFirst { it.matchesCurrent(cur) }
                val step = if (name == "next") 1 else -1
                val target = list[(if (idx < 0) 0 else idx + step).mod(list.size)]
                if (target.band == BAND_DAB) tuneDab(target.sid, target.eid, target.index)
                else tune(target.band, target.khz)
            }
            "toggleFavorite" -> {
                val b = args.getInt(K_BAND, cur.band)
                val allType = listTypeFor(b, false)
                val favType = listTypeFor(b, true)
                val sid = args.getLong(K_SID, cur.sid)
                val khz = args.getInt(K_KHZ, cur.khz)
                val list = cur.lists[allType] ?: return
                val updated = list.map { it ->
                    val hit = if (b == BAND_DAB) it.sid == sid else it.khz == khz
                    if (hit) it.copy(favorite = if (args.containsKey(K_FAVORITE)) args.getBoolean(K_FAVORITE) else !it.favorite)
                    else it
                }
                val nextLists = cur.lists.toMutableMap()
                nextLists[allType] = updated
                nextLists[favType] = updated.filter { it.favorite }
                val curHit = updated.firstOrNull { it.matchesCurrent(cur) }
                _state.value = cur.copy(lists = nextLists, favorite = curHit?.favorite ?: cur.favorite)
            }
            "scan" -> {
                val stop = args.getBoolean(K_STOP, false)
                _state.value = cur.copy(scanning = !stop)
            }
            "setAmName" -> {
                val khz = args.getInt(K_KHZ, 0)
                val newName = args.getString(K_NAME, "") ?: ""
                val updated = (cur.lists[TYPE_AM_ALL] ?: return).map {
                    if (it.khz == khz) it.copy(name = newName) else it
                }
                val nextLists = cur.lists.toMutableMap()
                nextLists[TYPE_AM_ALL] = updated
                nextLists[TYPE_AM_FAVS] = updated.filter { it.favorite }
                _state.value = cur.copy(lists = nextLists, name = if (cur.band == BAND_AM && cur.khz == khz) newName else cur.name)
            }
            "reorderFavorites" -> {
                val b = args.getInt(K_BAND, cur.band)
                val keys = args.getLongArray(K_ORDER_KEYS) ?: return
                val favType = listTypeFor(b, true)
                val favs = cur.lists[favType] ?: return
                val byKey = favs.associateBy { it.orderKey }
                val keySet = keys.toHashSet()
                val reordered = keys.toList().mapNotNull { byKey[it] } + favs.filter { it.orderKey !in keySet }
                val nextLists = cur.lists.toMutableMap()
                nextLists[favType] = reordered
                _state.value = cur.copy(lists = nextLists)
            }
        }
    }
}
