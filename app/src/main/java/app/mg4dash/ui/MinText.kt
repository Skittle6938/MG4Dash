package app.mg4dash.ui

import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/**
 * No text under a floor on a page (04/12: the drive modes' names, 20 sp, are the smallest text of the Vehicle and
 * Energy pages). Every text of the page is checked whenever it is laid out (rows added later included): one below the
 * floor is raised to it; one fitted to its room ([FitText]) never goes under it. Texts drawn on a canvas (charts) take
 * the floor themselves.
 */
object MinText {
    /** The Vehicle and Energy pages' floor: the drive modes' names. */
    const val PAGE_SP = 20f

    /**
     * The text floor of the page [c] belongs to (null: none): texts built there take it at once, never drawn smaller
     * then enlarged at the next layout (the Energy page's figures blinked at each refresh, 04/12).
     */
    fun floorOf(c: android.content.Context?): Float? {
        var x = c
        while (x is android.content.ContextWrapper) { if (x is PageActivity) return x.textFloor; x = x.baseContext }
        return null
    }

    /** [sp], or the page's floor when larger. */
    fun at(c: android.content.Context?, sp: Float): Float = floorOf(c)?.let { maxOf(it, sp) } ?: sp

    /** [root]'s texts kept at [sp] or more, now and at every layout (detached automatically when removed). */
    fun keep(root: View, sp: Float = PAGE_SP) {
        apply(root, sp)
        val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener { apply(root, sp) }
        var registered = false
        fun register() {
            if (registered) return
            val vto = root.viewTreeObserver
            if (vto.isAlive) { vto.addOnGlobalLayoutListener(listener); registered = true }
        }
        fun unregister() {
            if (!registered) return
            val vto = root.viewTreeObserver
            if (vto.isAlive) vto.removeOnGlobalLayoutListener(listener)
            registered = false
        }
        if (root.isAttachedToWindow) register()
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { register() }
            override fun onViewDetachedFromWindow(v: View) { unregister() }
        })
    }

    /** One pass: every text of [v] at [sp] or more. */
    fun apply(v: View, sp: Float) {
        if (v is TextView) raise(v, sp)
        if (v is ViewGroup) for (i in 0 until v.childCount) apply(v.getChildAt(i), sp)
    }

    private fun raise(v: TextView, sp: Float) {
        val scale = v.resources.displayMetrics.scaledDensity
        FitText.floor(v, sp)
        if (v.textSize < sp * scale - .1f) v.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
    }
}
