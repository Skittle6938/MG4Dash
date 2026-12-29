package app.mg4dash.ui

import android.app.Dialog
import android.widget.TextView
import app.mg4dash.R

/**
 * Dialog windows: the head unit replaces the layout of Android's AlertDialogs and gives the title
 * a fixed colour (dark grey), unreadable on a dark background; it is given back the theme's text colour.
 */
object Dialogs {
    fun fix(d: Dialog): Dialog {
        val id = d.context.resources.getIdentifier("alertTitle", "id", "android")
        if (id != 0) d.findViewById<TextView>(id)?.setTextColor(Themes.color(d.context, R.color.text_value))
        return d
    }

    /**
     * Shows [d] without the car's top bar flashing (#26: a long press on the map or web app card showed it a moment):
     * a dialog takes the focus as it opens, before its own flags are set, and the bars came back for it. It opens
     * without the focus and with home's full screen flags already set, then takes the focus back.
     */
    /** Every window shown through [show], followed without retaining it: the car's Home key closes them all. */
    private val open = java.util.WeakHashMap<Dialog, Boolean>()

    /** Windows still open (tests). */
    internal fun openCount() = open.keys.count { it.isShowing }

    /**
     * The car's Home key (24/11): every settings window, popup, menu and question closes, back to the home screen.
     * Each window's own close handling runs (its dismiss listener), as with its cross.
     */
    fun closeAll() {
        open.keys.toList().forEach { if (it.isShowing) runCatching { it.dismiss() } }
        open.clear()
        Themes.closePopups()
    }

    @Suppress("DEPRECATION")
    fun show(d: Dialog) {
        open[d] = true
        val w = d.window
        w?.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        hideBars(d)
        d.show()
        hideBars(d)
        w?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        // Track window focus on dialogs too so HVAC focus-loss dismissal (#264) keeps working
        // while RadioSettingsDialog or any other settings dialog is open over a resumed screen.
        val decor = w?.decorView ?: return
        val act = activityOf(d.context)
        val listener = android.view.ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                hideBars(d)
                app.mg4dash.car.CarBridge.onWindowFocusChanged(d, true)
            } else {
                app.mg4dash.car.CarBridge.onWindowFocusChanged(d, false)
                if (d.isShowing && act != null && !act.isFinishing && !act.isDestroyed &&
                    (act as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) == true) {
                    app.mg4dash.car.CarBridge.onAppFocusLost(act)
                }
            }
        }
        val vto = decor.viewTreeObserver
        if (vto.isAlive) vto.addOnWindowFocusChangeListener(listener)
        decor.addOnAttachStateChangeListener(object : android.view.View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) = Unit
            override fun onViewDetachedFromWindow(v: android.view.View) {
                val obs = v.viewTreeObserver
                if (obs.isAlive) obs.removeOnWindowFocusChangeListener(listener)
                app.mg4dash.car.CarBridge.onWindowFocusChanged(d, false)
                v.removeOnAttachStateChangeListener(this)
            }
        })
    }

    @Suppress("DEPRECATION")
    fun hideBars(d: Dialog) {
        activityOf(d.context)?.let {
            d.window?.decorView?.systemUiVisibility = it.window.decorView.systemUiVisibility and android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE.inv()
        }
    }

    /** A dialog's context wraps the activity in its theme. */
    private fun activityOf(context: android.content.Context?): android.app.Activity? = when (context) {
        is android.app.Activity -> context
        is android.content.ContextWrapper -> activityOf(context.baseContext)
        else -> null
    }

    /** Smaller title and buttons with less space around them, for a dialog whose content needs the height. */
    fun compact(d: android.app.AlertDialog) {
        val density = d.context.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        fun view(name: String) = d.findViewById<android.view.View>(d.context.resources.getIdentifier(name, "id", "android"))
        view("topPanel")?.minimumHeight = 0
        view("title_template")?.setPadding(dp(24), dp(10), dp(24), dp(2))
        (view("alertTitle") as? TextView)?.let { title ->
            title.textSize = 20f
            // The head unit's layout has its own containers around the title, with their own space
            var container = title.parent as? android.view.ViewGroup
            repeat(2) {
                container?.minimumHeight = 0
                container?.setPadding(0, dp(4), 0, 0)
                container = container?.parent as? android.view.ViewGroup
            }
        }
        (view("buttonPanel") as? android.widget.ScrollView)?.setPadding(0, 0, 0, 0)
        listOf(android.app.AlertDialog.BUTTON_POSITIVE, android.app.AlertDialog.BUTTON_NEGATIVE).forEach { which ->
            d.getButton(which)?.apply {
                textSize = 15f; minimumHeight = 0; minHeight = 0
                setPadding(dp(16), dp(8), dp(16), dp(8))
                (parent as? android.view.ViewGroup)?.setPadding(dp(8), 0, dp(8), dp(4))
            }
        }
    }
}
