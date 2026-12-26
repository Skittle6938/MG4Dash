package app.mg4dash.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import app.mg4dash.R

/**
 * Home panels in the style of the MG dashboard (issue #38): no solid background, a
 * thin outline, light at the top, fading downwards. The vertical bar keeps its background.
 * [stroke] false: no outline at all, only the card's fill over a home picture.
 */
class FadeOutline(private val d: Float, color: Int, private val fade: Boolean = true, private val fill: Int = 0, private val stroke: Boolean = true,
                  private val radius: Float = RADIUS * d) : Drawable() {
    private val rgb = color and 0x00FFFFFF
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.5f * d }
    private val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = fill }
    private val rect = RectF()
    private val colors = if (fade) intArrayOf(rgb or (0x8C shl 24), rgb or (0x40 shl 24), rgb)
        else intArrayOf(rgb or (0x70 shl 24), rgb or (0x70 shl 24), rgb or (0x70 shl 24))
    private val stops = floatArrayOf(0f, 0.55f, 1f)

    override fun onBoundsChange(b: android.graphics.Rect) {
        super.onBoundsChange(b)
        if (!stroke || b.isEmpty) { p.shader = null; return }
        p.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), colors, stops, Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        val b = bounds
        // Over a home picture (images-fond): the card's own background, at the opacity chosen
        if (fill ushr 24 != 0) {
            rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
            c.drawRoundRect(rect, radius, radius, back)
        }
        if (!stroke) return
        if (p.shader == null && !b.isEmpty) {
            p.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), colors, stops, Shader.TileMode.CLAMP)
        }
        val h = p.strokeWidth
        rect.set(b.left + h, b.top + h, b.right - h, b.bottom - h)
        // Taken in by its inset: its curve follows the card's corner (the clip of a map, a page, a detached window)
        val r = inset(radius, h)
        c.drawRoundRect(rect, r, r, p)
    }

    override fun setAlpha(a: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT

    /** A card's background only, at its corners (a card drawn over its content, over a home picture). */
    class Fill(private val d: Float, color: Int) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; this.color = color }
        private val rect = RectF()
        override fun draw(c: Canvas) {
            rect.set(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
            c.drawRoundRect(rect, RADIUS * d, RADIUS * d, p)
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /**
     * Frame of a page or an app awake (#98): the same corners as the card's clip, its outer edge on the card's edge.
     * [radius]: the corner of what it is drawn over, the cards' by default; a detached window's in the move mode is
     * larger, by its frame.
     */
    class Awake(private val d: Float, color: Int, width: Float, private val radius: Float = RADIUS * d) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = width; this.color = color }
        private val rect = RectF()
        override fun draw(c: Canvas) {
            val h = p.strokeWidth / 2
            rect.set(bounds.left + h, bounds.top + h, bounds.right - h, bounds.bottom - h)
            val r = inset(radius, h)
            c.drawRoundRect(rect, r, r, p)
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** Soft's climate panel: the panel's colour down to 55 % of its height, then towards a warm one. */
    private class Warm(private val top: Int, private val bottom: Int, private val radius: Float) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        override fun onBoundsChange(b: android.graphics.Rect) {
            rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
            p.shader = android.graphics.LinearGradient(0f, rect.top, 0f, rect.bottom, intArrayOf(top, top, bottom), floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
        }
        override fun draw(c: Canvas) { c.drawRoundRect(rect, radius, radius, p) }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(cf: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        /**
         * Corner radius of every card in Classic, in dp. The one to use is [radiusDp] (#15): the panels' outline, the clip
         * of the map, a page or an app, the player, the detached windows at rest and awake, their accent outline.
         */
        const val RADIUS = 14f

        /** The cards' corner radius in [c]'s style, in dp. */
        fun radiusDp(c: android.content.Context) = if (Soft.on(c)) Soft.PANEL.toFloat() else RADIUS

        /**
         * The cards' background over a home picture (images-fond): the theme's own background colour at the opacity
         * chosen; none (0) with the plain colours, as before.
         */
        fun cardFill(c: android.content.Context): Int {
            val light = Themes.isLight(c)
            if (app.mg4dash.system.Backgrounds.home(c, light) == null) return 0
            val a = Math.round(app.mg4dash.system.Backgrounds.opacity(c) * 2.55f)
            // Black in the dark look, white in the light one (03/12)
            return (a shl 24) or (if (light) 0xFFFFFF else 0x000000)
        }

        /**
         * The cards that show another app (the map and its app, the web app, Android Auto's picture and guidance): their
         * background stays opaque over a home picture. Not the media card: its cover's frame covers it, and without a
         * cover it is see-through like the others (#36).
         */
        val OPAQUE = setOf(HomeSlots.Card.MAP, HomeSlots.Card.WEB, HomeSlots.Card.AA, HomeSlots.Card.NAV)

        /** [v] keeps an opaque background over a home picture (see [OPAQUE]). */
        fun opaque(v: View) { v.setTag(R.id.card_opaque, true) }

        /** [radiusDp] in pixels. */
        fun radius(c: android.content.Context) = radiusDp(c) * c.resources.displayMetrics.density

        /** Radius of a line drawn [by] px inside a corner of radius [r]: the same curve, concentric. */
        fun inset(r: Float, by: Float) = (r - by).coerceAtLeast(0f)

        /** Tag of a panel filled to its edges (the map, a web page): rounded corners, the outline drawn over it. */
        const val FRONT = "fade_outline_front"

        /**
         * Applies the style to the panels (bg_panel background with the panels' elevation) once
         * layout is done; the (narrow) vertical bar is left as it is. The map and the web page
         * receive the same rounded corners and the same outline, drawn over them.
         * [more]: home cards left out of the screen for now (#97), styled for when they are placed.
         */
        fun applyTo(root: View, more: Collection<View> = emptyList()) {
            root.post { applyNow(root, more, requireWidth = true) }
        }

        /**
         * Same as [applyTo], synchronously, for a subtree of wide panels that may currently be GONE / unmeasured
         * (such as a settings tab page outside the vertical bar).
         */
        fun applyToSubtree(root: View) = applyNow(root, requireWidth = false)

        private fun applyNow(root: View, more: Collection<View> = emptyList(), requireWidth: Boolean = true) {
            val d = root.resources.displayMetrics.density
            val color = Themes.color(root.context, R.color.text_sub)
            val fade = app.mg4dash.system.Prefs(root.context).panelFade
            val fill = cardFill(root.context)
            // "None": no line around the cards, their own background kept
            val stroke = !app.mg4dash.system.Prefs(root.context).panelNone
            val soft = Soft.on(root.context); val corner = radius(root.context)
            // Soft: the panel's colour, no outline; the climate's panel goes warm towards its bottom
            fun soften(v: View) {
                val opaque = v.getTag(R.id.card_opaque) == true
                val r = (v.getTag(R.id.card_radius) as? Float)?.let { it * d } ?: corner
                val panel = Themes.color(root.context, R.color.panel)
                v.background = if (fill == 0 && v.getTag(R.id.card_warm) == true) Warm(panel, Themes.color(root.context, R.color.panel_warm), r)
                    else android.graphics.drawable.GradientDrawable().apply { setColor(if (fill == 0) panel else if (opaque) fill or (0xFF shl 24) else fill); cornerRadius = r }
                v.elevation = 0f
                if (v.tag != FRONT) return
                v.outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, r) }
                }
                v.clipToOutline = true
            }
            fun style(v: View) {
                if (soft) { soften(v); return }
                // Over a home picture: the card's background, fully opaque for a card showing another app or a picture
                val f = if (fill == 0) 0 else if (v.getTag(R.id.card_opaque) == true) fill or (0xFF shl 24) else fill
                // Once only: a card drawn over its content (FRONT) has it as its foreground, not twice (its two
                // see-through strokes over each other made its frame look brighter than the others')
                v.background = if (v.tag == FRONT) (if (f != 0) Fill(d, f) else null) else FadeOutline(d, color, fade, f, stroke); v.elevation = 0f
                if (v.tag == FRONT) {
                    v.outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, RADIUS * d) }
                    }
                    v.clipToOutline = true
                    v.foreground = FadeOutline(d, color, fade, 0, stroke)
                }
            }
            fun walk(v: View) {
                // Not the guidance banner: already shown when home is rebuilt during a trip, it lost its background
                if (v !is NavBanner && v.elevation >= 5.5f * d && v.background != null && (!requireWidth || v.width > 120 * d)) style(v)
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(root)
            more.filter { !it.isAttachedToWindow && it.elevation >= 5.5f * d && it.background != null }.forEach { style(it) }
        }
    }
}
