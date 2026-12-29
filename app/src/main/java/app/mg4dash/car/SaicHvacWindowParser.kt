package app.mg4dash.car

/**
 * Pure JVM parser helpers for legacy `_P` SystemUI `"hvac page"` window dumps (`dumpsys window windows`).
 * Extracted from `CarBridge` so window-state inspection is cleanly unit-testable and isolated.
 */
object SaicHvacWindowParser {
    fun isHvacFocus(lines: List<String>): Boolean =
        lines.any { it.contains("mCurrentFocus") && it.contains("hvac page", ignoreCase = true) }

    fun findVisibleHvacTopY(lines: List<String>): Int? {
        var inHvacBlock = false
        var hasSurface = false
        var isVisible = false
        var topY: Int? = null
        for (raw in lines) {
            val line = raw.trim()
            if (line.startsWith("Window #")) {
                if (inHvacBlock && hasSurface && isVisible && topY != null) return topY
                inHvacBlock = line.contains("hvac page", ignoreCase = true)
                hasSurface = false
                isVisible = false
                topY = null
                continue
            }
            if (!inHvacBlock) continue
            if (line.contains("mHasSurface=true")) hasSurface = true
            if (line.contains("mViewVisibility=0x0") || line.contains("isOnScreen=true")) isVisible = true
            if (topY == null && line.startsWith("mFrame=")) {
                // Example: mFrame=[0,0][1920,720]
                val comma = line.indexOf(',')
                val close = line.indexOf(']', comma + 1)
                if (comma > 0 && close > comma) {
                    topY = line.substring(comma + 1, close).toIntOrNull()
                }
            }
        }
        return if (inHvacBlock && hasSurface && isVisible && topY != null) topY else null
    }
}
