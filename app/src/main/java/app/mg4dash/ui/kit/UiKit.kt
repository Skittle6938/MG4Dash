package app.mg4dash.ui.kit

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import kotlin.math.roundToInt

/**
 * Shared UI dimension, shape, and color utilities for MG4Dash v2.
 * Replaces 50+ duplicated file-local `dp()`, `roundedRect()`, and alpha/blend helpers.
 */
object UiKit {
    fun dp(context: Context, value: Number): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), context.resources.displayMetrics).roundToInt()

    fun dpF(context: Context, value: Number): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), context.resources.displayMetrics)

    fun roundedRect(
        fillColor: Int,
        radiusPx: Float,
        strokeColor: Int = Color.TRANSPARENT,
        strokeWidthPx: Int = 0,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusPx
        setColor(fillColor)
        if (strokeWidthPx > 0 && strokeColor != Color.TRANSPARENT) {
            setStroke(strokeWidthPx, strokeColor)
        }
    }

    fun withAlpha(color: Int, alpha: Float): Int {
        val a = (Color.alpha(color) * alpha.coerceIn(0f, 1f)).roundToInt()
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    fun blend(from: Int, to: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        return Color.argb(
            (Color.alpha(from) * inv + Color.alpha(to) * t).roundToInt(),
            (Color.red(from) * inv + Color.red(to) * t).roundToInt(),
            (Color.green(from) * inv + Color.green(to) * t).roundToInt(),
            (Color.blue(from) * inv + Color.blue(to) * t).roundToInt(),
        )
    }
}
