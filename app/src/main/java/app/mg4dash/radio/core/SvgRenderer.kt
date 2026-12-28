package app.mg4dash.radio.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import java.nio.charset.StandardCharsets

/** Android Canvas renderer for the pure-JVM [Svg] parser. */
object SvgRenderer {
    fun render(bytes: ByteArray, size: Int): Bitmap? {
        val xml = String(bytes, StandardCharsets.UTF_8)
        val svg = Svg.parse(xml) ?: return null
        if (svg.width <= 0f || svg.height <= 0f || svg.shapes.isEmpty()) return null
        val scale = size.toFloat() / maxOf(svg.width, svg.height)
        val w = maxOf(1, Math.round(svg.width * scale))
        val h = maxOf(1, Math.round(svg.height * scale))
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.scale(scale, scale)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        for (shape in svg.shapes) {
            val path = Path()
            if (shape.evenOdd) path.fillType = Path.FillType.EVEN_ODD
            for (op in shape.ops) {
                when (op[0].toInt()) {
                    0 -> path.moveTo(op[1], op[2])
                    1 -> path.lineTo(op[1], op[2])
                    2 -> path.cubicTo(op[1], op[2], op[3], op[4], op[5], op[6])
                    3 -> path.close()
                }
            }
            paint.color = shape.color
            canvas.drawPath(path, paint)
        }
        return bmp
    }
}
