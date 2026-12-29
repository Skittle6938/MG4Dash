package app.mg4dash.radio.bridge

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import app.mg4dash.radio.RadioEngine
import app.mg4dash.radio.RadioSnapshot
import app.mg4dash.radio.model.DabStation
import app.mg4dash.radio.model.RadioBands
import app.mg4dash.radio.model.RadioStation
import app.mg4dash.system.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Bound service inside MG4Dash serving both the A9 bridge (`com.saicmotor.radio`)
 * and the _P legacy bridges (`com.saicmotor.service.radio`).
 * Refuses callers not signed with MG4Dash's platform key.
 */
class RadioBridgeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())
    private val events = CopyOnWriteArrayList<IBinder>()
    private var lastStationSig = ""
    private var lastListSig = ""
    private var lastLogoRef: Bitmap? = null

    override fun onCreate() {
        super.onCreate()
        if (app.mg4dash.system.Maintenance.on(this)) return
        RadioEngine.start(this)
        scope.launch {
            RadioEngine.state.collect { snap -> pushUpdates(snap) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? =
        if (app.mg4dash.system.Maintenance.on(this)) null else server

    override fun onDestroy() {
        scope.cancel()
        events.clear()
        super.onDestroy()
    }

    private val server = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(BridgeProtocol.DESCRIPTOR)
                return true
            }
            if (code < BridgeProtocol.HELLO || code > BridgeProtocol.TILE_LOGO) {
                return super.onTransact(code, data, reply, flags)
            }
            if (reply == null) return false
            data.enforceInterface(BridgeProtocol.DESCRIPTOR)
            if (!trusted(Binder.getCallingUid())) {
                throw SecurityException("caller signature mismatch")
            }
            try {
                when (code) {
                    BridgeProtocol.HELLO -> {
                        val ver = data.readInt()
                        val cb = data.readStrongBinder()
                        registerClient(cb, ver)
                        reply.writeNoException()
                        reply.writeInt(BridgeProtocol.VERSION)
                        return true
                    }
                    BridgeProtocol.STATE -> {
                        reply.writeNoException()
                        reply.writeBundle(stationBundle(RadioEngine.state.value))
                        return true
                    }
                    BridgeProtocol.LAST -> {
                        val s = RadioEngine.state.value
                        val b = stationBundle(s)
                        if (b.getInt(BridgeProtocol.TYPE) == 0) {
                            b.putInt(BridgeProtocol.TYPE, BridgeProtocol.TYPE_FM)
                            b.putInt(BridgeProtocol.KHZ, RadioBands.FM_MIN_KHZ)
                            b.putInt(BridgeProtocol.STATE_KEY, BridgeProtocol.STATE_STOPPED)
                        }
                        reply.writeNoException()
                        reply.writeBundle(b)
                        return true
                    }
                    BridgeProtocol.LIST -> {
                        val type = data.readInt()
                        val list = stationList(RadioEngine.state.value, type)
                        reply.writeNoException()
                        reply.writeTypedList(list)
                        return true
                    }
                    BridgeProtocol.LOGO -> {
                        val bmp = scaleLogo(RadioEngine.state.value.art)
                        reply.writeNoException()
                        if (bmp == null) {
                            reply.writeInt(0)
                        } else {
                            reply.writeInt(1)
                            bmp.writeToParcel(reply, 0)
                        }
                        return true
                    }
                    BridgeProtocol.TILE_LOGO -> {
                        val band = data.readInt()
                        val khz = data.readInt()
                        val sid = data.readLong()
                        @Suppress("UNUSED_VARIABLE") val pi = data.readInt()
                        val pair = RadioEngine.tileLogo(band, khz, sid, "")
                        val bmp = scaleLogo(pair?.first)
                        reply.writeNoException()
                        if (bmp == null) {
                            reply.writeInt(0)
                        } else {
                            reply.writeInt(1)
                            reply.writeInt(if (pair?.second == true) 1 else 0)
                            bmp.writeToParcel(reply, 0)
                        }
                        return true
                    }
                    BridgeProtocol.COMMAND -> {
                        val cmd = data.readString().orEmpty()
                        val args = data.readBundle(RadioBridgeService::class.java.classLoader) ?: Bundle()
                        main.post { handleCommand(cmd, args) }
                        reply.writeNoException()
                        reply.writeBundle(Bundle().apply { putBoolean(BridgeProtocol.OK, true) })
                        return true
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "call $code failed: ${e.message}")
                reply.setDataPosition(0)
                reply.setDataSize(0)
                reply.writeException(IllegalStateException("RadioBridge: ${e.message}"))
                return true
            }
            return false
        }
    }

    private fun trusted(uid: Int): Boolean {
        if (uid == Process.myUid()) return true
        return packageManager.checkSignatures(uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH
    }

    private fun registerClient(cb: IBinder?, version: Int) {
        Log.i(TAG, "bridge connected (version=$version)")
        if (cb == null) return
        events.addIfAbsent(cb)
        try {
            cb.linkToDeath({ events.remove(cb) }, 0)
        } catch (_: RemoteException) {
            events.remove(cb)
            return
        }
        sendOne(cb, BridgeProtocol.EV_STATION, stationBundle(RadioEngine.state.value))
        sendOne(cb, BridgeProtocol.EV_LOGO, Bundle())
    }

    private fun pushUpdates(s: RadioSnapshot) {
        if (events.isEmpty()) return
        val b = stationBundle(s)
        val sig = "${b.getInt(BridgeProtocol.TYPE)}|${b.getInt(BridgeProtocol.KHZ)}|${b.getLong(BridgeProtocol.SID)}|" +
            "${b.getString(BridgeProtocol.NAME)}|${b.getString(BridgeProtocol.RT)}|${b.getInt(BridgeProtocol.STATE_KEY)}|" +
            "${b.getBoolean(BridgeProtocol.SOURCE)}|${b.getBoolean(BridgeProtocol.FAVORITE)}"
        if (sig != lastStationSig) {
            lastStationSig = sig
            sendAll(BridgeProtocol.EV_STATION, b)
        }
        val listSig = "${s.favOnly}|${s.fmStations.size}:${s.fmFavorites.size}|" +
            "${s.amStations.size}:${s.amFavorites.size}|${s.dabStations.size}:${s.dabFavorites.size}|" +
            s.fmFavorites.joinToString(",") { "${it.channelNumber}:${it.programService}" } + "|" +
            s.dabFavorites.joinToString(",") { "${it.serviceId}" } + "|" +
            s.amFavorites.joinToString(",") { "${it.channelNumber}:${it.programService}" }
        if (listSig != lastListSig) {
            lastListSig = listSig
            for (t in intArrayOf(BridgeProtocol.TYPE_FM, BridgeProtocol.TYPE_AM, BridgeProtocol.TYPE_DAB, BridgeProtocol.TYPE_COLLECTION)) {
                sendAll(BridgeProtocol.EV_LIST, Bundle().apply { putInt(BridgeProtocol.TYPE, t) })
            }
        }
        if (s.art !== lastLogoRef) {
            lastLogoRef = s.art
            sendAll(BridgeProtocol.EV_LOGO, Bundle())
        }
    }

    private fun sendAll(name: String, args: Bundle) {
        for (cb in events) sendOne(cb, name, args)
    }

    private fun sendOne(cb: IBinder, name: String, args: Bundle) {
        val d = Parcel.obtain()
        try {
            d.writeInterfaceToken(BridgeProtocol.EVENTS_DESCRIPTOR)
            d.writeString(name)
            d.writeBundle(args)
            cb.transact(BridgeProtocol.EVENT, d, null, IBinder.FLAG_ONEWAY)
        } catch (_: Throwable) {
            events.remove(cb)
        } finally {
            d.recycle()
        }
    }

    private fun handleCommand(cmd: String, args: Bundle): Boolean = when (cmd) {
        BridgeProtocol.CMD_PLAY -> { RadioEngine.play(); true }
        BridgeProtocol.CMD_PAUSE -> { RadioEngine.pause(); true }
        BridgeProtocol.CMD_TOGGLE -> { RadioEngine.togglePlayPause(); true }
        BridgeProtocol.CMD_NEXT -> { RadioEngine.nextStation(); true }
        BridgeProtocol.CMD_PREVIOUS -> { RadioEngine.previousStation(); true }
        BridgeProtocol.CMD_SEEK -> { RadioEngine.seek(args.getBoolean(BridgeProtocol.FORWARD, true)); true }
        BridgeProtocol.CMD_TUNE -> {
            val type = args.getInt(BridgeProtocol.TYPE, BridgeProtocol.TYPE_FM)
            val khz = args.getInt(BridgeProtocol.KHZ, 0)
            val band = if (type == BridgeProtocol.TYPE_AM) RadioBands.AM else RadioBands.FM
            RadioEngine.tuneAnalog(band, khz)
            true
        }
        BridgeProtocol.CMD_TUNE_DAB -> {
            val sid = args.getLong(BridgeProtocol.SID, 0L)
            val eid = args.getInt(BridgeProtocol.EID, 0)
            val idx = args.getInt(BridgeProtocol.INDEX, 0)
            val match = RadioEngine.state.value.dabStations.firstOrNull { it.serviceId == sid && (eid == 0 || it.ensembleId == eid) }
                ?: DabStation(serviceId = sid, ensembleId = eid, frequencyIndex = idx)
            RadioEngine.tuneDab(match)
            true
        }
        BridgeProtocol.CMD_SET_BAND -> {
            RadioEngine.setBand(args.getInt(BridgeProtocol.BAND, RadioBands.FM))
            true
        }
        BridgeProtocol.CMD_STOP_ANNOUNCEMENT -> { RadioEngine.stopDabAnnouncement(); true }
        BridgeProtocol.CMD_NEUTRAL -> {
            val reason = args.getString(BridgeProtocol.TEXT).orEmpty()
            Log.w(TAG, "bridge entered neutral mode: $reason")
            BridgeInstall.onBridgeNeutral(this, reason)
            true
        }
        else -> false
    }

    private fun stationBundle(s: RadioSnapshot): Bundle = Bundle().apply {
        val noDabStation = s.band == RadioBands.DAB && s.dabServiceId <= 0L
        val type = when {
            noDabStation -> 0
            s.band == RadioBands.DAB -> BridgeProtocol.TYPE_DAB
            s.band == RadioBands.AM -> BridgeProtocol.TYPE_AM
            else -> BridgeProtocol.TYPE_FM
        }
        putInt(BridgeProtocol.TYPE, type)
        putInt(BridgeProtocol.BAND, s.band)
        putInt(BridgeProtocol.KHZ, if (s.frequencyKhz > 0) s.frequencyKhz else 174928)
        putString(BridgeProtocol.NAME, if (s.stationName.isNotBlank()) s.displayName else "")
        putString(BridgeProtocol.RT, s.radioText)
        val isDab = s.band == RadioBands.DAB
        putString(BridgeProtocol.ENSEMBLE, if (isDab) s.ensembleName else "")
        putLong(BridgeProtocol.SID, if (isDab) s.dabServiceId else 0L)
        putInt(BridgeProtocol.EID, if (isDab) s.dabEnsembleId else 0)
        putInt(BridgeProtocol.INDEX, if (isDab) s.dabFrequencyIndex else 0)
        putBoolean(BridgeProtocol.FAVORITE, s.favorite)
        putBoolean(BridgeProtocol.FAV_ONLY, s.favOnly)
        putBoolean(BridgeProtocol.SOURCE, s.hasFocus)
        putBoolean(BridgeProtocol.ANNOUNCEMENT, s.announcementActive)
        putBoolean(BridgeProtocol.DAB_MODULE, RadioEngine.hasDabModule())
        putBoolean(BridgeProtocol.ART_IS_LOGO, s.artIsLogo)
        putInt(BridgeProtocol.STATE_KEY, if (s.playing) BridgeProtocol.STATE_PLAYING else BridgeProtocol.STATE_STOPPED)
        putInt(BridgeProtocol.SIGNAL_STATE, s.signalState)
        putInt(BridgeProtocol.SIGNAL_BARS, s.signalBars)
        putIntArray(BridgeProtocol.BANDS, s.availableBands.toIntArray())
    }

    private fun stationList(s: RadioSnapshot, type: Int): ArrayList<Bundle> {
        val out = ArrayList<Bundle>()
        val store = runCatching { app.mg4dash.radio.store.RadioStore.get(this) }.getOrNull()
        fun addAnalog(list: List<RadioStation>, t: Int, fav: Boolean) {
            for (st in list) {
                val resolvedName = if (t == BridgeProtocol.TYPE_AM) {
                    store?.amName(st.channelNumber)?.ifBlank { st.programService } ?: st.programService
                } else {
                    store?.fmName(st.channelNumber)?.ifBlank { st.programService } ?: st.programService
                }
                out.add(Bundle().apply {
                    putInt(BridgeProtocol.TYPE, t)
                    putInt(BridgeProtocol.KHZ, st.channelNumber)
                    putString(BridgeProtocol.NAME, resolvedName)
                    putBoolean(BridgeProtocol.FAVORITE, fav)
                })
            }
        }
        fun addDab(list: List<DabStation>, fav: Boolean) {
            for (st in list) {
                out.add(Bundle().apply {
                    putInt(BridgeProtocol.TYPE, BridgeProtocol.TYPE_DAB)
                    putLong(BridgeProtocol.SID, st.serviceId)
                    putInt(BridgeProtocol.EID, st.ensembleId)
                    putInt(BridgeProtocol.INDEX, st.frequencyIndex)
                    putInt(BridgeProtocol.KHZ, if (st.frequencyKhz > 0) st.frequencyKhz else 174928)
                    putString(BridgeProtocol.ENSEMBLE, st.ensembleName)
                    putString(BridgeProtocol.NAME, st.serviceName)
                    putBoolean(BridgeProtocol.FAVORITE, fav)
                })
            }
        }
        when (type) {
            BridgeProtocol.TYPE_COLLECTION -> {
                addAnalog(s.fmFavorites, BridgeProtocol.TYPE_FM, true)
                addDab(s.dabFavorites, true)
                addAnalog(s.amFavorites, BridgeProtocol.TYPE_AM, true)
            }
            BridgeProtocol.TYPE_FM -> if (s.favOnly) addAnalog(s.fmFavorites, BridgeProtocol.TYPE_FM, true) else addAnalog(s.fmStations, BridgeProtocol.TYPE_FM, false)
            BridgeProtocol.TYPE_AM -> if (s.favOnly) addAnalog(s.amFavorites, BridgeProtocol.TYPE_AM, true) else addAnalog(s.amStations, BridgeProtocol.TYPE_AM, false)
            BridgeProtocol.TYPE_DAB -> if (s.favOnly) addDab(s.dabFavorites, true) else addDab(s.dabStations, false)
        }
        return out
    }

    private fun scaleLogo(b: Bitmap?): Bitmap? {
        if (b == null || b.isRecycled) return null
        val w = b.width
        val h = b.height
        if (w <= LOGO_MAX && h <= LOGO_MAX) return b
        val k = LOGO_MAX.toFloat() / maxOf(w, h)
        return Bitmap.createScaledBitmap(b, maxOf(1, Math.round(w * k)), maxOf(1, Math.round(h * k)), true)
    }

    companion object {
        private const val TAG = "RadioBridgeSvc"
        private const val LOGO_MAX = 256
    }
}
