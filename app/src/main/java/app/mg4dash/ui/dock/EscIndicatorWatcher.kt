package app.mg4dash.ui.dock

import android.app.Activity
import android.view.View
import android.widget.ImageView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.ui.Themes
import app.mg4dash.ui.putImage
import app.mg4dash.ui.putTint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Watches the car's ESC state off the main thread and paints the dock's Vehicle icon
 * (red skidding icon while ESC is off).
 */
internal object EscIndicatorWatcher {
    @Volatile var lastEsc: Boolean? = null
        private set
    @Volatile private var escNullStreak = 0
    private val escInFlight = AtomicBoolean(false)
    private val escReader = Executors.newSingleThreadExecutor { r -> Thread(r, "dock-esc").apply { isDaemon = true } }

    /** Vehicle icon: red, skidding, while ESC is off. */
    fun paintVehicle(activity: Activity, icon: ImageView, selected: Boolean, esc: Boolean?) {
        fun color(r: Int) = Themes.color(activity, r)
        val escOff = esc == false
        icon.putTint(color(when { escOff -> R.color.accent_danger; selected -> R.color.bar_icon; else -> R.color.bar_idle }))
        val res = if (escOff) R.drawable.ic_car_drift else R.drawable.ic_car
        icon.putImage(res)
        icon.tag = res
    }

    /** ESC state reread regularly: it can also change from the MG menu. */
    fun watchEsc(
        activity: Activity,
        cell: View,
        icon: ImageView,
        selected: Boolean,
        isSelectedForActivity: (Activity) -> Boolean?,
    ) {
        fun isSelectedNow(a: Activity) = isSelectedForActivity(a) ?: selected
        if (BuildConfig.MOCK) {
            val esc = CarBridge.escActive()
            lastEsc = esc
            paintVehicle(activity, icon, isSelectedNow(activity), esc)
            val refresh = object : Runnable {
                override fun run() {
                    if (!cell.isAttachedToWindow) return
                    val v = CarBridge.escActive()
                    if (v != null || !CarBridge.escUnanswered()) {
                        lastEsc = v
                        paintVehicle(activity, icon, isSelectedNow(activity), v)
                    }
                    cell.postDelayed(this, 3000)
                }
            }
            cell.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { cell.removeCallbacks(refresh); cell.postDelayed(refresh, 3000) }
                override fun onViewDetachedFromWindow(v: View) { cell.removeCallbacks(refresh) }
            })
            if (cell.isAttachedToWindow) cell.postDelayed(refresh, 3000)
            return
        }
        paintVehicle(activity, icon, isSelectedNow(activity), lastEsc)
        val actRef = WeakReference(activity)
        val cellRef = WeakReference(cell)
        val iconRef = WeakReference(icon)
        fun poll() {
            if (!escInFlight.compareAndSet(false, true)) return
            val taskState = AtomicInteger(0) // 0=NEW, 1=RUNNING, 2=CANCELLED
            val fut = try {
                escReader.submit {
                    if (!taskState.compareAndSet(0, 1)) return@submit
                    try {
                        if (cellRef.get() == null) return@submit
                        val v = CarBridge.escActive()
                        if (v != null) {
                            escNullStreak = 0
                            lastEsc = v
                        } else {
                            escNullStreak++
                            if (escNullStreak >= 3) lastEsc = null
                        }
                        val paintVal = v ?: lastEsc
                        cellRef.get()?.post {
                            val a = actRef.get() ?: return@post
                            val cv = cellRef.get() ?: return@post
                            val iv = iconRef.get() ?: return@post
                            if (!cv.isAttachedToWindow) return@post
                            paintVehicle(a, iv, isSelectedNow(a), paintVal)
                        }
                    } finally {
                        escInFlight.set(false)
                    }
                }
            } catch (_: Exception) {
                escInFlight.set(false)
                return
            }
            try {
                fut.get(1_500L, TimeUnit.MILLISECONDS)
            } catch (_: TimeoutException) {
                fut.cancel(true)
                if (taskState.compareAndSet(0, 2)) escInFlight.set(false)
            } catch (_: InterruptedException) {
                fut.cancel(true)
                if (taskState.compareAndSet(0, 2)) escInFlight.set(false)
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
                // task ran and finally cleared escInFlight
            }
        }
        if (activity is LifecycleOwner) {
            var job: Job? = null
            fun startEsc() {
                if (job?.isActive == true) return
                job = activity.lifecycleScope.launch {
                    activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                        while (isActive) {
                            runInterruptible(Dispatchers.IO) { poll() }
                            delay(3000)
                        }
                    }
                }
            }
            if (cell.isAttachedToWindow) startEsc()
            cell.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) { startEsc() }
                override fun onViewDetachedFromWindow(v: View) { job?.cancel(); job = null }
            })
            return
        }
        fun pollAsync() { Thread({ poll() }, "dock-esc-wait").apply { isDaemon = true }.start() }
        val refresh = object : Runnable {
            override fun run() {
                if (!cell.isAttachedToWindow) return
                if (cell.isShown) pollAsync()
                cell.postDelayed(this, 3000)
            }
        }
        if (cell.isAttachedToWindow) { cell.removeCallbacks(refresh); pollAsync(); cell.postDelayed(refresh, 3000) }
        cell.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { cell.removeCallbacks(refresh); pollAsync(); cell.postDelayed(refresh, 3000) }
            override fun onViewDetachedFromWindow(v: View) { cell.removeCallbacks(refresh) }
        })
    }
}
