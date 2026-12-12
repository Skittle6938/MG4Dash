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

    /** A small pill in the theme's colours: phone icon and "Call in progress". */
    internal fun build(a: Activity): View {
        val accent = Themes.color(a, R.color.accent_action)
        val pill = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(a, 18f), dp(a, 8f), dp(a, 22f), dp(a, 8f))
            background = GradientDrawable().apply {
                cornerRadius = dp(a, 24f).toFloat()
                setColor(Themes.color(a, R.color.panel))
                setStroke(dp(a, 2f), accent)
            }
            elevation = dp(a, 6f).toFloat()
            contentDescription = a.getString(R.string.call_banner)
            isClickable = true
            setOnClickListener { open(a) }
        }
        pill.addView(ImageView(a).apply { setImageResource(R.drawable.ic_phone); setColorFilter(accent) }, LinearLayout.LayoutParams(dp(a, 26f), dp(a, 26f)))
        pill.addView(TextView(a).apply {
            text = a.getString(R.string.call_banner)
            setTextColor(Themes.color(a, R.color.text_value))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(a, 12f) })
        return pill
    }
}
