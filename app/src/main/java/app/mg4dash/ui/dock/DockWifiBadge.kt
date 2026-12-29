package app.mg4dash.ui.dock

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.system.StatusMonitor
import app.mg4dash.ui.Themes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Discreet Wi-Fi indicator next to the vertical dock's Vehicle icon (#67):
 * shown when the head unit is linked to an access point, reread every 5 s while visible.
 */
internal object DockWifiBadge {
    fun attach(activity: Activity, cell: FrameLayout, iconDp: Int) {
        val d = activity.resources.displayMetrics.density
        val badge = ImageView(activity).apply {
            setImageResource(R.drawable.ic_wifi)
            setColorFilter(Themes.color(activity, R.color.accent_action))
            visibility = View.GONE
        }
        val s = (iconDp * 0.5f * d).toInt()
        cell.addView(badge, FrameLayout.LayoutParams(s, s, Gravity.CENTER).apply {
            leftMargin = (iconDp * 0.55f * d).toInt()
            topMargin = -(iconDp * 0.5f * d).toInt()
        })
        if (!BuildConfig.MOCK && activity is LifecycleOwner) {
            var job: Job? = null
            fun startWifi() {
                if (job?.isActive == true) return
                val appCtx = activity.applicationContext
                job = activity.lifecycleScope.launch {
                    activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        while (isActive) {
                            val on = withContext(Dispatchers.IO) {
                                try { StatusMonitor.read(appCtx).wifiConnected } catch (_: Exception) { false }
                            }
                            if (isActive && badge.isAttachedToWindow) badge.visibility = if (on) View.VISIBLE else View.GONE
                            delay(5_000)
                        }
                    }
                }
            }
            if (badge.isAttachedToWindow) startWifi()
            badge.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { startWifi() }
                override fun onViewDetachedFromWindow(v: View) { job?.cancel(); job = null }
            })
            return
        }
        val tick = object : Runnable {
            override fun run() {
                if (!badge.isAttachedToWindow) return
                val on = try { StatusMonitor.read(activity).wifiConnected } catch (_: Exception) { false }
                badge.visibility = if (on) View.VISIBLE else View.GONE
                badge.postDelayed(this, 5_000)
            }
        }
        if (badge.isAttachedToWindow) { badge.removeCallbacks(tick); badge.post(tick) }
        badge.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { badge.removeCallbacks(tick); badge.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { badge.removeCallbacks(tick) }
        })
    }
}
