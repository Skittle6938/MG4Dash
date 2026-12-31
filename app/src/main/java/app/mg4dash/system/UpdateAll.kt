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
 * MG4Link → MG4Play → MG4Dash (always last, since MG4Dash restarts the screen).
 * Stops before MG4Dash if an earlier app fails.
 */
object UpdateAll {
    private const val TAG = "UpdateAll"

    enum class Target { LINK, PLAY, DASH }
    data class Item(val target: Target, val name: String, val release: Updater.Release)
    enum class Step { DOWNLOADING, INSTALLING }

    sealed class ItemState {
        object Queued : ItemState()
        data class Downloading(val pct: Int) : ItemState()
        object Downloaded : ItemState()
        object Installing : ItemState()
        object Done : ItemState()
        data class Failed(val message: String) : ItemState()
    }

    sealed class Status {
        object Idle : Status()
        data class Running(
            val index: Int,
            val total: Int,
            val current: Item,
            val step: Step,
            val pct: Int,
            val items: Map<Target, ItemState> = emptyMap(),
            val versions: Map<Target, String> = emptyMap(),
        ) : Status()
        object Done : Status()
        data class Failed(
            val item: Item,
            val message: String,
            val items: Map<Target, ItemState> = emptyMap(),
            val versions: Map<Target, String> = emptyMap(),
        ) : Status()
        val running: Boolean get() = this is Running
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status
    private val busy = AtomicBoolean(false)
    val running: Boolean get() = busy.get()

    internal fun setStatusForTest(s: Status) { _status.value = s }

    internal var installTimeoutMs: Long = 120_000L
    internal var allowed: (Context) -> Boolean = { InstallGate.allowed(it) }
    internal var errorMessage: (Context, Throwable?) -> String = { ctx, _ -> ctx.getString(R.string.st_update_error) }
    internal var valetMessage: (Context) -> String = { ctx -> ctx.getString(R.string.valet_banner_title) }
    internal var busyMessage: (Context) -> String = { ctx -> ctx.getString(R.string.st_update_busy) }
    internal var downloadLink: (Context, Updater.Release, (Int) -> Unit) -> File = { ctx, r, p -> AirlinkUpdater.download(ctx, r, p) }
    internal var installLink: (Context, File, String) -> Unit = { ctx, apk, v -> AirlinkUpdater.install(ctx, apk, v) }
    internal var getLinkListener: () -> ((Boolean) -> Unit)? = { AirlinkUpdater.listener }
    internal var setLinkListener: (((Boolean) -> Unit)?) -> Unit = { AirlinkUpdater.listener = it }
    internal var beginLink: () -> Boolean = { AirlinkUpdater.begin() }
    internal var endLink: () -> Unit = { AirlinkUpdater.end() }
    internal var downloadPlay: (Context, Updater.Release, (Int) -> Unit) -> File = { ctx, r, p -> Mg4PlayUpdater.download(ctx, r, p) }
    internal var installPlay: (Context, File, String) -> Unit = { ctx, apk, v -> Mg4PlayUpdater.install(ctx, apk, v) }
    internal var getPlayListener: () -> ((Boolean) -> Unit)? = { Mg4PlayUpdater.listener }
    internal var setPlayListener: (((Boolean) -> Unit)?) -> Unit = { Mg4PlayUpdater.listener = it }
    internal var beginPlay: () -> Boolean = { Mg4PlayUpdater.begin() }
    internal var endPlay: () -> Unit = { Mg4PlayUpdater.end() }
    internal var downloadDash: (Context, Updater.Release, (Int) -> Unit) -> File = { ctx, r, p -> Updater.download(ctx, r, progress = p) }
    internal var startDash: (Context, Updater.Release, File) -> Boolean = { ctx, r, apk -> Updater.startLocal(ctx, r, apk) }
    internal var dashState: () -> StateFlow<Updater.State> = { Updater.state }
    internal var background: (() -> Unit) -> Unit = { Thread(it, "update-all").start() }

    /** Strict update order: LINK → PLAY → DASH, deduplicated by target. */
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
        val states = LinkedHashMap<Target, ItemState>().apply {
            for (it in queue) put(it.target, ItemState.Queued)
        }
        val versions = queue.associate { it.target to it.release.version }
        _status.value = Status.Running(0, queue.size, queue[0], Step.DOWNLOADING, 0, states.toMap(), versions)
        background {
            try {
                runQueue(app, queue, states, versions)
            } catch (e: Throwable) {
                Log.w(TAG, "unexpected error: ${e.message}")
                val cur = (_status.value as? Status.Running)?.current ?: queue.first()
                val msg = errorMessage(app, e)
                states[cur.target] = ItemState.Failed(msg)
                _status.value = Status.Failed(cur, msg, states.toMap(), versions)
            } finally {
                busy.set(false)
            }
        }
        return true
    }

    private fun runQueue(
        app: Context,
        queue: List<Item>,
        states: LinkedHashMap<Target, ItemState>,
        versions: Map<Target, String>,
    ) {
        var linkLocked = false
        var linkHandedOver = false
        var playLocked = false
        var playHandedOver = false
        try {
            // Phase 1: download all APKs while the network (e.g. phone Wi-Fi hotspot) is still up
            val downloaded = mutableMapOf<Target, File>()
            for ((index, item) in queue.withIndex()) {
                if (item.target == Target.LINK) {
                    if (!beginLink()) {
                        val msg = busyMessage(app)
                        states[item.target] = ItemState.Failed(msg)
                        _status.value = Status.Failed(item, msg, states.toMap(), versions)
                        return
                    }
                    linkLocked = true
                } else if (item.target == Target.PLAY) {
                    if (!beginPlay()) {
                        val msg = busyMessage(app)
                        states[item.target] = ItemState.Failed(msg)
                        _status.value = Status.Failed(item, msg, states.toMap(), versions)
                        return
                    }
                    playLocked = true
                }
                states[item.target] = ItemState.Downloading(0)
                _status.value = Status.Running(index, queue.size, item, Step.DOWNLOADING, 0, states.toMap(), versions)
                val download = when (item.target) {
                    Target.LINK -> downloadLink
                    Target.PLAY -> downloadPlay
                    Target.DASH -> downloadDash
                }
                try {
                    val apk = download(app, item.release) { pct ->
                        states[item.target] = ItemState.Downloading(pct)
                        _status.value = Status.Running(index, queue.size, item, Step.DOWNLOADING, pct, states.toMap(), versions)
                    }
                    downloaded[item.target] = apk
                    states[item.target] = ItemState.Downloaded
                    _status.value = Status.Running(index, queue.size, item, Step.DOWNLOADING, 100, states.toMap(), versions)
                } catch (e: Throwable) {
                    Log.w(TAG, "${item.name}: ${e.message}")
                    val msg = errorMessage(app, e)
                    states[item.target] = ItemState.Failed(msg)
                    _status.value = Status.Failed(item, msg, states.toMap(), versions)
                    return
                }
            }

            // Phase 2: install all downloaded APKs offline in strict order LINK → PLAY → DASH
            for ((index, item) in queue.withIndex()) {
                if (!allowed(app)) {
                    val msg = valetMessage(app)
                    states[item.target] = ItemState.Failed(msg)
                    _status.value = Status.Failed(item, msg, states.toMap(), versions)
                    return
                }
                val apk = downloaded[item.target] ?: run {
                    val msg = errorMessage(app, null)
                    states[item.target] = ItemState.Failed(msg)
                    _status.value = Status.Failed(item, msg, states.toMap(), versions)
                    return
                }
                val ok = when (item.target) {
                    Target.LINK -> installPackage(
                        app, index, queue.size, item, apk, states, versions,
                        install = installLink,
                        getListener = getLinkListener,
                        setListener = setLinkListener,
                        onStarted = { linkHandedOver = true },
                        onTimeout = { endLink() },
                    )
                    Target.PLAY -> installPackage(
                        app, index, queue.size, item, apk, states, versions,
                        install = installPlay,
                        getListener = getPlayListener,
                        setListener = setPlayListener,
                        onStarted = { playHandedOver = true },
                        onTimeout = { endPlay() },
                    )
                    Target.DASH -> installDash(app, index, queue.size, item, apk, states, versions)
                }
                if (!ok) return
                states[item.target] = ItemState.Done
            }
            _status.value = Status.Done
        } finally {
            if (linkLocked && !linkHandedOver) endLink()
            if (playLocked && !playHandedOver) endPlay()
        }
    }

    private fun installPackage(
        app: Context,
        index: Int,
        total: Int,
        item: Item,
        apk: File,
        states: LinkedHashMap<Target, ItemState>,
        versions: Map<Target, String>,
        install: (Context, File, String) -> Unit,
        getListener: () -> ((Boolean) -> Unit)?,
        setListener: (((Boolean) -> Unit)?) -> Unit,
        onStarted: () -> Unit = {},
        onTimeout: () -> Unit = {},
    ): Boolean {
        states[item.target] = ItemState.Installing
        _status.value = Status.Running(index, total, item, Step.INSTALLING, 0, states.toMap(), versions)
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
                val msg = errorMessage(app, null)
                states[item.target] = ItemState.Failed(msg)
                _status.value = Status.Failed(item, msg, states.toMap(), versions)
                return false
            }
            runCatching { apk.delete() }
            return true
        } catch (e: Throwable) {
            Log.w(TAG, "${item.name}: ${e.message}")
            val msg = errorMessage(app, e)
            states[item.target] = ItemState.Failed(msg)
            _status.value = Status.Failed(item, msg, states.toMap(), versions)
            return false
        } finally {
            if (getListener() === mine) setListener(prev)
        }
    }

    private fun installDash(
        app: Context,
        index: Int,
        total: Int,
        item: Item,
        apk: File,
        states: LinkedHashMap<Target, ItemState>,
        versions: Map<Target, String>,
    ): Boolean {
        states[item.target] = ItemState.Installing
        _status.value = Status.Running(index, total, item, Step.INSTALLING, 0, states.toMap(), versions)
        if (!startDash(app, item.release, apk)) {
            val msg = if (allowed(app)) busyMessage(app) else valetMessage(app)
            states[item.target] = ItemState.Failed(msg)
            _status.value = Status.Failed(item, msg, states.toMap(), versions)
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
                            states[item.target] = ItemState.Downloading(st.pct)
                            _status.value = Status.Running(index, total, item, Step.DOWNLOADING, st.pct, states.toMap(), versions)
                            false
                        }
                        is Updater.State.Installing -> {
                            seenBusy = true
                            states[item.target] = ItemState.Installing
                            _status.value = Status.Running(index, total, item, Step.INSTALLING, 0, states.toMap(), versions)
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
                states[item.target] = ItemState.Failed(finalState.message)
                _status.value = Status.Failed(item, finalState.message, states.toMap(), versions)
                false
            } else if (finalState == null) {
                val msg = errorMessage(app, null)
                states[item.target] = ItemState.Failed(msg)
                _status.value = Status.Failed(item, msg, states.toMap(), versions)
                false
            } else {
                true
            }
        }
    }
}
