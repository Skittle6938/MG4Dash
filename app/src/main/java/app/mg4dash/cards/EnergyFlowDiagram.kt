package app.mg4dash.cards

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.system.Prefs
import app.mg4dash.ui.PowerBar
import app.mg4dash.ui.Themes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.min
import kotlin.math.sin

/** Geometry in the Audio page's 720 × 1200 top render, turned nose-left for landscape. */
internal class EnergyFlowDiagram(context: Context) : View(context) {
    val renderWidth = MutableStateFlow(0)
    var portrait = false
    var live = false
    var body: Bitmap? = null
        set(value) { field = value; invalidate() }
    var frame = FlowFrame()
        set(value) { if (field != value) { field = value; invalidate() } }

    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private fun colour(id: Int) = Themes.color(context, id)
    private val light = Themes.isLight(context)
    // The see-through car: fainter on a light card, stronger on a dark one where it would fade away
    internal val photo = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { alpha = if (light) 50 else 89 }
    private val photoBox = RectF(0f, 0f, 720f, 1200f)
    private val arrow = Path().apply { moveTo(-12f, -10f); lineTo(0f, 0f); lineTo(-12f, 10f) }
    private val dark = colour(if (light) R.color.text_value else R.color.bg_top)
    private val bright = colour(if (light) R.color.bg_top else R.color.text_value)
    private val metal = ColorUtils.blendARGB(dark, bright, .44f)
    private val rubber = ColorUtils.blendARGB(dark, metal, .36f)
    private val green = Themes.energy(context)
    private val amber = colour(R.color.accent_heat)
    private val tyreFinish = LinearGradient(0f, -32f, 0f, 32f, intArrayOf(metal, rubber, dark, rubber), null, Shader.TileMode.CLAMP)
    private val motorFinish = LinearGradient(-45f, 0f, 45f, 0f, intArrayOf(rubber, metal, bright, metal, rubber), null, Shader.TileMode.CLAMP)
    private val cellFinish = LinearGradient(0f, 219f, 0f, 301f,
        ColorUtils.blendARGB(green, bright, .35f), ColorUtils.blendARGB(green, dark, .32f), Shader.TileMode.CLAMP)

    /** The flow's colour on strokes, outlines and pads: lifted 25 % towards [bright] to stand out on the card. */
    private fun lit(ink: Int) = ColorUtils.blendARGB(ink, bright, .25f)

    /** The flow's colour: driving takes the Energy card's power bar colour for this car's range, regen and charging green. */
    fun ink(frame: FlowFrame): Int = when (frame.mode) {
        EnergyFlow.REGEN, EnergyFlow.CHARGE -> green
        EnergyFlow.V2L -> amber
        EnergyFlow.AWD, EnergyFlow.REAR -> {
            val p = Prefs(context)
            PowerBar.drawColor(context, frame.kw ?: 0f, PowerBar.continuousFor(p.batteryModel, p.xpower), PowerBar.peakFor(p.batteryModel, p.xpower))
        }
        else -> colour(R.color.text_sub)
    }

    private fun scale(w: Int, h: Int) = if (portrait) min(w / 554f, h / 1200f) else min(w / 1200f, h / 554f)
    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        renderWidth.value = (720 * scale(width, height)).toInt()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = scale(width, height)
        if (s <= 0f) return
        val mode = frame.mode
        val animated = live && mode.animates && ValueAnimator.areAnimatorsEnabled()
        val phase = if (animated) (SystemClock.uptimeMillis() % 1280) / 1280f else .5f
        val ink = ink(frame)
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(s, s)
        if (portrait) canvas.rotate(90f)
        canvas.translate(-600f, -260f)
        // Only an all-wheel-drive car gets a front axle: the see-through car already shows its wheels
        if (frame.dual == true) axle(canvas, 271f, true, frame.frontLit, ink, phase)
        axle(canvas, 978f, true, frame.rearLit, ink, phase)
        battery(canvas, ink, phase)
        body?.let {
            canvas.translate(0f, 620f)
            canvas.rotate(-90f)
            canvas.drawBitmap(it, null, photoBox, photo)
        }
        canvas.restore()
        if (animated && isShown) postInvalidateDelayed(40)
    }

    private fun box(c: Canvas, x: Float, y: Float, w: Float, h: Float, radius: Float, color: Int, shader: Shader? = null) {
        pen.style = Paint.Style.FILL; pen.color = color; pen.shader = shader
        c.drawRoundRect(x, y, x + w, y + h, radius, radius, pen)
        pen.shader = null
    }

    private fun line(c: Canvas, x: Float, y: Float, xx: Float, yy: Float, color: Int, thickness: Float) {
        pen.style = Paint.Style.STROKE; pen.color = color; pen.strokeWidth = thickness
        c.drawLine(x, y, xx, yy, pen)
    }

    /** A run along a shaft, in its local positive x direction. Recovery reverses both travel and arrowheads. */
    private fun shaft(c: Canvas, x: Float, y: Float, angle: Float, length: Float, active: Boolean, ink: Int, phase: Float) {
        c.save(); c.translate(x, y); c.rotate(angle)
        line(c, 0f, 0f, length, 0f, dark, if (active) 17f else 13f)
        line(c, 0f, 0f, length, 0f, if (active) lit(ink) else metal, if (active) 9f else 5f)
        if (active) {
            val reverse = frame.mode == EnergyFlow.REGEN
            c.translate(10f + (length - 20f) * (if (reverse) 1f - phase else phase), 0f)
            if (reverse) c.rotate(180f)
            pen.strokeWidth = 16f; pen.color = dark; c.drawPath(arrow, pen)
            pen.strokeWidth = 12f; pen.color = lit(ink); c.drawPath(arrow, pen)
        }
        c.restore()
    }

    private fun axle(c: Canvas, x: Float, motor: Boolean, active: Boolean, ink: Int, phase: Float) {
        if (motor) {
            shaft(c, x, 183f, -90f, 87f, active, ink, phase)
            shaft(c, x, 337f, 90f, 87f, active, ink, phase)
            val front = x < 600f
            shaft(c, if (front) 427f else 815f, 260f, if (front) 180f else 0f,
                if (front) 112f else 119f, active, ink, phase)
            c.save(); c.translate(x, 260f)
            box(c, -12f, -78f, 24f, 156f, 5f, metal)
            box(c, -47f, -52f, 94f, 104f, 16f, dark)
            box(c, -43f, -48f, 86f, 96f, 13f, metal, motorFinish)
            for (y in -32..32 step 13) line(c, -28f, y.toFloat(), 24f, y.toFloat(), metal, 4f)
            box(c, 21f, -36f, 30f, 72f, 7f, if (active) lit(ink) else metal)
            c.restore()
        }
        tyre(c, x, 64f, active, ink)
        tyre(c, x, 456f, active, ink)
    }

    private fun tyre(c: Canvas, x: Float, y: Float, active: Boolean, ink: Int) {
        c.save(); c.translate(x, y)
        box(c, -77f, -32f, 154f, 64f, 16f, rubber, tyreFinish)
        for (i in -60..54 step 16) {
            line(c, i.toFloat(), -25f, i + 10f, -11f, rubber, 3f)
            line(c, i.toFloat(), 25f, i + 10f, 11f, rubber, 3f)
        }
        pen.style = Paint.Style.STROKE
        if (active) {
            pen.color = ColorUtils.setAlphaComponent(ink, 89); pen.strokeWidth = 26f
            c.drawRoundRect(-77f, -32f, 77f, 32f, 16f, 16f, pen)
        }
        pen.color = if (active) lit(ink) else dark; pen.strokeWidth = if (active) 14f else 4f
        c.drawRoundRect(-77f, -32f, 77f, 32f, 16f, 16f, pen)
        c.restore()
    }

    private fun battery(c: Canvas, ink: Int, phase: Float) {
        // The frame takes the flow's colour, like the tyres and motors, whenever energy goes in or out
        val active = frame.mode.animates
        if (active) {
            pen.style = Paint.Style.STROKE
            pen.color = ColorUtils.setAlphaComponent(ink, 89); pen.strokeWidth = 26f
            c.drawRoundRect(425f, 202f, 817f, 318f, 16f, 16f, pen)
        }
        box(c, 425f, 202f, 392f, 116f, 16f, if (active) lit(ink) else metal)
        box(c, 433f, 209f, 376f, 102f, 10f, dark)
        val level = frame.soc
        val step = 354f / 14
        for (i in 0 until 14) {
            val x = 444f + step * i
            val w = step - 4f
            box(c, x, 219f, w, 82f, 4f, rubber)
            // Upright, x runs downwards: fill from the far end so the green rises from the bottom
            val fraction = ((level ?: 0f) * .14f - (if (portrait) 13 - i else i)).coerceIn(0f, 1f)
            if (fraction > 0) {
                c.save()
                if (portrait) c.clipRect(x + (1 - fraction) * w, 219f, x + w, 301f) else c.clipRect(x, 219f, x + fraction * w, 301f)
                box(c, x, 219f, w, 82f, 4f, green, cellFinish); c.restore()
            }
        }
        if (frame.mode == EnergyFlow.CHARGE || frame.mode == EnergyFlow.V2L || (frame.mode == EnergyFlow.REGEN && frame.dual == null)) {
            val travel = if ((frame.mode == EnergyFlow.V2L) != portrait) 1f - phase else phase
            // A wide sweep over the cells (8 above and below them), lifted towards bright, on a halo of the flow's colour
            val x = 444f + (354f - 44f) * travel
            val alpha = (255 * sin(Math.PI * phase)).toInt().coerceIn(0, 255)
            box(c, x - 10f, 211f, 64f, 98f, 12f, ColorUtils.setAlphaComponent(ink, alpha * 40 / 100))
            box(c, x, 211f, 44f, 98f, 8f, ColorUtils.setAlphaComponent(ColorUtils.blendARGB(ink, bright, .45f), alpha))
        }
    }
}
