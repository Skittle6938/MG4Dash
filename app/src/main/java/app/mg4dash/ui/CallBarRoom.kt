package app.mg4dash.ui

import android.view.View
import android.widget.LinearLayout
import app.mg4dash.system.Log

/**
 * The car's call bar kept off the vertical menu bar (#161): once a call is answered, SAIC's phone
 * (com.saicmotor.btphone, A9_Btphone_Ob_V1.0.0.141) shows a small window against the screen's right edge, 15 % down
 * (STATUS_BAR_PANEL, gravity top end, 361 × 180 on the car, 01/12), its place written in its code: no overlay can
 * move it, and its whole surface takes the touches. Over a bar on the right it covered the Android Auto icon.
 * The bar leaves a gap where that window is: the icons above it stay, the others go under it; they come back after
 * the call. The window's place is read from the window list each time, never assumed. The bottom bar is not
 * concerned.
 */
object CallBarRoom {
    private const val TAG = "CallBarRoom"
    const val PHONE = "com.saicmotor.btphone"
    /** The window's owner line in the window list. */
    private const val OWNER = "package=$PHONE"
    private const val POLL_MS = 1_500L
    /** A window this tall or more is the phone's own screen, not its bar: nothing to make room for. */
    private const val MAX_BAR_SHARE = 0.6f

    /**
     * The call bar's window type: the incoming call's banner (SYSTEM_DIALOG, 1920 x 403, brief, answered there) is
     * left alone.
     */
    private const val CALL_BAR_TYPE = "ty=STATUS_BAR_PANEL"

    /**
     * SAIC's large call window (BTCallingWindow: TYPE_SYSTEM_DIALOG, the screen's width, 720 px high), told from the
     * incoming call's banner (the same type, 403 px high) by its height.
     */
    private const val LARGE_TYPE = "ty=SYSTEM_DIALOG"
    private const val LARGE_MIN_PX = 540

    /** Frames [l, t, r, b] of the phone's windows of [type] shown (the call bar's by default), from `dumpsys window windows`. */
    fun phoneFrames(dump: List<String>, type: String = CALL_BAR_TYPE): List<IntArray> {
        val out = ArrayList<IntArray>()
        var mine = false; var bar = false; var shown = true; var surface = false; var frame: IntArray? = null
        fun close() { if (mine && bar && shown && surface) frame?.let { out += it } }
        for (l in dump) {
            val t = l.trim()
            if (t.startsWith("Window #")) {
                close()
                mine = t.contains(PHONE); bar = false; shown = true; surface = false; frame = null
                continue
            }
            if (t.contains(OWNER)) mine = true
            if (t.startsWith("mAttrs=")) bar = t.contains(type)
            if (t.startsWith("mViewVisibility=")) shown = t.substringBefore(' ') == "mViewVisibility=0x0"
            if (t.startsWith("mHasSurface=")) surface = t.startsWith("mHasSurface=true")
            if (t.startsWith("mFrame=") && frame == null) {
                val n = Regex("-?\\d+").findAll(t.substringBefore(" last")).map { it.value.toInt() }.toList()
                if (n.size >= 4) frame = intArrayOf(n[0], n[1], n[2], n[3])
            }
        }
        close()
        return out
    }

    /**
     * The band [top, bottom] of the bar (px from its top) that [frames] cover, the bar being [bar] = [l, t, r, b] on
     * the screen; null when none crosses it. A frame as tall as most of the bar (the phone's own screen) is left
     * out: it covers the bar whatever we do.
     */
    fun band(bar: IntArray, frames: List<IntArray>): IntArray? {
        val h = bar[3] - bar[1]
        if (h <= 0) return null
        var top = Int.MAX_VALUE; var bottom = Int.MIN_VALUE
        for (f in frames) {
            val crosses = f[0] < bar[2] && f[2] > bar[0] && f[1] < bar[3] && f[3] > bar[1]
            if (!crosses || f[3] - f[1] >= h * MAX_BAR_SHARE) continue
            top = minOf(top, f[1] - bar[1]); bottom = maxOf(bottom, f[3] - bar[1])
        }
        return if (top > bottom) null else intArrayOf(top.coerceAtLeast(0), bottom.coerceAtMost(h))
    }

    /**
     * The gap for [n] icons sharing [space] px equally, the band [top, bottom] (px from the icons' start) to leave
     * free: how many icons stay above it and the gap's height, so the next icon starts at the band's bottom. As many
     * as fit wholly above the band stay there; none, the gap is the band's bottom. Null without icons.
     */
    fun gap(space: Int, n: Int, top: Int, bottom: Int): Pair<Int, Int>? {
        if (n <= 0 || space <= 0) return null
        for (k in n - 1 downTo 0) {
            // k icons of (space - g) / n each, then the gap g ending at the band's bottom
            val g = ((bottom - k.toFloat() * space / n) / (1f - k.toFloat() / n))
            if (g < 0 || g >= space) continue
            val icon = (space - g) / n
            if (k * icon <= top) return k to Math.round(g)
        }
        return null
    }

    /** The window list, read by `dumpsys` (tests replace it). */
    internal var dump: () -> List<String>? = {
        try {
            val p = Runtime.getRuntime().exec(arrayOf("dumpsys", "window", "windows"))
            val lines = p.inputStream.bufferedReader().readLines(); p.waitFor()
            lines
        } catch (e: Throwable) { Log.w(TAG, "window list: ${e.message}"); null }
    }

    /** One reading shared by the bar's gap and [app.mg4dash.system.CallScreenGuard] within a second. */
    private var lastDump: Pair<Long, List<String>?>? = null
    @Synchronized internal fun windowList(): List<String>? {
        val now = android.os.SystemClock.elapsedRealtime()
        lastDump?.let { (at, l) -> if (now - at < 1_000) return l }
        return dump().also { lastDump = now to it }
    }

    /** Tests: no reading kept. */
    @Synchronized internal fun forget() { lastDump = null }

    /** The phone's call bar windows on screen now (null if unreadable). */
    internal var read: () -> List<IntArray>? = { windowList()?.let { phoneFrames(it) } }

    /** SAIC's large call window on screen now. */
    fun largeCallWindow(): Boolean = windowList()?.let { large(it) } == true

    internal fun large(dump: List<String>): Boolean = phoneFrames(dump, LARGE_TYPE).any { it[3] - it[1] >= LARGE_MIN_PX }

    /** The gap's view in the bar, by its tag. */
    private const val GAP_TAG = "call_bar_gap"

    /** Watches [bar] (vertical) while it is attached: the gap follows the call window, gone without it. */
    fun watch(bar: LinearLayout) {
        val tick = object : Runnable {
            override fun run() {
                if (!bar.isAttachedToWindow) return
                if (!Fullscreen.inCall(bar.context)) { apply(null); bar.postDelayed(this, POLL_MS); return }
                val xy = IntArray(2); bar.getLocationOnScreen(xy)
                val box = intArrayOf(xy[0], xy[1], xy[0] + bar.width, xy[1] + bar.height)
                Thread {
                    val frames = read() ?: return@Thread
                    val b = band(box, frames)
                    bar.post { apply(b); if (bar.isAttachedToWindow) bar.postDelayed(this, POLL_MS) }
                }.start()
            }

            fun apply(band: IntArray?) {
                val old = bar.findViewWithTag<View>(GAP_TAG)
                // The icons: the bar's children sharing its height (the fog light's room above them has none)
                val icons = (0 until bar.childCount).map { bar.getChildAt(it) }
                    .filter { it !== old && ((it.layoutParams as? LinearLayout.LayoutParams)?.weight ?: 0f) > 0f }
                val first = icons.firstOrNull() ?: return
                val start = first.top - (first.layoutParams as LinearLayout.LayoutParams).topMargin - (old?.takeIf { bar.indexOfChild(it) < bar.indexOfChild(first) }?.height ?: 0)
                val space = bar.height - bar.paddingBottom - start
                val g = band?.let { gap(space, icons.size, it[0] - start, it[1] - start) }
                if (g == null) {
                    if (old != null) { bar.removeView(old); Log.i(TAG, "call bar gone: icons back") }
                    return
                }
                val (k, h) = g
                val at = bar.indexOfChild(icons[k])
                if (old != null && old.layoutParams.height == h && bar.indexOfChild(old) == at - 1) return
                if (old != null) bar.removeView(old)
                bar.addView(View(bar.context).apply { tag = GAP_TAG }, bar.indexOfChild(icons[k]), LinearLayout.LayoutParams(-1, h))
                Log.i(TAG, "call bar over the menu bar (band ${band[0]}..${band[1]}): $k icon(s) above, a gap of ${h}px")
            }
        }
        bar.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { bar.removeCallbacks(tick); bar.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { bar.removeCallbacks(tick) }
        })
        if (bar.isAttachedToWindow) bar.post(tick)
    }
}
