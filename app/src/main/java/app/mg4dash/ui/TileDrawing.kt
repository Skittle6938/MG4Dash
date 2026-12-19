package app.mg4dash.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * A button told by drawings instead of words (#242): [row] side by side, centred, with [top] written above. It takes
 * the text colour of its button, whatever its state; the button's words stay as its description.
 */
class TileDrawing private constructor(private val v: TextView, private val row: List<Part>, private val top: String?) : Drawable() {
    sealed class Part {
        class Icon(val res: Int, val dp: Int) : Part()
        class Word(val text: String) : Part()
        /** "With" between two icons. */
        object Plus : Part()
        /** "Then" between two icons. */
        object Arrow : Part()
    }

    private val d = v.resources.displayMetrics.density
    private val icons = row.map { (it as? Part.Icon)?.let { i -> ContextCompat.getDrawable(v.context, i.res)!!.mutate() } }
    private val word = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textSize = WORD_DP * d; textAlign = Paint.Align.CENTER }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    private fun width(p: Part) = when (p) { is Part.Icon -> p.dp * d; is Part.Word -> word.measureText(p.text); Part.Plus -> 14 * d; Part.Arrow -> 20 * d }

    override fun draw(c: Canvas) {
        val colour = v.textColors.getColorForState(v.drawableState, v.currentTextColor)
        word.color = colour; line.color = colour
        val gap = 8 * d
        val w = row.sumOf { width(it).toDouble() }.toFloat() + gap * (row.size - 1)
        val rowH = row.maxOf { if (it is Part.Icon) it.dp * d else 0f }
        val topH = if (top == null) 0f else (WORD_DP + 2) * d
        // All of it kept inside a narrow button
        val k = minOf(1f, (bounds.width() - 12 * d) / w, (bounds.height() - 8 * d) / (rowH + topH))
        c.save()
        c.translate(bounds.exactCenterX(), bounds.exactCenterY()); c.scale(k, k)
        val y = topH / 2
        if (top != null) c.drawText(top, 0f, -rowH / 2 + (word.textSize * .36f) - 2 * d, word)
        var x = -w / 2
        row.forEachIndexed { i, p ->
            val pw = width(p); val cx = x + pw / 2
            when (p) {
                is Part.Icon -> icons[i]!!.let { it.setTint(colour); it.setBounds((cx - pw / 2).toInt(), (y - pw / 2).toInt(), (cx + pw / 2).toInt(), (y + pw / 2).toInt()); it.draw(c) }
                is Part.Word -> c.drawText(p.text, cx, y - (word.ascent() + word.descent()) / 2, word)
                Part.Plus -> { c.drawLine(cx - pw / 2, y, cx + pw / 2, y, line); c.drawLine(cx, y - pw / 2, cx, y + pw / 2, line) }
                Part.Arrow -> {
                    val tip = cx + pw / 2; val h = 6 * d
                    c.drawLine(cx - pw / 2, y, tip, y, line); c.drawLine(tip - h, y - h, tip, y, line); c.drawLine(tip - h, y + h, tip, y, line)
                }
            }
            x += pw + gap
        }
        c.restore()
    }

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean { invalidateSelf(); return true }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT

    companion object {
        private const val WORD_DP = 26f

        /** [v] shows [row] (and [top] above) for [meaning], which it keeps as its description. Nothing done when it already does. */
        fun set(v: TextView, meaning: String, row: List<Part>, top: String? = null) {
            if (v.foreground is TileDrawing && v.contentDescription == meaning) return
            v.text = ""; v.contentDescription = meaning; v.foreground = TileDrawing(v, row, top)
        }
    }
}
