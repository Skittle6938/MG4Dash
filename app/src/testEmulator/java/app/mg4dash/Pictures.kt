package app.mg4dash

/**
 * The pictures some checks also save, for a person to look at: only with -Ppictures or -PallTests. Drawn and written at
 * every run they took longer than the checks (MediaFitTest: 220 s, 18/12).
 */
object Pictures { val wanted: Boolean = System.getProperty("mg4dash.pictures") == "true" }
