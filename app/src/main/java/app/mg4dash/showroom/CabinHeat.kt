package app.mg4dash.showroom

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View

/**
 * Heated seats and steering wheel on the climate page's cabin picture (29/11, the redesign thread's images, validated
 * by the owner): white layers whose alpha is the heat, added in the heat colour (picture + alpha × colour × level), placed as
 * cabin_heat.json says in the tall 2400 × 1400 picture. Drawn over the picture, in the same box.
 */
class CabinHeat(context: Context) : View(context) {
    /** The layers' places, the wheel's touch outline, the colour and levels (cabin_heat.json). */
    class Spec(val wheel: RectF, val seatL: RectF, val seatR: RectF, val wheelTap: List<Pair<Float, Float>>,
               val colour: Int, val seatLevels: List<Float>, val wheelLevel: Float)

    companion object {
        const val WIDTH = 2400f
        const val HEIGHT = 1400f
        /** The seat pills' centres in the picture, both sides (the note's points). */
        val PILL_L = 690f to 1165f
        val PILL_R = 1710f to 1165f
        /** The wheel's hub (left-hand drive). */
        val HUB = 696f to 652f

        fun spec(context: Context, rhd: Boolean): Spec? = try {
            val j = org.json.JSONObject(context.assets.open("showroom/cabin_heat.json").bufferedReader().use { it.readText() })
            val side = j.getJSONObject(if (rhd) "r" else "l")
            fun rect(k: String) = side.getJSONArray(k).let { RectF(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(), it.getDouble(2).toFloat(), it.getDouble(3).toFloat()) }
            val tap = side.getJSONArray("wheel_tap").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { p -> p.getDouble(0).toFloat() to p.getDouble(1).toFloat() } } }
            val c = j.optJSONArray("heat_colour")?.let { Color.rgb(it.getInt(0), it.getInt(1), it.getInt(2)) } ?: Color.rgb(255, 122, 24)
            val levels = j.optJSONArray("seat_levels")?.let { a -> (0 until a.length()).map { a.getDouble(it).toFloat() } } ?: listOf(.36f, .62f, .92f)
            Spec(rect("wheel"), rect("seat_l"), rect("seat_r"), tap, c, levels, j.optDouble("wheel_level", .36).toFloat())
        } catch (e: Exception) { app.mg4dash.system.Log.w("Clim", "heat spec: ${e.message}"); null }

        /** The level's strength: seats 1 to 3, the wheel on or off. */
        internal fun seatStrength(spec: Spec, level: Int?): Float {
            if (level == null || level <= 0) return 0f
            val l = level.coerceAtMost(3)
            // [0, 1, 2, 3] by level, or [1, 2, 3]
            return spec.seatLevels.getOrElse(if (spec.seatLevels.size >= 4) l else l - 1) { 0f }
        }

        /** [x], [y] in picture pixels inside the wheel's outline (its hub included). */
        internal fun inWheel(spec: Spec, x: Float, y: Float): Boolean {
            val p = spec.wheelTap; var inside = false; var j = p.size - 1
            for (i in p.indices) {
                val (xi, yi) = p[i]; val (xj, yj) = p[j]
                if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
                j = i
            }
            return inside
        }
    }

    var spec: Spec? = null
        private set
    private var layers: Triple<Bitmap?, Bitmap?, Bitmap?> = Triple(null, null, null)
    private var loadedKey: String? = null

    /** Levels shown: left seat, right seat (0 to 3), wheel on. */
    var seatL = 0; var seatR = 0; var wheelOn = false
    /** The wheel touched: on or off. */
    var onWheel: (() -> Unit)? = null

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val dst = RectF()
    private var heatFilter: PorterDuffColorFilter? = null
    private var heatFilterColor = 0

    /** The layers of this side and theme ("l", "l_day", "r", "r_day"). Off the main thread. */
    fun load(key: String, rhd: Boolean): Triple<Bitmap?, Bitmap?, Bitmap?> {
        fun read(part: String) = try { context.assets.open("showroom/cabin_${key}_heat_$part.webp").use { BitmapFactory.decodeStream(it) } } catch (_: Exception) { null }
        return Triple(read("wheel"), read("seat_l"), read("seat_r"))
    }

    fun set(key: String, rhd: Boolean, bitmaps: Triple<Bitmap?, Bitmap?, Bitmap?>) {
        loadedKey = key; spec = spec(context, rhd); layers = bitmaps; invalidate()
    }

    fun loaded(key: String) = loadedKey == key

    override fun onDraw(canvas: Canvas) {
        val s = spec ?: return
        if (width <= 0) return
        val k = width / WIDTH
        if (heatFilter == null || heatFilterColor != s.colour) {
            heatFilterColor = s.colour
            heatFilter = PorterDuffColorFilter(s.colour, PorterDuff.Mode.SRC_IN)
        }
        paint.colorFilter = heatFilter
        fun layer(b: Bitmap?, r: RectF, strength: Float) {
            if (b == null || strength <= 0f) return
            paint.alpha = (strength * 255).toInt().coerceIn(0, 255)
            dst.set(r.left * k, r.top * k, r.right * k, r.bottom * k)
            canvas.drawBitmap(b, null, dst, paint)
        }
        layer(layers.second, s.seatL, seatStrength(s, seatL))
        layer(layers.third, s.seatR, seatStrength(s, seatR))
        layer(layers.first, s.wheel, if (wheelOn) s.wheelLevel else 0f)
    }

    /** Only a touch on the wheel (its outline, hub included) is taken; elsewhere it goes to what is below. */
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val s = spec ?: return false
        if (width <= 0) return false
        val k = width / WIDTH
        val inside = inWheel(s, e.x / k, e.y / k)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) return inside
        if (e.actionMasked == MotionEvent.ACTION_UP && inside) { performClick(); onWheel?.invoke() }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}

/**
 * A seat's pill: the seat, and three bars for its level (0 to 3). The same look as the climate page's airflow tags
 * (29/11): their height, their glass, [accent] when on, white when off.
 */
class SeatPill(context: Context, private val right: Boolean, private val accent: Int) : View(context) {
    var level = 0
        set(v) { if (field != v) { field = v; contentDescription = "$v"; invalidate() } }
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val off = 0xFFD5DCE8.toInt()
    private val seat = context.getDrawable(app.mg4dash.R.drawable.ic_seat_heat_0)!!.mutate()
    private val r = RectF()

    init { elevation = 4 * d }

    override fun onDraw(c: Canvas) {
        val on = level > 0
        val fg = if (on) accent else off
        val w = width.toFloat(); val h = height.toFloat()
        val sw = 2 * d
        r.set(sw / 2, sw / 2, w - sw / 2, h - sw / 2)
        p.style = Paint.Style.FILL; p.color = 0xB8090C12.toInt()
        c.drawRoundRect(r, h / 2, h / 2, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.color = if (on) accent else 0x33FFFFFF
        c.drawRoundRect(r, h / 2, h / 2, p)
        // The seat, facing the middle, as large as the tags' icons
        val ic = (36 * d).toInt(); val left = (w * .5f - ic - 6 * d).toInt(); val top = ((h - ic) / 2).toInt()
        seat.setTint(fg)
        c.save()
        if (right) c.scale(-1f, 1f, left + ic / 2f, h / 2)
        seat.setBounds(left, top, left + ic, top + ic); seat.draw(c)
        c.restore()
        // Three bars, growing
        p.style = Paint.Style.FILL
        val bw = 7 * d; val gap = 5 * d; val x0 = w * .5f + 6 * d; val base = h / 2 + ic / 2f - 2 * d
        for (i in 0 until 3) {
            val bh = (ic - 4 * d) * (.45f + .275f * i)
            p.color = if (i < level) accent else 0x4DFFFFFF
            r.set(x0 + i * (bw + gap), base - bh, x0 + i * (bw + gap) + bw, base)
            c.drawRoundRect(r, 2 * d, 2 * d, p)
        }
    }
}

/** The heated wheel's button at its hub (#242): the seats' glass, [accent] while it heats, white when off. */
class WheelPill(context: Context, private val accent: Int) : View(context) {
    var on = false
        set(v) { if (field != v) { field = v; isSelected = v; invalidate() } }
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val icon = context.getDrawable(app.mg4dash.R.drawable.ic_sc_wheel_heat)!!.mutate()

    init { elevation = 4 * d }

    override fun onDraw(c: Canvas) {
        val x = width / 2f; val y = height / 2f; val sw = 2 * d; val r = minOf(x, y) - sw / 2
        p.style = Paint.Style.FILL; p.color = 0xB8090C12.toInt(); c.drawCircle(x, y, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.color = if (on) accent else 0x33FFFFFF; c.drawCircle(x, y, r, p)
        val h = (20 * d).toInt()
        icon.setTint(if (on) accent else 0xFFD5DCE8.toInt())
        icon.setBounds(x.toInt() - h, y.toInt() - h, x.toInt() + h, y.toInt() + h); icon.draw(c)
    }
}
