package app.mg4dash.settings

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.car.CarWindows
import app.mg4dash.car.CarWindows.Win
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Themes
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Calibration of a window without a sensor (29/11, owner, after MG4Control): closed first, then timed down and up,
 * each time ended by the user's touch when the window stops. The times (and half a second each) replace the common
 * course time for that window. Only stopped in P; a window switch used (the driver's window moving) or the lever
 * leaving P stops it.
 */
object WindowCalibration {
    /** The three windows without a sensor, with their names. */
    val WINDOWS = listOf(Win.FRONT_RIGHT to R.string.wcal_fr, Win.REAR_LEFT to R.string.wcal_rl, Win.REAR_RIGHT to R.string.wcal_rr)

    /** Longest a window is held while calibrating: past it, the stop was surely missed. */
    private const val MAX_MS = CarWindows.CAL_MAX_MS
    /** The driver's window moving more than this while calibrating: a switch was used. */
    private const val SWITCH_MOVE = 0.05f

    fun seconds(ms: Long): String = String.format(Locale.getDefault(), "%.1f s", ms / 1000f)

    /** "Down 4.6 s · Up 5.1 s", or the common time when not calibrated. */
    fun summary(a: Activity, w: Win): String = CarWindows.calibration(w, a)?.let { (down, up) ->
        a.getString(R.string.wcal_times, seconds(down), seconds(up))
    } ?: a.getString(R.string.wcal_none, seconds(CarWindows.courseMs(a)))

    /** In P now (unknown counts as not: nothing moves without it). Off the main thread. */
    internal var inPark: () -> Boolean? = { if (app.mg4dash.BuildConfig.MOCK) true else app.mg4dash.car.ReadyState.inPark() }
    /** Where the car is read (off the main thread); tests: at once. */
    private val reader by lazy { Executors.newSingleThreadExecutor() }
    internal var off: (() -> Unit) -> Unit = { reader.execute(it) }

    private enum class Step { CLOSING, DOWN_READY, DOWN_RUN, UP_READY, UP_RUN, RESULT }

    fun show(a: Activity, w: Win, name: String, saved: () -> Unit) {
        val d = a.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val ink = Themes.color(a, R.color.text_value)
        val sub = Themes.color(a, R.color.text_sub)
        val accent = Themes.select(a)
        val danger = Themes.color(a, R.color.accent_danger)
        val main = Handler(Looper.getMainLooper())

        val stepTitle = TextView(a).apply { setTextColor(ink); setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f); typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
        val text = TextView(a).apply { setTextColor(sub); setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f) }
        val timer = TextView(a).apply { setTextColor(ink); setTextSize(TypedValue.COMPLEX_UNIT_SP, 56f); gravity = Gravity.CENTER }
        val error = TextView(a).apply { setTextColor(danger); setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f); gravity = Gravity.CENTER }
        val big = TextView(a).apply {
            gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f); typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setTextColor(0xFF0B0F17.toInt())
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(accent) }
        }
        val redo = Rows.ghostButton(a, a.getString(R.string.wcal_redo)) {}
        val body = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(stepTitle)
            addView(text, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            addView(timer, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
            addView(error, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            addView(big, LinearLayout.LayoutParams(-1, dp(96)).apply { topMargin = dp(12) })
            addView(redo, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }

        var step = Step.CLOSING
        var startedAt = 0L
        var downMs = 0L; var upMs = 0L
        var driverAtStart: Float? = null
        var watching = false
        var open = true
        lateinit var renderStep: () -> Unit
        lateinit var dialog: android.app.AlertDialog

        var ticks = 0
        lateinit var check: () -> Unit
        val tick = object : Runnable {
            override fun run() {
                if (!open) return
                // The lever and the switches, every 300 ms while it moves
                if (watching && ++ticks % 3 == 0) check()
                if (step == Step.DOWN_RUN || step == Step.UP_RUN) {
                    val elapsed = SystemClock.elapsedRealtime() - startedAt
                    timer.text = seconds(elapsed)
                    if (elapsed >= MAX_MS - 200) {
                        // No stop seen: the measure is wrong, that step again
                        CarWindows.stopOne(w, "calibration too long"); watching = false
                        error.text = a.getString(R.string.wcal_too_long, (MAX_MS / 1000).toInt())
                        step = if (step == Step.DOWN_RUN) Step.DOWN_READY else Step.UP_READY
                        renderStep()
                    }
                }
                main.postDelayed(this, 100)
            }
        }

        fun abort(message: Int) {
            CarWindows.stopOne(w, "calibration stopped"); watching = false
            error.text = a.getString(message)
            step = when (step) { Step.DOWN_RUN -> Step.DOWN_READY; Step.UP_RUN -> Step.UP_READY; else -> step }
            renderStep()
        }

        /** Started only in P; the switch and the lever watched while it moves. */
        fun move(opening: Boolean, then: () -> Unit) {
            off {
                val park = inPark()
                val driver = CarWindows.readDriver()
                main.post {
                    if (!open) return@post
                    if (park != true) { error.text = a.getString(R.string.wcal_not_park); return@post }
                    error.text = ""
                    driverAtStart = driver; watching = true
                    CarWindows.calibrationMove(w, opening, MAX_MS)
                    then()
                }
            }
        }

        check = {
            val from = driverAtStart
            off {
                val park = inPark()
                val driver = CarWindows.readDriver()
                main.post {
                    if (open && watching) when {
                        park == false -> abort(R.string.wcal_not_park)
                        from != null && driver != null && Math.abs(driver - from) > SWITCH_MOVE -> abort(R.string.wcal_switch)
                    }
                }
            }
        }

        fun start() {
            step = Step.CLOSING; error.text = ""; timer.text = ""
            renderStep()
            move(false) {}
        }

        renderStep = {
            redo.visibility = if (step == Step.RESULT) android.view.View.VISIBLE else android.view.View.GONE
            when (step) {
                Step.CLOSING -> { stepTitle.text = a.getString(R.string.wcal_step1); text.text = a.getString(R.string.wcal_step1_text); big.text = a.getString(R.string.wcal_closed); timer.text = "" }
                Step.DOWN_READY -> { stepTitle.text = a.getString(R.string.wcal_step2); text.text = a.getString(R.string.wcal_step2_text); big.text = a.getString(R.string.wcal_start_down) }
                Step.DOWN_RUN -> big.text = a.getString(R.string.wcal_bottom)
                Step.UP_READY -> { stepTitle.text = a.getString(R.string.wcal_step3); text.text = a.getString(R.string.wcal_step3_text); big.text = a.getString(R.string.wcal_start_up) }
                Step.UP_RUN -> big.text = a.getString(R.string.wcal_top)
                Step.RESULT -> {
                    stepTitle.text = a.getString(R.string.wcal_result)
                    text.text = a.getString(R.string.wcal_result_text, seconds(downMs), seconds(upMs))
                    timer.text = ""; big.text = a.getString(R.string.wcal_save)
                }
            }
        }

        big.setOnClickListener {
            val now = SystemClock.elapsedRealtime()
            when (step) {
                Step.CLOSING -> { CarWindows.stopOne(w, "closed"); CarWindows.settled(w, false); watching = false; error.text = ""; step = Step.DOWN_READY; renderStep() }
                Step.DOWN_READY -> move(true) { startedAt = SystemClock.elapsedRealtime(); step = Step.DOWN_RUN; renderStep() }
                Step.DOWN_RUN -> {
                    downMs = now - startedAt; CarWindows.stopOne(w, "at the bottom"); CarWindows.settled(w, true); watching = false
                    timer.text = seconds(downMs); step = Step.UP_READY; renderStep()
                }
                Step.UP_READY -> move(false) { startedAt = SystemClock.elapsedRealtime(); step = Step.UP_RUN; renderStep() }
                Step.UP_RUN -> {
                    upMs = now - startedAt; CarWindows.stopOne(w, "at the top"); CarWindows.settled(w, false); watching = false
                    timer.text = seconds(upMs); step = Step.RESULT; renderStep()
                }
                Step.RESULT -> {
                    CarWindows.setCalibration(a, w, downMs, upMs)
                    app.mg4dash.ui.Toasts.show(a, R.string.wcal_saved)
                    dialog.dismiss(); saved()
                }
            }
        }
        redo.setOnClickListener { start() }

        val stop = Rows.ghostButton(a, a.getString(android.R.string.cancel)) { dialog.dismiss() }
        dialog = app.mg4dash.ui.Windows.show(a, a.getString(R.string.wcal_panel) + " · " + name, body, widthDp = 820, buttons = listOf(stop)) {
            // Closed in any way: nothing keeps moving
            open = false; watching = false
            main.removeCallbacks(tick)
            CarWindows.stopOne(w, "calibration closed")
        }
        main.post(tick)
        start()
    }
}
