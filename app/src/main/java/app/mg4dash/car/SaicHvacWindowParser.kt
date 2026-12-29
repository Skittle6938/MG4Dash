package app.mg4dash.car

/**
 * Pure JVM parser helpers for legacy `_P` SystemUI `"hvac page"` window dumps (`dumpsys window windows`).
 * Extracted from `CarBridge` so window-state inspection is cleanly unit-testable and isolated.
 */
object SaicHvacWindowParser {
    private val PACKAGE_RE = Regex("""\bpackage=([\w.]+)""")
    private val FRAME_TOP_RE = Regex("""mFrame=\[-?\d+,(-?\d+)]\[-?\d+,-?\d+]""")
    private val ATTRS_POS_RE = Regex("""mAttrs=\{\(-?\d+,(-?\d+)\)""")

    class HvacMatch(val topY: Int?)

    fun isHvacFocus(lines: List<String>): Boolean =
        lines.any { it.contains("mCurrentFocus") && it.contains("hvac page", ignoreCase = true) }

    fun findVisibleSaicHvac(lines: List<String>): HvacMatch? {
        var inHvacPage = false
        var otherPackage = false
        var hasOnScreenTrue = false
        var hasVisibleTrue = false
        var hasSurfaceTrue = false
        var viewVisZero = false
        var explicitlyHidden = false
        var frameTopY: Int? = null
        var attrsTopY: Int? = null
        fun blockMatch(): HvacMatch? {
            if (!inHvacPage || otherPackage || explicitlyHidden) return null
            if (!(hasOnScreenTrue || hasVisibleTrue || (hasSurfaceTrue && viewVisZero))) return null
            return HvacMatch(frameTopY ?: attrsTopY)
        }
        for (raw in lines) {
            val t = raw.trim()
            if (t.startsWith("Window #")) {
                blockMatch()?.let { return it }
                inHvacPage = t.contains("hvac page", ignoreCase = true)
                otherPackage = false
                hasOnScreenTrue = false
                hasVisibleTrue = false
                hasSurfaceTrue = false
                viewVisZero = false
                explicitlyHidden = false
                frameTopY = null
                attrsTopY = null
                continue
            }
            if (!inHvacPage) continue
            PACKAGE_RE.find(t)?.let { if (it.groupValues[1] != "com.android.systemui") otherPackage = true }
            FRAME_TOP_RE.find(t)?.let { frameTopY = it.groupValues[1].toIntOrNull() }
            ATTRS_POS_RE.find(t)?.let { attrsTopY = it.groupValues[1].toIntOrNull() }
            if ("isOnScreen=true" in t) hasOnScreenTrue = true
            if ("isOnScreen=false" in t) explicitlyHidden = true
            if ("isVisible=true" in t) hasVisibleTrue = true
            if ("isVisible=false" in t) explicitlyHidden = true
            if ("mHasSurface=true" in t) hasSurfaceTrue = true
            if ("mViewVisibility=0x0" in t) viewVisZero = true
            if ("mViewVisibility=0x8" in t || "mViewVisibility=0x4" in t) explicitlyHidden = true
        }
        return blockMatch()
    }

    fun findVisibleHvacTopY(lines: List<String>): Int? = findVisibleSaicHvac(lines)?.topY

    fun isSaicHvacShown(lines: List<String>): Boolean =
        isHvacFocus(lines) || findVisibleSaicHvac(lines) != null
}
