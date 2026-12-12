package app.mg4dash.ui

import android.app.Activity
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
 * The call screen of the firmwares whose phone is com.saicmotor.hmi.btcall (SWI68 and others, #213). There, the call
 * is a plain full-screen activity (BtCallActivity), not the A9 phone's floating window: the stock call service
 * (com.saicmotor.service.btcall, InCallServiceImpl.onCallAdded) brings it up only for a call it sees dialling while
 * Android Auto and CarPlay are off (BtCallUtil.pullUpPhone), and home simply covers it. So a call placed by MG4Dash
 * opens it with the same intent, and while a call lasts a banner on MG4Dash's screens brings it back (hanging up
 * included). Nothing on the A9 phone's firmwares (com.saicmotor.btphone present).
 */
object CallBanner {
    private const val TAG = "CallBanner"
    const val PKG = "com.saicmotor.hmi.btcall"
    /** The action pullUpPhone gives BtCallActivity (InCallServiceImpl.DIALING_ACTION). */
    const val DIALING_ACTION = "android.intent.action.BT_DIALING"
    private const val POLL_MS = 1_500L
    private const val BANNER_TAG = "call_banner"

    /** Whether a component is installed (tests replace it). */
    internal var present: (Context, ComponentName) -> Boolean = { c, n -> Apps.available(c, n) }
    /** The package in front (tests replace it). */
    @Suppress("DEPRECATION")
    internal var topPackage: (Context) -> String? = { c ->
        try { (c.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getRunningTasks(1).firstOrNull()?.topActivity?.packageName } catch (_: Exception) { null }
    }
    private var appliesCache: Boolean? = null

    /** This car's phone is hmi.btcall, without the A9 phone. */
    fun applies(c: Context): Boolean = appliesCache ?: (present(c, Apps.BT_CALL) && !present(c, Apps.BT_PHONE)).also { appliesCache = it }

    /** Tests: the packages read again. */
    internal fun reset() { appliesCache = null }

    /** The intent BtCallUtil.pullUpPhone builds: the component, BT_DIALING, FLAG_ACTIVITY_NEW_TASK. */
    fun intent(): Intent = Intent().setComponent(Apps.BT_CALL).setAction(DIALING_ACTION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Opens the call screen unless it is already in front. */
    fun open(c: Context): Boolean {
        if (!applies(c)) return false
        if (topPackage(c) == PKG) return false
        return try { c.startActivity(intent()); Log.i(TAG, "call screen opened"); true }
        catch (e: Exception) { Log.w(TAG, "call screen: ${e.message}"); false }
    }

    /**
     * Ends the call through Telecom (API 28, MODIFY_PHONE_STATE held by the platform-signed app, as the stock call
     * service ends its own): the HFP connection hangs up on the phone. Refused or failed: the call screen instead.
     */
    @android.annotation.SuppressLint("MissingPermission")
    internal var endCall: (Context) -> Boolean = { c ->
        try { (c.getSystemService(Context.TELECOM_SERVICE) as android.telecom.TelecomManager).endCall() }
        catch (e: Exception) { Log.w(TAG, "end call: ${e.message}"); false }
    }

    fun hangUp(c: Context) {
        if (endCall(c)) Log.i(TAG, "call ended from the banner") else { Log.i(TAG, "end call refused: call screen"); open(c) }
    }

    /** Whether the banner shows: such a phone, and a call in progress (MG4Dash's screen is the one in front). */
    fun shown(c: Context): Boolean = applies(c) && Fullscreen.inCall(c)

    /** Puts the banner on [activity]'s window (once) and keeps it in step with the calls. */
    fun attach(activity: Activity) {
        if (!applies(activity)) return
        val decor = activity.window.decorView as? FrameLayout ?: return
        if (decor.findViewWithTag<View>(BANNER_TAG) != null) return
        val v = build(activity).apply { tag = BANNER_TAG; visibility = View.GONE }
        decor.addView(v, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(activity, 12f) })
        val tick = object : Runnable {
            override fun run() {
                if (!v.isAttachedToWindow) return
                val want = shown(activity)
                if ((v.visibility == View.VISIBLE) != want) {
                    v.visibility = if (want) View.VISIBLE else View.GONE
                    Log.i(TAG, if (want) "call in progress: banner shown" else "call over: banner hidden")
                }
                if (want) Thread { val who = peer(activity); v.post { showPeer(v, who) } }.start()
                v.postDelayed(this, POLL_MS)
            }
        }
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(x: View) { v.removeCallbacks(tick); v.post(tick) }
            override fun onViewDetachedFromWindow(x: View) { v.removeCallbacks(tick) }
        })
        if (v.isAttachedToWindow) v.post(tick)
    }

    private fun dp(c: Context, v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.resources.displayMetrics).toInt()

    /**
     * The number of the call in progress (the active one when two are), from the hands-free profile
     * (BluetoothHeadsetClient.getCurrentCalls, hidden API on P, read by reflection); null if not readable.
     */
    internal var number: (Context) -> String? = { c -> HfpCalls.number(c) }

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
        return nameOf(c, n) ?: n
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
            setOnClickListener { open(a) }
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
private object HfpCalls {
    @Volatile private var proxy: Any? = null
    @Volatile private var asked = false

    @android.annotation.SuppressLint("MissingPermission")
    fun number(c: Context): String? {
        val p = proxy ?: run { ask(c); return null }
        return try {
            val devices = p.javaClass.getMethod("getConnectedDevices").invoke(p) as? List<*> ?: return null
            val calls = devices.flatMap { d -> (p.javaClass.getMethod("getCurrentCalls", android.bluetooth.BluetoothDevice::class.java).invoke(p, d) as? List<*>).orEmpty() }
                .filterNotNull()
            fun state(x: Any) = try { x.javaClass.getMethod("getState").invoke(x) as Int } catch (_: Exception) { -1 }
            // CALL_STATE_ACTIVE = 0 first, then any other (dialling, alerting, incoming)
            val call = calls.firstOrNull { state(it) == 0 } ?: calls.firstOrNull() ?: return null
            call.javaClass.getMethod("getNumber").invoke(call) as? String
        } catch (_: Throwable) { null }
    }

    private fun ask(c: Context) {
        if (asked) return
        asked = true
        try {
            android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.getProfileProxy(c.applicationContext, object : android.bluetooth.BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, p: android.bluetooth.BluetoothProfile) { proxy = p }
                override fun onServiceDisconnected(profile: Int) { proxy = null; asked = false }
            }, 16)
        } catch (_: Throwable) { asked = false }
    }
}
