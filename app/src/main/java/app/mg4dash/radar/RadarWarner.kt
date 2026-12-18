package app.mg4dash.radar

import android.content.Context
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import app.mg4dash.ui.HomeSlots

/**
 * The speed camera alerter on or off: a choice of its own (Settings › Car, its shortcut tile), no longer whether its
 * card is in a place of home. It follows the profile and works on every home style.
 */
object RadarWarner {
    const val KEY = "radar_on"

    /** On for this profile. Never chosen yet (an older version's settings): as before, while its card is in a place. */
    fun on(prefs: Prefs): Boolean =
        if (prefs.raw.contains(KEY)) prefs.raw.getBoolean(KEY, false) else placed(prefs)

    /** The Speed cameras card is in a place of the home shown (the Simple home has no places). */
    internal fun placed(prefs: Prefs): Boolean {
        val off = HomeSlots.switchedOff(prefs)
        return prefs.homeStyle != 1 && HomeSlots.Card.RADAR !in off &&
            HomeSlots.load(prefs, HomeSlots.layoutOf(prefs), off).slotOf(HomeSlots.Card.RADAR) != null
    }

    /** Starts or stops the alerter as chosen; once on because of its card, that is written down and the card no longer
     * decides. Not written while off: the card may be in another home's layout (updated while on the Simple home). */
    fun sync(c: Context) {
        val prefs = Prefs(c)
        if (!prefs.raw.contains(KEY) && placed(prefs)) prefs.raw.edit().putBoolean(KEY, true).apply()
        if (on(prefs) && !Maintenance.blocks(c, "speed camera alerter")) RadarRepo.start(c) else RadarRepo.stop()
    }

    fun set(c: Context, on: Boolean) {
        Prefs(c).raw.edit().putBoolean(KEY, on).apply()
        sync(c)
    }
}
