package app.mg4dash.system

import android.content.Context
import app.mg4dash.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Updates several installed apps sequentially in strict order:
 * MG4Radio → MG4Link → MG4Dash (always last, since MG4Dash restarts the screen).
 * Stops before MG4Dash if MG4Radio or MG4Link fails.
 */
object UpdateAll {
    private const val TAG = "UpdateAll"

    enum class Target { RADIO, LINK, DASH }
    data class Item(val target: Target, val name: String, val release: Updater.Release)
    enum class Step { DOWNLOADING, INSTALLING }

    sealed class Status {
        object Idle : Status()
        data class Running(val index: Int, val total: Int, val current: Item, val step: Step, val pct: Int) : Status()
        object Done : Status()
        data class Failed(val item: Item, val message: String) : Status()
        val running: Boolean get() = this is Running
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status
    private val busy = AtomicBoolean(false)
    val running: Boolean get() = busy.get()

    internal var installTimeoutMs: Long = 120_000L
    internal var allowed: (Context) -> Boolean = { InstallGate.allowed(it) }
    internal var errorMessage: (Context, Throwable?) -> String = { ctx, _ -> ctx.getString(R.string.st_update_error) }
    internal var valetMessage: (Context) -> String = { ctx -> ctx.getString(R.string.valet_banner_title) }
    internal var busyMessage: (Context) -> String = { ctx -> ctx.getString(R.string.st_update_busy) }
    internal var downloadRadio: (Context, Updater.Release, (Int) -> Unit) -> File = { ctx, r, p -> RadioDashUpdater.download(ctx, r, p) }
    internal var installRadio: (Context, File, String) -> Unit = { ctx, apk, v -> RadioDashUpdater.install(ctx, apk, v) }
    internal var getRadioListener: () -> ((Boolean) -> Unit)? = { RadioDashUpdater.listener }
    internal var setRadioListener: (((Boolean) -> Unit)?) -> Unit = { RadioDashUpdater.listener = it }
    internal var downloadLink: (Context, Updater.Release, (Int) -> Unit) -> File = { ctx, r, p -> AirlinkUpdater.download(ctx, r, p) }
    internal var installLink: (Context, File, String) -> Unit = { ctx, apk, v -> AirlinkUpdater.install(ctx, apk, v) }
    internal var getLinkListener: () -> ((Boolean) -> Unit)? = { AirlinkUpdater.listener }
    internal var setLinkListener: (((Boolean) -> Unit)?) -> Unit = { AirlinkUpdater.listener = it }
    internal var beginLink: () -> Boolean = { AirlinkUpdater.begin() }
    internal var endLink: () -> Unit = { AirlinkUpdater.end() }
    internal var downloadDash: (Context, Updater.Release, (Int) -> Unit) -> File = { ctx, r, p -> Updater.download(ctx, r, progress = p) }
    internal var startDash: (Context, Updater.Release, File) -> Boolean = { ctx, r, apk -> Updater.startLocal(ctx, r, apk) }
    internal var dashState: () -> StateFlow<Updater.State> = { Updater.state }
    internal var background: (() -> Unit) -> Unit = { Thread(it, "update-all").start() }

    /** Strict update order: RADIO → LINK → DASH, deduplicated by target. */
    fun order(items: List<Item>): List<Item> = items.distinctBy { it.target }.sortedBy { it.target.ordinal }

    fun resetIfFinished() {
        if (!busy.get()) _status.value = Status.Idle
    }

    /** Starts updating [items] in order. Returns false if already running, empty, or blocked by maintenance mode. */
    fun start(context: Context, items: List<Item>): Boolean {
        val queue = order(items)
        if (queue.isEmpty()) return false
        val app = context.applicationContext ?: context
        if (!allowed(app)) {
            Log.i(TAG, "update all refused: maintenance mode")
            return false
        }
        if (!busy.compareAndSet(false, true)) {
            Log.i(TAG, "update all already running, ignored")
            return false
        }
        _status.value = Status.Running(0, queue.size, queue[0], Step.DOWNLOADING, 0)
        background {
            try {
                runQueue(app, queue)
            } catch (e: Throwable) {
                Log.w(TAG, "unexpected error: ${e.message}")
                val cur = (_status.value as? Status.Running)?.current ?: queue.first()
                _status.value = Status.Failed(cur, errorMessage(app, e))
            } finally {
                busy.set(false)
            }
        }
        return true
    }

    private fun runQueue(app: Context, queue: List<Item>) {
        var linkLocked = false
        var linkHandedOver = false
        try {
            // Phase 1: download all APKs while the network (e.g. phone Wi-Fi hotspot) is still up
            val downloaded = mutableMapOf<Target, File>()
            for ((index, item) in queue.withIndex()) {
                if (item.target == Target.LINK) {
                    if (!beginLink()) {
                        _status.value = Status.Failed(item, busyMessage(app))
                        return
                    }
                    linkLocked = true
                }
                _status.value = Status.Running(index, queue.size, item, Step.DOWNLOADING, 0)
                val download = when (item.target) {
                    Target.RADIO -> downloadRadio
                    Target.LINK -> downloadLink
                    Target.DASH -> downloadDash
                }
                try {
                    val apk = download(app, item.release) { pct ->
                        _status.value = Status.Running(index, queue.size, item, Step.DOWNLOADING, pct)
                    }
                    downloaded[item.target] = apk
                } catch (e: Throwable) {
                    Log.w(TAG, "${item.name}: ${e.message}")
                    _status.value = Status.Failed(item, errorMessage(app, e))
                    return
                }
            }

            // Phase 2: install all downloaded APKs offline in strict order RADIO → LINK → DASH
            for ((index, item) in queue.withIndex()) {
                if (!allowed(app)) {
                    _status.value = Status.Failed(item, valetMessage(app))
                    return
                }
                val apk = downloaded[item.target] ?: run {
                    _status.value = Status.Failed(item, errorMessage(app, null))
                    return
                }
                val ok = when (item.target) {
                    Target.RADIO -> installPackage(
                        app, index, queue.size, item, apk,
                        install = installRadio,
                        getListener = getRadioListener,
                        setListener = setRadioListener,
                    )
                    Target.LINK -> installPackage(
                        app, index, queue.size, item, apk,
                        install = installLink,
                        getListener = getLinkListener,
                        setListener = setLinkListener,
                        onStarted = { linkHandedOver = true },
                        onTimeout = { endLink() },
                    )
                    Target.DASH -> installDash(app, index, queue.size, item, apk)
                }
                if (!ok) return
            }
            _status.value = Status.Done
        } finally {
            if (linkLocked && !linkHandedOver) endLink()
        }
    }

    private fun installPackage(
        app: Context,
        index: Int,
        total: Int,
        item: Item,
        apk: File,
        install: (Context, File, String) -> Unit,
        getListener: () -> ((Boolean) -> Unit)?,
        setListener: (((Boolean) -> Unit)?) -> Unit,
        onStarted: () -> Unit = {},
        onTimeout: () -> Unit = {},
    ): Boolean {
        _status.value = Status.Running(index, total, item, Step.INSTALLING, 0)
        val latch = CountDownLatch(1)
        val result = AtomicBoolean(false)
        val prev = getListener()
        val mine: (Boolean) -> Unit = { ok ->
            result.set(ok)
            try { prev?.invoke(ok) } finally { latch.countDown() }
        }
        setListener(mine)
        try {
            install(app, apk, item.release.version)
            onStarted()
            val finished = latch.await(installTimeoutMs, TimeUnit.MILLISECONDS)
            if (!finished || !result.get()) {
                Log.w(TAG, "${item.name} failed (finished=$finished, ok=${result.get()})")
                if (!finished) onTimeout()
                _status.value = Status.Failed(item, errorMessage(app, null))
                return false
            }
            runCatching { apk.delete() }
            return true
        } catch (e: Throwable) {
            Log.w(TAG, "${item.name}: ${e.message}")
            _status.value = Status.Failed(item, errorMessage(app, e))
            return false
        } finally {
            if (getListener() === mine) setListener(prev)
        }
    }

    private fun installDash(app: Context, index: Int, total: Int, item: Item, apk: File): Boolean {
        _status.value = Status.Running(index, total, item, Step.INSTALLING, 0)
        if (!startDash(app, item.release, apk)) {
            _status.value = Status.Failed(item, if (allowed(app)) busyMessage(app) else valetMessage(app))
            return false
        }
        return runBlocking {
            val flow = dashState()
            var seenBusy = false
            val finalState = withTimeoutOrNull(installTimeoutMs * 2) {
                flow.first { st ->
                    when (st) {
                        is Updater.State.Downloading -> {
                            seenBusy = true
                            _status.value = Status.Running(index, total, item, Step.DOWNLOADING, st.pct)
                            false
                        }
                        is Updater.State.Installing -> {
                            seenBusy = true
                            _status.value = Status.Running(index, total, item, Step.INSTALLING, 0)
                            false
                        }
                        is Updater.State.Connecting, is Updater.State.Waiting -> {
                            seenBusy = true
                            false
                        }
                        is Updater.State.Failed -> true
                        is Updater.State.Idle -> seenBusy
                    }
                }
            }
            if (finalState is Updater.State.Failed) {
                _status.value = Status.Failed(item, finalState.message)
                false
            } else if (finalState == null) {
                _status.value = Status.Failed(item, errorMessage(app, null))
                false
            } else {
                true
            }
        }
    }
}
