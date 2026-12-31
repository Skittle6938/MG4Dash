package app.mg4dash.radio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Lightweight UI item for a station tile, shared between RadioPage and RadioTileView. */
internal data class RadioStationItem(
    val band: Int,
    val khz: Int = 0,
    val sid: Long = 0L,
    val eid: Int = 0,
    val index: Int = 0,
    val name: String = "",
    val ensemble: String = "",
    val favorite: Boolean = false,
    val orderKey: Long = 0L,
) {
    val stableKey: String get() = if (band == app.mg4dash.radio.model.RadioBands.DAB) "d:$sid:$eid" else "a:$band:$khz"
}

/**
 * Station grid tile matching MG4Radio's Tile.java:
 * logo/cover/initials/frequency above + station name below + playing equalizer bars +
 * dedicated star touch zone in bottom-right corner for All Stations mode.
 */
internal class RadioTileView(
    context: Context,
    private val big: Boolean,
    private val item: RadioStationItem,
    private var playing: Boolean,
    private val showStar: Boolean,
    private var favorite: Boolean,
) : View(context) {

    private val d = resources.displayMetrics.density
    private val light = Themes.isLight(context)
    private val soft = Soft.on(context)
    private val colText = Themes.color(context, R.color.text_value)
    private val colSub = Themes.color(context, R.color.text_sub)
    private val colAccent = Themes.color(context, R.color.accent_action)
    private val colOnAction = Themes.color(context, R.color.on_action)
    private val colPanel = Themes.color(context, R.color.panel)
    private val colBorder = Themes.color(context, R.color.panel_border)
    private val colLit = Soft.lit(context, colAccent)
    private val colOnLit = if (soft) Soft.onLit(context, colOnAction) else RadioLogoHelper.glyphOn(colLit)
    private val colActiveFill = if (soft) colLit else ColorUtils.blendARGB(colPanel, colLit, 0.22f)
    private val colActiveInk = if (soft) colOnLit else colText
    private val colPressed = ColorUtils.blendARGB(colPanel, colLit, 0.25f)

    private val radiusDp = if (soft) (if (big) 30f else 26f) else (if (big) 20f else 16f)
    private val padDp = if (big) 12f else 10f
    private val imgRadiusDp = if (soft) (if (big) 20f else 17f) else (if (big) 14f else 12f)
    private val rowDp = if (big) 58f else 46f
    private val nameMaxDp = if (big) 26f else 23f
    private val nameMinDp = 21f
    private val circleDp = if (big) 92f else 76f
    private val starDp = if (big) 32f else 28f

    private var image: Bitmap? = null
    private var isLogo = true

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val picPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val coverMatrix = Matrix()
    private val frame = RectF()
    private val at = RectF()
    private val from = Rect()
    private var hasPicture = false
    private var backColor = if (light) RadioLogoHelper.CARD_LIGHT else RadioLogoHelper.CARD_DARK

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.medium }
    private val bigPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private var line = ""
    private var bigLine = ""
    private var lineX = 0f
    private var lineY = 0f
    private var starDrawable: Drawable? = null

    private val displayName = RadioLogoHelper.pretty(item.name)
    private val freqText = if (item.band == app.mg4dash.radio.model.RadioBands.DAB) "" else RadioLogoHelper.frequency(item.khz, item.band == app.mg4dash.radio.model.RadioBands.AM)
    private val unitText = if (item.band == app.mg4dash.radio.model.RadioBands.DAB) "" else RadioLogoHelper.unit(item.band == app.mg4dash.radio.model.RadioBands.AM)

    init {
        isClickable = true
        updateBackground()
        contentDescription = displayName.ifEmpty { "$freqText $unitText".trim() }
    }

    fun setPlaying(on: Boolean) {
        if (playing == on) return
        playing = on
        updateBackground()
        if (width > 0 && height > 0) {
            recompute(width, height)
            invalidate()
        }
    }

    fun setFavoriteState(fav: Boolean) {
        if (favorite == fav) return
        favorite = fav
        if (width > 0 && height > 0) {
            recompute(width, height)
            invalidate()
        }
    }

    fun hasStaticLogo(): Boolean = image?.let { !it.isRecycled && isLogo } == true

    fun setTileImage(bmp: Bitmap?, logo: Boolean) {
        if (image === bmp && isLogo == logo) return
        image = bmp; isLogo = logo
        if (width > 0 && height > 0) {
            recompute(width, height)
            invalidate()
        }
    }

    private fun updateBackground() {
        val fillCol = if (playing) colActiveFill else colPanel
        val pressCol = if (playing) ColorUtils.blendARGB(colActiveFill, 0xFF000000.toInt(), 0.2f) else colPressed
        val strokeCol = if (playing) colLit else colBorder
        val r = radiusDp * d
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), GradientDrawable().apply {
                setColor(pressCol); cornerRadius = r
                if (!soft) setStroke((1.5f * d).roundToInt().coerceAtLeast(1), strokeCol)
            })
            addState(intArrayOf(), GradientDrawable().apply {
                setColor(fillCol); cornerRadius = r
                if (!soft) setStroke((1.5f * d).roundToInt().coerceAtLeast(1), strokeCol)
            })
        }
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w > 0 && h > 0) recompute(w, h)
    }

    private fun recompute(w: Int, h: Int) {
        val pad = padDp * d; val row = rowDp * d; val mid = h - row / 2f
        frame.set(pad, pad, w - pad, (h - row).coerceAtLeast(pad + 1f))
        hasPicture = false
        val bmp = image?.takeUnless { it.isRecycled }
        if (bmp != null && isLogo) {
            val s = RadioLogoHelper.shapeOf(bmp)
            val dark = RadioLogoHelper.tileBacking(bmp, light) == RadioLogoHelper.CARD_DARK
            backColor = s.plate ?: if (dark) RadioLogoHelper.CARD_DARK else RadioLogoHelper.CARD_LIGHT
            val box = s.box
            if (box != null) from.set(box[0], box[1], box[2] + 1, box[3] + 1)
            else from.set(0, 0, bmp.width, bmp.height)
            val k = min(4f * d, min(frame.width() * 0.8f / from.width().coerceAtLeast(1), frame.height() * 0.74f / from.height().coerceAtLeast(1)))
            val hw = from.width() * k / 2f; val hh = from.height() * k / 2f
            at.set(frame.centerX() - hw, frame.centerY() - hh, frame.centerX() + hw, frame.centerY() + hh)
            hasPicture = true
        } else if (bmp != null) {
            backColor = RadioLogoHelper.CARD_DARK
            val k = max(frame.width() / bmp.width.coerceAtLeast(1), frame.height() / bmp.height.coerceAtLeast(1))
            coverMatrix.setScale(k, k)
            coverMatrix.postTranslate(frame.centerX() - bmp.width * k / 2f, frame.centerY() - bmp.height * k / 2f)
            val sh = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            sh.setLocalMatrix(coverMatrix)
            coverPaint.shader = sh
            hasPicture = true
        } else {
            backColor = if (light) RadioLogoHelper.CARD_LIGHT else RadioLogoHelper.CARD_DARK
        }

        val unnamed = displayName.isEmpty()
        val ink = if (playing) colActiveInk else if (unnamed) colSub else colText
        textPaint.color = ink
        val left = pad + 4f * d
        var right = w - pad - 4f * d
        val starSz = starDp * d
        if (showStar) {
            right -= starSz + 6f * d
            val ic = ContextCompat.getDrawable(context, if (favorite) R.drawable.ic_radio_star_filled else R.drawable.ic_radio_star_outline)?.mutate()
            if (ic != null) {
                ic.setTint(if (favorite) (if (playing && soft) colOnLit else colLit) else (if (playing) colActiveInk else colSub))
                val sl = (w - pad - 2f * d - starSz).roundToInt()
                val st = (mid - starSz / 2f).roundToInt()
                ic.setBounds(sl, st, sl + starSz.roundToInt(), st + starSz.roundToInt())
            }
            starDrawable = ic
        } else {
            starDrawable = null
        }

        val wavesW = if (playing && !showStar) nameMaxDp * d + 10f * d else 0f
        val under = when {
            !unnamed -> displayName
            bmp == null -> unitText
            else -> "$freqText $unitText".trim()
        }
        val availW = (right - left - wavesW).coerceAtLeast(24f)
        fitPaint(textPaint, under, nameMaxDp * d, nameMinDp * d, availW)
        line = TextUtils.ellipsize(under, textPaint, availW, TextUtils.TruncateAt.END).toString()
        val lineW = textPaint.measureText(line)
        lineX = if (showStar) left else left + (right - left - wavesW - lineW) / 2f + wavesW
        lineY = mid - (textPaint.ascent() + textPaint.descent()) / 2f

        bigLine = ""
        if (bmp == null) {
            val s = if (unnamed) freqText else RadioLogoHelper.initials(displayName)
            bigPaint.typeface = if (unnamed) Fonts.regular else Fonts.medium
            bigPaint.color = if (unnamed) colText else colOnLit
            bigPaint.fontFeatureSettings = if (unnamed) "tnum" else null
            val maxSz = if (unnamed) min(64f * d, frame.height() * 0.56f) else circleDp * d * 0.38f
            val bigRoom = if (unnamed) (frame.width() - 14f * d).coerceAtLeast(24f) else circleDp * d * 0.84f
            fitPaint(bigPaint, s, maxSz, 18f * d, bigRoom)
            bigLine = TextUtils.ellipsize(s, bigPaint, bigRoom, TextUtils.TruncateAt.END).toString()
        }
    }

    private fun fitPaint(p: TextPaint, s: String, maxPx: Float, minPx: Float, room: Float) {
        p.textSize = maxPx
        val w = p.measureText(s)
        if (w > room && w > 0f) p.textSize = (maxPx * room / w).coerceIn(minPx, maxPx)
    }

    override fun onDraw(c: Canvas) {
        if (width <= 0 || height <= 0) return
        val r = imgRadiusDp * d
        fill.color = backColor
        c.drawRoundRect(frame, r, r, fill)
        val bmp = image?.takeUnless { it.isRecycled }
        if (hasPicture && bmp != null) {
            if (isLogo) c.drawBitmap(bmp, from, at, picPaint)
            else c.drawRoundRect(frame, r, r, coverPaint)
        } else if (bigLine.isNotEmpty()) {
            if (displayName.isNotEmpty()) {
                fill.color = colLit
                c.drawCircle(frame.centerX(), frame.centerY(), min(circleDp * d, frame.height() * 0.84f) / 2f, fill)
            }
            c.drawText(bigLine, frame.centerX(), frame.centerY() - (bigPaint.ascent() + bigPaint.descent()) / 2f, bigPaint)
        }
        if (playing && !showStar) drawWaves(c, lineX - nameMaxDp * d - 10f * d, height - rowDp * d / 2f)
        c.drawText(line, lineX, lineY, textPaint)
        starDrawable?.draw(c)
    }

    private fun drawWaves(c: Canvas, x: Float, mid: Float) {
        val k = nameMaxDp * d / 26f; val bar = 5f * k; val r = 2.5f * k
        fill.color = colActiveInk
        for (i in 0 until 4) {
            val topOff = when (i) { 0 -> 9; 1 -> 1; 2 -> 6; else -> 13 }
            c.drawRoundRect(x + i * 7f * k, mid + (topOff - 12) * k, x + i * 7f * k + bar, mid + 12f * k, r, r, fill)
        }
    }

    companion object {
        fun wrapWithStarZone(
            context: Context,
            tile: RadioTileView,
            big: Boolean,
            onStarClick: () -> Unit,
        ): FrameLayout {
            val d = context.resources.displayMetrics.density
            val box = FrameLayout(context)
            box.addView(tile, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            val starW = ((if (big) 72f else 60f) * d).roundToInt()
            val starH = ((if (big) 64f else 52f) * d).roundToInt()
            val zone = View(context).apply {
                isClickable = true
                setOnClickListener { onStarClick() }
            }
            box.addView(zone, FrameLayout.LayoutParams(starW, starH, Gravity.BOTTOM or Gravity.END))
            return box
        }
    }
}
