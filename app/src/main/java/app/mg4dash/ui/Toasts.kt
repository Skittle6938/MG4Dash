package app.mg4dash.ui

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import app.mg4dash.R

/**
 * Short messages in MG4Dash style, in a window of our own: always the current theme (light or dark, profile accent),
 * opaque, big enough to read while driving, and long enough to be read (05/12). A new message replaces the one
 * shown; the window takes no focus and lets touches through. Falls back to a plain Toast when no window can be added.
 */
object Toasts {
    const val SHORT_MS = 4_000L
    const val LONG_MS = 6_000L
    const val TEXT_SP = 26f

    private val main = Handler(Looper.getMainLooper())
    internal var shown: View? = null; private set
    private val hide = Runnable { remove() }

    /** The messages shown, latest last (for the tests: a window is not a Toast). */
    internal val sent = ArrayList<TextView>()

    /** How long a message stays. */
    fun durationMs(long: Boolean) = if (long) LONG_MS else SHORT_MS

    /** Widest the message gets on a screen [screenWidth] px wide: 70 %, wrapped beyond. */
    fun maxWidth(screenWidth: Int) = screenWidth * 7 / 10

    fun show(base: Context, text: CharSequence, long: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { show(base, text, long) }; return }
        // Always our theme, whoever calls (a service, the car's context); enlarged in Grand affichage
        val c = Themes.themed(base)
        val d = c.resources.displayMetrics.density
        val tv = TextView(c).apply {
            this.text = text; gravity = Gravity.CENTER
            setTextColor(Themes.color(c, R.color.text_value)); setTextSize(TypedValue.COMPLEX_UNIT_SP, TEXT_SP)
            maxWidth = maxWidth(c.resources.displayMetrics.widthPixels)
            setPadding((36 * d).toInt(), (20 * d).toInt(), (36 * d).toInt(), (20 * d).toInt())
            background = GradientDrawable().apply {
                // Soft: no outline, so a lighter ground than the panels under it
                setColor((if (Soft.on(c)) Themes.color(c, R.color.button_idle) else Themes.attr(c, R.attr.mgBgBottom, 0xFF141B29.toInt())) or 0xFF000000.toInt())
                cornerRadius = 32 * d
                edge(c, (2 * d).toInt(), Themes.select(c))
            }
            elevation = 8 * d
        }
        remove()
        synchronized(sent) { sent += tv; if (sent.size > 50) sent.removeAt(0) }
        if (!addWindow(c, tv, (110 * d).toInt())) {
            Toast(c.applicationContext).apply {
                duration = if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                @Suppress("DEPRECATION") view = tv
                setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, (110 * d).toInt())
            }.show()
            return
        }
        shown = tv
        tv.alpha = 0f; tv.animate().alpha(1f).setDuration(120).start()
        main.postDelayed(hide, durationMs(long))
    }

    fun show(context: Context, res: Int, long: Boolean = false) = show(context, context.getString(res), long)

    /** Above everything, Android Auto included (system-error type, as the lyrics); the user overlay type otherwise. */
    private fun addWindow(c: Context, v: View, bottom: Int): Boolean {
        val wm = c.applicationContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        val lp = WindowManager.LayoutParams(-2, -2, @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_SYSTEM_ERROR,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = bottom; title = "MG4Dash message"
        }
        return try { wm.addView(v, lp); true } catch (_: Exception) {
            try {
                if (!Settings.canDrawOverlays(c)) return false
                lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY; wm.addView(v, lp); true
            } catch (_: Exception) { false }
        }
    }

    /** Takes the message down now and forgets the ones shown (tests: no window left for the next one). */
    internal fun clear() { remove(); synchronized(sent) { sent.clear() } }

    private fun remove() {
        main.removeCallbacks(hide)
        val v = shown ?: return; shown = null
        try { (v.context.applicationContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeViewImmediate(v) } catch (_: Exception) {}
    }
}
