package app.mg4dash.car

/**
 * Callback interface decoupling the `car` layer from `app.mg4dash.ui.Fullscreen`.
 * Wired once during app startup in `LauncherApp.startAll()`.
 */
interface FullscreenRecovery {
    val afterPageMs: Long
    fun afterClimateAction(why: String)
    fun afterSaicPage(why: String, delayMs: Long = afterPageMs, precheckedBars: Boolean = false)
    fun redoWanted(legacy: Boolean, maintenance: Boolean, fullscreen: Boolean): Boolean
    fun saicBarsShown(windowDumpLines: List<String>): Boolean
}
