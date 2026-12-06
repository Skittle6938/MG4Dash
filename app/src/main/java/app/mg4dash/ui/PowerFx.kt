package app.mg4dash.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import app.mg4dash.R
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * "Full power" animation of the live Power widget: above 80 % of the model's maximum
 * power, lightning, flames or the jump to light speed, then the peak reached (kW and hp) shown
 * until 10 s after the last pass above the threshold. Drawn in the overlay of the
 * widget's card: over its content, without touching the layout.
 */
class PowerFx(private val context: Context) : Drawable() {
    companion object {
        const val NONE = 0; const val LIGHTNING = 2; const val FLAMES = 3
        /** Jump to light speed: stars stretched into streaks from the screen's centre. Not 1: the old removed rocket. */
        const val HYPERSPACE = 5
        /** Style played for a setting: random between the three; an old removed choice counts as "random". */
        fun pick(setting: Int): Int = when (setting) {
            NONE, LIGHTNING, FLAMES, HYPERSPACE -> setting
            else -> listOf(LIGHTNING, FLAMES, HYPERSPACE).random()
        }
        /** Settings choice only: one of the three animations, drawn at each trigger. */
        const val RANDOM = 4
        /** The animations that can be ticked, in the settings' order. */
        val STYLES = listOf(LIGHTNING, FLAMES, HYPERSPACE)
        /** The old single choice as a set: random = all three, one = itself, none = none. */
        fun fromSetting(setting: Int): Set<Int> = when (setting) {
            NONE -> emptySet()
            LIGHTNING, FLAMES, HYPERSPACE -> setOf(setting)
            else -> STYLES.toSet()
        }
        /** Style played for the ticked ones: one of them drawn, never another; none ticked: none. */
        fun pick(ticked: Set<Int>): Int = ticked.filter { it in STYLES }.randomOrNull() ?: NONE
        const val HOLD_MS = 10_000L
        private const val FADE_MS = 700L
        private const val MAX_STARS = 280
        private const val CHARGE_MS = 300L
        private const val FLASH_MS = 260L
        private const val SHAKE_MS = 420L
        /** Horsepower (DIN hp) of a power in kW. */
        fun hp(kw: Float) = Math.round(kw * 1.35962f)
    }

    var style = FLAMES
    /** Called when the peak badge appears (true) or disappears (false): the host hides its text underneath. */
    var onBadge: ((Boolean) -> Unit)? = null
    /** Edge rounding: that of the cards, 0 when the animation covers the whole screen. */
    var corner = 20 * context.resources.displayMetrics.density
    /**
     * The peak badge at the top centre of the whole screen, twice its former size, under the animation, in the
     * animation's colour with a light effect of its own (06/12, owner); false: under the widget, as before (the
     * settings' small preview).
     */
    var topBadge = true
    /** View shaken at the jump to light speed (the screen's content; the animation itself stays stable). */
    var shake: View? = null

    private fun shakeBy(amp: Float) {
        val v = shake ?: return
        if (amp <= 0f) { if (v.translationX != 0f || v.translationY != 0f) { v.translationX = 0f; v.translationY = 0f }; return }
        v.translationX = (rnd.nextFloat() * 2f - 1f) * amp
        v.translationY = (rnd.nextFloat() * 2f - 1f) * amp * 0.7f
    }

    private val d = context.resources.displayMetrics.density
    private val sp = context.resources.displayMetrics.scaledDensity
    private fun col(res: Int) = Themes.color(context, res)
    private val cAction = col(R.color.accent_action)
    private val cCold = col(R.color.accent_cold)
    private val cHeat = col(R.color.accent_heat)
    private val cDanger = col(R.color.accent_danger)
    private val cSub = col(R.color.text_sub)
    private val cPanel = col(R.color.button_idle)
    private val cText = col(R.color.text_value)

    // Geometry, in card coordinates (place())
    private val badgeArea = RectF()
    private var barY = 0f
    private var barX0 = 0f; private var barZero = 0f; private var barX1 = 0f; private var barMax = 140f
    private fun barX(kw: Float) = barZero + (barX1 - barZero) * (kw / barMax).coerceIn(0f, 1f)

    private var active = false
    private var record = 0f            // peak of the sequence
    private var shown = 0f             // displayed counter, rises towards the peak
    private var eventAt = 0L           // last start / new record
    private var lastAbove = 0L
    private var heat = 0f; private var heatTarget = 0f   // flame intensity
    private var lastFrame = 0L
    private val rnd = java.util.Random()  // mobsf-ignore: android_kotlin_insecure_random (drawing only)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); textAlign = Paint.Align.LEFT
    }
    private val path = Path()
    private val clip = Path()
    private val r = RectF()

    private var host: View? = null; private var hBar: PowerBar? = null; private var hUnder: View? = null

    /**
     * Attaches the animation: [host] is the view whose overlay draws it (the widget's card, or the whole
     * window for lightning and flames), [bar] the power bar, [under] the badge's area.
     * Geometry is reread at each frame: the widget may have just been built.
     */
    fun attach(host: View, bar: PowerBar, under: View) { this.host = host; hBar = bar; hUnder = under; invalidateSelf() }

    private fun relayout() { val h = host; val b = hBar; val u = hUnder; if (h != null && b != null && u != null) place(h, b, u) }

    private fun place(card: View, bar: PowerBar, under: View) {
        setBounds(0, 0, card.width, card.height)
        val c = IntArray(2); card.getLocationInWindow(c)
        val p = IntArray(2); bar.getLocationInWindow(p)
        val u = IntArray(2); under.getLocationInWindow(u)
        val bx = (p[0] - c[0]).toFloat(); val by = (p[1] - c[1]).toFloat()
        barX0 = bx + bar.xAt(-bar.maxRegenKw); barZero = bx + bar.xAt(0f); barX1 = bx + bar.xAt(bar.maxDrawKw)
        barMax = bar.maxDrawKw; barY = by + bar.barCenterY()
        badgeArea.set((u[0] - c[0]).toFloat(), (u[1] - c[1]).toFloat(), (u[0] - c[0] + under.width).toFloat(), (u[1] - c[1] + under.height).toFloat())
        topInset = if (card.rootView === card) (card.rootWindowInsets?.systemWindowInsetTop ?: 0).toFloat() else 0f
    }

    /** Height of a system bar drawn over the top of the window (the top badge goes under it). */
    private var topInset = 0f

    /** Sound of the animation (whoosh, crackle or fire, see [FxSound]; off in the settings preview). */
    var sound = true
    private var lastSoundAt = 0L

    /** New measurement: triggers, restarts (new record) or lets the animation fall. */
    fun update(kw: Float, threshold: Float, peakKw: Float) {
        val now = SystemClock.uptimeMillis()
        if (style == NONE) { if (active) stop(); return }
        pushing = kw >= threshold
        if (kw >= threshold) {
            heatTarget = 0.45f + 0.55f * ((kw - threshold) / (peakKw - threshold).coerceAtLeast(1f)).coerceIn(0f, 1f)
            if (!active) {
                active = true; record = kw; shown = threshold; eventAt = now; lastAbove = now; lastFrame = 0L
                clearParticles(); jumpAt = now; strike(now)
                if (style == HYPERSPACE) light = Themes.isLight(context)
                if (sound) { lastSoundAt = now; FxSound.play(context, style) }
                onBadge?.invoke(true)
            } else if (kw > record + 0.5f) {
                record = kw; eventAt = now; strike(now)
                // A new lightning strike crackles again, at most once per strike
                if (sound && style == LIGHTNING && now - lastSoundAt > STRIKE_MS) { lastSoundAt = now; FxSound.play(context, style) }
            }
            lastAbove = now
        } else {
            heatTarget = 0.15f
            // End also with no frame drawn (screen off, app in the background)
            if (active && now > endAt() + FADE_MS) { stop(); return }
        }
        invalidateSelf()
    }

    /** End of the animation: 10 s after the last pass at the threshold. */
    private fun endAt(): Long = lastAbove + HOLD_MS

    fun stop() {
        shakeBy(0f)
        if (active) { active = false; onBadge?.invoke(false) }
        clearParticles(); invalidateSelf()
    }

    val isActive get() = active

    override fun draw(canvas: Canvas) {
        if (!active) return
        relayout()
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1000f).coerceIn(0f, 0.05f)
        lastFrame = now
        val end = endAt()
        if (now > end + FADE_MS) { stop(); return }
        val alpha = if (now > end) 1f - (now - end).toFloat() / FADE_MS else 1f
        shown += (record - shown) * (1f - exp(-dt * 5f))
        if (record - shown < 0.05f) shown = record
        heat += (heatTarget - heat) * (1f - exp(-dt * (if (heatTarget > heat) 6f else 0.6f)))

        val b = bounds
        canvas.save()
        clip.reset(); r.set(b); clip.addRoundRect(r, corner, corner, Path.Direction.CW)
        canvas.clipPath(clip)
        val layer = if (alpha < 1f) canvas.saveLayerAlpha(r, (alpha * 255).toInt()) else -1
        when (style) {
            LIGHTNING -> drawLightningScene(canvas, now, dt)
            FLAMES -> drawFlameScene(canvas, now, dt)
            HYPERSPACE -> drawHyperScene(canvas, now, dt)
        }
        if (layer >= 0) canvas.restoreToCount(layer)
        canvas.restore()
        invalidateSelf()   // image suivante
    }

    // ── Peak badge ────────────────────────────────────────────────────────

    private var peakKw = -1
    private var peakStr = ""
    /** The peak's text, rebuilt only when its whole kW change (not at each frame). */
    private fun peakText(): String {
        val kw = Math.round(shown)
        if (kw != peakKw) { peakKw = kw; peakStr = context.getString(R.string.fx_peak,
            String.format(Locale.getDefault(), "%d", kw), hp(kw.toFloat()).toString()) }
        return peakStr
    }

    /** Dark peak chip; [revealX]: text visible up to this x position (the rocket writes it). */
    private fun drawBadge(c: Canvas, x: Float, cy: Float, w: Float, h: Float, accent: Int, text: String, textX: Float, revealX: Float = Float.MAX_VALUE) {
        r.set(x, cy - h / 2f, x + w, cy + h / 2f)
        paint.shader = null; paint.style = Paint.Style.FILL
        paint.color = cPanel; paint.alpha = 225; c.drawRoundRect(r, h / 2f, h / 2f, paint)
        stroke.color = accent; stroke.alpha = 200; stroke.strokeWidth = 1.5f * d; c.drawRoundRect(r, h / 2f, h / 2f, stroke)
        c.save()
        c.clipRect(x, cy - h, minOf(revealX, x + w), cy + h)
        textPaint.color = accent; textPaint.alpha = 255
        c.drawText(text, textX, cy - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
        c.restore()
    }

    private fun sizeText() { textPaint.textSize = (badgeArea.height() * 0.5f).coerceIn(18 * sp, 26 * sp) }

    private fun badgeSize(text: String, icon: Float): Pair<Float, Float> {
        val h = textPaint.textSize * 1.75f
        return Pair(textPaint.measureText(text) + icon + h * 0.9f, h)
    }

    // ── The peak badge at the top of the screen (06/12, owner) ──

    /** Where the top badge is (for the lightning's aftershock, which ends on it). */
    private val top = RectF()
    private val outline = Path()
    private val measure = android.graphics.PathMeasure()
    private val seg = Path()
    /** The top badge's chip stays dark in both themes: orange, blue and white read on it (06/12, owner). */
    private val cNight = 0xFF0E1420.toInt()
    private val sheenShader = LinearGradient(-1f, 0f, 1f, 0f, intArrayOf(0x00FFFFFF, 0x55FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
    private val sheenMatrix = android.graphics.Matrix()

    /**
     * The peak at the top centre of the screen, its text twice the former size, drawn first: the animation passes over
     * it. Orange for the flames, blue for the lightning, white for the light, each with a light effect of its own.
     */
    private fun drawTopBadge(c: Canvas, now: Long, st: Int) {
        val b = bounds
        textPaint.textSize = 2f * (if (badgeArea.height() > 0f) (badgeArea.height() * 0.5f).coerceIn(18 * sp, 26 * sp) else 22 * sp)
        val text = peakText()
        // Never wider than 80 % of the screen (narrow window, large font), never under 20 sp
        val fit = b.width() * 0.8f / (textPaint.measureText(text) * 1.6f + textPaint.textSize * 1.7f)
        if (fit < 1f) textPaint.textSize = (textPaint.textSize * fit).coerceAtLeast(20 * sp)
        val icon = textPaint.textSize * 0.9f
        // A little room between the symbol and the text, at this size
        val bh = textPaint.textSize * 1.75f
        val bw = textPaint.measureText(text) + icon * 1.25f + bh * 0.9f
        // Under the system bar when the window draws behind it
        val x = b.exactCenterX() - bw / 2f; val y = b.top + topInset + 14 * d
        top.set(x, y, x + bw, y + bh)
        val cy = top.centerY(); val rad = bh / 2f
        val accent = when (st) { FLAMES -> cHeat; LIGHTNING -> cCold; else -> 0xFFFFFFFF.toInt() }
        // Under it, a soft glow in its colour
        val glow = 0.75f + 0.25f * sin(now / 260.0).toFloat()
        stroke.shader = null; stroke.color = accent
        stroke.alpha = (if (st == HYPERSPACE) 70 else 55 * glow).toInt(); stroke.strokeWidth = 14 * d
        c.drawRoundRect(top, rad, rad, stroke)
        // The chip: dark in both themes
        paint.shader = null; paint.style = Paint.Style.FILL
        paint.color = cNight; paint.alpha = 235
        c.drawRoundRect(top, rad, rad, paint)
        stroke.color = accent; stroke.alpha = 220; stroke.strokeWidth = 2.5f * d
        c.drawRoundRect(top, rad, rad, stroke)
        when (st) {
            FLAMES -> embers(c, now, accent)
            LIGHTNING -> arc(c, now)
            else -> sheen(c, now)
        }
        textPaint.color = accent; textPaint.alpha = 255
        val tx = x + bh * 0.45f + icon * 1.25f
        c.drawText(text, tx, cy - (textPaint.descent() + textPaint.ascent()) / 2f, textPaint)
        when (st) {
            FLAMES -> iconFlame(c, x + bh * 0.45f, cy, icon)
            LIGHTNING -> iconBolt(c, x + bh * 0.45f, cy, icon, accent)
            else -> iconStar(c, x + bh * 0.45f, cy, icon, accent)
        }
    }

    /** Flames: the edge flickers like embers and a few sparks rise from the top of the chip. */
    private fun embers(c: Canvas, now: Long, accent: Int) {
        val rad = top.height() / 2f
        stroke.color = 0xFFFFE082.toInt(); stroke.alpha = 90 + rnd.nextInt(90); stroke.strokeWidth = 1.2f * d
        r.set(top); r.inset(3 * d, 3 * d); c.drawRoundRect(r, rad, rad, stroke)
        paint.shader = null
        for (i in 0 until 7) {
            val k = ((now / 1400f) + i / 7f) % 1f
            val fx = top.left + top.width() * (0.12f + 0.76f * ((i * 0.618f) % 1f)) + sin(now / 300.0 + i).toFloat() * 5 * d
            val fy = top.top - k * top.height() * 0.9f
            paint.color = if (i % 2 == 0) 0xFFFFE082.toInt() else accent; paint.alpha = ((1f - k) * 210).toInt()
            c.drawCircle(fx, fy, (2.6f - k * 1.4f) * d, paint)
        }
    }

    /** Lightning: a thin bright arc runs round the chip's edge. */
    private fun arc(c: Canvas, now: Long) {
        val rad = top.height() / 2f
        outline.reset(); outline.addRoundRect(top, rad, rad, Path.Direction.CW)
        measure.setPath(outline, true)
        val len = measure.length
        if (len <= 0f) return
        val at = (now % 1100L) / 1100f * len
        val l = len * 0.16f
        seg.reset()
        if (at + l <= len) measure.getSegment(at, at + l, seg, true)
        else { measure.getSegment(at, len, seg, true); measure.getSegment(0f, at + l - len, seg, true) }
        stroke.shader = null
        stroke.color = cCold; stroke.alpha = 150; stroke.strokeWidth = 7 * d; c.drawPath(seg, stroke)
        stroke.color = 0xFFFFFFFF.toInt(); stroke.alpha = 255; stroke.strokeWidth = 2 * d; c.drawPath(seg, stroke)
    }

    /** Light: a white streak sweeps across the chip now and then. */
    private fun sheen(c: Canvas, now: Long) {
        val k = (now % 1800L) / 1800f
        if (k > 0.55f) return
        val rad = top.height() / 2f
        c.save()
        outline.reset(); outline.addRoundRect(top, rad, rad, Path.Direction.CW); c.clipPath(outline)
        val x = top.left - top.height() + (top.width() + 2 * top.height()) * (k / 0.55f)
        sheenMatrix.setScale(top.height(), 1f); sheenMatrix.postTranslate(x, 0f)
        sheenShader.setLocalMatrix(sheenMatrix); paint.shader = sheenShader
        c.drawRect(x - top.height(), top.top, x + top.height(), top.bottom, paint)
        paint.shader = null
        c.restore()
    }

    // ── Lightning: crosses the whole card through the peak on the bar, flash, then crackles ──

    private val bolt = ArrayList<FloatArray>()     // segments of the main bolt and its branches
    private var boltSeed = 0L
    private var nextAftershock = 0L
    private class Crackle(val pts: FloatArray, val until: Long)
    private val crackles = ArrayList<Crackle>()

    private fun jagged(x0: Float, y0: Float, x1: Float, y1: Float, disp: Float, depth: Int, out: ArrayList<Float>) {
        if (depth == 0) { out.add(x1); out.add(y1); return }
        val mx = (x0 + x1) / 2f + (rnd.nextFloat() - 0.5f) * disp * 0.4f
        val my = (y0 + y1) / 2f + (rnd.nextFloat() - 0.5f) * disp
        jagged(x0, y0, mx, my, disp / 2f, depth - 1, out)
        jagged(mx, my, x1, y1, disp / 2f, depth - 1, out)
    }

    private fun buildBolt() {
        bolt.clear()
        val b = bounds
        val px = barX(record); val py = barY
        val main = ArrayList<Float>()
        val sx = b.left + b.width() * (0.02f + rnd.nextFloat() * 0.12f)
        main.add(sx); main.add(b.top.toFloat())
        jagged(sx, b.top.toFloat(), px, py, b.height() * 0.7f, 5, main)
        jagged(px, py, b.right - b.width() * rnd.nextFloat() * 0.1f, b.bottom.toFloat(), b.height() * 0.7f, 5, main)
        bolt.add(main.toFloatArray())
        // Branches downwards
        repeat(3) {
            val i = (2 + rnd.nextInt(main.size / 2 - 4)) * 2
            val bx = main[i]; val by = main[i + 1]
            val br = ArrayList<Float>(); br.add(bx); br.add(by)
            jagged(bx, by, bx + (rnd.nextFloat() - 0.3f) * b.width() * 0.2f, by + b.height() * (0.15f + rnd.nextFloat() * 0.25f), b.height() * 0.15f, 3, br)
            bolt.add(br.toFloatArray())
        }
    }

    private fun drawPoly(c: Canvas, pts: FloatArray, color: Int, alpha: Int, width: Float) {
        path.reset(); path.moveTo(pts[0], pts[1])
        var i = 2; while (i < pts.size) { path.lineTo(pts[i], pts[i + 1]); i += 2 }
        stroke.color = color; stroke.alpha = alpha; stroke.strokeWidth = width
        c.drawPath(path, stroke)
    }

    private fun drawBoltSet(c: Canvas, a: Float, scale: Float) {
        bolt.forEachIndexed { k, pts ->
            val w = if (k == 0) 1f else 0.55f
            // Wider and brighter than at first (14/11): seen at a glance on the car's screen
            drawPoly(c, pts, cCold, (55 * a).toInt(), 38 * d * w * scale)
            drawPoly(c, pts, cCold, (140 * a).toInt(), 15 * d * w * scale)
            drawPoly(c, pts, 0xFFFFFFFF.toInt(), (255 * a).toInt(), 4.8f * d * w * scale)
        }
    }

    /** Length of the lightning strike (3 bursts): 650 ms, longer than the first 450 ms (14/11). */
    private val STRIKE_MS = 650L

    private fun drawLightningScene(c: Canvas, now: Long, dt: Float) {
        val b = bounds
        val t = now - eventAt
        if (topBadge) drawTopBadge(c, now, LIGHTNING)
        // Lightning strike: 3 bursts in STRIKE_MS, new shape at each burst, flash of the whole card
        if (t < STRIKE_MS) {
            val burst = STRIKE_MS / 3
            val flick = (t / burst)
            if (flick != boltSeed || bolt.isEmpty()) { boltSeed = flick; buildBolt() }
            val a = 1f - (t % burst) / (burst * 1.45f)
            paint.shader = null; paint.color = 0xFFFFFFFF.toInt(); paint.alpha = ((1f - t / STRIKE_MS.toFloat()) * 120).toInt()
            c.drawRect(b, paint)
            paint.color = cCold; paint.alpha = ((1f - t / STRIKE_MS.toFloat()) * 60).toInt(); c.drawRect(b, paint)
            drawBoltSet(c, a, 1f)
            nextAftershock = now + 2500
        } else if (now >= nextAftershock) {
            // Aftershock: a small bolt from the bar's peak to the badge
            if (now - nextAftershock < 220) {
                if (crackles.isEmpty() || crackles.last().until < nextAftershock) {
                    val pts = ArrayList<Float>(); val px = barX(record)
                    pts.add(px); pts.add(barY)
                    val tx = if (topBadge) top.centerX() else badgeArea.centerX(); val ty = if (topBadge) top.bottom else badgeArea.centerY()
                    val tw = if (topBadge) top.width() else badgeArea.width(); val th = if (topBadge) top.height() else badgeArea.height()
                    jagged(px, barY, tx + (rnd.nextFloat() - 0.5f) * tw * 0.3f, ty, th, 4, pts)
                    crackles.add(Crackle(pts.toFloatArray(), nextAftershock + 220))
                }
            } else nextAftershock = now + 2500 + rnd.nextInt(1500)
        }
        if (topBadge) {
            crackles.removeAll { it.until < now }
            for (k in crackles) { drawPoly(c, k.pts, cCold, 130, 7 * d); drawPoly(c, k.pts, 0xFFFFFFFF.toInt(), 255, 2f * d) }
            return
        }
        sizeText()
        val text = peakText()
        val icon = textPaint.textSize * 0.9f
        val (bw, bh) = badgeSize(text, icon)
        val bx = badgeArea.centerX() - bw / 2f; val cy = badgeArea.centerY()
        // Crackling around the badge
        if (t > 300 && rnd.nextFloat() < dt * 9f && crackles.count { it.until > now } < 3) {
            val side = rnd.nextInt(4)
            val px = bx + rnd.nextFloat() * bw; val py = cy + (if (side % 2 == 0) -bh / 2f else bh / 2f)
            val pts = ArrayList<Float>(); pts.add(px); pts.add(py)
            jagged(px, py, px + (rnd.nextFloat() - 0.5f) * 30 * d, py + (if (side % 2 == 0) -1 else 1) * (6 + rnd.nextFloat() * 12) * d, 10 * d, 3, pts)
            crackles.add(Crackle(pts.toFloatArray(), now + 90 + rnd.nextInt(80)))
        }
        crackles.removeAll { it.until < now }
        drawBadge(c, bx, cy, bw, bh, cCold, text, bx + bh * 0.45f + icon)
        for (k in crackles) { drawPoly(c, k.pts, cCold, 130, 7 * d); drawPoly(c, k.pts, 0xFFFFFFFF.toInt(), 255, 2f * d) }
        // Small bolt in front of the text
        iconBolt(c, bx + bh * 0.45f, cy, icon, cCold)
    }

    private fun iconBolt(c: Canvas, ix: Float, cy: Float, s: Float, color: Int) {
        path.reset()
        path.moveTo(ix + s * 0.55f, cy - s * 0.6f); path.lineTo(ix + s * 0.1f, cy + s * 0.08f); path.lineTo(ix + s * 0.42f, cy + s * 0.08f)
        path.lineTo(ix + s * 0.25f, cy + s * 0.6f); path.lineTo(ix + s * 0.78f, cy - s * 0.12f); path.lineTo(ix + s * 0.45f, cy - s * 0.12f); path.close()
        paint.shader = null; paint.color = color; paint.alpha = 255; c.drawPath(path, paint)
    }

    // ── Flames: fire across the widget's full width, higher when pushing, embers and glowing edge ──

    private class Flame(var x: Float, var y: Float, var vy: Float, val r0: Float, var age: Float, val life: Float, val phase: Float, val ember: Boolean)
    private val flames = ArrayList<Flame>()
    private val sprites by lazy {
        intArrayOf(0xFFFFF3B0.toInt(), cHeat, cDanger, 0xFF5A1A10.toInt()).map { color ->
            val s = 64
            Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888).also { bm ->
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                p.shader = RadialGradient(s / 2f, s / 2f, s / 2f, intArrayOf(color, color and 0x00FFFFFF or 0x88000000.toInt(), color and 0x00FFFFFF), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
                Canvas(bm).drawCircle(s / 2f, s / 2f, s / 2f, p)
            }
        }
    }
    private val add = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val src = Rect(0, 0, 64, 64)

    private fun drawFlameScene(c: Canvas, now: Long, dt: Float) {
        val b = bounds
        if (topBadge) drawTopBadge(c, now, FLAMES)
        val burst = ((900 - (now - eventAt)) / 900f).coerceIn(0f, 1f)   // burst at the start and at each record
        val power = (heat + burst * 0.6f).coerceAtMost(1.4f)
        // Bottom glow and glowing edge
        paint.shader = LinearGradient(0f, b.bottom.toFloat(), 0f, b.top + b.height() * 0.35f,
            intArrayOf(cDanger and 0x00FFFFFF or ((110 * power.coerceAtMost(1f)).toInt() shl 24), 0), null, Shader.TileMode.CLAMP)
        c.drawRect(b, paint); paint.shader = null
        val pulse = 0.75f + 0.25f * sin(now / 180.0).toFloat()
        r.set(b); r.inset(1.5f * d, 1.5f * d)
        stroke.color = cHeat; stroke.alpha = (90 * pulse * power.coerceAtMost(1f)).toInt(); stroke.strokeWidth = 9 * d; c.drawRoundRect(r, corner, corner, stroke)
        stroke.alpha = (220 * pulse * power.coerceAtMost(1f)).toInt(); stroke.strokeWidth = 2.5f * d; c.drawRoundRect(r, corner, corner, stroke)
        // New flames at the foot of the widget (or screen), embers rising to the top
        val area = (b.width() / (600 * d)).coerceIn(1f, 4f)
        var n = (60f + 380f * power) * dt * area
        while (n > 0f) {
            if (n >= 1f || rnd.nextFloat() < n) {
                val ember = rnd.nextFloat() < 0.08f
                flames.add(Flame(b.left + rnd.nextFloat() * b.width(), b.bottom + 6 * d,
                    -(b.height() * (0.45f + rnd.nextFloat() * 0.6f) * (0.5f + power)) * (if (ember) 1.3f else 1f),
                    (if (ember) 2.2f else (10f + rnd.nextFloat() * 12f) * (0.8f + 0.25f * area)) * d * (0.7f + power * 0.4f), 0f,
                    if (ember) 1.6f + rnd.nextFloat() else 0.55f + rnd.nextFloat() * 0.5f, rnd.nextFloat() * 6.28f, ember))
            }
            n -= 1f
        }
        val it = flames.iterator()
        while (it.hasNext()) {
            val f = it.next()
            f.age += dt; f.y += f.vy * dt
            f.x += sin(f.phase + f.age * 7f) * (if (f.ember) 30f else 18f) * d * dt
            if (f.age >= f.life) it.remove()
        }
        while (flames.size > 360 * area) flames.removeAt(0)
        for (f in flames) {
            val k = f.age / f.life
            if (f.ember) {
                paint.color = 0xFFFFE082.toInt(); paint.alpha = ((1f - k) * (180 + rnd.nextInt(75))).toInt()
                c.drawCircle(f.x, f.y, f.r0, paint)
            } else {
                val sprite = sprites[when { k < 0.18f -> 0; k < 0.45f -> 1; k < 0.75f -> 2; else -> 3 }]
                val rad = f.r0 * (1f - k * 0.55f)
                add.alpha = ((1f - k) * 200).toInt()
                r.set(f.x - rad, f.y - rad * 2.1f, f.x + rad, f.y + rad * 1.2f)
                c.drawBitmap(sprite, src, r, add)
            }
        }
        if (topBadge) return
        sizeText()
        val text = peakText()
        val icon = textPaint.textSize * 0.9f
        val (bw, bh) = badgeSize(text, icon)
        val bx = badgeArea.centerX() - bw / 2f; val cy = badgeArea.centerY()
        drawBadge(c, bx, cy, bw, bh, cHeat, text, bx + bh * 0.45f + icon)
        iconFlame(c, bx + bh * 0.45f, cy, icon)
    }

    private fun iconFlame(c: Canvas, x: Float, cy: Float, icon: Float) {
        // Small flame in front of the text
        val ix = x + icon * 0.42f; val s = icon * 0.5f
        val fk = 0.92f + rnd.nextFloat() * 0.12f
        path.reset()
        path.moveTo(ix, cy - s * 1.1f * fk)
        path.cubicTo(ix + s * 0.9f, cy - s * 0.2f, ix + s * 0.8f, cy + s * 0.9f, ix, cy + s * 0.9f)
        path.cubicTo(ix - s * 0.8f, cy + s * 0.9f, ix - s * 0.9f, cy - s * 0.1f, ix, cy - s * 1.1f * fk)
        paint.color = cDanger; paint.alpha = 255; c.drawPath(path, paint)
        paint.color = 0xFFFFE082.toInt(); c.drawCircle(ix, cy + s * 0.4f, s * 0.38f, paint)
    }

    // ── Light speed: dark veil, stars stretched into streaks from the centre, faster with the power ──

    private var pushing = false
    private var light = false
    private var starN = 0
    private val sx = FloatArray(MAX_STARS); private val sy = FloatArray(MAX_STARS); private val sz = FloatArray(MAX_STARS)
    /** Streaks by depth (far, mid, near), drawn in one call each: x0, y0, x1, y1. */
    private val lines = Array(3) { FloatArray(MAX_STARS * 4) }
    private val lineN = IntArray(3)
    private val widths = floatArrayOf(1.3f, 2.1f, 3.2f)
    private val alphas = intArrayOf(130, 200, 255)
    private var warp = 0f              // star speed, depth per second
    private var veil = 0f              // dark veil, 0..1
    private var flashAt = 0L
    private var shaking = false

    private fun spawnStar(i: Int, aspect: Float, far: Boolean) {
        // Never in the middle: the streaks pass on the sides, the centre stays clear
        var x: Float; var y: Float
        do { x = (rnd.nextFloat() * 2f - 1f) * aspect; y = rnd.nextFloat() * 2f - 1f } while (x * x / (aspect * 0.5f) + y * y < 0.09f)
        sx[i] = x; sy[i] = y
        sz[i] = if (far) 0.75f + rnd.nextFloat() * 0.25f else 0.12f + rnd.nextFloat() * 0.88f
    }

    private fun drawHyperScene(c: Canvas, now: Long, dt: Float) {
        val b = bounds
        val w = b.width().toFloat(); val h = b.height().toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = b.exactCenterX(); val cy = b.exactCenterY()
        val aspect = w / h
        val area = (b.width() / (600 * d)).coerceIn(1f, 4f)
        val n = (70 * area).toInt().coerceAtMost(MAX_STARS)
        if (starN != n) { for (i in starN until n) spawnStar(i, aspect, false); starN = n }
        val sinceStart = now - jumpAt
        // Speed: almost still while it charges (0.3 s), then the jump; follows the power, slows down on release
        val target = when {
            sinceStart < CHARGE_MS -> 0.04f
            pushing -> 1.4f + 2.2f * heat
            else -> 0.05f
        }
        val rate = if (target > warp) 3.5f else 1.6f
        warp += (target - warp) * (1f - exp(-dt * rate))
        // Veil: darker in light mode, to make the stars stand out over a white screen
        val veilTarget = if (pushing || warp > 0.3f) 1f else 0f
        veil += (veilTarget - veil) * (1f - exp(-dt * (if (veilTarget > veil) 8f else 1.6f)))
        if (veil < 0.01f && !pushing) veil = 0f
        // The peak badge behind the whole animation (14/11 and 15/11): drawn first, under the dark veil and the
        // stars, so it only shows clearly once the jump is over and the veil goes
        if (topBadge) drawTopBadge(c, now, HYPERSPACE) else drawHyperBadge(c)
        drawHyperRest(c, now, dt, b, w, h, cx, cy, aspect, sinceStart)
    }

    private fun drawHyperBadge(c: Canvas) {
        sizeText()
        val text = peakText()
        val icon = textPaint.textSize * 0.9f
        val (bw, bh) = badgeSize(text, icon)
        val bx = badgeArea.centerX() - bw / 2f; val by = badgeArea.centerY()
        drawBadge(c, bx, by, bw, bh, cCold, text, bx + bh * 0.45f + icon)
        // Small shooting star in front of the text
        val ix = bx + bh * 0.45f; val s = icon
        stroke.color = cCold; stroke.strokeWidth = 2f * d
        for (j in 0..2) {
            stroke.alpha = 255 - j * 70
            val yy = by + (j - 1) * s * 0.22f
            c.drawLine(ix + s * (0.05f + j * 0.12f), yy, ix + s * 0.62f, yy, stroke)
        }
        val px = ix + s * 0.72f; val r4 = s * 0.2f
        path.reset()
        path.moveTo(px, by - r4 * 1.6f); path.lineTo(px + r4 * 0.4f, by - r4 * 0.4f); path.lineTo(px + r4 * 1.6f, by)
        path.lineTo(px + r4 * 0.4f, by + r4 * 0.4f); path.lineTo(px, by + r4 * 1.6f); path.lineTo(px - r4 * 0.4f, by + r4 * 0.4f)
        path.lineTo(px - r4 * 1.6f, by); path.lineTo(px - r4 * 0.4f, by - r4 * 0.4f); path.close()
        paint.shader = null; paint.color = 0xFFFFFFFF.toInt(); paint.alpha = 255; c.drawPath(path, paint)
    }

    private fun iconStar(c: Canvas, ix: Float, by: Float, s: Float, color: Int) {
        stroke.shader = null; stroke.color = color; stroke.strokeWidth = s * 0.09f
        for (j in 0..2) {
            stroke.alpha = 255 - j * 70
            val yy = by + (j - 1) * s * 0.22f
            c.drawLine(ix + s * (0.05f + j * 0.12f), yy, ix + s * 0.62f, yy, stroke)
        }
        val px = ix + s * 0.72f; val r4 = s * 0.2f
        path.reset()
        path.moveTo(px, by - r4 * 1.6f); path.lineTo(px + r4 * 0.4f, by - r4 * 0.4f); path.lineTo(px + r4 * 1.6f, by)
        path.lineTo(px + r4 * 0.4f, by + r4 * 0.4f); path.lineTo(px, by + r4 * 1.6f); path.lineTo(px - r4 * 0.4f, by + r4 * 0.4f)
        path.lineTo(px - r4 * 1.6f, by); path.lineTo(px - r4 * 0.4f, by - r4 * 0.4f); path.close()
        paint.shader = null; paint.color = color; paint.alpha = 255; c.drawPath(path, paint)
    }

    private fun drawHyperRest(c: Canvas, now: Long, dt: Float, b: Rect, w: Float, h: Float, cx: Float, cy: Float, aspect: Float, sinceStart: Long) {
        if (veil > 0f) {
            paint.shader = null; paint.style = Paint.Style.FILL
            // Lighter than before (21/11): the road's screen still shows through, the stars stay bright on it
            paint.color = 0xFF02040B.toInt(); paint.alpha = (veil * (if (light) 150 else 110)).toInt()
            c.drawRect(b, paint)
        }
        // Jump: brief bluish flash and shake of the screen, also at each new record (smaller)
        val flashT = now - flashAt
        if (flashT in 0..FLASH_MS) {
            val k = 1f - flashT.toFloat() / FLASH_MS
            val big = flashAt == jumpAt + CHARGE_MS
            paint.shader = null; paint.color = 0xFFDDE8FF.toInt(); paint.alpha = (k * k * (if (big) 110 else 55)).toInt()
            c.drawRect(b, paint)
        }
        if (sinceStart >= CHARGE_MS && flashAt < jumpAt + CHARGE_MS) flashAt = jumpAt + CHARGE_MS
        val shakeT = sinceStart - CHARGE_MS
        if (shakeT in 0..SHAKE_MS) { shaking = true; shakeBy(5f * d * (1f - shakeT.toFloat() / SHAKE_MS)) }
        else if (shaking) { shaking = false; shakeBy(0f) }
        // Stars: projected from the centre; the streak joins the star to where it was a moment ago
        if (veil > 0f) {
            val f = 0.15f * h
            val trail = (warp * 0.09f).coerceAtMost(0.6f)
            val tw = 0.85f + 0.15f * sin(now / 90.0).toFloat()
            lineN.fill(0)
            for (i in 0 until starN) {
                sz[i] -= warp * dt
                val z = sz[i]
                val px = cx + sx[i] / z * f; val py = cy + sy[i] / z * f
                if (z < 0.03f || px < b.left - 20 * d || px > b.right + 20 * d || py < b.top - 20 * d || py > b.bottom + 20 * d) {
                    spawnStar(i, aspect, true); continue
                }
                val zt = z + trail
                var qx = cx + sx[i] / zt * f; var qy = cy + sy[i] / zt * f
                // At rest, a dot: a tiny segment that the round cap turns into a point
                if (kotlin.math.abs(px - qx) + kotlin.math.abs(py - qy) < 0.6f) { qx = px - 0.3f; qy = py - 0.3f }
                val k = when { z < 0.35f -> 2; z < 0.65f -> 1; else -> 0 }
                val o = lineN[k]; val arr = lines[k]
                arr[o] = qx; arr[o + 1] = qy; arr[o + 2] = px; arr[o + 3] = py
                lineN[k] = o + 4
            }
            stroke.shader = null
            for (k in 1..2) if (lineN[k] > 0) {   // bluish halo of the closer streaks
                stroke.color = cCold; stroke.alpha = (veil * 70).toInt(); stroke.strokeWidth = widths[k] * 3f * d
                c.drawLines(lines[k], 0, lineN[k], stroke)
            }
            for (k in 0..2) if (lineN[k] > 0) {
                stroke.color = if (k == 0) 0xFFCFDcFF.toInt() else 0xFFFFFFFF.toInt()
                stroke.alpha = (veil * alphas[k] * (if (warp < 0.3f) tw else 1f)).toInt(); stroke.strokeWidth = widths[k] * d
                c.drawLines(lines[k], 0, lineN[k], stroke)
            }
        }
    }

    private var jumpAt = 0L

    private fun clearParticles() {
        flames.clear(); crackles.clear(); bolt.clear(); heat = 0f
        starN = 0; warp = 0f; veil = 0f; flashAt = 0L
        if (shaking) { shaking = false; shakeBy(0f) }
    }

    private fun strike(now: Long) {
        if (style == LIGHTNING) { bolt.clear(); boltSeed = -1 }
        if (style == HYPERSPACE) {
            if (now - jumpAt > CHARGE_MS) { flashAt = now; warp += 0.8f }   // new record: small flash, extra kick
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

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
