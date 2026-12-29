package app.mg4dash.ui

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothProfile
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.system.Apps
import app.mg4dash.system.Log

/**
 * The call's banner on the firmwares whose phone is com.saicmotor.hmi.btcall (SWI68, SWI133, SWI165, #213). There, the
 * car's call screen is a plain full-screen activity (BtCallActivity), not the A9 phone's floating window, and it never
 * opens by itself (21/12, [app.mg4dash.system.CallScreenGuard]): while a call lasts this red banner shows it on
 * MG4Dash's screens, with its hang-up button; a tap opens MG4Dash's Phone page. Nothing on the A9 phone's firmwares
 * (com.saicmotor.btphone present): its own small card does that.
 */
object CallBanner {
    private const val TAG = "CallBanner"
    const val PKG = "com.saicmotor.hmi.btcall"
    private const val POLL_MS = 1_500L
    private const val BANNER_TAG = "call_banner"
    private val hfp = HfpCalls()

    /**
     * A real call: the hands-free profile's calls when it answers (an assistant or an app's ring also put the audio
     * in call mode), the audio mode only while that profile is not reachable yet. Ringing-only calls (INCOMING/WAITING,
     * and MODE_RINGTONE fallback) are excluded because SystemUI shows its own popup. Tests replace it.
     */
    internal var calling: (Context) -> Boolean = { c ->
        realCall(hfp.bannerCount(c)) {
            Fullscreen.inCall(c) && (c.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager)?.mode != android.media.AudioManager.MODE_RINGTONE
        }
    }

    /** [hfpCalls] when the profile answered (null: not reachable), else the audio mode. */
    internal fun realCall(hfpCalls: Int?, audioInCall: () -> Boolean): Boolean = hfpCalls?.let { it > 0 } ?: audioInCall()

    /** Whether a component is installed (tests replace it). */
    internal var present: (Context, ComponentName) -> Boolean = { c, n -> Apps.available(c, n) }
    private var appliesCache: Boolean? = null

    /** This car's phone is hmi.btcall, without the A9 phone. */
    fun applies(c: Context): Boolean = appliesCache ?: (present(c, Apps.BT_CALL) && !present(c, Apps.BT_PHONE)).also { appliesCache = it }

    /** Tests: the packages read again. */
    internal fun reset() { appliesCache = null }

    /** MG4Dash's Phone page, from the banner (tests replace it). */
    internal var phonePage: (Activity) -> Unit = { a ->
        if (a !is app.mg4dash.pages.PhoneActivity) a.startActivity(Intent(a, app.mg4dash.pages.PhoneActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    /**
     * Ends the call through Telecom (API 28, MODIFY_PHONE_STATE held by the platform-signed app, as the stock call
     * service ends its own): the HFP connection hangs up on the phone. Refused or failed: the hands-free profile itself
     * (the car's call screen would go through Telecom too), then a word to the driver.
     */
    @android.annotation.SuppressLint("MissingPermission")
    internal var endCall: (Context) -> Boolean = { c ->
        try { (c.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager).endCall() }
        catch (e: Exception) { Log.w(TAG, "end call: ${e.message}"); false }
    }

    fun hangUp(c: Context) {
        when {
            endCall(c) -> Log.i(TAG, "call ended from the banner")
            hfpEnd(c) -> Log.i(TAG, "end call refused by Telecom: ended through the hands-free profile")
            else -> { Log.w(TAG, "call could not be ended"); tell(c, R.string.call_end_failed) }
        }
    }

    /** The hands-free profile's own commands (tests replace them): a ringing call rejected, else the call ended. */
    internal var hfpEnd: (Context) -> Boolean = { c -> hfp.end(c) }
    internal var hfpAccept: (Context) -> Boolean = { c -> hfp.accept(c) }
    internal var hfpReject: (Context) -> Boolean = { c -> hfp.reject(c) }
    internal var hfpAcceptHold: (Context) -> Boolean = { c -> hfp.accept(c, 1) }
    internal var hfpAcceptTerminate: (Context) -> Boolean = { c -> hfp.accept(c, 2) }
    internal var hfpHold: (Context) -> Boolean = { c -> hfp.hold(c) }
    internal var hfpTerminateActive: (Context) -> Boolean = { c -> hfp.terminateActive(c) }
    /** A word to the driver (tests replace it). */
    internal var tell: (Context, Int) -> Unit = { c, res -> Toasts.show(c, res, long = true) }

    internal fun hfpConnect(c: Context) = hfp.connect(c)
    internal fun hfpSnapshot(c: Context): HfpCalls.Snapshot? = hfp.snapshot(c)

    /** Single incoming call: reject via HFP first, else Telecom endCall. */
    fun decline(c: Context) {
        when {
            hfpReject(c) -> Log.i(TAG, "incoming call declined through HFP")
            endCall(c) -> Log.i(TAG, "incoming call declined through Telecom")
            else -> { Log.w(TAG, "incoming call could not be declined"); tell(c, R.string.call_end_failed) }
        }
    }

    /** Second waiting call: ONLY reject via HFP (Telecom endCall could drop the active call). */
    fun declineWaiting(c: Context) {
        if (hfpReject(c)) Log.i(TAG, "waiting call declined through HFP")
        else { Log.w(TAG, "waiting call could not be declined"); tell(c, R.string.call_end_failed) }
    }

    /** Hold the active call and answer the waiting call (CALL_ACCEPT_HOLD = 1). */
    fun answerHold(c: Context) {
        if (hfpAcceptHold(c)) Log.i(TAG, "waiting call answered (active held)")
        else { Log.w(TAG, "could not hold and answer"); tell(c, R.string.call_answer_failed) }
    }

    /** End the active call and answer the waiting call (CALL_ACCEPT_TERMINATE = 2). */
    fun answerEnd(c: Context) {
        if (hfpAcceptTerminate(c)) Log.i(TAG, "waiting call answered (active ended)")
        else { Log.w(TAG, "could not end and answer"); tell(c, R.string.call_answer_failed) }
    }

    /** Swap active and held calls (AT+CHLD=2 via holdCall). */
    fun swap(c: Context) {
        if (hfpHold(c)) Log.i(TAG, "calls swapped")
        else Log.w(TAG, "could not swap calls")
    }

    /** Hang up the active call; when multiple calls exist, only terminate active via HFP so the held call stays. */
    fun hangUpActive(c: Context) {
        val snap = hfpSnapshot(c)
        if (snap != null && snap.calls.size > 1) {
            if (hfpTerminateActive(c)) Log.i(TAG, "active call ended through HFP (other kept)")
            else { Log.w(TAG, "active call could not be ended"); tell(c, R.string.call_end_failed) }
        } else {
            hangUp(c)
        }
    }

    /** Answers the ringing call through Telecom (API 26, the same permission); refused: the hands-free profile's own. */
    @android.annotation.SuppressLint("MissingPermission")
    internal var acceptCall: (Context) -> Boolean = { c ->
        try { (c.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager).acceptRingingCall(); true }
        catch (e: Exception) { Log.w(TAG, "answer call: ${e.message}"); false }
    }

    fun answer(c: Context): Boolean {
        // Telecom does not tell whether it answered: the page looks again a moment later ([answerAgain])
        return if (acceptCall(c)) {
            Log.i(TAG, "answer asked from the phone page")
            true
        } else {
            answerAgain(c)
            false
        }
    }

    /** Still ringing after Telecom's answer: the hands-free profile's own, else a word to the driver. */
    fun answerAgain(c: Context) {
        if (hfpAccept(c)) Log.i(TAG, "answered through the hands-free profile")
        else { Log.w(TAG, "call could not be answered"); tell(c, R.string.call_answer_failed) }
    }

    /** Whether the banner shows: such a phone, and a call in progress (MG4Dash's screen is the one in front). */
    fun shown(c: Context): Boolean = !GlobalCallBanner.isTakingOver() && applies(c) && calling(c)

    /** One background worker for the readings (calls, caller), never a thread per tick. */
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "CallBanner").apply { isDaemon = true } }

    /** The banners on screen: a call's event reads them at once, not at their next tick. */
    private val shownOn = java.util.Collections.newSetFromMap(java.util.WeakHashMap<View, Boolean>())

    /** A call changed (hands-free profile's event): each banner on screen reads the call now. */
    fun poke() {
        val views = synchronized(shownOn) { shownOn.toList() }
        for (v in views) (v.getTag(R.id.call_banner_tick) as? Runnable)?.let { t -> v.post { v.removeCallbacks(t); v.post(t) } }
    }

    /** Puts the banner on [activity]'s window (once) and polls while the activity is resumed ([pause] stops it). */
    fun attach(activity: Activity) {
        if (!applies(activity)) return
        val decor = activity.window.decorView as? FrameLayout ?: return
        val v = decor.findViewWithTag<View>(BANNER_TAG) ?: build(activity).apply { tag = BANNER_TAG; setTag(R.id.home_panel, true); visibility = View.GONE }.also {
            decor.addView(it, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(activity, 12f) })
        }
        val tick = (v.getTag(R.id.call_banner_tick) as? Runnable) ?: object : Runnable {
            override fun run() {
                if (!v.isAttachedToWindow || v.getTag(R.id.call_banner_tick) == null) return
                worker.execute {
                    val want = shown(activity)
                    val st = hfp.lastStates
                    val who = if (want) peer(activity) else null
                    v.post {
                        if ((v.visibility == View.VISIBLE) != want) {
                            // A new call: the last caller's name never shown before this one's is read
                            if (want) showPeer(v, null)
                            v.visibility = if (want) View.VISIBLE else View.GONE
                            Log.i(TAG, if (want) "call in progress: banner shown (hfp=$st)" else "call over: banner hidden (hfp=$st)")
                        }
                        if (want) showPeer(v, who)
                        if (v.getTag(R.id.call_banner_tick) === this) v.postDelayed(this, POLL_MS)
                    }
                }
            }
        }
        v.removeCallbacks(tick)
        v.setTag(R.id.call_banner_tick, tick)
        synchronized(shownOn) { shownOn.add(v) }
        v.post(tick)
    }

    /** The activity left the screen: no more polling until [attach] again. */
    fun pause(activity: Activity) {
        val v = (activity.window.decorView as? FrameLayout)?.findViewWithTag<View>(BANNER_TAG) ?: return
        (v.getTag(R.id.call_banner_tick) as? Runnable)?.let { v.removeCallbacks(it) }
        v.setTag(R.id.call_banner_tick, null)
        synchronized(shownOn) { shownOn.remove(v) }
    }

    private fun dp(c: Context, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.resources.displayMetrics).toInt()

    /**
     * The number of the call in progress (the active one when two are), from the hands-free profile
     * (BluetoothHeadsetClient.getCurrentCalls, hidden API on P, read by reflection); null if not readable.
     */
    internal var number: (Context) -> String? = { c -> hfp.number(c) }

    /** The phone book's name for [n] (contacts synced from the phone, as the Phone page), or null. */
    internal var nameOf: (Context, String) -> String? = { c, n ->
        try {
            c.contentResolver.query(
                android.net.Uri.withAppendedPath(android.provider.ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(n)),
                arrayOf(android.provider.ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
            )?.use { if (it.moveToFirst()) it.getString(0)?.takeIf { s -> s.isNotBlank() } else null }
        } catch (_: Exception) { null }
    }

    /** Who the call is with: the contact's name, else the number, else null ("Call in progress" alone). */
    fun peer(c: Context): String? {
        val n = number(c)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return nameOf(c, n) ?: app.mg4dash.system.PhoneNumbers.show(c, n)
    }

    /**
     * Read once per tick for the Simple phone card. A media audio mode alone is not a call.
     * [since]: when an active call began (elapsedRealtime), null while it rings or is being dialled.
     */
    internal data class LiveCall(val who: String?, val active: Boolean, val ringing: Boolean = false, val since: Long? = null)
    internal fun live(c: Context): LiveCall? {
        val call = hfp.current(c) ?: return if (shown(c)) LiveCall(peer(c), false) else null
        val number = call.number?.trim()?.takeIf { it.isNotEmpty() }
        return LiveCall(number?.let { nameOf(c, it) ?: app.mg4dash.system.PhoneNumbers.show(c, it) }, call.active, call.ringing, call.since)
    }

    /** Red pill (both themes), twice the first size: phone icon, the caller over "Call in progress", a hang-up button. */
    internal fun build(a: Activity): View {
        val red = Themes.color(a, R.color.accent_danger)
        val pill = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(a, 36f), dp(a, 12f), dp(a, 12f), dp(a, 12f))
            background = GradientDrawable().apply { cornerRadius = dp(a, 56f).toFloat(); setColor(red) }
            elevation = dp(a, 10f).toFloat()
            contentDescription = a.getString(R.string.call_banner)
            isClickable = true
            // MG4Dash's Phone page, never the car's call screen (21/12)
            setOnClickListener { phonePage(a) }
        }
        pill.addView(ImageView(a).apply { setImageResource(R.drawable.ic_phone); setColorFilter(0xFFFFFFFF.toInt()) }, LinearLayout.LayoutParams(dp(a, 52f), dp(a, 52f)))
        val texts = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(a).apply {
            tag = PEER_TAG
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; maxWidth = dp(a, 620f)
            visibility = View.GONE
        })
        texts.addView(TextView(a).apply {
            tag = STATE_TAG
            text = a.getString(R.string.call_banner)
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        pill.addView(texts, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(a, 24f); rightMargin = dp(a, 36f) })
        pill.addView(ImageView(a).apply {
            tag = HANG_UP_TAG
            setImageResource(R.drawable.ic_call_end)
            setColorFilter(red)
            val pad = dp(a, 18f); setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()) }
            contentDescription = a.getString(R.string.call_hang_up)
            isClickable = true
            setOnClickListener { hangUp(a) }
        }, LinearLayout.LayoutParams(dp(a, 88f), dp(a, 88f)))
        return pill
    }

    /** The caller over a smaller "Call in progress"; "Call in progress" alone, full size, when nobody is known. */
    internal fun showPeer(v: View, who: String?) {
        val peer = v.findViewWithTag<TextView>(PEER_TAG) ?: return
        val state = v.findViewWithTag<TextView>(STATE_TAG) ?: return
        peer.text = who ?: ""
        peer.visibility = if (who == null) View.GONE else View.VISIBLE
        state.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (who == null) 40f else 24f)
        state.typeface = if (who == null) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
    }

    internal const val HANG_UP_TAG = "call_hang_up"
    private const val PEER_TAG = "call_peer"
    private const val STATE_TAG = "call_state"
}

/** The hands-free calls (BluetoothHeadsetClient, profile 16, hidden on P): its proxy kept once connected. */
@android.annotation.SuppressLint("MissingPermission")
internal class HfpCalls(
    private val requestProxy: (Context, BluetoothProfile.ServiceListener) -> Boolean? = { c, listener ->
        BluetoothAdapter.getDefaultAdapter()?.getProfileProxy(c.applicationContext, listener, 16)
    }
) : BluetoothProfile.ServiceListener {
    @Volatile private var proxy: BluetoothProfile? = null
    @Volatile private var asked = false
    @Volatile private var askedAt = Long.MIN_VALUE
    @Volatile var lastStates: List<Int>? = null
        private set

    override fun onServiceConnected(profile: Int, p: BluetoothProfile) { proxy = p; askedAt = Long.MIN_VALUE }
    override fun onServiceDisconnected(profile: Int) { proxy = null; asked = false; askedAt = Long.MIN_VALUE; lastStates = null }

    private fun state(call: Any) = try { call.javaClass.getMethod("getState").invoke(call) as Int } catch (_: Exception) { -1 }

    /** The calls of the connected phones, or null while the profile is not reachable. */
    private fun calls(c: Context): List<Any>? {
        val p = proxy ?: run { ask(c); lastStates = null; return null }
        return try {
            val devices = p.javaClass.getMethod("getConnectedDevices").invoke(p) as? List<*> ?: run { lastStates = null; return null }
            val list = devices.flatMap { d -> (p.javaClass.getMethod("getCurrentCalls", android.bluetooth.BluetoothDevice::class.java).invoke(p, d) as? List<*>).orEmpty() }
                .filterNotNull().filterNot { state(it) == 7 } // CALL_STATE_TERMINATED can linger after hang-up.
            lastStates = list.map(::state)
            list
        } catch (_: Throwable) { lastStates = null; null }
    }

    fun count(c: Context): Int? = calls(c)?.size

    /** Calls for the floating banner: excludes ringing-only calls (INCOMING=4, WAITING=5) where SystemUI shows its own popup. */
    fun bannerCount(c: Context): Int? = calls(c)?.count { state(it) != 4 && state(it) != 5 }

    /** States of current HFP calls, for diagnostics. */
    fun states(c: Context): List<Int>? = calls(c)?.map { state(it) }

    /** The first connected phone, and the proxy. */
    private fun device(c: Context): Pair<BluetoothProfile, android.bluetooth.BluetoothDevice>? {
        val p = proxy ?: run { ask(c); return null }
        return try {
            val d = (p.javaClass.getMethod("getConnectedDevices").invoke(p) as? List<*>)?.firstOrNull() as? android.bluetooth.BluetoothDevice ?: return null
            p to d
        } catch (_: Throwable) { null }
    }

    /** Eagerly requests the HFP profile proxy. */
    fun connect(c: Context) { if (proxy == null) ask(c) }

    /** A single non-terminated HFP call entry. */
    internal data class CallEntry(val state: Int, val number: String?, val uuid: Any?, val raw: Any)

    /** A coherent view of the connected phone's current calls. */
    internal data class Snapshot(
        val calls: List<CallEntry>,
        val primary: CallEntry?,
        val held: CallEntry?,
        val incoming: CallEntry?,
        val waiting: CallEntry?,
        val since: Long?,
    )

    @Synchronized fun snapshot(c: Context): Snapshot? {
        val rawCalls = calls(c) ?: return null
        val entries = rawCalls.map {
            CallEntry(
                state = state(it),
                number = try { it.javaClass.getMethod("getNumber").invoke(it) as? String } catch (_: Exception) { null },
                uuid = uuid(it),
                raw = it,
            )
        }
        val incoming = entries.firstOrNull { it.state == 4 }
        val waiting = entries.firstOrNull { it.state == 5 }
        val primary = entries.firstOrNull { it.state == 0 }
            ?: entries.firstOrNull { it.state == 2 }
            ?: entries.firstOrNull { it.state == 3 }
            ?: entries.firstOrNull { it.state == 1 }
        val held = entries.firstOrNull { it.state == 1 && it !== primary }
        if (entries.isEmpty()) {
            seen = null; since = null
        } else if (primary != null) {
            val key = primary.uuid ?: primary.number
            if (seen != key) { seen = key; since = null }
            if (primary.state == 0 && since == null) since = now()
        }
        val activeSince = since.takeIf { primary?.state == 0 }
        return Snapshot(entries, primary, held, incoming, waiting, activeSince)
    }

    /** acceptCall(device, flag), hidden on P: 0=NONE, 1=HOLD, 2=TERMINATE. */
    fun accept(c: Context, flag: Int = 0): Boolean {
        val (p, d) = device(c) ?: return false
        return try { p.javaClass.getMethod("acceptCall", android.bluetooth.BluetoothDevice::class.java, Int::class.javaPrimitiveType).invoke(p, d, flag) as? Boolean == true }
        catch (_: Throwable) { false }
    }

    /** rejectCall(device), hidden on P: rejects an incoming or waiting call. */
    fun reject(c: Context): Boolean {
        val (p, d) = device(c) ?: return false
        return try { p.javaClass.getMethod("rejectCall", android.bluetooth.BluetoothDevice::class.java).invoke(p, d) as? Boolean == true }
        catch (_: Throwable) { false }
    }

    /** holdCall(device), hidden on P: puts active call on hold / swaps active and held (AT+CHLD=2). */
    fun hold(c: Context): Boolean {
        val (p, d) = device(c) ?: return false
        return try { p.javaClass.getMethod("holdCall", android.bluetooth.BluetoothDevice::class.java).invoke(p, d) as? Boolean == true }
        catch (_: Throwable) { false }
    }

    /** terminateCall(device, call) for the active call (else first non-terminated call). */
    fun terminateActive(c: Context): Boolean {
        val (p, d) = device(c) ?: return false
        val all = calls(c).orEmpty()
        val call = all.firstOrNull { state(it) == 0 } ?: all.firstOrNull { state(it) != 4 && state(it) != 5 } ?: all.firstOrNull() ?: return false
        return try {
            val m = p.javaClass.methods.first { it.name == "terminateCall" && it.parameterTypes.size == 2 }
            m.invoke(p, d, call) as? Boolean == true
        } catch (_: Throwable) { false }
    }

    /** A ringing call rejected (rejectCall), else the call ended (terminateCall with the call), hidden on P. */
    fun end(c: Context): Boolean {
        val (p, d) = device(c) ?: return false
        val all = calls(c).orEmpty()
        return try {
            if (all.isNotEmpty() && all.all { state(it) == 4 }) p.javaClass.getMethod("rejectCall", android.bluetooth.BluetoothDevice::class.java).invoke(p, d) as? Boolean == true
            else {
                val call = all.firstOrNull { state(it) == 0 } ?: all.firstOrNull()
                val m = p.javaClass.methods.first { it.name == "terminateCall" && it.parameterTypes.size == 2 }
                m.invoke(p, d, call) as? Boolean == true
            }
        } catch (_: Throwable) { false }
    }

    fun number(c: Context): String? = current(c)?.number

    /** The call to show. [since]: when it was answered (elapsedRealtime), null while it is not active. */
    internal data class Current(val number: String?, val active: Boolean, val ringing: Boolean, val since: Long?)

    /** The last call read, and when it became active: kept between readings, pages and recreations. */
    private var seen: Any? = null
    private var since: Long? = null

    @Synchronized fun current(c: Context): Current? {
        val calls = calls(c) ?: return null
        return try {
            // CALL_STATE_ACTIVE = 0 first, then any other (dialling, alerting, incoming)
            val call = calls.firstOrNull { state(it) == 0 } ?: calls.firstOrNull()
            if (call == null) { seen = null; since = null; return null }
            val number = call.javaClass.getMethod("getNumber").invoke(call) as? String
            // The same call from one reading to the next. Not its creation date: Android 9 sets it again at every reading.
            val key = uuid(call) ?: number
            if (seen != key) { seen = key; since = null }
            val active = state(call) == 0
            // Seen ringing or dialled: it starts now. Already active at the first reading: counted from there.
            if (active && since == null) since = now()
            Current(number, active, state(call) == 4, since.takeIf { active })   // CALL_STATE_INCOMING = 4
        } catch (_: Throwable) { null }
    }

    internal var now: () -> Long = android.os.SystemClock::elapsedRealtime

    private fun uuid(call: Any): Any? = try { call.javaClass.getMethod("getUUID").invoke(call) } catch (_: Exception) { null }

    private fun ask(c: Context) {
        val t = now()
        if (asked && (askedAt == Long.MIN_VALUE || t - askedAt < 30_000L)) return
        asked = true
        askedAt = t
        try {
            // A rejected request won't get a callback. Try again on the next poll.
            if (requestProxy(c, this) != true) { asked = false; askedAt = Long.MIN_VALUE }
        } catch (_: Throwable) { asked = false; askedAt = Long.MIN_VALUE }
    }
}
