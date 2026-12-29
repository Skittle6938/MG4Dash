package app.mg4dash.pages.energy

import android.content.Context
import android.os.SystemClock
import android.view.View
import androidx.core.content.ContextCompat
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeSpeed
import app.mg4dash.pages.EnergyPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * BMS property polling (Mutex-guarded off the main thread), schedule/heat/V2L writes,
 * and optimistic holds shared by [EnergyPage].
 */
internal class EnergyBmsRepository(private val context: Context) {
    private companion object {
        const val V2L_CONFIRM_MS = 10_000L
        const val HEAT_CONFIRM_MS = 4_000L
        const val TIME_HOLD_MS = 4_000L
    }

    private val reader = Mutex()

    var heatWanted: Boolean? = null
        private set
    private var heatWantedAt = 0L

    private var v2lWanted: Boolean? = null
    private var v2lWantedUntil = 0L

    var holdStartUntil = 0L
        private set
    var holdEndUntil = 0L
        private set

    suspend fun readProps(period: Int): EnergyPage.Props = reader.withLock {
        withContext(Dispatchers.IO) {
            ChargeSpeed.readCarCons()
            val chrg = period == 0
            fun f(newId: Int, oldId: Int?) = CarProps.getFloat(newId) ?: oldId?.let { CarProps.getFloat(it) }
            EnergyPage.Props(
                CarProps.getInt(CarProps.CHRG_TRGT_SOC), CarProps.getInt(CarProps.ALTNG_CHRG_CRNT),
                CarProps.getInt(CarProps.RESER_CTRL),
                CarProps.getInt(CarProps.RESER_ST_HOUR) to CarProps.getInt(CarProps.RESER_ST_MIN),
                CarProps.getInt(CarProps.RESER_SP_HOUR) to CarProps.getInt(CarProps.RESER_SP_MIN),
                CarProps.getInt(CarProps.V2X_SP_SOC),
                CarProps.getFloat(CarProps.BMS_PACK_VOL), CarProps.getFloat(CarProps.BMS_PACK_CRNT),
                floatArrayOf(
                    f(if (chrg) CarProps.CONS_TOTAL_AFT_CHRG else CarProps.CONS_TOTAL_AFT_ST, if (chrg) CarProps.OLD_TOTAL_AFT_CHRG else CarProps.OLD_TOTAL_AFT_ST) ?: -1f,
                    f(if (chrg) CarProps.CONS_ATC_AFT_CHRG else CarProps.CONS_ATC_AFT_ST, null) ?: -1f,
                    f(if (chrg) CarProps.CONS_ACCRY_AFT_CHRG else CarProps.CONS_ACCRY_AFT_ST, if (chrg) CarProps.OLD_ACC_AFT_CHRG else CarProps.OLD_ACC_AFT_ST) ?: -1f,
                    f(if (chrg) CarProps.CONS_RGEN_AFT_CHRG else CarProps.CONS_RGEN_AFT_ST, if (chrg) CarProps.OLD_RGEN_AFT_CHRG else CarProps.OLD_RGEN_AFT_ST) ?: -1f,
                ),
                CarProps.getInt(CarProps.DRVNG_PTC_HEAT),
                CarProps.getInt(CarProps.BMS_CHRG_SP_RSN),
                CarProps.getFloat(CarProps.ONBD_CHRG_AC_VOL), CarProps.getFloat(CarProps.ONBD_CHRG_AC_CRNT),
            )
        }
    }

    fun setBatteryHeating(currentlyOn: Boolean) {
        CarProps.setInt(CarProps.DRVNG_PTC_HEAT, if (currentlyOn) 2 else 1, "battery heating")
        heatWanted = !currentlyOn
        heatWantedAt = SystemClock.elapsedRealtime()
    }

    fun resolveHeatSelected(heatCode: Int?): Boolean {
        val read = heatCode?.let { it == 0 }
        val wanted = heatWanted?.takeIf { SystemClock.elapsedRealtime() - heatWantedAt < HEAT_CONFIRM_MS && it != read }
        if (read == heatWanted) heatWanted = null
        return wanted ?: (heatCode == 0)
    }

    fun setAcCurrent(index: Int) {
        CarProps.setInt(CarProps.ALTNG_CHRG_CRNT, index + 1, "AC current")
    }

    fun setV2lThreshold(percent: Int) {
        CarProps.setInt(CarProps.V2X_SP_SOC, CarProps.v2lCode(percent), "V2L threshold $percent %")
    }

    fun toggleSchedule(currentReser: Int?) {
        val on = currentReser == 1 || currentReser == 3
        CarProps.setInt(CarProps.RESER_CTRL, if (on) 2 else 1, "schedule")
    }

    fun toggleFinish(currentReser: Int?) {
        CarProps.setInt(CarProps.RESER_CTRL, if (currentReser == 3) 1 else 3, "continue after end time")
    }

    fun toggleGunLock() {
        CarBridge.toggleChargeLock()
    }

    fun toggleV2l(state: VehicleState) {
        val on = !v2lShownOn(state)
        if (on) CarBridge.startV2L() else CarBridge.stopV2L()
        v2lWanted = on
        v2lWantedUntil = SystemClock.uptimeMillis() + V2L_CONFIRM_MS
    }

    fun v2lShownOn(state: VehicleState): Boolean {
        val real = VehicleState.isDischarging(state)
        val wanted = v2lWanted ?: return real
        if (wanted == real || SystemClock.uptimeMillis() > v2lWantedUntil) {
            v2lWanted = null
            return real
        }
        return wanted
    }

    /**
     * Writes a schedule start/end time and returns the normalized (hour, minute) pair,
     * or null when it matches the opposite bound and was ignored.
     */
    fun writeScheduleTime(
        start: Boolean,
        minutes: Int,
        otherMinutes: Int,
        reserFallback: Int?,
        anchor: View,
        onRefresh: () -> Unit,
    ): Pair<Int, Int>? {
        val total = Math.floorMod(minutes, 1440)
        val until = SystemClock.uptimeMillis() + TIME_HOLD_MS
        if (start) holdStartUntil = until else holdEndUntil = until
        val nh = total / 60
        val nm = total % 60
        if (total == otherMinutes) return null
        if (start) {
            CarProps.setInt(CarProps.RESER_ST_HOUR, nh, "schedule start (h)")
            CarProps.setInt(CarProps.RESER_ST_MIN, nm, "schedule start (min)")
        } else {
            CarProps.setInt(CarProps.RESER_SP_HOUR, nh, "schedule end (h)")
            CarProps.setInt(CarProps.RESER_SP_MIN, nm, "schedule end (min)")
        }
        anchor.postDelayed({
            val ctrl = CarProps.getInt(CarProps.RESER_CTRL) ?: reserFallback
            if (ctrl != null) CarProps.setInt(CarProps.RESER_CTRL, ctrl, "schedule confirm")
            onRefresh()
        }, 50)
        return nh to nm
    }

    fun stopReasonLabel(code: Int?): String? = when (code) {
        1 -> context.getString(R.string.sr_fault)
        2 -> context.getString(R.string.sr_overtemp)
        3 -> context.getString(R.string.sr_plug)
        4 -> context.getString(R.string.sr_voltage)
        5 -> context.getString(R.string.sr_other)
        else -> null
    }

    private data class PowerIconKey(val iconRes: Int, val sizePx: Int, val color: Int)
    private val powerIcons = HashMap<PowerIconKey, android.graphics.drawable.Drawable>()

    private class CenteredIconSpan(d: android.graphics.drawable.Drawable) : android.text.style.ImageSpan(d) {
        override fun draw(
            canvas: android.graphics.Canvas, text: CharSequence, start: Int, end: Int,
            x: Float, top: Int, y: Int, bottom: Int, paint: android.graphics.Paint,
        ) {
            val fm = paint.fontMetricsInt
            val dy = y + (fm.ascent + fm.descent) / 2 - drawable.bounds.height() / 2
            canvas.save()
            canvas.translate(x, dy.toFloat())
            drawable.draw(canvas)
            canvas.restore()
        }
    }

    fun withPowerIcon(iconRes: Int, text: CharSequence, color: Int, textSizePx: Float): CharSequence {
        val w = (textSizePx * 0.9f).toInt().coerceAtLeast(1)
        val d = powerIcons.getOrPut(PowerIconKey(iconRes, w, color)) {
            ContextCompat.getDrawable(context, iconRes)!!.mutate().apply {
                val h = if (intrinsicWidth > 0) (w * intrinsicHeight / intrinsicWidth).coerceAtLeast(1) else w
                setBounds(0, 0, w, h)
                setTint(color)
            }
        }
        return android.text.SpannableStringBuilder("\uFFFC").apply {
            setSpan(CenteredIconSpan(d), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(" ").append(text)
        }
    }

    fun joinSpans(parts: List<CharSequence>, sep: String): android.text.SpannableStringBuilder {
        val sb = android.text.SpannableStringBuilder()
        parts.forEachIndexed { i, part ->
            if (i > 0) sb.append(sep)
            sb.append(part)
        }
        return sb
    }
}
