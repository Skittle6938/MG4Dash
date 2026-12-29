package app.mg4dash.ui.navigation

import app.mg4dash.ui.Dock

/**
 * Contract implemented by the Home host (`MainActivity`) so `ui/` and `system/` components
 * can coordinate navigation and overlays without depending directly on `MainActivity`.
 */
interface HomeHost {
    val currentPage: Dock.Page
    val mountedVertical: Boolean
    fun showPage(page: Dock.Page): Boolean
    fun exitMapFullscreen()
    fun editCards()
}
