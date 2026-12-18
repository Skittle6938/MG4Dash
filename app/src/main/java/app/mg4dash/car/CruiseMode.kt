package app.mg4dash.car

import app.mg4dash.R
import app.mg4dash.Tr
import app.mg4dash.system.Firmware

/**
 * The cruise control the car uses (#231), as the stock MG Pilot page offers it: off, ACC (distance alone) or TJA
 * (distance and lane centring), called ICA on the facelift (SWI132) and on SWI133. One set of values for every
 * firmware: those of A9 and SWI68/165; SWI133's mixed property is translated.
 */
object CruiseMode {
    const val ACC = 1
    const val TJA = 2
    const val OFF = 4
    /** SWI133 only: the limiter shares the selector. Shown, never sent. */
    const val LIMITER = 5
    /** The modes MG4Dash sets, in the order of the stock page. */
    val CHOICES = intArrayOf(OFF, ACC, TJA)

    /** The car's value as ours; null if it says anything else (unreadable: nothing is offered). */
    internal fun fromCar(v: Int?, route: DriveSettings.Route): Int? =
        if (route == DriveSettings.Route.VPM_133) when (v) { 0 -> OFF; 1, 2 -> LIMITER; 3 -> ACC; 4 -> TJA; else -> null }
        else v?.takeIf { it in CHOICES }

    internal fun toCar(mode: Int, route: DriveSettings.Route): Int? = when {
        mode !in CHOICES -> null
        route == DriveSettings.Route.VPM_133 -> when (mode) { ACC -> 3; TJA -> 4; else -> 0 }
        else -> mode
    }

    /** A star or the menu: ACC and TJA in turn, never off (from off or the limiter: ACC). */
    fun toggled(cur: Int): Int = if (cur == ACC) TJA else ACC

    /** The Vehicle page: off, ACC, TJA in turn. */
    fun next(cur: Int): Int = when (cur) { ACC -> TJA; TJA -> OFF; else -> ACC }

    fun label(v: Int?, gen: Firmware.Gen = Firmware.gen): String = when (v) {
        ACC -> Tr.s(R.string.cr_acc)
        TJA -> Tr.s(if (gen == Firmware.Gen.SWI132 || gen == Firmware.Gen.SWI133) R.string.cr_ica else R.string.cr_tja)
        OFF -> Tr.s(R.string.st_off)
        LIMITER -> Tr.s(R.string.cr_limiter)
        else -> "—"
    }
}
