package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargePoint
import app.mg4dash.energy.ChargeSession
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The charge history's screens (01/12/2026, designs A1, A2, A3, D4 and C4 chosen by owner), with sample sessions:
 * build/screenshots/charge_*.png.
 */
@org.junit.experimental.categories.Category(Screenshot::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ChargeShots {
    companion object {
        private const val MIN = 60_000L
        private val NOW = 1_764_574_320_000L   // Mon 1 Dec 2025, 07:32 UTC

        /** A fast charge: the usual MG4 curve, ramp, plateau around 135 kW, then the taper. */
        fun dc(id: Long, from: Float, to: Float, k: Float = 1f): List<ChargePoint> {
            val pts = mutableListOf<ChargePoint>(); var t = 0L; var e = 0f; var s = from
            fun p(s: Float): Float = when {
                s < 11 -> 60 + (s - 9) * 27; s < 16 -> 114 + (s - 11) * 4.8f; s < 34 -> 138 - (s - 16) * .25f; s < 46 -> 133.5f - (s - 34) * 1.6f
                s < 56 -> 114.3f - (s - 46) * 1.8f; s < 66 -> 96.3f - (s - 56) * 2; s < 74 -> 76.3f - (s - 66) * 2.2f; else -> 58.7f - (s - 74) * 2
            }
            var n = 0
            while (s <= to) {
                val kw = (p(s) * k * (1f + ((n * 7919 % 13) - 6) * .004f)).coerceAtLeast(8f)
                pts += ChargePoint(t, s, kw, 338 + s * .95f, kw * 1000 / (338 + s * .95f), e)
                val de = .25f / 100f * 61.7f; e += de; t += (de / kw * 3_600_000f).toLong(); s += .25f; n++
            }
            return pts
        }

        /** A slow charge at about 7 kW, tapering above 86 %. */
        fun ac(from: Float, to: Float, gapAt: Float? = null): List<ChargePoint> {
            val pts = mutableListOf<ChargePoint>(); var t = 0L; var e = 0f; var s = from; var n = 0
            while (s <= to) {
                val kw = (if (s < 86) 7.2f else 7.2f - (s - 86) * .95f) * (1f + ((n * 7919 % 11) - 5) * .002f)
                val gap = gapAt != null && kotlin.math.abs(s - gapAt) < .01f
                pts += ChargePoint(t, s, kw, 338 + s * .95f, kw * 1000 / 380f, e, gap = gap)
                val de = .5f / 100f * 61.7f; e += de; t += (de / kw * 3_600_000f).toLong(); s += .5f; n++
            }
            return pts
        }

        fun v2l(): List<ChargePoint> {
            val pts = mutableListOf<ChargePoint>(); var s = 80f; var e = 0f
            for (i in 0..150) {
                val kw = if (i in 30..52) 2.2f else if (i in 95..98) 2.4f else .25f + (i % 5) * .03f
                pts += ChargePoint(i * MIN, s, kw, 370f, kw * 1000 / 370f, e)
                s -= kw / 60f / 61.7f * 100f; e += kw / 60f
            }
            return pts
        }

        fun session(id: Long, kind: ChargeKind, pts: List<ChargePoint>, name: String? = null, station: String? = null, address: String? = null,
                    price: Float? = null, paid: Float? = null, free: Boolean = false, open: Boolean = false, limit: Int? = 80): ChargeSession {
            val last = pts.last()
            return ChargeSession(id, kind, id, id + last.t, name = name, station = station, address = address, lat = 47.0, lon = 4.8,
                socStart = pts.first().soc, socEnd = last.soc, kwh = last.kwh, kwMax = pts.maxOf { it.kw }, activeMs = last.t,
                rangeStart = (pts.first().soc * 3.4f).toInt(), rangeEnd = (last.soc * 3.4f).toInt(), limit = limit, v2lStop = if (kind == ChargeKind.V2L) 40 else null,
                price = price, paid = paid, free = free, open = open, partial = pts.any { it.gap }, points = pts)
        }

        fun sampleHistory(): List<ChargeSession> = listOf(
            session(NOW - 1 * 24 * 60 * MIN + 22 * 60 * MIN, ChargeKind.AC, ac(35f, 90f, gapAt = 60f), name = "Maison", price = .2516f),
            session(NOW - 2 * 24 * 60 * MIN + 6 * 60 * MIN, ChargeKind.V2L, v2l(), name = "Camping"),
            session(NOW - 5 * 24 * 60 * MIN + 60 * MIN, ChargeKind.AC, ac(41f, 78f), name = "Travail", free = true),
            session(NOW - 10 * 24 * 60 * MIN + 8 * 60 * MIN, ChargeKind.DC, dc(1, 12f, 80f, .9f), station = "Fastned · A10", price = .59f),
            session(NOW - 11 * 24 * 60 * MIN, ChargeKind.AC, ac(30f, 100f), name = "Maison", price = .2516f),
            session(NOW - 14 * 24 * 60 * MIN, ChargeKind.DC, dc(2, 9f, 80f, .86f), station = "Ionity Aire de Beaune", paid = 17.08f),
            session(NOW - 20 * 24 * 60 * MIN, ChargeKind.AC, ac(20f, 80f), address = "Rue de la Gare, Dijon", price = .35f),
        )

        @Suppress("UNCHECKED_CAST")
        fun car(s: VehicleState) {
            (CarBridge::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(CarBridge) as MutableStateFlow<VehicleState>).value = s
        }
    }

    private fun save(root: View, name: String) {
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        File(File("build/screenshots").apply { mkdirs() }, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun settle() {
        repeat(6) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        repeat(10) { Thread.sleep(120); shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS) }
    }

    /** The sample history on disk (the screens load the curves from it), and [live] in progress. */
    private fun seed(live: ChargeSession?, theme: Int = 1) {
        val ctx = RuntimeEnvironment.getApplication()
        app.mg4dash.system.Prefs(ctx).raw.edit().clear().putInt("theme_mode", theme).putBoolean("vertical_dock", true)
            .putBoolean("tutorial_shortcuts_seen", true).putFloat("kwh_price", .2516f).commit()
        val st = ChargeLog.store(ctx)
        st.deleteAll()
        sampleHistory().forEach { st.save(it) }
        ChargeLog.setForTest(live, st.list())
    }

    private fun liveDc(): ChargeSession {
        val all = dc(0, 9f, 80f)
        val upTo = all.indexOfFirst { it.soc >= 49f }
        return session(NOW - all[upTo].t, ChargeKind.DC, all.take(upTo + 1), station = "Ionity Aire de Beaune", open = true, price = .39f)
    }

    private fun liveAc() = ac(35f, 90f).let { a -> session(NOW - a[60].t, ChargeKind.AC, a.take(61), name = "Maison", open = true, price = .2516f, limit = 90) }

    private fun liveV2l() = v2l().let { v -> session(NOW - v[70].t, ChargeKind.V2L, v.take(71), name = "Camping", open = true, limit = null) }

    private val charging = VehicleState(connected = true, batteryPercent = 49, socPrecise = 49.2f, rangeKm = 194, chargeStatus = 10, chargeCtrl = 1,
        chargeRemainMin = 15, odometerKm = 12345, outsideTemp = 14f)

    @Test fun homeCard() {
        for ((name, live, state) in listOf(
            Triple("dc", liveDc(), charging),
            Triple("ac", liveAc(), charging.copy(batteryPercent = 64, socPrecise = 64.4f, chargeStatus = 1, chargeRemainMin = 210)),
            Triple("v2l", liveV2l(), charging.copy(batteryPercent = 71, socPrecise = 71.2f, chargeStatus = 13, chargeCtrl = 2, dischargeCtrl = 1)),
        )) {
            seed(live)
            car(state)
            val a = Robolectric.buildActivity(MainActivity::class.java).setup().visible().get()
            settle()
            save(a.window.decorView, "charge_home_$name.png")
            a.finish()
        }
    }

    @Test fun livePage() {
        for ((name, live, state) in listOf(
            Triple("dc", liveDc(), charging),
            Triple("ac", liveAc(), charging.copy(batteryPercent = 64, socPrecise = 64.4f, chargeStatus = 1, chargeRemainMin = 210)),
            Triple("v2l", liveV2l(), charging.copy(batteryPercent = 71, socPrecise = 71.2f, chargeStatus = 13, chargeCtrl = 2, dischargeCtrl = 1)),
        )) {
            seed(live)
            car(state)
            val a = Robolectric.buildActivity(app.mg4dash.pages.ChargeActivity::class.java).setup().visible().get()
            settle()
            save(a.window.decorView, "charge_live_$name.png")
            a.finish()
        }
        // A finished session from the history
        seed(null)
        car(charging.copy(chargeStatus = 0, chargeCtrl = 2))
        val id = sampleHistory()[5].id
        val i = android.content.Intent(RuntimeEnvironment.getApplication(), app.mg4dash.pages.ChargeActivity::class.java).putExtra(app.mg4dash.pages.ChargeActivity.EXTRA_ID, id)
        val a = Robolectric.buildActivity(app.mg4dash.pages.ChargeActivity::class.java, i).setup().visible().get()
        settle()
        save(a.window.decorView, "charge_session_dc.png")
    }

    @Test fun energyPage() {
        seed(liveDc())
        car(charging)
        val a = Robolectric.buildActivity(app.mg4dash.pages.EnergyActivity::class.java).setup().visible().get()
        settle()
        save(a.window.decorView, "charge_energy_live.png")
        a.finish()
        seed(null)
        car(charging.copy(chargeStatus = 0, chargeCtrl = 2))
        val b = Robolectric.buildActivity(app.mg4dash.pages.EnergyActivity::class.java).setup().visible().get()
        settle()
        // The Charges tab chosen
        fun find(v: View): android.widget.TextView? = when {
            v is android.widget.TextView && v.text?.toString() == "Recharges" -> v
            v is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
            else -> null
        }
        find(b.window.decorView)?.performClick()
        settle()
        save(b.window.decorView, "charge_energy_tab.png")
    }

    @Test fun history() {
        for (theme in listOf(1, 2)) {
            seed(null, theme)
            val a = Robolectric.buildActivity(app.mg4dash.pages.ChargeHistoryActivity::class.java).setup().visible().get()
            settle()
            val t = if (theme == 1) "" else "_light"
            save(a.window.decorView, "charge_history$t.png")
            // The month view
            fun find(v: View): View? = when {
                v.contentDescription?.toString() == "Calendrier" -> v
                v is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
                else -> null
            }
            find(a.window.decorView)?.performClick()
            settle()
            save(a.window.decorView, "charge_calendar$t.png")
            a.finish()
        }
    }
}
