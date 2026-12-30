package app.mg4dash.ui

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.databinding.ActivityMainBinding

/**
 * Presentation of the home media card, like the Android Auto player: the sharp cover
 * covers the card, extended by its edge colour when it does not have the card's shape;
 * title and artist on top, pill play button and progress bar in the image's
 * vivid colour. (The "Classic" presentation was removed.)
 */
/**
 * Without a cover, the media card's background: the other cards' outline and, over a home picture, their see-through
 * fill at the opacity chosen (#36, 04/12; none with the plain colours, as before).
 */
internal fun noCoverBackground(a: android.content.Context): android.graphics.drawable.Drawable = if (Soft.on(a)) GradientDrawable().apply {
    cornerRadius = FadeOutline.radius(a)
    setColor(FadeOutline.cardFill(a).takeIf { it != 0 } ?: Themes.color(a, R.color.panel))
} else FadeOutline(a.resources.displayMetrics.density,
    Themes.color(a, R.color.text_sub), app.mg4dash.system.Prefs(a).panelFade, FadeOutline.cardFill(a),
    !app.mg4dash.system.Prefs(a).panelNone)

class MediaStyle private constructor(
    private val a: Activity, private val play: ImageView, private val progress: android.widget.ProgressBar?,
    /** The Simple home's card (18/12): larger texts and buttons, previous / play / next in this order. */
    private val large: Boolean = false,
) {
    /** The corner's button. */
    internal val cornerDp = if (large) 96 else CORNER_DP
    private val d = a.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private lateinit var frame: FrameLayout
    private lateinit var picture: ImageView
    private lateinit var fade: View
    private var lastArt: Bitmap? = null
    /** The shown image is a station logo (#210) on the right: never cropped; on [tileColour]'s tile when it has one. */
    private var logoShown = false
    /** The colour around a watermark logo (its plate's, white, almost black; transparent on the theme's panel). */
    private var logoEdge: Int? = null
    /** A logo on the right that sits on its own tile of this colour (white or almost black, 14/12). */
    private var tileColour: Int? = null
    private var logoAccent: Int? = null
    private var headTitle: TextView? = null
    private var accent = 0
    private lateinit var shade: View
    private lateinit var texts: List<TextView>
    private lateinit var skips: List<ImageView>
    private var plain: Boolean? = null
    /**
     * The texts' colours when they sit on the panel or a light background (a logo, 12/12 and 14/12), placed as on a
     * picture; null: white on a picture.
     */
    private var palette: Palette? = null
    private class Palette(val value: Int, val title: Int, val sub: Int, val disabled: Int, val gaugeOff: Int)
    private fun paletteOf(c: android.content.Context) = Palette(Themes.color(c, R.color.text_value), Themes.color(c, R.color.text_title),
        Themes.color(c, R.color.text_sub), Themes.color(c, R.color.text_disabled), Themes.color(c, R.color.gauge_off))
    /** The light look's texts for the background chosen (dark text on a white card, whatever the current look). */
    private fun lightPalette(): Palette {
        if (Themes.isLight(a)) return paletteOf(a)
        return paletteOf(android.view.ContextThemeWrapper(a, R.style.Theme_MG4Launcher).apply { Themes.lay(theme, a, light = true) })
    }
    /** The card's panel, whose outline is only shown without an image (#36). */
    private var panel: LinearLayout? = null
    private lateinit var radioLine: TextView
    private lateinit var lowerSpace: View

    /** A round button at the top right of the card ([corner]), and whether it is wanted now ([showCorner]). */
    private var cornerView: View? = null
    private var cornerWanted = false
    internal val shown: Boolean get() = ::frame.isInitialized && frame.isShown
    internal fun corner(v: View) {
        if (!::frame.isInitialized) return
        cornerView = v
        if (Soft.on(a)) softControls()
        v.visibility = View.GONE
        frame.addView(v, FrameLayout.LayoutParams(dp(cornerDp), dp(cornerDp), Gravity.TOP or Gravity.END).apply { topMargin = dp(CORNER_GAP_DP); rightMargin = dp(CORNER_GAP_DP) })
    }
    internal fun showCorner(on: Boolean) { if (on != cornerWanted) { cornerWanted = on; placeCorner() } }

    /**
     * The corner's button, under the connection bar where that one reaches it, the source's name ending before it. On a
     * short card the texts end before it too; without the room above the progress bar and the buttons, it is not shown.
     */
    private fun placeCorner() {
        val v = cornerView ?: return
        val w = frame.width; val h = frame.height
        if (w == 0 || h == 0) return
        val gap = dp(CORNER_GAP_DP); val size = dp(cornerDp)
        val top = if (cornerWanted) belowBar((w - gap - size).toFloat(), (w - gap).toFloat(), gap.toFloat())?.toInt() ?: gap else gap
        val bottom = top + size
        val row = play.parent as View
        val on = cornerWanted && w >= dp(CORNER_MIN_WIDTH_DP) && bottom + dp(CORNER_TEXT_GAP_DP) <= h - dp(16) - row.height - dp(28)
        val lp = v.layoutParams as FrameLayout.LayoutParams
        if (lp.topMargin != top) { lp.topMargin = top; v.layoutParams = lp }
        v.visibility = if (on) View.VISIBLE else View.GONE
        val room = if (on) size + dp(CORNER_TEXT_GAP_DP) else 0
        (headTitle?.parent as? View)?.let { endRoom(it, room) }
        val besideTexts = if (h - (top - gap) < dp(CORNER_TALL_DP)) room else 0
        (texts + radioLine).forEach { endRoom(it, besideTexts) }
    }
    private fun endRoom(v: View, px: Int) {
        val lp = v.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (lp.rightMargin != px) { lp.rightMargin = px; v.layoutParams = lp }
    }

    private fun detach(v: View) = v.apply { (parent as? ViewGroup)?.removeView(this) }

    /**
     * [card]: the panel; [head]: its title line (source ▾); [info]: the clickable area that
     * receives the player (it opens the source's app). Passed views are moved, not recreated.
     */
    private fun buildImmersive(card: LinearLayout, head: View, info: LinearLayout, title: TextView, artist: TextView,
                               prev: ImageView, next: ImageView) {
        listOf(title, artist, prev, play, next).forEach { detach(it) }
        progress?.let { detach(it) }
        info.removeAllViews()
        detach(head)
        // The whole panel becomes the player: the clickable area (opens the app) covers it
        card.setPadding(0, 0, 0, 0)
        panel = card
        for (i in 0 until card.childCount) if (card.getChildAt(i) !== info) card.getChildAt(i).visibility = View.GONE
        (info.layoutParams as LinearLayout.LayoutParams).apply { topMargin = 0; height = 0; weight = 1f }
        info.orientation = LinearLayout.HORIZONTAL
        // The player covers the whole panel, frame included, at the cards' corners (#15): the panel's outline,
        // taken in by its width, stays under it, even under a dark image
        frame = RoundedFrame(a, radiusDp = FadeOutline.radiusDp(a))
        picture = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_END }
        frame.addView(picture, FrameLayout.LayoutParams(-1, -1))
        fade = View(a)
        frame.addView(fade, FrameLayout.LayoutParams(0, -1).apply { gravity = Gravity.START })
        frame.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            placeFade()
            if (r - l != or - ol || b - t != ob - ot) frame.post { placeCorner() }
        }
        shade = View(a).apply {
            background = shadeOf(Color.BLACK)
        }
        frame.addView(shade, FrameLayout.LayoutParams(-1, -1))
        texts = listOf(title, artist)
        skips = listOf(prev, next)
        // Too little height (a Grand affichage half, 29/11): the frequency under the RDS name goes, then the radio text
        // on one line, then gone, then the title on one,
        // then both smaller
        val over = FitColumn(a) { step -> fitStep(step) }.apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(14), dp(24), dp(16)) }
        headTitle = (head as? LinearLayout)?.getChildAt(0) as? TextView
        headTitle?.setTextColor(Color.WHITE)
        over.addView(head, LinearLayout.LayoutParams(-1, -2))
        over.addView(View(a), LinearLayout.LayoutParams(1, 0, 1f))
        over.addView(title, LinearLayout.LayoutParams(-1, -2))
        over.addView(artist, LinearLayout.LayoutParams(-1, -2))
        radioLine = TextView(a).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; visibility = View.GONE }
        over.addView(radioLine, LinearLayout.LayoutParams(-1, -2))
        progress?.let {
            over.addView(it, LinearLayout.LayoutParams(-1, dp(if (large) 10 else 6)).apply { topMargin = dp(if (large) 20 else 12) })
            it.progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
        }
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (large) play.setPadding(dp(30), dp(30), dp(30), dp(30)) else play.setPadding(dp(24), dp(20), dp(24), dp(20))
        play.clearColorFilter()
        play.imageTintList = ColorStateList.valueOf(0xFF1A1A1A.toInt())
        listOf(prev, next).forEach { v ->
            v.background = null
            v.clearColorFilter()
            v.scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(if (large) 30 else 18); v.setPadding(pad, pad, pad, pad)
        }
        if (large) {
            row.addView(prev, LinearLayout.LayoutParams(dp(LARGE_DP), dp(LARGE_DP)))
            row.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
            row.addView(play, LinearLayout.LayoutParams(dp(LARGE_PLAY_DP), dp(LARGE_DP)))
            row.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
            row.addView(next, LinearLayout.LayoutParams(dp(LARGE_DP), dp(LARGE_DP)))
        } else {
            row.addView(play, LinearLayout.LayoutParams(dp(160), dp(76)))
            row.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f))
            listOf(prev, next).forEach { v -> row.addView(v, LinearLayout.LayoutParams(dp(80), dp(80)).apply { leftMargin = dp(20) }) }
        }
        // Without an image (styleTexts), this second space centres the texts between the source and the buttons
        lowerSpace = View(a)
        over.addView(lowerSpace, LinearLayout.LayoutParams(1, 0, 1f))
        over.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (large) 22 else 10) })
        frame.addView(over, FrameLayout.LayoutParams(-1, -1))
        info.addView(frame, LinearLayout.LayoutParams(0, -1, 1f))
        update(null)
    }

    /** Fade set on the image's left edge (aligned right): the edge colour extends there with no break. */
    /**
     * Image aligned right at the card's height, never cropped on the sides: its black bands at the
     * top and bottom are only removed as long as the enlarged image fits in the card's width
     * (its shape changes with the layout). The average colour of its left edge extends it, with
     * a fade set on that edge.
     */
    private fun placeFade() {
        val w = frame.width; val h = frame.height
        val art = lastArt
        if (logoShown) { placeLogo(); return }
        if (w == 0 || h == 0 || art == null) { fade.visibility = View.GONE; return }
        if (shownFor != w * 10000 + h) {
            shownFor = w * 10000 + h
            val img = if (logoPicture) art else cropBars(art, w, h)
            picture.setImageBitmap(img)
            val wider = !logoPicture && img.width.toLong() * h > img.height.toLong() * w
            val edge = logoEdge ?: if (wider) bottomEdgeColor(img) else edgeColor(img)
            frame.setBackgroundColor(edge)
            val orientation = if (wider) GradientDrawable.Orientation.BOTTOM_TOP else GradientDrawable.Orientation.LEFT_RIGHT
            fade.background = GradientDrawable(orientation, intArrayOf(edge, edge and 0x00FFFFFF))
        }
        val d = picture.drawable ?: return
        val imgW: Int
        val imgH: Int
        // On the theme's panel the watermark stays inside the card's outline
        val m = if (logoPicture && logoEdge == Color.TRANSPARENT) dp(OUTLINE_INSET_DP) else 0
        val pw = w - 2 * m; val ph = h - 2 * m
        if (logoPicture && d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
            // Watermark (12/12): the largest size that fits, on the right edge and centred in the height (a wide logo
            // no longer sits at the bottom behind the buttons)
            val k = minOf(pw.toFloat() / d.intrinsicWidth, ph.toFloat() / d.intrinsicHeight)
            imgW = minOf(pw, Math.round(d.intrinsicWidth * k))
            imgH = minOf(ph, Math.round(d.intrinsicHeight * k))
            if (picture.scaleType != ImageView.ScaleType.MATRIX) picture.scaleType = ImageView.ScaleType.MATRIX
            picture.imageMatrix = android.graphics.Matrix().apply { setScale(k, k); postTranslate(pw - d.intrinsicWidth * k, (ph - d.intrinsicHeight * k) / 2) }
        } else if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
            // Cover / DAB+ slideshow: aligned TOP-RIGHT so wide images sit at the top above the text and buttons
            // (FIT_END pushed them to the bottom behind the controls), while narrow images stay right-aligned.
            val k = minOf(w.toFloat() / d.intrinsicWidth, h.toFloat() / d.intrinsicHeight)
            imgW = minOf(w, Math.round(d.intrinsicWidth * k))
            imgH = minOf(h, Math.round(d.intrinsicHeight * k))
            if (picture.scaleType != ImageView.ScaleType.MATRIX) picture.scaleType = ImageView.ScaleType.MATRIX
            picture.imageMatrix = android.graphics.Matrix().apply { setScale(k, k); postTranslate(w - d.intrinsicWidth * k, 0f) }
        } else {
            if (picture.scaleType != ImageView.ScaleType.FIT_START) picture.scaleType = ImageView.ScaleType.FIT_START
            imgW = w
            imgH = h
        }
        val lp = fade.layoutParams as FrameLayout.LayoutParams
        if (watermarkShown) {
            // No fade on a watermark logo (12/12): a veil over it from the left in the background's colour, as dark
            // as the bottom one and wider, so the texts stay readable where the logo runs behind them
            if (fade.background !== veil) fade.background = veil
            val vw = Math.round(pw * WATERMARK_VEIL)
            if (lp.gravity != Gravity.START || lp.leftMargin != m || lp.topMargin != m || lp.bottomMargin != m || lp.width != vw || lp.height != FrameLayout.LayoutParams.MATCH_PARENT) {
                lp.gravity = Gravity.START; lp.leftMargin = m; lp.topMargin = m; lp.bottomMargin = m; lp.width = vw; lp.height = FrameLayout.LayoutParams.MATCH_PARENT
                frame.post { fade.layoutParams = lp }
            }
            fade.visibility = View.VISIBLE
            return
        }
        if (imgH < h) {
            val fh = imgH * 2 / 5
            if (lp.gravity != Gravity.TOP || lp.leftMargin != 0 || lp.topMargin != imgH - fh || lp.bottomMargin != 0 || lp.width != FrameLayout.LayoutParams.MATCH_PARENT || lp.height != fh) {
                lp.gravity = Gravity.TOP; lp.leftMargin = 0; lp.topMargin = imgH - fh; lp.bottomMargin = 0
                lp.width = FrameLayout.LayoutParams.MATCH_PARENT; lp.height = fh
                frame.post { fade.layoutParams = lp }
            }
            fade.visibility = View.VISIBLE
            return
        }
        val fw = imgW * 2 / 5
        if (lp.gravity != Gravity.START || lp.leftMargin != w - imgW || lp.width != fw || lp.topMargin != 0 || lp.bottomMargin != 0 || lp.height != FrameLayout.LayoutParams.MATCH_PARENT) {
            lp.gravity = Gravity.START; lp.leftMargin = w - imgW; lp.width = fw; lp.topMargin = 0; lp.bottomMargin = 0
            lp.height = FrameLayout.LayoutParams.MATCH_PARENT
            frame.post { fade.layoutParams = lp }
        }
        fade.visibility = if (imgW < w) View.VISIBLE else View.GONE
    }
    private var shownFor = 0
    /** An FM logo shown in the watermark layout, as a picture: on the right edge, centred in the height. */
    private var logoPicture = false
    /** That logo is not a plate (on the panel, white or almost black, with the left veil); a plate is extended and faded as a DAB picture. */
    private var watermarkShown = false
    /** The watermark's left veil: the bottom darkening's strengths, in the background's colour, from the left edge. */
    private var veil = veilOf(Color.BLACK)
    private fun veilOf(c: Int) = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xC0 shl 24 or (c and 0xFFFFFF), 0x44 shl 24 or (c and 0xFFFFFF), c and 0xFFFFFF))
    /** The darkening under the texts: black on a picture, in the background's colour under a watermark logo (14/12). */
    private var shadeColour = Color.BLACK
    private fun paintShade(c: Int) {
        if (c == shadeColour) return
        shadeColour = c
        shade.background = shadeOf(c)
    }
    /** Darker towards the buttons; Soft: an even veil over the whole picture. */
    private fun shadeOf(c: Int): android.graphics.drawable.Drawable {
        if (c == Color.BLACK && Soft.on(a)) return android.graphics.drawable.ColorDrawable(SOFT_VEIL)
        val rgb = c and 0xFFFFFF
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x22 shl 24 or rgb, 0x44 shl 24 or rgb, 0xC0 shl 24 or rgb))
    }

    /**
     * A station logo (#210, 11/12: size C): always [LOGO_SCALE] of the largest size that fits inside the outline,
     * aligned right as on the mock-up, a little raised: centred in the height above the buttons' row, not the card's.
     * Its place depends only on the card and that row, never on the texts.
     */
    private fun placeLogo() {
        fade.visibility = View.GONE
        val w = picture.width; val h = picture.height
        // A logo lost on the panel on its own white or almost black tile (12/12, 14/12)
        val tc = tileColour
        lastArt?.takeIf { tc != null && w > 0 && h > 0 }?.let { logo ->
            val t = tileFor(logo, w, h, tc!!)
            if ((picture.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap !== t) picture.setImageBitmap(t)
        }
        val d = picture.drawable ?: return
        if (w == 0 || h == 0 || d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) return
        val iw = d.intrinsicWidth.toFloat(); val ih = d.intrinsicHeight.toFloat()
        val inset = dp(OUTLINE_INSET_DP).toFloat()
        var k = minOf(w / iw, h / ih) * LOGO_SCALE
        // Top right, the card's usual inner margin (where its texts start) from the top and from the right (12/12)
        val y = maxOf(0f, locIn(texts[0], frame).first - inset)
        // The connection bar over this card (#230): where the logo would meet it, the logo starts below it, as far
        // from it as from the right edge, smaller only if it would no longer fit above the card's bottom margin
        val top = belowBar(w - iw * k - y, w - y, y)?.let { below ->
            k = minOf(k, (h - below - y) / ih).coerceAtLeast(0f); below } ?: y
        val lw = iw * k; val lh = ih * k
        val left = w - lw - y
        if (picture.scaleType != ImageView.ScaleType.MATRIX) picture.scaleType = ImageView.ScaleType.MATRIX
        picture.imageMatrix = android.graphics.Matrix().apply { setScale(k, k); postTranslate(left, top) }
        logoBox = android.graphics.RectF(left + inset, top + inset, left + lw + inset, top + lh + inset)
    }

    /**
     * The connection bar at the top of the media card's place (#230), set by home when the bar is there (null:
     * elsewhere or hidden). Its icons change its width: the logo follows.
     */
    internal var bar: View? = null
        set(v) {
            if (field === v) return
            field?.removeOnLayoutChangeListener(barMoved)
            field = v
            v?.addOnLayoutChangeListener(barMoved)
            if (::frame.isInitialized) { placeFade(); placeCorner() }
        }
    private val barMoved = View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
        if (l != ol || t != ot || r != or || b != ob) frame.post { placeFade(); placeCorner() }
    }

    /**
     * Where a logo spanning [left]..[right] in the picture starts so as to clear the bar, [gap] below it; null when
     * there is no bar or it does not reach that span and the logo's top at [gap].
     */
    private fun belowBar(left: Float, right: Float, gap: Float): Float? {
        val b = bar?.takeIf { it.visibility == View.VISIBLE && it.isAttachedToWindow && it.width > 0 && it.height > 0 } ?: return null
        val at = IntArray(2).also { b.getLocationInWindow(it) }; val p = IntArray(2).also { picture.getLocationInWindow(it) }
        val bl = (at[0] - p[0]).toFloat(); val br = bl + b.width; val bottom = (at[1] - p[1] + b.height).toFloat()
        return if (bottom > gap && right > bl && left < br) bottom + gap else null
    }

    /**
     * A logo on a rounded tile of [colour] (white or almost black, [LogoBack]), the tile at the logo's place (its size,
     * [LOGO_SCALE], margins), the logo inside it with a [TILE_PAD_DP] margin; corners of [TILE_RADIUS_DP]. Once per
     * logo, colour and card size.
     */
    private fun tileFor(logo: Bitmap, w: Int, h: Int, colour: Int): Bitmap {
        if (logo === tileSrc && tileSize == w * 10000 + h && tileBg == colour) tileOut?.let { return it }
        val iw = logo.width.toFloat(); val ih = logo.height.toFloat()
        var k = minOf(w / iw, h / ih) * LOGO_SCALE
        var pad = dp(TILE_PAD_DP) / k
        repeat(2) { k = minOf(w / (iw + 2 * pad), h / (ih + 2 * pad)) * LOGO_SCALE; pad = dp(TILE_PAD_DP) / k }
        val tw = Math.round(iw + 2 * pad); val th = Math.round(ih + 2 * pad)
        val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        val r = dp(TILE_RADIUS_DP) / k
        c.drawRoundRect(0f, 0f, tw.toFloat(), th.toFloat(), r, r, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = colour })
        c.drawBitmap(logo, (tw - iw) / 2, (th - ih) / 2, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        tileSrc = logo; tileSize = w * 10000 + h; tileBg = colour; tileOut = out
        return out
    }
    private var tileBg = 0
    private var tileSrc: Bitmap? = null
    private var tileOut: Bitmap? = null
    private var tileSize = 0

    /** The owner's FM logo layout ([app.mg4dash.system.Prefs.fmLogoStyle]): true for the watermark (shown as a picture). */
    private fun watermark() = app.mg4dash.system.Prefs(a).fmLogoStyle == 1

    /** Where the logo is drawn in the card's frame (tests). */
    internal var logoBox: android.graphics.RectF? = null

    /** [v]'s position inside [root] (one of its ancestors). */
    private fun locIn(v: View, root: View): Pair<Int, Int> {
        var x = 0; var y = 0; var c: View? = v
        while (c != null && c !== root) { x += c.left; y += c.top; c = c.parent as? View }
        return x to y
    }

    /**
     * Panel outline only without an image (FM radio): under a cover, its line stayed visible
     * in the corners on the car (#36). Checked at each update, as the panel style
     * (FadeOutline) is set after the card is created.
     */
    private fun showOutline(show: Boolean) {
        val p = panel ?: return
        if (show && p.background == null) {
            p.background = noCoverBackground(a)
        } else if (!show && p.background != null) {
            p.background = null; p.elevation = 0f
        }
    }

    /**
     * Text and buttons on the cover (white, shadowed) or, in [bare], directly on the card's
     * panel, in the theme's colours, with larger text (radio without an image).
     */
    private fun styleTexts(bare: Boolean) {
        if (plain == bare) return
        plain = bare
        fullSize()
        val (title, artist) = texts
        val main = if (bare) Themes.color(a, R.color.text_value) else Color.WHITE
        val sub = if (bare) Themes.color(a, R.color.text_sub) else 0xFFE6E6E6.toInt()
        val shadow = if (bare) 0 else 0x99000000.toInt()
        title.setTextColor(main); title.textSize = if (large) 44f else if (bare) 48f else 30f; title.maxLines = if (large) 2 else 1; title.setShadowLayer(8f, 0f, 2f, shadow)
        artist.setTextColor(sub); artist.textSize = if (large) 32f else if (bare) 26f else 22f; artist.maxLines = if (bare) 2 else 1; artist.setShadowLayer(8f, 0f, 2f, shadow)
        headTitle?.setTextColor(if (bare) Themes.color(a, R.color.text_title) else Color.WHITE)
        skips.forEach { it.imageTintList = ColorStateList.valueOf(main) }
        shade.visibility = if (bare) View.GONE else View.VISIBLE
        lowerSpace.visibility = if (bare) View.VISIBLE else View.GONE
        // Same gap between lines: without the font margin, which adds up mostly under the large title
        listOf(title, artist, radioLine).forEach { it.includeFontPadding = !bare }
        listOf(artist, radioLine).forEach { (it.layoutParams as LinearLayout.LayoutParams).topMargin = if (bare) dp(LINE_GAP_DP) else 0 }
        progress?.progressBackgroundTintList = ColorStateList.valueOf(if (bare) Themes.color(a, R.color.gauge_off) else 0x55FFFFFF)
    }

    /**
     * The texts of [styleTexts] (false) in [p]'s colours (the theme's by default): no shadow, no darkening (an FM logo,
     * 12/12; a watermark logo on the panel or on white puts its own darkening back, 14/12).
     */
    private fun themeTexts(p: Palette = paletteOf(a)) {
        palette = p
        val (title, artist) = texts
        title.setTextColor(p.value); title.setShadowLayer(0f, 0f, 0f, 0)
        artist.setTextColor(p.sub); artist.setShadowLayer(0f, 0f, 0f, 0)
        radioLine.setTextColor(p.value); radioLine.setShadowLayer(0f, 0f, 0f, 0)
        headTitle?.setTextColor(p.title)
        skips.forEach { it.imageTintList = ColorStateList.valueOf(p.value) }
        shade.visibility = View.GONE
        progress?.progressBackgroundTintList = ColorStateList.valueOf(p.gaugeOff)
    }

    /** FM or AM radio, after [update]: smaller, greyed frequency, then the RDS text line. */
    fun radioLines(analog: Boolean, text: String) {
        if (!::frame.isInitialized) return
        val bare = plain == true
        val artist = texts[1]
        val p = palette ?: if (bare) paletteOf(a) else null
        val sub = p?.sub ?: 0xFFE6E6E6.toInt()
        val size = (if (bare) (if (analog) 21f else 26f) else (if (analog) 18f else 22f)) * a.resources.displayMetrics.scaledDensity
        // Called at each progress step: a line made smaller for room stays so, without a new layout
        if (fitSizes?.second != size) { fullSize(); artist.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size) }
        artist.setTextColor(if (analog && p != null) p.disabled else sub)
        // FM / AM: the RDS name is the title and the frequency the line under it, as in 1.8.1-beta3; it only goes where
        // the card has no room for it (29/11: a Grand affichage half), measured by the column ([fitStep])
        this.analog = analog
        artist.visibility = if (analog && artist.text.isNullOrBlank()) View.GONE else View.VISIBLE
        radioLine.put(text)
        radioLine.textSize = if (bare) 26f else 22f
        // With an FM logo the RDS text as clear as the station's name (12/12)
        radioLine.setTextColor(palette?.value ?: sub)
        radioLine.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
    }

    /**
     * New cover: image, extension and vivid colour recomputed (once per image).
     * [radio]: radio source; without an image (FM, station with no logo), only the text and buttons.
     * [logo]: a station's downloaded logo (#210), with the background [LogoBack] chooses on the panel's colour (14/12).
     */
    fun update(source: Bitmap?, radio: Boolean = false, logo: Boolean = false) {
        if (!::frame.isInitialized) return
        // All black image (station with no cover): treated as no image. A logo is always shown
        val ready = if (logo) source?.let { logo(it) } else null
        // Its background, on the panel's colour of the current look (recomputed at each update: a theme change too)
        val back = ready?.let { backing(it, panelColor(a)) }
        if (ready != null && watermark()) { watermarkLogo(ready, back!!); return }
        val art = if (logo) ready?.art else source?.takeIf { !isBlank(it) }
        logoShown = ready != null
        logoPicture = false
        watermarkShown = false
        logoEdge = null
        if (!logoShown) { picture.imageAlpha = 255; if (palette != null) { palette = null; plain = null } }
        // On the right (14/12): a plate or a logo that shows on the panel as it is, a lost one on a white or almost
        // black tile
        tileColour = back?.takeIf { it.first == Backing.SOLID }?.second
        logoAccent = ready?.let { vividColor(it.art) }
        paintShade(Color.BLACK)
        // Without an image, whatever the source (or nothing playing): text on the panel and faded outline,
        // like FM radio (#36), instead of a solid background with a music note
        showOutline(art == null || logoShown)
        insetInsideOutline(logoShown)
        if (logoShown && art != null) {
            // A station logo: the card's panel and outline kept, the logo smaller on the right and toned down
            // ([LOGO_ALPHA]); the texts placed as on a DAB picture, near the buttons, in the theme's colours,
            // nothing darkened (12/12); the button in the logo's colour
            styleTexts(false)
            themeTexts()
            picture.imageAlpha = LOGO_ALPHA
            lastArt = art; shownFor = 0
            frame.setBackgroundColor(Color.TRANSPARENT)
            picture.imageTintList = null
            picture.setImageBitmap(art)
            accent = logoAccent ?: Themes.color(a, R.color.accent_action)
            placeLogo()
            paintAccent()
            return
        }
        if (art == null) {
            styleTexts(true)
            lastArt = null; shownFor = 0
            picture.setImageDrawable(null)
            frame.setBackgroundColor(Color.TRANSPARENT)
            fade.visibility = View.GONE
            accent = Themes.color(a, R.color.accent_action)
            paintAccent()
            return
        }
        val wasBare = plain == true
        styleTexts(false)
        if (art != null && art === lastArt && !wasBare) return
        lastArt = art
        val edge: Int
        val light = Themes.isLight(a)
        // Without an image: white or black background according to the theme, discreet music note; the source title
        // turns dark on white (the bottom stays darkened for title and artist)
        headTitle?.setTextColor(if (art == null && light) Themes.color(a, R.color.text_value) else Color.WHITE)
        if (art == null) {
            picture.setImageResource(R.drawable.ic_music)
            picture.scaleType = ImageView.ScaleType.CENTER
            picture.imageTintList = ColorStateList.valueOf(if (light) 0x33000000 else 0x33FFFFFF)
            edge = if (light) 0xFFF2F4F8.toInt() else 0xFF0B0E14.toInt()
            accent = Themes.color(a, R.color.accent_action)
        } else {
            picture.imageTintList = null
            picture.scaleType = ImageView.ScaleType.FIT_END
            edge = edgeColor(art)
            accent = vividColor(art) ?: Themes.color(a, R.color.accent_action)
        }
        frame.setBackgroundColor(edge)
        fade.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(edge, edge and 0x00FFFFFF))
        // Image cropped to the card's size (placeFade, also called again at each layout)
        shownFor = 0
        placeFade()
        paintAccent()
    }

    /**
     * The watermark layout (12/12, backgrounds 14/12): the logo on the right edge, centred in the height, at the largest
     * size that fits.
     *  - A plate: as a DAB picture, its see-through corners filled and the card extended in its colour, faded at its
     *    left edge; white texts on the dark bottom.
     *  - On the theme's background: the panel and its outline as without a picture, the veil on the left and the bottom
     *    darkening in the panel's colour, the texts in the theme's colours.
     *  - On white or almost black: the whole card in that colour, veil and bottom in it; white texts on almost black,
     *    the light look's texts on white.
     */
    private fun watermarkLogo(l: Logo, back: Pair<Backing, Int>) {
        val (kind, colour) = back
        val onPanel = kind == Backing.THEME
        val art = if (onPanel) l.art else onBackground(l.art, colour)
        logoShown = false; logoPicture = true; watermarkShown = kind != Backing.PLATE
        tileColour = null; logoAccent = null
        logoEdge = if (onPanel) Color.TRANSPARENT else colour
        picture.imageAlpha = 255
        picture.imageTintList = null
        showOutline(onPanel)
        insetInsideOutline(onPanel)
        palette = null; plain = null
        styleTexts(false)
        if (onPanel) themeTexts() else if (kind == Backing.SOLID && colour == LogoBack.WHITE) themeTexts(lightPalette())
        if (kind == Backing.PLATE) paintShade(Color.BLACK) else paintShade(colour)
        shade.visibility = View.VISIBLE
        veil = veilOf(colour)
        lastArt = art; shownFor = 0
        accent = vividColor(art) ?: Themes.color(a, R.color.accent_action)
        placeFade()
        paintAccent()
    }

    /**
     * A see-through logo (#210) sits inside the card's outline, which stays as without a picture: the logo and the
     * darkening under the texts (kept, the white texts may be over the logo) stop just inside the line.
     */
    private fun insetInsideOutline(on: Boolean) {
        val m = if (on) dp(OUTLINE_INSET_DP) else 0
        for (v in listOf(picture, shade)) {
            val lp = v.layoutParams as FrameLayout.LayoutParams
            if (lp.leftMargin != m) { lp.setMargins(m, m, m, m); v.layoutParams = lp }
        }
    }

    private var paintedAccent: Int? = null

    /** Soft's round of the text's colour at [alpha] behind a button. */
    internal fun softRound(alpha: Float, ink: Int = Color.WHITE) = GradientDrawable().apply {
        cornerRadius = dp(cornerDp).toFloat(); setColor((ink and 0x00FFFFFF) or ((alpha * 255).toInt() shl 24))
    }

    /** Soft: the player's buttons in the texts' colour, whatever the cover's; white on a picture. */
    private fun softControls() {
        val ink = palette?.value ?: if (plain == true) Themes.color(a, R.color.text_value) else Color.WHITE
        play.background = softRound(SOFT_PLAY, ink); play.imageTintList = ColorStateList.valueOf(ink)
        skips.forEach { it.background = softRound(SOFT_SKIP, ink) }
        progress?.progressTintList = ColorStateList.valueOf((ink and 0x00FFFFFF) or ((SOFT_PROGRESS * 255).toInt() shl 24))
        (cornerView as? ImageView)?.let { it.background = softRound(SOFT_CORNER, ink); it.imageTintList = ColorStateList.valueOf(ink) }
    }

    private fun paintAccent() {
        if (Soft.on(a)) { softControls(); return }
        if (paintedAccent == accent) return
        paintedAccent = accent
        play.background = GradientDrawable().apply { cornerRadius = dp(if (large) LARGE_DP / 2 else 38).toFloat(); setColor(accent) }
        progress?.progressTintList = ColorStateList.valueOf(accent)
    }

    companion object {
        private const val LINE_GAP_DP = 10
        /** Soft: rgba(18, 15, 22, .46) over the picture, the buttons' rounds and the progress in the texts' colour. */
        internal const val SOFT_VEIL = 0x75120F16
        internal const val SOFT_PLAY = .24f
        private const val SOFT_SKIP = .10f
        internal const val SOFT_CORNER = .16f
        private const val SOFT_PROGRESS = .88f
        /** The title's sizes on a card too short for its own, and the smallest artist line then. */
        private val FIT_TITLE_SP = floatArrayOf(42f, 36f, 30f, 26f, 22f)
        private const val FIT_ARTIST_SP = 18f
        /** The corner's button: its size, its distance to the card's edges and to the texts, the narrowest card that has it. */
        internal const val CORNER_DP = 72
        /** The Simple home's buttons: previous and next, the play button's width. */
        internal const val LARGE_DP = 118
        internal const val LARGE_PLAY_DP = 214
        private const val CORNER_GAP_DP = 14
        private const val CORNER_TEXT_GAP_DP = 10
        private const val CORNER_MIN_WIDTH_DP = 320
        /** From this height, the texts always stay below the corner's button. */
        private const val CORNER_TALL_DP = 370
        /** Just inside the card's outline (1.5 dp line): a see-through logo never covers it. */
        private const val OUTLINE_INSET_DP = 3
        /** A logo's size: this share of the largest that fits (12/12: 50 %, was 70 %). */
        internal const val LOGO_SCALE = 0.50f
        /** A see-through logo's tile: the logo's margin inside it and its corners (the cards' small tiles). */
        internal const val TILE_PAD_DP = 10
        internal const val TILE_RADIUS_DP = 12
        /** The watermark's left veil: this share of the card's width (12/12: wider than the bottom one). */
        internal const val WATERMARK_VEIL = 0.60f
        /** A logo toned down a little into the card's panel, both themes: 85 % opacity (12/12: not too much). */
        internal const val LOGO_ALPHA = 217
        fun apply(a: Activity, b: ActivityMainBinding): MediaStyle? = try {
            MediaStyle(a, b.mediaPlay, b.mediaProgress).apply {
                b.mediaAlbum.visibility = View.GONE
                buildImmersive(b.mediaCard, b.mediaCard.getChildAt(0), b.mediaInfo, b.mediaTitle, b.mediaArtist, b.mediaPrev, b.mediaNext)
            }
        } catch (e: Exception) { app.mg4dash.system.Log.w("Media", "player style: ${e.message}"); null }

        /** Simple home: the same player, larger. */
        fun immersive(a: Activity, card: LinearLayout, head: View, info: LinearLayout, title: TextView, artist: TextView,
                      prev: ImageView, play: ImageView, next: ImageView, progress: android.widget.ProgressBar): MediaStyle? = try {
            MediaStyle(a, play, progress, large = true).apply { buildImmersive(card, head, info, title, artist, prev, next) }
        } catch (e: Exception) { app.mg4dash.system.Log.w("Media", "simple player: ${e.message}"); null }

        /**
         * Image without its black (or almost black) bands at the top and bottom, as on 16:9
         * radio covers put in a square. At most 35 % removed from each side. MG4Radio's DAB+ logos: see MediaHub.blank.
         */
        fun cropBars(b: Bitmap, frameW: Int, frameH: Int): Bitmap {
            val h = b.height; val w = b.width
            if (h < 20 || w < 20) return b
            val step = maxOf(1, w / 60)
            fun dark(y: Int): Boolean {
                var n = 0; var bright = 0
                for (x in 0 until w step step) {
                    val c = b.getPixel(x, y); n++
                    if (Color.red(c) > 28 || Color.green(c) > 28 || Color.blue(c) > 28) bright++
                }
                return bright * 20 <= n   // at most 5 % of light pixels
            }
            val max = h * 35 / 100
            var top = 0; while (top < max && dark(top)) top++
            var bottom = 0; while (bottom < max && dark(h - 1 - bottom)) bottom++
            if (top + bottom < h / 20) return b
            // No more than what keeps the enlarged image within the frame's width (never cropped on the sides)
            val minH = ((w.toLong() * frameH + frameW - 1) / frameW).toInt()
            val newH = maxOf(h - top - bottom, minH)
            if (newH >= h) return b
            val cut = h - newH
            val cutTop = minOf(top, Math.round(cut * top / (top + bottom).toFloat()))
            return Bitmap.createBitmap(b, 0, cutTop, w, newH)
        }

        /** A logo ready to show: [art] without its see-through margins, its [shape] for [LogoBack]. */
        internal class Logo(val art: Bitmap, val shape: LogoBack.Shape)
        /** How a logo sits (14/12): on its own plate, on the theme's panel, on white or almost black. */
        enum class Backing { PLATE, THEME, SOLID }
        private var logoSrc: Bitmap? = null
        private var logoReady: Logo? = null
        /** Once per logo (the same bitmap comes back at each publish). */
        internal fun logo(src: Bitmap): Logo {
            if (src === logoSrc) logoReady?.let { return it }
            val trimmed = trimTransparent(src)
            val px = IntArray(trimmed.width * trimmed.height)
            trimmed.getPixels(px, 0, trimmed.width, 0, 0, trimmed.width, trimmed.height)
            val out = Logo(trimmed, LogoBack.shape(px, trimmed.width, trimmed.height))
            logoSrc = src; logoReady = out
            return out
        }

        /** [l]'s background on a panel of colour [panel] (opaque), and how it was chosen. */
        internal fun backing(l: Logo, panel: Int): Pair<Backing, Int> {
            val c = LogoBack.backing(l.shape, panel)
            return when {
                l.shape.plate != null -> Backing.PLATE to c
                c == panel -> Backing.THEME to c
                else -> Backing.SOLID to c
            }
        }

        /**
         * The media card's panel without a picture, opaque, in the current look: the screen's background halfway down
         * (the panel itself is see-through, the background's top and bottom colours mixed half and half), or over a
         * home picture the cards' fill (black in the dark look, white in the light one).
         */
        fun panelColor(c: android.content.Context): Int {
            val fill = FadeOutline.cardFill(c)
            if (fill != 0) return fill or (0xFF shl 24)
            return androidx.core.graphics.ColorUtils.blendARGB(Themes.color(c, R.color.bg_top), Themes.color(c, R.color.bg_bottom), 0.5f) or (0xFF shl 24)
        }

        /** The bitmap without its fully see-through margins (the box of its visible pixels). */
        fun trimTransparent(b: Bitmap): Bitmap {
            if (!b.hasAlpha()) return b
            val w = b.width; val h = b.height
            val row = IntArray(w)
            var top = -1; var bottom = -1; var left = w; var right = -1
            for (y in 0 until h) {
                b.getPixels(row, 0, w, 0, y, w, 1)
                var any = false
                for (x in 0 until w) if (row[x] ushr 24 != 0) { any = true; if (x < left) left = x; if (x > right) right = x }
                if (any) { if (top < 0) top = y; bottom = y }
            }
            if (top < 0) return b
            if (left == 0 && top == 0 && right == w - 1 && bottom == h - 1) return b
            return Bitmap.createBitmap(b, left, top, right - left + 1, bottom - top + 1)
        }

        /** The logo over the theme's background, once per logo (the same bitmap comes back at each publish). */
        private var logoIn: Bitmap? = null
        private var logoOut: Bitmap? = null
        private var logoBg = 0
        internal fun onBackground(b: Bitmap, bg: Int): Bitmap {
            if (b === logoIn && bg == logoBg) logoOut?.let { return it }
            val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(out).apply { drawColor(bg); drawBitmap(b, 0f, 0f, null) }
            logoIn = b; logoOut = out; logoBg = bg
            return out
        }

        /** Almost uniformly black image. MG4Radio's DAB+ logos: see MediaHub.blank. */
        fun isBlank(b: Bitmap): Boolean {
            val step = maxOf(1, b.width / 24)
            var bright = 0; var n = 0
            for (x in 0 until b.width step step) for (y in 0 until b.height step step) {
                val c = b.getPixel(x, y); n++
                if (Color.red(c) > 24 || Color.green(c) > 24 || Color.blue(c) > 24) bright++
            }
            return n > 0 && bright * 50 < n   // less than 2 % of non-black pixels
        }

        /** Average colour of the image's left band (extension when it does not have the card's shape). */
        fun edgeColor(b: Bitmap): Int {
            var r = 0L; var g = 0L; var bl = 0L; var n = 0L
            val w = maxOf(1, b.width / 12)
            for (x in 0 until w step 2) for (y in 0 until b.height step 3) {
                val c = b.getPixel(x, y); r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++
            }
            if (n == 0L) return 0xFF2A3140.toInt()
            return Color.rgb((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
        }

        /** Average colour of the image's bottom band (extension when a wide cover sits at the top of a square/tall card). */
        fun bottomEdgeColor(b: Bitmap): Int {
            var r = 0L; var g = 0L; var bl = 0L; var n = 0L
            val band = maxOf(1, b.height / 12)
            for (y in (b.height - band) until b.height step 2) for (x in 0 until b.width step 3) {
                val c = b.getPixel(x, y); r += Color.red(c); g += Color.green(c); bl += Color.blue(c); n++
            }
            if (n == 0L) return 0xFF2A3140.toInt()
            return Color.rgb((r / n).toInt(), (g / n).toInt(), (bl / n).toInt())
        }

        /** Dominant vivid colour: the hue (in 30° slices) weighing most in saturation × brightness. */
        fun vividColor(b: Bitmap): Int? {
            val w = FloatArray(12); val hsv = FloatArray(3)
            val sum = Array(12) { FloatArray(3) }
            val step = maxOf(1, b.width / 80)
            for (x in 0 until b.width step step) for (y in 0 until b.height step step) {
                Color.colorToHSV(b.getPixel(x, y), hsv)
                if (hsv[1] < 0.35f || hsv[2] < 0.45f) continue
                val k = (hsv[0] / 30f).toInt() % 12; val wt = hsv[1] * hsv[2]
                w[k] += wt; sum[k][0] += hsv[0] * wt; sum[k][1] += hsv[1] * wt; sum[k][2] += hsv[2] * wt
            }
            val k = w.indices.maxByOrNull { w[it] } ?: return null
            if (w[k] == 0f) return null
            // Saturated and light enough to stand out on the darkened image
            return Color.HSVToColor(floatArrayOf(sum[k][0] / w[k], maxOf(0.65f, sum[k][1] / w[k]), maxOf(0.85f, sum[k][2] / w[k])))
        }
    }

    /** One step more to fit the card's height ([step] from 1); false when nothing more can go. 0: everything back. */
    private fun fitStep(step: Int): Boolean {
        val title = texts[0]
        val artist = texts[1]
        when (step) {
            0 -> {
                fullSize()
                radioLine.maxLines = 2; title.maxLines = 2; fitHidden = false
                radioLine.visibility = if (radioLine.text.isNullOrBlank()) View.GONE else View.VISIBLE
                artist.visibility = if (analog && artist.text.isNullOrBlank()) View.GONE else View.VISIBLE
            }
            // The frequency under the RDS name first (the name says the station)
            1 -> { if (!analog || artist.visibility != View.VISIBLE) return fitStep(2); artist.visibility = View.GONE; fitHidden = true }
            2 -> { if (radioLine.visibility != View.VISIBLE || radioLine.lineCount <= 1) return fitStep(3); radioLine.maxLines = 1 }
            3 -> { if (radioLine.visibility != View.VISIBLE) return fitStep(4); radioLine.visibility = View.GONE; fitHidden = true }
            4 -> { if (title.maxLines <= 1) return fitStep(5); title.maxLines = 1 }
            // Then smaller texts (18/12: without a cover the large title cut the buttons on Grand affichage)
            in 5 until 5 + FIT_TITLE_SP.size -> {
                val sp = a.resources.displayMetrics.scaledDensity
                val size = FIT_TITLE_SP[step - 5] * sp
                if (title.textSize <= size) return fitStep(step + 1)
                if (fitSizes == null) fitSizes = title.textSize to artist.textSize
                title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
                val under = maxOf(size * 0.7f, FIT_ARTIST_SP * sp)
                if (artist.textSize > under) artist.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, under)
                fitTo = title.textSize to artist.textSize
            }
            else -> return false
        }
        return true
    }

    /** The title's and artist's sizes before [fitStep] made them smaller, and the ones it gave them. */
    private var fitSizes: Pair<Float, Float>? = null
    private var fitTo: Pair<Float, Float>? = null
    /** Back to the full sizes, except for a text given another size since. */
    private fun fullSize() {
        val (title, artist) = fitSizes ?: return
        if (texts[0].textSize == fitTo?.first) texts[0].setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, title)
        if (texts[1].textSize == fitTo?.second) texts[1].setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, artist)
        fitSizes = null; fitTo = null
    }

    /** FM or AM now: the title is the RDS name (or the frequency) and the artist line the frequency. */
    private var analog = false

    /** The radio text hidden for room: shown again by [radioLines] only if it fits. */
    private var fitHidden = false
}

/**
 * A column that gives up room, one [shrink] step at a time, until its children fit its height (the play button never cut
 * at the bottom of a short card). Step 0 puts everything back before each measure.
 */
private class FitColumn(c: android.content.Context, private val shrink: (Int) -> Boolean) : LinearLayout(c) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        shrink(0)
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val room = MeasureSpec.getSize(heightMeasureSpec)
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED || room <= 0) return
        var step = 1
        while (needed() > room && shrink(step)) { step++; super.onMeasure(widthMeasureSpec, heightMeasureSpec) }
    }

    /** The children's own heights, margins and padding: what the column needs, its spacer left out. */
    private fun needed(): Int {
        var h = paddingTop + paddingBottom
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == View.GONE) continue
            val lp = v.layoutParams as LayoutParams
            if (lp.weight > 0f) continue
            h += v.measuredHeight + lp.topMargin + lp.bottomMargin
        }
        return h
    }
}
