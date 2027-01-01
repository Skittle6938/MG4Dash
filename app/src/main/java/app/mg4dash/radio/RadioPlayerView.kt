package app.mg4dash.radio

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import app.mg4dash.R
import app.mg4dash.ui.Fonts
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Left pane player matching MG4Radio's Player.java:
 *  - Cover artwork: full-bleed with off-main-thread blurred extension + dark veil + white shadowed texts
 *  - Station logo: full cropped logo on LogoBack-computed card backing + vivid-colored play pill
 *  - No artwork: station initials circle (or music icon)
 * Includes favorite star (top-right) and prev / play-pause / next controls (bottom).
 */
internal class RadioPlayerView(
    context: Context,
    private val onPrev: () -> Unit,
    private val onPrevLong: () -> Unit,
    private val onTogglePlay: () -> Unit,
    private val onNext: () -> Unit,
    private val onNextLong: () -> Unit,
    private val onToggleFav: () -> Unit,
    private val onRename: (() -> Unit)? = null,
) : FrameLayout(context) {

    companion object {
        const val KIND_NONE = 0
        const val KIND_LOGO = 1
        const val KIND_COVER = 2

        private const val WHITE = 0xFFFFFFFF.toInt()
        private const val WHITE_SOFT = 0xD6FFFFFF.toInt()
        private const val SHADOW = 0x73000000
        private const val STAR_BACK = 0x73120F16

        private val VEIL_COLORS = intArrayOf(0x4D120F16, 0x6B120F16, 0x99120F16.toInt(), 0xC7120F16.toInt())
        private val VEIL_POS = floatArrayOf(0f, 1f - 376f / 587f, 1f - 223f / 587f, 1f)

        private val COVER_IO = Executors.newSingleThreadExecutor()
    }

    private val d = resources.displayMetrics.density
    private val light = Themes.isLight(context)
    private val soft = Soft.on(context)
    private val colText = Themes.color(context, R.color.text_value)
    private val colSub = Themes.color(context, R.color.text_sub)
    private val colAccent = Themes.color(context, R.color.accent_action)
    private val colOnAction = Themes.color(context, R.color.on_action)
    private val colLit = Soft.lit(context, colAccent)
    private val colOnLit = if (soft) Soft.onLit(context, colOnAction) else RadioLogoHelper.glyphOn(colLit)
    private val colPanel = Themes.color(context, R.color.panel)
    private val colBorder = Themes.color(context, R.color.panel_border)
    private val colButton = Themes.color(context, R.color.button_idle)
    private val colPressed = ColorUtils.blendARGB(colButton, colLit, 0.28f)
    private val panelR = (if (soft) 36f else 20f) * d
    private val logoCardR = (if (soft) 28f else 14f) * d
    private val colLost = Themes.color(context, R.color.accent_danger)
    private val colCardDark = RadioLogoHelper.CARD_DARK
    private val colCardLight = RadioLogoHelper.CARD_LIGHT

    private val starBtn: ImageView
    private val controlsRow: LinearLayout
    private val prevBtn: ImageView
    private val playBtn: ImageView
    private val nextBtn: ImageView
    private var btnScale = 1f

    private var kind = KIND_NONE
    private var art: Bitmap? = null
    private var stationName = ""
    private var freq = ""
    private var unit = ""
    private var said = ""
    private var extra = ""
    private var lost = false
    private var playing = false
    private var favorite = false
    private var bars = -1
    private var barsColor = 0
    private var vivid: Int? = null

    private var dirty = true
    private var laidW = 0
    private var laidH = 0

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val pane = RectF()
    private val card = RectF()
    private val logoAt = RectF()
    private val logoFrom = Rect()
    private val coverMatrix = Matrix()
    private var cardColor = if (light) colCardLight else colCardDark
    private var coverPaint: Paint? = null
    private var coverOf: Bitmap? = null
    private var coverW = 0
    private var coverH = 0
    @Volatile private var coverGen = 0

    private val signal = RadioLogoHelper.SignalBarsDrawable()
    private val initialsPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Fonts.medium
        textAlign = Paint.Align.CENTER
    }
    private val fallbackIcon = ContextCompat.getDrawable(context, R.drawable.ic_music)?.mutate()

    private class Para(val layout: StaticLayout, val y: Float)
    private val paras = ArrayList<Para>()
    private var namePaint: TextPaint? = null
    private var freqPaint: TextPaint? = null
    private var unitPaint: TextPaint? = null
    private var shownName = ""
    private var nameX = 0f
    private var nameY = 0f
    private var freqX = 0f
    private var unitX = 0f

    private var lastBtnKey = 0

    init {
        setWillNotDraw(false)
        background = roundedRect(colPanel, panelR, colBorder, if (soft) 0f else 1.5f * d)
        if (onRename != null) {
            isLongClickable = true
            setOnLongClickListener { onRename.invoke(); true }
        }

        starBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = (40f * d).roundToInt()
            setPadding(pad, pad, pad, pad)
            setOnClickListener { onToggleFav() }
        }
        val starZone = (124f * d).roundToInt()
        addView(starBtn, LayoutParams(starZone, starZone, Gravity.TOP or Gravity.END))

        controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        prevBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.ic_prev)
            setOnClickListener { onPrev() }
            setOnLongClickListener { onPrevLong(); true }
        }
        playBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.ic_play)
            setOnClickListener { onTogglePlay() }
        }
        nextBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.ic_next)
            setOnClickListener { onNext() }
            setOnLongClickListener { onNextLong(); true }
        }

        controlsRow.addView(prevBtn, LinearLayout.LayoutParams(1, 1))
        controlsRow.addView(Space(context), LinearLayout.LayoutParams(0, 1, 1f))
        controlsRow.addView(playBtn, LinearLayout.LayoutParams(1, 1))
        controlsRow.addView(Space(context), LinearLayout.LayoutParams(0, 1, 1f))
        controlsRow.addView(nextBtn, LinearLayout.LayoutParams(1, 1))

        addView(controlsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        applyButtonScale(1f)
        refreshButtons()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        if (w > 0) {
            val targetScale = (w / (520f * d)).coerceIn(0.4f, 1f)
            if (kotlin.math.abs(targetScale - btnScale) > 0.005f) {
                applyButtonScale(targetScale)
                dirty = true
                lastBtnKey = 0
                refreshButtons()
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun applyButtonScale(scale: Float) {
        btnScale = scale
        val skipSize = (118f * d * scale).roundToInt()
        val playW = (214f * d * scale).roundToInt()
        val playH = (118f * d * scale).roundToInt()
        val skipPad = (33f * d * scale).roundToInt()
        val playPad = (31f * d * scale).roundToInt()
        val sideM = (24f * d * scale).roundToInt()
        val bottomM = (16f * d * scale).roundToInt()
        val starZone = (124f * d * scale).roundToInt()
        val starPad = (40f * d * scale).roundToInt()

        starBtn.setPadding(starPad, starPad, starPad, starPad)
        (starBtn.layoutParams as LayoutParams).apply { width = starZone; height = starZone }

        prevBtn.setPadding(skipPad, skipPad, skipPad, skipPad)
        nextBtn.setPadding(skipPad, skipPad, skipPad, skipPad)
        playBtn.setPadding(playPad, playPad, playPad, playPad)

        (prevBtn.layoutParams as LinearLayout.LayoutParams).apply { width = skipSize; height = skipSize }
        (playBtn.layoutParams as LinearLayout.LayoutParams).apply { width = playW; height = playH }
        (nextBtn.layoutParams as LinearLayout.LayoutParams).apply { width = skipSize; height = skipSize }
        (controlsRow.layoutParams as LayoutParams).apply {
            leftMargin = sideM
            rightMargin = sideM
            bottomMargin = bottomM
            height = playH
        }
    }

    fun show(
        kind: Int,
        art: Bitmap?,
        name: String,
        freq: String,
        unit: String,
        said: String,
        extra: String,
        lost: Boolean,
        playing: Boolean,
        favorite: Boolean,
        bars: Int,
        barsColor: Int = 0,
    ) {
        val cleanArt = if (kind == KIND_NONE || art?.isRecycled == true) null else art
        val cleanKind = if (cleanArt == null) KIND_NONE else kind
        val changed = cleanKind != this.kind || cleanArt !== this.art || name != this.stationName ||
            freq != this.freq || unit != this.unit || said != this.said || extra != this.extra ||
            lost != this.lost || playing != this.playing || favorite != this.favorite ||
            bars != this.bars || barsColor != this.barsColor
        if (!changed) return

        if (cleanArt !== this.art || cleanKind != this.kind) {
            vivid = if (cleanKind == KIND_LOGO && cleanArt != null) RadioLogoHelper.vividColor(cleanArt) else null
        }
        this.kind = cleanKind
        this.art = cleanArt
        this.stationName = name
        this.freq = freq
        this.unit = unit
        this.said = said
        this.extra = extra
        this.lost = lost
        this.playing = playing
        this.favorite = favorite
        this.bars = bars
        this.barsColor = barsColor
        dirty = true
        refreshButtons()
        invalidate()
    }

    private fun refreshButtons() {
        val isCover = kind == KIND_COVER
        val disc = if (isCover) 0x26FFFFFF else colButton
        val discDown = if (isCover) 0x4DFFFFFF else colPressed
        val ink = if (isCover) WHITE else colText
        val pill = when {
            isCover -> 0x45FFFFFF
            vivid != null -> vivid!!
            else -> colLit
        }
        val pillGlyph = when {
            isCover -> WHITE
            vivid != null -> RadioLogoHelper.glyphOn(pill)
            else -> colOnLit
        }
        val pillDown = if (isCover) 0x66FFFFFF else ColorUtils.blendARGB(pill, 0xFF000000.toInt(), 0.22f)
        val starBg = if (isCover) STAR_BACK else colButton
        val starTint = if (favorite) colLit else ink
        val borderCol = if (isCover || soft) 0 else colBorder

        val key = listOf(disc, ink, pill, pillGlyph, starBg, starTint, borderCol, playing, favorite, isCover, (btnScale * 1000f).roundToInt()).hashCode()
        if (key == lastBtnKey) return
        lastBtnKey = key

        val radius = 59f * d * btnScale
        prevBtn.background = stateButton(disc, discDown, radius, borderCol)
        prevBtn.imageTintList = ColorStateList.valueOf(ink)
        nextBtn.background = stateButton(disc, discDown, radius, borderCol)
        nextBtn.imageTintList = ColorStateList.valueOf(ink)

        playBtn.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        playBtn.background = stateButton(pill, pillDown, radius, 0)
        playBtn.imageTintList = ColorStateList.valueOf(pillGlyph)

        starBtn.setImageResource(if (favorite) R.drawable.ic_radio_star_filled else R.drawable.ic_radio_star_outline)
        val starDisc = (84f * d * btnScale).roundToInt()
        val starLayer = LayerDrawable(arrayOf(stateButton(starBg, discDown, 42f * d * btnScale, borderCol))).apply {
            setLayerSize(0, starDisc, starDisc)
            setLayerGravity(0, Gravity.CENTER)
        }
        val starPad = starBtn.paddingLeft
        starBtn.background = starLayer
        starBtn.setPadding(starPad, starPad, starPad, starPad)
        starBtn.imageTintList = ColorStateList.valueOf(starTint)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width; val h = height
        if (w <= 0 || h <= 0) return
        if (dirty || laidW != w || laidH != h) layOut(w, h)

        val cornerR = panelR
        if (kind == KIND_COVER && coverPaint != null) {
            pane.set(0f, 0f, w.toFloat(), h.toFloat())
            canvas.drawRoundRect(pane, cornerR, cornerR, coverPaint!!)
        } else {
            fill.color = cardColor
            canvas.drawRoundRect(card, logoCardR, logoCardR, fill)
            val a = art
            if (kind == KIND_LOGO && a != null && !a.isRecycled) {
                canvas.drawBitmap(a, logoFrom, logoAt, pic)
            } else {
                drawInitials(canvas)
            }
        }
        val np = namePaint ?: return
        canvas.drawText(shownName, nameX, nameY, np)
        freqPaint?.let { canvas.drawText(freq, freqX, nameY, it) }
        unitPaint?.let { canvas.drawText(unit, unitX, nameY, it) }
        if (bars >= 0) signal.draw(canvas)
        for (p in paras) {
            canvas.save()
            canvas.translate(28f * d, p.y)
            p.layout.draw(canvas)
            canvas.restore()
        }
    }

    private fun drawInitials(c: Canvas) {
        val r = min(64f * d, card.height() * 0.36f)
        val cx = card.centerX(); val cy = card.centerY()
        fill.color = colLit
        c.drawCircle(cx, cy, r, fill)
        val init = RadioLogoHelper.initials(stationName)
        if (init.isEmpty()) {
            fallbackIcon?.let { ic ->
                ic.setTint(colOnLit)
                val half = (r * 0.54f).roundToInt()
                ic.setBounds(cx.roundToInt() - half, cy.roundToInt() - half, cx.roundToInt() + half, cy.roundToInt() + half)
                ic.draw(c)
            }
            return
        }
        initialsPaint.textSize = r * 0.72f
        initialsPaint.color = colOnLit
        c.drawText(init, cx, cy - (initialsPaint.ascent() + initialsPaint.descent()) / 2f, initialsPaint)
    }

    private fun layOut(w: Int, h: Int) {
        dirty = false; laidW = w; laidH = h
        val cardBottom = max(100f * d * btnScale, h - 325f * d * btnScale)
        card.set(16f * d, 16f * d, w - 16f * d, cardBottom)
        when (kind) {
            KIND_COVER -> buildCover(w, h)
            KIND_LOGO -> layoutLogo(w)
            else -> cardColor = if (light) colCardLight else colCardDark
        }
        layoutTexts(w, h)
    }

    private fun layoutLogo(w: Int) {
        val a = art ?: return
        val shape = RadioLogoHelper.shapeOf(a)
        val backingBase = if (RadioLogoHelper.tileBacking(a, light) == colCardDark) colCardDark else colCardLight
        cardColor = RadioLogoHelper.backing(shape, backingBase)
        val box = shape.box
        if (box != null) logoFrom.set(box[0], box[1], box[2] + 1, box[3] + 1)
        else logoFrom.set(0, 0, a.width, a.height)
        val bw = logoFrom.width().toFloat().coerceAtLeast(1f)
        val bh = logoFrom.height().toFloat().coerceAtLeast(1f)
        val cx = card.centerX(); val cy = card.centerY()
        var k = min(4f * d, min((card.width() - 80f * d * btnScale) / bw, card.height() * 0.84f / bh))
        val starLeft = w - 112f * d * btnScale; val starBottom = 112f * d * btnScale
        if (cx + bw * k / 2f > starLeft && cy - bh * k / 2f < starBottom) {
            k = min(k, 2f * (starLeft - cx).coerceAtLeast(10f) / bw)
        }
        logoAt.set(cx - bw * k / 2f, cy - bh * k / 2f, cx + bw * k / 2f, cy + bh * k / 2f)
    }

    private fun layoutTexts(w: Int, h: Int) {
        paras.clear()
        freqPaint = null; unitPaint = null
        val isCover = kind == KIND_COVER
        val mainCol = if (isCover) WHITE else colText
        val softCol = if (isCover) WHITE_SOFT else colSub
        val left = 28f * d; val full = (w - 2f * left).coerceAtLeast(40f); val gap = 14f * d
        val pretty = RadioLogoHelper.pretty(stationName)
        val alone = pretty.isEmpty() && freq.isNotEmpty()
        val beside = pretty.isNotEmpty() && freq.isNotEmpty()
        val title = if (alone) freq else pretty
        var under = ""

        val np = makePaint(68f * d, mainCol, Fonts.light, isCover)
        if (alone) np.fontFeatureSettings = "tnum"
        val up = if (freq.isEmpty()) null else makePaint(30f * d, softCol, Fonts.regular, isCover)
        val unitW = up?.measureText(unit) ?: 0f
        var taken = 0f
        if (beside) {
            val fp = makePaint(60f * d, mainCol, Fonts.light, isCover).apply { fontFeatureSettings = "tnum" }
            val need = fp.measureText(freq) + 8f * d + unitW + gap
            if (fitSize(np, title, 68f * d, 34f * d, full - need) < 48f * d) {
                under = "$freq $unit"
            } else {
                freqPaint = fp; unitPaint = up; taken = need
            }
        } else if (alone) {
            unitPaint = up; taken = 8f * d + unitW
        } else if (bars >= 0) {
            taken = 49f * d + gap
        }

        val lines = ArrayList<StaticLayout>()
        var biggest = 68f * d
        if (under.isNotEmpty()) {
            lines.add(makeBlock(makePaint(30f * d, softCol, Fonts.regular, isCover).apply { fontFeatureSettings = "tnum" }, under, full, 1))
        } else if (extra.isNotEmpty()) {
            lines.add(makeBlock(makePaint(24f * d, softCol, Fonts.regular, isCover), extra, full, 1))
        }
        val cut = if (isCover && !lost) said.indexOf(" - ") else -1
        if (cut > 0 && said.substring(cut + 3).trim().isNotEmpty()) {
            val p1 = makePaint(36f * d, mainCol, Fonts.medium, isCover)
            val l1Text = said.substring(0, cut).trim()
            fitSize(p1, l1Text, 36f * d, 30f * d, full)
            lines.add(makeBlock(p1, l1Text, full, 1))
            val l2Text = said.substring(cut + 3).trim()
            val p2 = makePaint(28f * d, softCol, Fonts.regular, isCover)
            val b2Try = makeBlock(p2, l2Text, full, 2)
            val b2 = if (b2Try.lineCount > 1) makeBlock(makePaint(26f * d, softCol, Fonts.regular, isCover), l2Text, full, 2) else b2Try
            lines.add(b2)
        } else if (said.isNotEmpty()) {
            val col = if (!lost) softCol else if (isCover) 0xFFFF6B6B.toInt() else colLost
            val maxL = if (under.isEmpty() && extra.isEmpty()) 3 else 2
            var block = makeBlock(makePaint(30f * d, col, Fonts.regular, isCover), said, full, maxL)
            if (block.lineCount > 1) {
                block = makeBlock(makePaint(28f * d, col, Fonts.regular, isCover), said, full, maxL)
                if (block.lineCount > 2) {
                    block = makeBlock(makePaint(24f * d, col, Fonts.regular, isCover), said, full, maxL)
                    biggest = 56f * d
                }
            }
            lines.add(block)
        }

        shownName = if (title.isEmpty()) "" else fitLine(np, title, biggest, 34f * d, (full - taken).coerceAtLeast(40f))
        namePaint = np
        val unnamed = title.isEmpty() && bars < 0
        val fm = np.fontMetrics
        val nameH = if (unnamed) 0f else (fm.descent - fm.ascent)
        val between = if (unnamed) 0f else 6f * d
        var total = nameH
        lines.forEachIndexed { i, sl -> total += sl.height + if (i == 0) between else 2f * d }

        var top = if (isCover) max(16f * d, h - 158f * d * btnScale - total)
        else (card.bottom + 9f * d + h - 126f * d * btnScale - total) / 2f
        if (!isCover) top = max(card.bottom + 6f * d, min(top, h - 138f * d * btnScale - total))

        nameX = left
        nameY = top - fm.ascent
        if (alone) {
            unitX = left + np.measureText(shownName) + 8f * d
        } else if (freqPaint != null) {
            unitX = w - left - unitW
            freqX = unitX - 8f * d - freqPaint!!.measureText(freq)
        }
        if (bars >= 0) {
            val right = w - left; val mid = top + nameH / 2f
            signal.setBounds((right - 49f * d).roundToInt(), (mid - 21f * d).roundToInt(), right.roundToInt(), (mid + 21f * d).roundToInt())
            val on = when {
                barsColor != 0 -> barsColor
                isCover -> WHITE
                else -> colLit
            }
            signal.set(bars, on, (on and 0x00FFFFFF) or 0x47000000)
        }
        var y = top + nameH + between
        for (sl in lines) {
            paras.add(Para(sl, y))
            y += sl.height + 2f * d
        }
        contentDescription = title
    }

    private fun buildCover(w: Int, h: Int) {
        val a = art ?: return
        if (coverPaint != null && coverOf === a && coverW == w && coverH == h) return
        coverOf = a; coverW = w; coverH = h
        val gen = ++coverGen
        val fast = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (!a.isRecycled) {
            val k = max(w / max(1, a.width).toFloat(), h / max(1, a.height).toFloat())
            coverMatrix.setScale(k, k)
            coverMatrix.postTranslate((w - a.width * k) / 2f, (h - a.height * k) / 2f)
            val sh = BitmapShader(a, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            sh.setLocalMatrix(coverMatrix)
            fast.shader = sh
        }
        coverPaint = fast
        val fd = d
        COVER_IO.execute {
            if (gen != coverGen || a.isRecycled || !isAttachedToWindow) return@execute
            val rendered = try { renderCover(a, w, h, fd) } catch (_: Throwable) { null } ?: return@execute
            val posted = isAttachedToWindow && post {
                if (gen != coverGen || coverOf !== a || coverW != w || coverH != h || !isAttachedToWindow) {
                    rendered.recycle()
                    return@post
                }
                val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                p.shader = BitmapShader(rendered, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                coverPaint = p
                invalidate()
            }
            if (!posted) rendered.recycle()
        }
    }

    override fun onDetachedFromWindow() {
        coverGen++
        coverPaint = null
        coverOf = null
        dirty = true
        super.onDetachedFromWindow()
    }

    private fun renderCover(srcArt: Bitmap, w: Int, h: Int, density: Float): Bitmap {
        val sideCropped = RadioLogoHelper.cropUniformSideBars(srcArt)
        val cropped = RadioLogoHelper.cropBars(sideCropped, w, 1)
        if (sideCropped !== srcArt && sideCropped !== cropped) sideCropped.recycle()
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        val soft = blur(cropped)
        val k = max(w / soft.width.toFloat(), h / soft.height.toFloat())
        val sw = soft.width * k; val sh = soft.height * k
        c.drawBitmap(soft, null, RectF((w - sw) / 2f, (h - sh) / 2f, (w + sw) / 2f, (h + sh) / 2f), p)
        soft.recycle()
        val ih = cropped.height * w / cropped.width.toFloat()
        if (ih >= h) {
            c.drawBitmap(cropped, null, RectF(0f, (h - ih) / 2f, w.toFloat(), (h + ih) / 2f), p)
        } else {
            val saved = c.saveLayer(0f, 0f, w.toFloat(), ih, null)
            c.drawBitmap(cropped, null, RectF(0f, 0f, w.toFloat(), ih), p)
            val edge = Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                val fade = ih * 0.35f
                shader = LinearGradient(0f, ih - fade, 0f, ih, 0xFF000000.toInt(), 0, Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, ih - ih * 0.35f, w.toFloat(), ih, edge)
            c.restoreToCount(saved)
        }
        if (cropped !== srcArt) cropped.recycle()
        val veil = Paint(Paint.DITHER_FLAG).apply {
            shader = LinearGradient(0f, h - 587f * density, 0f, h.toFloat(), VEIL_COLORS, VEIL_POS, Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), veil)
        return out
    }

    private fun blur(b: Bitmap): Bitmap {
        var s = b
        while (s.width > 24 && s.height > 24) {
            val next = Bitmap.createScaledBitmap(s, max(1, s.width / 2), max(1, s.height / 2), true)
            if (s !== b) s.recycle()
            s = next
        }
        val out = Bitmap.createScaledBitmap(s, s.width * 6, s.height * 6, true)
        if (s !== b) s.recycle()
        return out
    }

    private fun makePaint(sizePx: Float, color: Int, tf: android.graphics.Typeface, shadow: Boolean): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = sizePx; this.color = color; typeface = tf
            if (shadow) setShadowLayer(8f * d, 0f, 2f * d, SHADOW)
        }

    private fun fitSize(p: TextPaint, s: String, maxPx: Float, minPx: Float, room: Float): Float {
        p.textSize = maxPx
        val w = p.measureText(s)
        if (w <= room || w <= 0f) return maxPx
        val sz = (maxPx * room / w).coerceIn(minPx, maxPx)
        p.textSize = sz
        return sz
    }

    private fun fitLine(p: TextPaint, s: String, maxPx: Float, minPx: Float, room: Float): String {
        fitSize(p, s, maxPx, minPx, room)
        return TextUtils.ellipsize(s, p, room, TextUtils.TruncateAt.END).toString()
    }

    private fun makeBlock(p: TextPaint, s: String, room: Float, maxLines: Int): StaticLayout =
        StaticLayout.Builder.obtain(s, 0, s.length, p, room.roundToInt().coerceAtLeast(1))
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setMaxLines(maxLines)
            .setIncludePad(false)
            .build()

    private fun roundedRect(fillCol: Int, radius: Float, strokeCol: Int, strokeW: Float) = GradientDrawable().apply {
        setColor(fillCol)
        cornerRadius = radius
        if (strokeCol != 0 && strokeW > 0f) setStroke(strokeW.roundToInt().coerceAtLeast(1), strokeCol)
    }

    private fun stateButton(normal: Int, pressed: Int, radius: Float, strokeCol: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), roundedRect(pressed, radius, strokeCol, 1.5f * d))
        addState(intArrayOf(), roundedRect(normal, radius, strokeCol, 1.5f * d))
    }
}
