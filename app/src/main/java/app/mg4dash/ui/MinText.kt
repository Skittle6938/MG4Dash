package app.mg4dash.ui

import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/**
 * No text under a floor on a page (04/12, owner: the drive modes' names, 20 sp, are the smallest text of the Vehicle and
 * Energy pages). Every text of the page is checked whenever it is laid out (rows added later included): one below the
 * floor is raised to it; one fitted to its room ([FitText]) never goes under it. Texts drawn on a canvas (charts) take
 * the floor themselves.
 */
object MinText {
    /** The Vehicle and Energy pages' floor: the drive modes' names. */
    const val PAGE_SP = 20f

    /** [root]'s texts kept at [sp] or more, now and at every layout. */
    fun keep(root: View, sp: Float = PAGE_SP) {
        apply(root, sp)
        root.viewTreeObserver.addOnGlobalLayoutListener { apply(root, sp) }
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
