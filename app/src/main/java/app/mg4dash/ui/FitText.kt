package app.mg4dash.ui

import android.text.Editable
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextWatcher
import android.util.TypedValue
import android.widget.TextView

/**
 * A text as big as its room allows (04/12: no text as small as before on the Vehicle and Energy pages): from
 * [max] sp down to [min] sp, the largest size whose text holds in the view's width on at most its lines, whatever the
 * language. Followed when the text or the width changes. The view's width must be set by its parent (a weight, a fixed
 * width, match_parent), not by its own text.
 */
object FitText {
    const val STEP = .5f

    /** The largest size from [max] down to [min] (sp, in [STEP]s) for which [fits] (in px) is true; [min] if none. */
    fun size(max: Float, min: Float, scale: Float, fits: (Float) -> Boolean): Float {
        if (max <= min) return min
        val steps = kotlin.math.ceil(((max - min) / STEP).toDouble()).toInt()
        if (steps <= 0) return min
        var lo = 0
        var hi = steps - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val sp = max - mid * STEP
            if (sp <= min) {
                hi = mid - 1
            } else if (fits(sp * scale)) {
                found = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        return if (found >= 0) max - found * STEP else min
    }

    /**
     * [text] holds in [width] px (and [height] px) at [paint]'s size on at most [lines] lines, no word cut. Lint wants
     * LineBreaker's break strategy constant, which is API 29: the car runs API 28, and Layout's constant has the same value.
     */
    @android.annotation.SuppressLint("WrongConstant")
    fun holds(text: CharSequence, paint: TextPaint, width: Int, lines: Int, height: Int = Int.MAX_VALUE, pad: Boolean = false): Boolean {
        if (width <= 0 || text.isEmpty()) return true
        if (lines <= 1) return paint.measureText(text, 0, text.length) <= width && paint.fontSpacing <= height
        val l = StaticLayout.Builder.obtain(text, 0, text.length, paint, width).setIncludePad(pad)
            .setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE).setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE).build()
        if (l.lineCount > lines || l.height > height) return false
        // A word longer than the width is broken by the layout: not held
        val words = text.split(' ', '\n')
        return words.all { paint.measureText(it) <= width }
    }

    /** The width [text] needs on two lines at [paint]'s size: its best split between two words. */
    fun twoLineWidth(text: String, paint: TextPaint): Float {
        val words = text.split(' ')
        if (words.size < 2) return paint.measureText(text)
        return (1 until words.size).minOf { i ->
            maxOf(paint.measureText(words.take(i).joinToString(" ")), paint.measureText(words.drop(i).joinToString(" ")))
        }
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private data class CacheKey(
        val text: String, val width: Int, val height: Int, val max: Float, val min: Float,
        val lines: Int, val wrapBelow: Float?, val typeface: android.graphics.Typeface?,
        val transform: Class<*>?, val pad: Boolean, val scale: Float, val letterSpacing: Float,
    )

    private class Fit(
        val max: Float, val min: Float, val lines: Int, val wrapBelow: Float?,
        var lastKey: CacheKey? = null, var lastResult: Pair<Float, Int>? = null,
    )

    private class Group(val views: List<TextView>, var pending: Boolean = false)

    /**
     * [v] from [max] sp down to [min] sp, on at most [lines] lines; called again, the new sizes replace the old ones.
     * Cut with "…" only if even [min] does not hold. [wrapBelow]: on one line down to that size, else on two lines
     * (a long name in a narrow tile, in some languages).
     */
    fun apply(v: TextView, maxSp: Float, minSp: Float, lines: Int = 1, wrapBelow: Float? = null) {
        // On a page with a text floor: never under it, from the start
        val max = MinText.at(v.context, maxSp); val min = MinText.at(v.context, minSp)
        lines(v, if (wrapBelow != null) 1 else lines)
        v.ellipsize = android.text.TextUtils.TruncateAt.END
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, max)
        val first = v.getTag(app.mg4dash.R.id.fit_text) == null
        v.setTag(app.mg4dash.R.id.fit_text, Fit(max, min, lines, wrapBelow))
        if (!first) { later(v) { fit(v) }; return }
        val refit = Runnable { fit(v) }
        v.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ -> if (r - l != or_ - ol) later(v, refit) }
        v.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (v.text !is android.text.Spanned) {
                    val f = v.getTag(app.mg4dash.R.id.fit_text) as? Fit
                    val key = f?.lastKey
                    if (key != null && v.width > 0 && v.text.toString() == key.text) return
                }
                later(v, refit)
            }
        })
    }

    /** A fitted text never under [sp] ([MinText]): its sizes raised to it if lower; nothing for a text not fitted. */
    fun floor(v: TextView, sp: Float) {
        val f = v.getTag(app.mg4dash.R.id.fit_text) as? Fit ?: return
        if (f.min >= sp && f.max >= sp && (f.wrapBelow == null || f.wrapBelow >= sp)) return
        v.setTag(app.mg4dash.R.id.fit_text, Fit(maxOf(f.max, sp), maxOf(f.min, sp), f.lines, f.wrapBelow?.let { maxOf(it, sp) }))
        later(v) { fit(v) }
    }

    /**
     * Side by side, at one size (#242): that of the one whose word needs the smallest, whatever the language; the
     * hidden ones do not count. Each is already fitted ([apply]).
     */
    fun together(vs: List<TextView>) {
        val group = Group(vs)
        vs.forEach { it.setTag(app.mg4dash.R.id.fit_group, group); refit(it) }
    }

    /** Fitted again now (its font changed, e.g. bold when chosen). */
    fun refit(v: TextView) { later(v) { fit(v) } }

    /** After the current layout pass when shown; at once for a view not in a window (its posts would wait for one). */
    private fun later(v: TextView, r: Runnable) { if (v.isAttachedToWindow) v.post(r) else r.run() }

    /**
     * At most [n] lines; one line: kept on it and cut with "…" (maxLines alone would break it and hide the rest),
     * without changing its transformation (capitals).
     */
    private fun lines(v: TextView, n: Int) {
        if (v.maxLines != n) v.maxLines = n
        v.setHorizontallyScrolling(n == 1)
    }

    private fun fitGroup(group: Group) {
        val fits = group.views.filter { it.isShown }.mapNotNull { o -> best(o)?.let { Triple(o, it.first, it.second) } }
        if (fits.isEmpty()) return
        val common = fits.minOf { it.second }
        fits.forEach { (o, _, lines) -> put(o, common, lines) }
    }

    private fun fit(v: TextView) {
        val group = v.getTag(app.mg4dash.R.id.fit_group) as? Group
        if (group == null || !v.isShown) {
            val (own, n) = best(v) ?: return
            put(v, own, n)
            return
        }
        if (v.isAttachedToWindow) {
            if (group.pending) return
            group.pending = true
            mainHandler.post {
                group.pending = false
                fitGroup(group)
            }
            return
        }
        fitGroup(group)
    }

    private fun put(v: TextView, sp: Float, n: Int) {
        lines(v, n)
        if (kotlin.math.abs(v.textSize - sp * v.resources.displayMetrics.scaledDensity) > .1f) v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    }

    /** The size (sp) and the lines [v] holds best in; null while it has no width. */
    private fun best(v: TextView): Pair<Float, Int>? {
        val f = v.getTag(app.mg4dash.R.id.fit_text) as? Fit ?: return null
        val w = v.width - v.compoundPaddingLeft - v.compoundPaddingRight
        if (w <= 0) return null
        // A view of a set height (a chip): its lines must hold in it too; one sized by its text: no limit
        val lp = v.layoutParams
        val h = if (lp != null && lp.height > 0) v.height - v.compoundPaddingTop - v.compoundPaddingBottom else Int.MAX_VALUE
        val scale = v.resources.displayMetrics.scaledDensity
        val pad = v.includeFontPadding
        val rawSeq = v.text
        val spanned = rawSeq is android.text.Spanned
        val key = if (spanned) null else CacheKey(
            rawSeq.toString(), w, h, f.max, f.min, f.lines, f.wrapBelow, v.typeface,
            v.transformationMethod?.javaClass, pad, scale, v.letterSpacing,
        )
        if (key != null && key == f.lastKey) f.lastResult?.let { return it }
        val shown = v.transformationMethod?.getTransformation(rawSeq, v) ?: rawSeq
        val p = TextPaint(v.paint)
        fun best(lines: Int, min: Float) = size(f.max, min, scale) { px -> p.textSize = px; holds(shown, p, w, lines, h, pad) }
        val wrap = f.wrapBelow
        val result = if (wrap == null) best(f.lines, f.min) to f.lines else {
            val one = best(1, wrap)
            p.textSize = one * scale
            if (holds(shown, p, w, 1, h, pad)) one to 1 else best(2, f.min) to 2
        }
        if (key != null) {
            f.lastKey = key
            f.lastResult = result
        } else {
            f.lastKey = null
            f.lastResult = null
        }
        return result
    }
}
