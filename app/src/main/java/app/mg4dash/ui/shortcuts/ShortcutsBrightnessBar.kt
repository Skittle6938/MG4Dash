package app.mg4dash.ui.shortcuts

import android.annotation.SuppressLint
import android.content.Context
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.brightness.SmartBrightness
import app.mg4dash.system.BrightnessMemory
import app.mg4dash.system.Log
import app.mg4dash.ui.CenteredIconSpan
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.Kit
import app.mg4dash.ui.Soft
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.titleSpacing

/**
 * Pure brightness adjustment math shared by [ShortcutsBrightnessBar] and tests.
 *
 * The automatic brightness shifted, as Android's own setting does it (Settings.System screen_auto_brightness_adj,
 * -1 to 1, 0 by default): the light sensor's curve made darker or brighter, the mode staying automatic. Five steps
 * each way; by hand, − and + move the brightness by 5 %.
 */
object ShortcutsBrightness {
    const val AUTO_ADJ = "screen_auto_brightness_adj"
    private const val ADJ_STEPS = 5
    private const val HAND_STEP = 13

    /**
     * The next shift of the automatic brightness (dir -1 or +1), kept on its steps and within -1 to 1. A value set
     * elsewhere between two steps goes to the next step in the direction touched.
     */
    fun adjStepped(current: Float, dir: Int): Float {
        val x = current * ADJ_STEPS
        val n = if (dir > 0) Math.floor(x + 1e-3).toInt() + 1 else Math.ceil(x - 1e-3).toInt() - 1
        return n.coerceIn(-ADJ_STEPS, ADJ_STEPS) / ADJ_STEPS.toFloat()
    }

    /** The shift shown on the AUTO button: AUTO alone at 0, else its step (AUTO +2, AUTO −1). */
    fun adjLabel(adj: Float, word: String = app.mg4dash.Tr.s(R.string.chip_auto)): String =
        when (val n = Math.round(adj * ADJ_STEPS)) {
            0 -> word
            else -> if (n > 0) "$word +$n" else "$word \u2212${-n}"
        }

    /** The brightness set by hand moved by one step (5 %), within 0 to 255. */
    fun handStepped(current: Int, dir: Int): Int = (current + dir * HAND_STEP).coerceIn(0, 255)
}

/**
 * Screen brightness, as the stock quick panel sets it (Settings.System screen_brightness, 0 to 255, and the
 * automatic mode turned off when moved by hand): small sun, track with a round knob, big sun, percentage. It
 * follows the finger live; the last value is written once more when let go. − and + around AUTO: with the
 * automatic brightness on, they shift its curve (darker / brighter, still automatic); by hand, 5 % a touch.
 */
@SuppressLint("ViewConstructor")
internal class ShortcutsBrightnessBar(
    private val ctx: Context,
    private val main: Handler,
    private val tag: String,
    private val c: (Int) -> Int,
    private val accent: Int,
    private val accentText: Int,
    private val accentBorder: Int,
    private val accentTint: Int,
    private val onLongPress: () -> Unit,
) : LinearLayout(ctx) {
    private val kit = Kit(ctx)
    private val pct = TextView(ctx).apply {
        setTextColor(c(R.color.text_sub))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
    }
    private val track = Track()
    private var value = read()
    private var lastWrite = 0L
    private val auto = TextView(ctx).apply {
        text = ctx.getString(R.string.chip_auto)
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
        typeface = Fonts.medium
        titleSpacing = 0.05f
    }
    private val autoBg = GradientDrawable().apply { corners(ctx, kit.dp(16).toFloat()); edge(ctx, 1, c(R.color.panel_border)) }

    private fun stepButton(sign: String, dir: Int) = TextView(ctx).apply {
        text = sign
        gravity = Gravity.CENTER
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
        setTextColor(c(R.color.text_value))
        typeface = Fonts.medium
        background = GradientDrawable().apply { setColor(c(R.color.panel)); corners(ctx, kit.dp(16).toFloat()); edge(ctx, 1, c(R.color.panel_border)) }
        setOnClickListener { step(dir) }
    }

    private val minus = stepButton("\u2212", -1)
    private val plus = stepButton("+", 1)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply { setColor(c(R.color.button_idle)); corners(ctx, kit.dp(22).toFloat()) }
        setPadding(kit.dp(24), 0, kit.dp(24), 0)
        fun sun() = ImageView(ctx).apply { setImageResource(R.drawable.ic_sc_sun); setColorFilter(c(R.color.text_value)) }
        addView(sun(), LayoutParams(kit.dp(28), kit.dp(28)))
        addView(track, LayoutParams(0, -1, 1f).apply { leftMargin = kit.dp(18); rightMargin = kit.dp(18) })
        addView(sun(), LayoutParams(kit.dp(42), kit.dp(42)))
        addView(pct, LayoutParams(kit.dp(84), -2))
        // AUTO: back to the automatic brightness, as the stock quick panel (screen_brightness_mode 1); lit while on
        addView(minus, LayoutParams(kit.dp(56), kit.dp(56)).apply { leftMargin = kit.dp(24) })
        addView(auto, LayoutParams(kit.dp(124), kit.dp(56)).apply { leftMargin = kit.dp(10) })
        addView(plus, LayoutParams(kit.dp(56), kit.dp(56)).apply { leftMargin = kit.dp(10) })
        auto.setOnClickListener {
            // Smart brightness: it is already the automatic mode; AUTO sets the screen from its curve again at once
            if (SmartBrightness.enabled(ctx)) { SmartBrightness.refresh(ctx); showAuto(); return@setOnClickListener }
            try { Settings.System.putInt(ctx.contentResolver, "screen_brightness_mode", 1); Log.i(tag, "brightness auto") }
            catch (e: Exception) { Log.w(tag, "brightness auto: ${e.message}") }
            BrightnessMemory.chosen(ctx)
            showAuto()
        }
        show()
        showAuto()
        isClickable = true
        setOnLongClickListener { onLongPress(); true }
    }

    private fun read(): Int = try { Settings.System.getInt(ctx.contentResolver, "screen_brightness") } catch (_: Exception) { 128 }

    private fun adj(): Float = try { Settings.System.getFloat(ctx.contentResolver, ShortcutsBrightness.AUTO_ADJ, 0f) } catch (_: Exception) { 0f }

    /** − / +: the automatic brightness shifted while it is on, else the brightness set by hand moved by 5 %. */
    private fun step(dir: Int) {
        if (autoOn()) try {
            val a = ShortcutsBrightness.adjStepped(adj(), dir)
            Settings.System.putFloat(ctx.contentResolver, ShortcutsBrightness.AUTO_ADJ, a)
            Log.i(tag, "brightness auto adjust $a")
        } catch (e: Exception) { Log.w(tag, "brightness auto adjust: ${e.message}") }
        else { value = ShortcutsBrightness.handStepped(read(), dir); write(value, true) }
        BrightnessMemory.chosen(ctx)
        show()
        showAuto()
    }

    private fun autoOn(): Boolean = try { Settings.System.getInt(ctx.contentResolver, "screen_brightness_mode", 0) == 1 } catch (_: Exception) { false }

    /** Lit as a tile that is on (accent tint, border and text) while the automatic brightness is on. */
    private fun showAuto() {
        // Smart brightness (20/11): always automatic, the slider adds a point; no − and + to shift a curve
        val smart = SmartBrightness.enabled(ctx)
        minus.visibility = if (smart) View.GONE else View.VISIBLE
        plus.visibility = if (smart) View.GONE else View.VISIBLE
        val on = smart || autoOn()
        autoBg.setColor(if (on) Soft.lit(ctx, accentTint) else c(R.color.panel))
        if (on) autoBg.edge(ctx, kit.dp(2), accentBorder) else autoBg.edge(ctx, 1, c(R.color.panel_border))
        auto.setTextColor(if (on) accentText else c(R.color.text_value))
        auto.background = autoBg
        // The smart mode's small star before AUTO (the owner's choice A), star and word centred together (20/11:
        // as a compound drawable it sat at the button's far left edge)
        val star = if (smart) ContextCompat.getDrawable(ctx, R.drawable.ic_smart)?.mutate()?.apply {
            setTint(if (on) accentText else c(R.color.text_value))
            setBounds(0, 0, kit.dp(28), kit.dp(28))   // well visible: the smart mode (20/11)
        } else null
        auto.text = if (star != null) SpannableString("*" + ctx.getString(R.string.chip_auto)).apply {
            setSpan(CenteredIconSpan(star, kit.dp(8)), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else if (on) ShortcutsBrightness.adjLabel(adj(), ctx.getString(R.string.chip_auto)) else ctx.getString(R.string.chip_auto)
        auto.setCompoundDrawablesRelative(null, null, null, null)
    }

    /** The real settings followed: the car (or the stock panel) changing them shows here. */
    private val watch = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) { value = read(); show(); showAuto() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val cr = ctx.contentResolver
        cr.registerContentObserver(Settings.System.getUriFor("screen_brightness_mode"), false, watch)
        cr.registerContentObserver(Settings.System.getUriFor("screen_brightness"), false, watch)
        cr.registerContentObserver(Settings.System.getUriFor(ShortcutsBrightness.AUTO_ADJ), false, watch)
    }

    override fun onDetachedFromWindow() {
        ctx.contentResolver.unregisterContentObserver(watch)
        super.onDetachedFromWindow()
    }

    private fun show() {
        pct.text = "${Math.round(value * 100f / 255f)} %"
        track.invalidate()
    }

    private fun write(v: Int, final: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (!final && now - lastWrite < 60) return
        lastWrite = now
        try {
            val cr = ctx.contentResolver
            if (Settings.System.getInt(cr, "screen_brightness_mode", 0) != 0) Settings.System.putInt(cr, "screen_brightness_mode", 0)
            Settings.System.putInt(cr, "screen_brightness", v)
            if (final) Log.i(tag, "brightness $v")
        } catch (e: Exception) { Log.w(tag, "brightness: ${e.message}") }
        // Smart brightness: the value is learnt once let go and left alone, the mode stays automatic
        SmartBrightness.userSet(ctx, v, final)
        // Kept for the next start (the car resets it), and no longer put back as the car's reset
        if (final) BrightnessMemory.chosen(ctx)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = e.x - track.left
        if (e.actionMasked == MotionEvent.ACTION_DOWN && e.x > track.right + kit.dp(8)) return false
        val v = ((x - track.r) / (track.width - 2 * track.r)).coerceIn(0f, 1f).let { Math.round(it * 255) }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); BrightnessMemory.chosen(ctx); value = v; show(); write(v, false) }
            MotionEvent.ACTION_MOVE -> { value = v; show(); write(v, false) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { value = v; show(); write(v, true) }
        }
        return true
    }

    /** The track: filled up to the value in the theme's accent, its knob with a soft halo. */
    private inner class Track : View(ctx) {
        val r get() = kit.dp(15).toFloat()
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(cv: Canvas) {
            val cy = height / 2f
            val h = kit.dp(10).toFloat()
            val x = r + (width - 2 * r) * value / 255f
            paint.color = c(R.color.panel)
            cv.drawRoundRect(r, cy - h / 2, width - r, cy + h / 2, h / 2, h / 2, paint)
            paint.color = accent
            cv.drawRoundRect(r, cy - h / 2, x, cy + h / 2, h / 2, h / 2, paint)
            paint.color = ColorUtils.setAlphaComponent(accent, 0x55)
            cv.drawCircle(x, cy, r, paint)
            paint.color = accent
            cv.drawCircle(x, cy, r - kit.dp(5), paint)
        }
    }
}
