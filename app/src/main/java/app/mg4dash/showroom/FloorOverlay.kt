package app.mg4dash.showroom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.View

/**
 * The car's floor over the whole Vehicle page (05/12): under the page's content, so it goes on under the driving
 * tiles on the left (and the column on the right) and fades by itself, never cut at the car's stage. The headlights'
 * pool is drawn over it, then the car, then the tiles. The page's [car] draws no floor of its own.
 */
class FloorOverlay(context: Context, private val car: CarImage) : View(context) {
    private val at = IntArray(2); private val mine = IntArray(2)
    private val tmpBox = RectF()
    private val lastBox = RectF()
    private var lastW = -1; private var lastH = -1
    private var lastView: PaintShop.View? = null
    private var lastLight = false; private var lastHex = 0
    private var bitmap: Bitmap? = null

    init {
        isClickable = false; isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        car.floor = false
        car.onShown = { post { invalidate() } }
        car.followers.add(this)
    }

    private val fade = android.graphics.Paint()

    override fun onDraw(c: Canvas) {
        val cfg = car.shown ?: return
        // Only with the car, appearing with it (07/12): never a floor waiting for its car
        val a = car.appear()
        if (a <= 0f) return
        val m = PaintShop.meta(context)[cfg.view] ?: return
        if (car.box.isEmpty || width <= 0 || height <= 0) return
        car.getLocationInWindow(at); getLocationInWindow(mine)
        tmpBox.set(car.box)
        tmpBox.offset((at[0] - mine[0]).toFloat(), (at[1] - mine[1]).toFloat())
        val hex = cfg.paint.hex and 0xFFFFFF
        if (width != lastW || height != lastH || tmpBox != lastBox || cfg.view != lastView || car.light != lastLight || hex != lastHex) {
            lastW = width; lastH = height; lastBox.set(tmpBox); lastView = cfg.view; lastLight = car.light; lastHex = hex
            bitmap = CarFloor.layer(cfg.view, tmpBox, m.w, width, height, car.light, cfg.paint.hex, fade = false)
        }
        fade.alpha = (a * 255).toInt()
        bitmap?.let { c.drawBitmap(it, 0f, 0f, fade) }
    }
}
