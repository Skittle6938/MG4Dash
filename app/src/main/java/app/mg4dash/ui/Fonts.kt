package app.mg4dash.ui

import android.graphics.Typeface
import java.util.concurrent.ConcurrentHashMap

/** Process-wide cache of system Typeface variants to avoid repeated Typeface.create() lookups. */
object Fonts {
    private val cache = ConcurrentHashMap<Pair<String, Int>, Typeface>()

    fun of(family: String, style: Int = Typeface.NORMAL): Typeface =
        cache.getOrPut(family to style) { Typeface.create(family, style) }

    val regular: Typeface by lazy { of("sans-serif", Typeface.NORMAL) }
    val medium: Typeface by lazy { of("sans-serif-medium", Typeface.NORMAL) }
    val mediumBold: Typeface by lazy { of("sans-serif-medium", Typeface.BOLD) }
    val light: Typeface by lazy { of("sans-serif-light", Typeface.NORMAL) }
}
