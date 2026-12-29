package app.mg4dash.showroom

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/**
 * The car's lamps on the Vehicle page, drawn hardware-accelerated over the car in its picture's pixels.
 * Uses cached unit RadialGradients and multi-pass translucent strokes (zero LAYER_TYPE_SOFTWARE / BlurMaskFilter / saveLayer).
 */
class HeadLights(context: Context) : View(context) {
    val box = RectF()
    var threeQuarter = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var lightsOn = false
        set(v) { if (field != v) { field = v; invalidate() } }
    var dark = true
    var car: CarImage? = null
        set(v) { field = v; v?.followers?.add(this) }
    fun shown(): Float = car?.appear() ?: 1f

    private class Lamps(val w: Float, val drl: FloatArray, val proj: List<Pair<Float, Float>>, val tail: Pair<Float, Float>,
                        val beam: FloatArray)

    private val side = Lamps(1840f, floatArrayOf(150f, 323f, 305f, 286f), listOf(178f to 324f, 204f to 318f), 1715f to 239f,
        floatArrayOf(-532f, 636f, 375f, 76f, 0f))
    private val q34 = Lamps(1600f, floatArrayOf(372f, 370f, 545f, 340f), listOf(390f to 386f, 418f to 384f, 448f to 381f), 1421f to 233f,
        floatArrayOf(-465f, 752f, 420f, 90f, -9f))

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val lightHalo = RadialGradient(0f, 0f, 1f, intArrayOf(0xCCDCEBFF.toInt(), 0x55DCEBFF, 0x00DCEBFF), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    private val whiteCore = RadialGradient(0f, 0f, 1f, intArrayOf(0xFFFFFFFF.toInt(), 0x66FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
    private val tailHalo = RadialGradient(0f, 0f, 1f, intArrayOf(0xB3FF2A1E.toInt(), 0x44FF2A1E, 0x00FF2A1E), floatArrayOf(0f, 0.48f, 1f), Shader.TileMode.CLAMP)

    override fun onDraw(c: Canvas) {
        if (box.width() <= 0f) return
        val a = shown()
        if (a <= 0f) return
        val l = if (threeQuarter) q34 else side
        val k = box.width() / l.w
        val on = lightsOn && dark
        c.save()
        c.translate(box.left, box.top); c.scale(k, k)
        // 3-pass translucent DRL strip (hardware-accelerated glow without BlurMaskFilter)
        p.style = Paint.Style.STROKE; p.color = LIGHT
        val baseAlpha = if (on) 204 else 97
        val baseWidth = if (on) 22f else 14f
        p.strokeWidth = baseWidth * 2.1f; p.alpha = (baseAlpha * 0.18f * a).toInt()
        c.drawLine(l.drl[0], l.drl[1], l.drl[2], l.drl[3], p)
        p.strokeWidth = baseWidth * 1.4f; p.alpha = (baseAlpha * 0.35f * a).toInt()
        c.drawLine(l.drl[0], l.drl[1], l.drl[2], l.drl[3], p)
        p.strokeWidth = baseWidth * 0.85f; p.alpha = (baseAlpha * a).toInt()
        c.drawLine(l.drl[0], l.drl[1], l.drl[2], l.drl[3], p)
        if (on) {
            val alpha255 = (255f * a).toInt()
            for ((x, y) in l.proj) {
                drawGlow(c, x, y, 48f, lightHalo, alpha255)
                drawGlow(c, x, y, 14f, whiteCore, alpha255)
            }
            drawGlow(c, l.tail.first, l.tail.second, 52f, tailHalo, alpha255)
        }
        c.restore()
    }

    private fun drawGlow(c: Canvas, x: Float, y: Float, r: Float, shader: Shader, alpha: Int) {
        c.save()
        c.translate(x, y)
        c.scale(r, r)
        glowPaint.shader = shader
        glowPaint.alpha = alpha
        c.drawCircle(0f, 0f, 1f, glowPaint)
        c.restore()
    }

    fun beam(): FloatArray? {
        if (!(lightsOn && dark) || box.width() <= 0f || shown() <= 0f) return null
        val l = if (threeQuarter) q34 else side
        val k = box.width() / l.w
        return floatArrayOf(box.left + l.beam[0] * k, box.top + l.beam[1] * k, l.beam[2] * k, l.beam[3] * k, l.beam[4])
    }

    private companion object {
        const val LIGHT = 0xFFDCEBFF.toInt()
    }
}
