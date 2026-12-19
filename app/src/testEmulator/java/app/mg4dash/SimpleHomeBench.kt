package app.mg4dash

import android.graphics.Bitmap
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.car.StateCell
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeKind
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargePoint
import app.mg4dash.energy.ChargeSession
import app.mg4dash.map.NavRepo
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Prefs
import app.mg4dash.ui.ProjectionTileCard
import app.mg4dash.ui.SimpleHome
import app.mg4dash.ui.SimplePages
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.TimeUnit

/** What the tests of the Simple home share: the home opened on chosen settings, the car, the guidance and the media faked. */
object SimpleHomeBench {
    val prefs get() = Prefs(RuntimeEnvironment.getApplication())
    fun idle(times: Int = 3) = repeat(times) { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS) }

    @Suppress("UNCHECKED_CAST")
    private fun <T> flow(owner: Any, field: String): MutableStateFlow<T> = owner.javaClass.getDeclaredField(field).apply { isAccessible = true }.get(owner) as MutableStateFlow<T>
    val car: MutableStateFlow<VehicleState> get() = (CarBridge::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(CarBridge) as StateCell).flow
    val nav: MutableStateFlow<NavRepo.Nav?> get() = flow(NavRepo, "_nav")
    val live: MutableStateFlow<ChargeSession?> get() = flow(ChargeLog, "_live")
    val media: MutableStateFlow<MediaHub.NowPlaying> get() = flow(MediaHub, "_now")

    /** Nothing plugged in, no guidance, no page shown yet, as at the car's start. */
    fun reset() {
        SimplePages.current = null; ProjectionTileCard.linkShowing = false
        nav.value = null; live.value = null
        car.value = car.value.copy(chargeStatus = 0)
    }

    /** The last home opened, for a test that leaves it. */
    lateinit var last: org.robolectric.android.controller.ActivityController<MainActivity>

    fun open(style: Int = 2, light: Boolean = false, edit: android.content.SharedPreferences.Editor.() -> Unit = {}): MainActivity {
        prefs.raw.edit().clear().putBoolean("tutorial_shortcuts_seen", true).putInt("home_style", 1).putInt("theme_mode", if (light) 2 else 1)
            .putInt("theme_style", style).apply(edit).commit()
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().also { last = it }.get()
        idle(); layout(a)
        return a
    }

    fun layout(a: MainActivity) {
        val r = a.window.decorView
        repeat(2) {
            r.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY)); r.layout(0, 0, 1920, 720)
            idle(1)
        }
    }

    fun home(a: MainActivity): SimpleHome = MainActivity::class.java.getDeclaredField("simple").apply { isAccessible = true }.get(a) as SimpleHome
    fun look(h: SimpleHome, l: ProjectionTileCard.Look) {
        ProjectionTileCard::class.java.getDeclaredMethod("show", ProjectionTileCard.Look::class.java).apply { isAccessible = true }.invoke(h.slot.tile, l)
    }
    fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    fun shown(v: View): List<View> = all(v).filter { it.isShown && it.width > 0 && it.height > 0 }
    fun texts(v: View): List<String> = shown(v).filterIsInstance<TextView>().map { it.text.toString() }.filter { it.isNotBlank() }
    fun at(v: View): android.graphics.Rect { val p = IntArray(2); v.getLocationInWindow(p); return android.graphics.Rect(p[0], p[1], p[0] + v.width, p[1] + v.height) }

    fun charging(v2l: Boolean = false) {
        val now = System.currentTimeMillis()
        live.value = ChargeSession(1, if (v2l) ChargeKind.V2L else ChargeKind.DC, now - 900_000, now, socStart = 22f, socEnd = 54f, kwh = 16f, open = true, v2lStop = if (v2l) 30 else null,
            points = listOf(ChargePoint(0, 22f, 80f, 400f, 200f, 0f), ChargePoint(900_000, 54f, if (v2l) 1.8f else 74f, 400f, 180f, 16f)))
        car.value = car.value.copy(chargeStatus = if (v2l) 13 else 1, batteryPercent = 54, socPrecise = null, chargeRemainMin = if (v2l) null else 34, chargeCtrl = if (v2l) 2 else 1)
    }
    val turn = NavRepo.Nav(350, 24, "Rue de la République", NavRepo.Turn.TURN, "Turn right", 2, null, null, 17_000, 1_440L, "18:42", arrivalBattery = 52)
    fun play(art: Bitmap? = null) {
        media.value = MediaHub.NowPlaying(true, "com.android.bluetooth", "BLUETOOTH", "Midnight Boulevard", "Velvet Avenue", "Neon Skyline", art, true, durationMs = 214_000, positionMs = 83_000)
    }
}
