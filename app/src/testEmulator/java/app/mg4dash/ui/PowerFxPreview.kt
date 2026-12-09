package app.mg4dash.ui

import android.content.Context
import android.graphics.Typeface
import android.view.View
import app.mg4dash.R
import java.util.Locale

/**
 * Preview of the full power animation in the settings: a mini live Power card
 * simulating hard acceleration (rise to 86 %, new record at 95 %, then release).
 */
class PowerFxPreview(context: Context) : android.widget.LinearLayout(context) {
    private val d = resources.displayMetrics.density
    val bar = PowerBar(context)
    private val value = android.widget.TextView(context).apply {
        setTextColor(Themes.color(context, R.color.text_value)); textSize = 34f; gravity = android.view.Gravity.CENTER
        fontFeatureSettings = "tnum"
    }
    private val under = android.widget.TextView(context).apply {
        setTextColor(Themes.color(context, R.color.text_sub)); textSize = 20f; gravity = android.view.Gravity.CENTER
    }
    val fx = PowerFx(context).apply { sound = false; topBadge = false }
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var start = 0L

    init {
        orientation = VERTICAL
        setBackgroundResource(R.drawable.bg_aa_tile_idle)
        setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
        addView(bar, LayoutParams(-1, (40 * d).toInt()))
        addView(value, LayoutParams(-1, -2).apply { topMargin = (6 * d).toInt() })
        addView(under, LayoutParams(-1, (56 * d).toInt()))
        overlay.add(fx)
        fx.attach(this, bar, under)
        fx.onBadge = { on -> under.animate().alpha(if (on) 0f else 1f).setDuration(250).start() }
        show(12f)
    }

    private fun show(kw: Float) {
        bar.kw = kw
        value.text = String.format(java.util.Locale.getDefault(), "%.1f kW", kw)
        under.text = String.format(java.util.Locale.getDefault(), "%.0f V   ·   %.1f A", 352f - kw * 0.15f, kw * 1000f / 350f)
    }

    private val step = object : Runnable {
        override fun run() {
            val t = (android.os.SystemClock.uptimeMillis() - start) / 1000f
            val pk = bar.peakKw
            // Pedal to the floor, plateau, kick (record), then release
            val kw = when {
                t < 1.2f -> 12f + (pk * 0.86f - 12f) * (t / 1.2f)
                t < 2.4f -> pk * 0.86f
                t < 3.0f -> pk * 0.86f + (pk * 0.95f - pk * 0.86f) * ((t - 2.4f) / 0.6f)
                t < 4.0f -> pk * 0.95f - (pk * 0.95f - 30f) * ((t - 3.0f) / 1.0f)
                else -> 30f
            }
            show(kw)
            fx.update(kw, pk * 0.8f, pk)
            if (t < 4.5f) handler.postDelayed(this, 100)
        }
    }

    /** Plays the demonstration with the chosen style. */
    fun play(style: Int) {
        handler.removeCallbacks(step)
        fx.stop()
        fx.style = style
        start = android.os.SystemClock.uptimeMillis()
        step.run()
    }

    override fun onDetachedFromWindow() { handler.removeCallbacks(step); fx.stop(); super.onDetachedFromWindow() }
}
