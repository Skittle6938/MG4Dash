package app.mg4dash.rescue;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.DropBoxManager;
import android.os.IBinder;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * MG4Dash safety net. When MG4Dash is home, a MG4Dash that no longer starts (damaged compiled code, crash at launch)
 * leaves the screen stuck. This service, in a separate app with no code shared with MG4Dash:
 *  1. 90 s after boot (and after each MG4Dash install, update or crash of code that does not load), checks whether
 *     MG4Dash is home and gave a sign of life (global setting mg4dash_alive, written by MG4Dash once its home screen is
 *     drawn) without crash looping;
 *  2. otherwise, stops MG4Dash, recompiles its code, relaunches it and waits 60 s (once per install and boot);
 *  3. if it still does not start, re-enables SAIC home, makes it the default again and opens it.
 * After its own update, MG4Dash hands over to it: a clean recompilation, a relaunch, the same watch.
 * The result is left in mg4dash_rescued for MG4Dash to show at its next launch.
 * If MG4Dash was uninstalled without going through Service mode, SAIC home is also re-enabled.
 * Whatever happens, a check never ends with MG4Dash disabled (a marker covers a power cut during a repair).
 */
public class RescueService extends Service {
    static final String TAG = "MG4Rescue";
    private static final String DASH = "app.mg4dash";
    private static final ComponentName DASH_HOME = new ComponentName(DASH, "app.mg4dash.MainActivity");
    private static final String KEY_ALIVE = "mg4dash_alive";      // "boot count:elapsedRealtime"
    private static final String KEY_RESCUED = "mg4dash_rescued";  // "recompiled|stock:time"
    /** "1" while MG4Dash is the home the driver chose, "0" when it is not (written by MG4Dash). */
    static final String KEY_HOME = "mg4dash_home";
    /** Set while MG4Dash is disabled for its recompilation: a power cut then leaves it to undo. */
    static final String KEY_DISABLED = "mg4dash_rescue_disabled";
    /** "lastUpdateTime:boot" of MG4Dash's last recompilation by the rescue: one per install and boot. */
    static final String KEY_RECOMPILED = "mg4dash_rescue_recompiled";
    /** The rescue's answer to INIT: "versionCode:time". */
    static final String KEY_OK = "mg4dash_rescue_ok";
    /** "boot:elapsedRealtime" while a check runs: MG4Dash then waits before updating the rescue (it would kill it). */
    static final String KEY_BUSY = "mg4dash_rescue_busy";
    private static final long FIRST_CHECK_MS = 90_000;
    static final long RETRY_WAIT_MS = 60_000;
    static final int CRASH_LIMIT = 3;
    /** MG4Dash frozen in front (#193): this many "not responding" since the boot or the relaunch make it unhealthy. */
    static final int ANR_LIMIT = 2;
    /**
     * 1.9.1 review: crashes and freezes counted over the last 10 minutes only (as MG4Dash's crash guard): one now and
     * then over a long trip is no loop, and must not end on SAIC home.
     */
    static final long COUNT_WINDOW_MS = 10 * 60_000L;

    /** [since] (wall clock), no earlier than [COUNT_WINDOW_MS] before [nowWall]. */
    static long recent(long since, long nowWall) { return Math.max(since, nowWall - COUNT_WINDOW_MS); }

    /** Why a check runs: the head unit's boot (or on demand), MG4Dash updated by itself, installed, or crashed. */
    static final String MODE_BOOT = "boot", MODE_UPDATED = "updated", MODE_CRASH = "crash";
    /** #193: MG4Dash, the home, running: does its main thread still answer? (the rescue's own 5 min alarm) */
    static final String MODE_WATCH = "watch";
    /** 08/12: MG4Dash's process died while it was the home (its token's death, [WatchService]): checked at once. */
    static final String MODE_DIED = "died";
    /** Answered by MG4Dash's PingReceiver, on its main thread. */
    static final String ACTION_PING = "app.mg4dash.PING";
    static final ComponentName PING_RECEIVER = new ComponentName(DASH, "app.mg4dash.system.PingReceiver");
    /** Longest wait for an answer (Android gives up on a frozen receiver after 10 s and answers for it). */
    static final long PING_WAIT_MS = 20_000;
    /** Between the two tries before MG4Dash counts as frozen. */
    static final long PING_GAP_MS = 30_000;
    /** 08/12: MG4Dash's process looked at this often between the two tries (killed for not answering: a freeze at once). */
    static final long PID_POLL_MS = 1_000;
    /** #193 review: the whole head unit restarting again and again with MG4Dash as the home. */
    static final String MODE_LOOP = "loop";
    static final int LOOP_BOOTS = 3;
    static final long LOOP_WINDOW_MS = 10 * 60_000L;
    static final String PREF_BOOTS = "boots";

    /**
     * Wall times of the boots in a row where MG4Dash never drew its home, this one added: one write per boot. A boot
     * before this one where MG4Dash gave its sign of life (short trips: the car switched off before the boot's check)
     * starts the count again, as does a check finding MG4Dash fine. Returns whether [LOOP_BOOTS] came within
     * [LOOP_WINDOW_MS].
     */
    static boolean bootLoop(Context c, long now) {
        android.content.SharedPreferences sp = c.getSharedPreferences("rescue", MODE_PRIVATE);
        List<Long> times = new ArrayList<>();
        if (!previousBootAlive(c))
            for (String t : sp.getString(PREF_BOOTS, "").split(",")) try { long v = Long.parseLong(t); if (now - v < LOOP_WINDOW_MS && v <= now) times.add(v); } catch (NumberFormatException ignored) { }
        times.add(now);
        StringBuilder b = new StringBuilder();
        for (Long t : times) { if (b.length() > 0) b.append(','); b.append(t); }
        sp.edit().putString(PREF_BOOTS, b.toString()).commit();
        return times.size() >= LOOP_BOOTS;
    }

    /** MG4Dash gave its sign of life (home drawn) during the boot before this one, or already during this one. */
    static boolean previousBootAlive(Context c) {
        try {
            String v = Settings.Global.getString(c.getContentResolver(), KEY_ALIVE);
            int boot = Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            return v != null && Integer.parseInt(v.split(":")[0]) >= boot - 1;
        } catch (Exception e) { return false; }
    }

    /** A check found MG4Dash fine: the boots counted so far were not a loop. Written only when there is something to clear. */
    void bootsFine() {
        android.content.SharedPreferences sp = getSharedPreferences("rescue", MODE_PRIVATE);
        if (!sp.getString(PREF_BOOTS, "").isEmpty()) sp.edit().putString(PREF_BOOTS, "").commit();
    }

    /**
     * #196: after "Replace SAIC home", MG4Dash must be confirmed by a touch: "boot:elapsedRealtime of the deadline"
     * (written by MG4Dash's HomeConfirm, erased by the touch). The rescue keeps the time, a frozen MG4Dash cannot.
     */
    static final String KEY_CONFIRM = "mg4dash_confirm";
    static final String MODE_CONFIRM = "confirm";
    /** MG4Dash's window (HomeConfirm.WINDOW_MS), and the rescue's grace after it (a touch at the last second counts). */
    static final long CONFIRM_MS = 30_000, CONFIRM_GRACE_MS = 3_000;
    /** What the confirmation asks now: nothing waiting, given up (MG4Dash no longer the home), wait, SAIC home back. */
    static final String CONFIRM_NONE = "none", CONFIRM_DROP = "drop", CONFIRM_WAIT = "wait", CONFIRM_RESTORE = "restore";

    /**
     * #196, the decision alone: [value] the confirmation's ("boot:deadline"), [boot] and [nowElapsed] now, [dashHome]
     * whether MG4Dash is still the home. Another boot's: the car was switched off before the touch, SAIC home back. A
     * deadline further than twice the window: not one MG4Dash wrote, SAIC home back too (the safe side).
     */
    static String confirmDecision(String value, int boot, long nowElapsed, boolean dashHome) {
        return confirmDecision(value, boot, nowElapsed, dashHome, nowElapsed);
    }

    /**
     * Audit A5: the same, [firstSeen] when the watch first read [value]. A deadline "too far" is judged from that first
     * sight, not from now: judged from now, a deadline found too far became a wait later on (RESTORE, then WAIT).
     * Monotone in [nowElapsed]: once RESTORE, always RESTORE.
     */
    static String confirmDecision(String value, int boot, long nowElapsed, boolean dashHome, long firstSeen) {
        if (value == null || value.isEmpty()) return CONFIRM_NONE;
        if (!dashHome) return CONFIRM_DROP;
        String[] p = value.split(":");
        int b; long deadline;
        try {
            if (p.length != 2) return CONFIRM_DROP;
            b = Integer.parseInt(p[0]); deadline = Long.parseLong(p[1]);
        } catch (NumberFormatException e) { return CONFIRM_DROP; }
        if (b != boot) return CONFIRM_RESTORE;
        if (deadline - firstSeen > 2 * CONFIRM_MS) return CONFIRM_RESTORE;
        return nowElapsed < deadline + CONFIRM_GRACE_MS ? CONFIRM_WAIT : CONFIRM_RESTORE;
    }

    /**
     * #196: the confirmation kept, once a second, until MG4Dash's touch erases it or its time is up (then SAIC home
     * back, reason "confirm"). Bounded: at most the window, its grace and a margin, then decided as if past.
     */
    void confirmWatch() throws InterruptedException {
        long limit = 2 * CONFIRM_MS + CONFIRM_GRACE_MS + 10_000;
        long end = SystemClock.elapsedRealtime() + limit;
        boolean seen = false;
        String seenValue = null;
        long firstSeen = -1;
        // Bounded by the clock and by its turns (one a second) as well
        for (long turn = 0; ; turn++) {
            String v = null;
            try { v = Settings.Global.getString(getContentResolver(), KEY_CONFIRM); } catch (Exception ignored) { }
            int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
            long now = SystemClock.elapsedRealtime();
            if (firstSeen < 0 || v == null || !v.equals(seenValue)) { seenValue = v; firstSeen = now; }
            PackageManager pm = getPackageManager();
            ComponentName stock = findStock(pm);
            boolean stockDisabled = stock != null && pm.getComponentEnabledSetting(stock) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            boolean home = installed(pm, DASH) && dashIsHome(pm, stockDisabled);
            String d = confirmDecision(v, boot, now >= end || turn * 1_000 >= limit ? Long.MAX_VALUE / 2 : now, home, firstSeen);
            switch (d) {
                case CONFIRM_NONE:
                    Log.i(TAG, seen ? "confirm: MG4Dash confirmed as the home by a touch" : "confirm: nothing waiting");
                    return;
                case CONFIRM_DROP:
                    Log.i(TAG, "confirm: given up (" + v + ", MG4Dash " + (home ? "home" : "no longer the home") + ")");
                    clearConfirm();
                    return;
                case CONFIRM_RESTORE:
                    clearConfirm();
                    restoreStock(pm, stock, "confirm: MG4Dash not confirmed as the home in time (" + v + ", boot " + boot + ")", "confirm");
                    return;
                default:
                    if (!seen) Log.i(TAG, "confirm: waiting for the touch (" + v + ")");
                    seen = true;
                    pause(1_000);
            }
        }
    }

    private void clearConfirm() {
        try { Settings.Global.putString(getContentResolver(), KEY_CONFIRM, null); } catch (Exception e) { Log.w(TAG, "confirm: " + e.getMessage()); }
    }

    /** #196: both steering wheel stars held together 10 s (StarService). */
    static final String MODE_STAR = "star";

    /**
     * #196: both stars held: SAIC home back (re-enabled, preferred, opened, checked; mg4dash_home 0), as the USB key
     * does. Only when MG4Dash is the home the driver chose (never in maintenance mode, nor after its crash guard's).
     */
    void star() {
        PackageManager pm = getPackageManager();
        if (!installed(pm, DASH)) { Log.i(TAG, "stars: MG4Dash absent"); return; }
        if (!BootReceiver.homeChosen(this)) { Log.i(TAG, "stars: MG4Dash not the home (maintenance or SAIC home in use): nothing"); return; }
        restoreStock(pm, findStock(pm), "both steering wheel stars held " + StarChord.HOLD_MS / 1000 + " s", "star");
    }

    /** A USB key mounted (its path in the "volume" extra), or at boot the keys already in (no extra). */
    static final String MODE_USB = "usb";
    /** #193: this file at a USB key's root puts SAIC home back, with neither the touch screen nor ADB. */
    static final String USB_RESCUE_FILE = "mg4dash_rescue.txt";

    private boolean running;
    /**
     * The modes told while a check was running, in the order told, each with its delay and its "since": each one run
     * once right after the check (audit A3: a crash, a death or a freeze told during the boot's 90 s was dropped).
     */
    private final java.util.LinkedHashMap<String, long[]> pending = new java.util.LinkedHashMap<>();
    /** The mode of the check running now. */
    private String runningMode;

    synchronized boolean request(String mode, long delay) { return request(mode, delay, -1); }

    /**
     * Whether a check for [mode] starts now. During a check, any other mode is kept for after it (once, however often
     * it is told): MG4Dash installed 38 s after the car started was otherwise never recompiled nor relaunched, its old
     * code ran on (27/11). A mode told again while that same mode is being handled is merged into it: an update told
     * twice is the same install (MG4Dash tells it both when its install ends and when Android says it was replaced),
     * or MG4Dash was relaunched a second time a minute after each update (Rescue 11).
     */
    synchronized boolean request(String mode, long delay, long sinceElapsed) {
        if (!running) { running = true; runningMode = mode; return true; }
        if (mode.equals(runningMode)) Log.i(TAG, mode + " told again during its own check: merged into it");
        else if (pending.containsKey(mode)) Log.i(TAG, mode + " told again before its turn: merged");
        else { pending.put(mode, new long[] { delay, sinceElapsed }); Log.i(TAG, mode + " told during a check: handled right after it"); }
        return false;
    }

    /** Runs the check for [mode], then each mode told meanwhile, once; package-private for the tests. */
    void runAll(long delay, String mode, long sinceElapsed) throws InterruptedException {
        run(delay, mode, sinceElapsed);
        while (true) {
            String m;
            long[] v;
            synchronized (this) {
                if (pending.isEmpty()) { running = false; runningMode = null; return; }
                java.util.Map.Entry<String, long[]> next = pending.entrySet().iterator().next();
                m = next.getKey(); v = next.getValue();
                pending.remove(m);
                runningMode = m;
            }
            run(v[0], m, v[1]);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        foreground();
        long delay = intent != null ? intent.getLongExtra("delay_ms", FIRST_CHECK_MS) : FIRST_CHECK_MS;
        String m = intent != null ? intent.getStringExtra("mode") : null;
        String mode = m != null ? m : MODE_BOOT;
        long since = intent != null ? intent.getLongExtra("since_elapsed", -1) : -1;
        // A USB key: on its own thread, never queued behind a check that waits (the boot's 90 s)
        if (MODE_USB.equals(mode)) {
            String volume = intent.getStringExtra("volume");
            taskStarted(startId);
            spawn(() -> {
                try { usb(volume); } catch (Throwable t) { Log.e(TAG, "usb key failed", t); }
                finally { taskDone(); }
            }, "rescue-usb");
            return START_NOT_STICKY;
        }
        // #196: both stars held, on its own thread too
        if (MODE_STAR.equals(mode)) {
            taskStarted(startId);
            spawn(() -> {
                try { star(); } catch (Throwable t) { Log.e(TAG, "stars failed", t); }
                finally { taskDone(); }
            }, "rescue-star");
            return START_NOT_STICKY;
        }
        // #196: the confirmation's time, on its own thread as well (never behind the boot's 90 s)
        if (MODE_CONFIRM.equals(mode)) {
            taskStarted(startId);
            spawn(() -> {
                try { confirmWatch(); } catch (Throwable t) { Log.e(TAG, "confirm failed", t); }
                finally { taskDone(); }
            }, "rescue-confirm");
            return START_NOT_STICKY;
        }
        if (!request(mode, delay, since)) { noTask(startId); return START_NOT_STICKY; }
        taskStarted(startId);
        spawn(() -> {
            try {
                runAll(delay, mode, since);
            } catch (Throwable t) {
                Log.e(TAG, "check failed", t);
            } finally {
                synchronized (this) { running = false; runningMode = null; pending.clear(); }
                // Once no check runs any more: its own wait never holds a repair back (a new check gets its own thread)
                try { if (!MODE_WATCH.equals(mode)) orphanBridge(getPackageManager()); }
                catch (Throwable t) { Log.w(TAG, "bridge check: " + t.getMessage()); }
                taskDone();
            }
        }, "rescue");
        return START_NOT_STICKY;
    }

    // ── #193 review: the service stops only once its last task ends (a USB key during a check never cuts the check) ──

    private final Object tasksLock = new Object();
    private int tasks = 0;
    private int lastStartId = 0;

    /** A task for the start [startId] begins. */
    void taskStarted(int startId) {
        synchronized (tasksLock) { tasks++; lastStartId = Math.max(lastStartId, startId); }
    }

    /** A start that added no task (told to the check running): the service stops if nothing runs at all. */
    void noTask(int startId) {
        synchronized (tasksLock) {
            lastStartId = Math.max(lastStartId, startId);
            if (tasks == 0) stop();
        }
    }

    /**
     * A task ended: the last one stops the service, by the latest start's id (a start Android delivers meanwhile keeps
     * it running: stopSelf(id) does nothing when a newer start came).
     */
    void taskDone() {
        synchronized (tasksLock) {
            if (--tasks > 0) return;
            tasks = 0;
            stop();
        }
    }

    private void stop() {
        stopForeground(true);
        stopSelf(lastStartId);
    }

    /** Runs [task] on a thread of its own; replaced in the tests. */
    void spawn(Runnable task, String name) { new Thread(task, name).start(); }

    private void foreground() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("rescue", "MG4Dash Rescue", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, "rescue")
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("MG4Dash Rescue").build();
        startForeground(1, n);
    }

    /** The check itself (on its own thread); package-private for the tests, which run it without the waits. */
    void run(long delay) throws InterruptedException { run(delay, MODE_BOOT, -1); }

    /**
     * The check for [mode]: after [delay], with a sign of life wanted after [sinceElapsed] (-1: any during this boot).
     * Whatever happens, it never ends with MG4Dash disabled.
     */
    void run(long delay, String mode, long sinceElapsed) throws InterruptedException {
        // A repair cut by a power loss left MG4Dash disabled: first of all, enabled again
        undoInterruptedRepair();
        // 1.9.1 review: the 5-minute ping writes nothing (the owner: no periodic write); marked busy only once it repairs
        busy = false;
        if (!MODE_WATCH.equals(mode)) markBusy();
        try {
            if (MODE_UPDATED.equals(mode)) afterInstall(delay, true);
            else check(delay, mode, sinceElapsed);
        } finally {
            undoInterruptedRepair();
            if (busy) putGlobal(KEY_BUSY, null);
        }
    }

    /** Whether this check wrote [KEY_BUSY]. */
    private boolean busy;

    /** MG4Dash told not to update the rescue meanwhile (it would kill it). */
    private void markBusy() {
        if (busy) return;
        busy = true;
        putGlobal(KEY_BUSY, Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1) + ":" + SystemClock.elapsedRealtime());
    }

    private void check(long delay, String mode, long sinceElapsed) throws InterruptedException {
        pause(delay);
        PackageManager pm = getPackageManager();
        ComponentName stock = findStock(pm);
        boolean dashInstalled = installed(pm, DASH);
        boolean stockDisabled = stock != null && pm.getComponentEnabledSetting(stock) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        Log.i(TAG, "check (" + mode + "): MG4Dash " + (dashInstalled ? "installed" : "absent") + ", SAIC home " + stock + (stockDisabled ? " disabled" : " enabled"));

        // MG4Dash uninstalled while it had disabled SAIC home: restore it
        if (!dashInstalled) {
            if (stockDisabled) restoreStock(pm, stock, "MG4Dash not installed");
            else { volumeOverlaysOff(); callOverlaysOff(); hvacDrawerOverlaysOff(); }
            radioDashBack(pm);
            stockRadioBack(pm);
            return;
        }
        // MG4Dash is not home (SAIC home or another launcher): nothing to do
        if (!dashIsHome(pm, stockDisabled)) {
            // Its code not loading is repaired whatever the home (a recompilation never changes the home); nothing else
            if (MODE_CRASH.equals(mode) && !alreadyRecompiled(pm)) {
                Log.w(TAG, "MG4Dash's code does not load, it is not home: recompiled, not relaunched");
                recompileStopped(pm);
                wakeDash();
            } else Log.i(TAG, "MG4Dash is not home: nothing to do");
            return;
        }

        // In its crash guard's service mode, MG4Dash may well run (not as the home): it is brought back as the home once
        boolean auto = "auto".equals(Settings.Global.getString(getContentResolver(), KEY_HOME));
        if (MODE_LOOP.equals(mode)) {
            // The head unit restarting before any check could find MG4Dash fine: SAIC home at once
            if (auto) return;
            restoreStock(pm, stock, LOOP_BOOTS + " boots in " + LOOP_WINDOW_MS / 60_000 + " min without MG4Dash found fine");
            return;
        }
        if (MODE_WATCH.equals(mode)) {
            // #193: frozen while in use (right after a tap), long after the boot's check
            if (auto) { Log.i(TAG, "watch: MG4Dash not the home (its crash guard)"); return; }
            // #193 review: frozen again and again in front since the boot or the rescue's last relaunch, though it
            // answers now (Android killing a frozen home relaunches it: a ping can fall on a fresh, not yet frozen one)
            long since = recent(watchSince(), System.currentTimeMillis());
            int anrs = foregroundAnrs(since);
            if (anrs >= ANR_LIMIT) Log.w(TAG, "watch: MG4Dash froze in front " + anrs + " times since " + since);
            else if (!frozen()) { Log.i(TAG, "watch: MG4Dash answers"); homeBack(pm, "watch"); return; }
            else Log.w(TAG, "watch: MG4Dash's main thread no longer answers");
        } else if (MODE_DIED.equals(mode)) {
            // 08/12: Android forgets a non-system home's preference when it crashes or is killed for not answering
            // (its chooser then): the ping starts MG4Dash again; answering, within its limits, it is the home again
            if (auto) { Log.i(TAG, "died: MG4Dash not the home (its crash guard)"); return; }
            long since = recent(watchSince(), System.currentTimeMillis());
            int crashes = crashes(since), anrs = foregroundAnrs(since);
            if (crashes >= CRASH_LIMIT || anrs >= ANR_LIMIT) Log.w(TAG, "died: " + crashes + " crashes, " + anrs + " freezes in front since " + since);
            else if (responds() || !frozen()) { Log.i(TAG, "died: MG4Dash answers"); homeBack(pm, "died"); return; }
            else Log.w(TAG, "died: MG4Dash's main thread does not answer");
        } else {
            if (auto) { autoRepair(pm); return; }
            if (healthy(sinceElapsed, 0)) { Log.i(TAG, "MG4Dash is fine"); bootsFine(); homeBack(pm, mode); return; }
        }

        // 2) Stop, recompile, relaunch: once per install and boot, then SAIC home
        markBusy();
        if (alreadyRecompiled(pm)) { restoreStock(pm, stock, "MG4Dash still not starting after its recompilation"); return; }
        Log.w(TAG, "MG4Dash did not start: recompiling and relaunching it");
        int gen = restores;
        step("recompile");
        if (escaped(gen)) return;
        recompileStopped(pm);
        step("setPreferred");
        synchronized (homeLock) { if (escaped(gen)) return; setPreferred(pm, DASH_HOME); }
        // Relaunch on a fresh process: its sign of life proves the recompiled code loads
        step("forceStop");
        if (escaped(gen)) return;
        forceStop(DASH);
        long t0 = SystemClock.elapsedRealtime();
        long wall0 = System.currentTimeMillis();
        step("relaunch");
        synchronized (homeLock) {
            if (escaped(gen)) return;
            relaunched(wall0);
            try {
                startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .setComponent(DASH_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                Log.w(TAG, "relaunch failed: " + e.getMessage());
            }
        }
        step("wait");
        pause(RETRY_WAIT_MS);
        step("verdict");
        if (escaped(gen)) return;
        boolean started = healthy(t0, wall0);
        // Audit A1: judged on what HOME opens as well (a sign of life alone also came from a start in maintenance mode,
        // where SAIC home stays in front); a preference Android dropped meanwhile is set again first
        if (started) synchronized (homeLock) { if (escaped(gen)) return; homeBack(pm, mode); }
        ComponentName opens = started ? homeNow(pm) : null;
        boolean ok = opensDash(opens);
        step("mark");
        synchronized (homeLock) {
            if (escaped(gen)) return;
            if (ok) {
                Log.i(TAG, "MG4Dash started after recompiling, HOME opens it");
                mark("recompiled");
                return;
            }
            // 3) SAIC home
            restoreStock(pm, stock, started ? "MG4Dash started but HOME opens " + opens : "MG4Dash still not starting");
        }
    }

    /**
     * Audit A2: an escape (both stars, a USB key, the confirmation's time), on its own thread, puts SAIC home back while
     * a repair runs. Each SAIC home put back counts here, under [homeLock]; the repair's HOME changes (preference,
     * relaunch, mark) take the same lock and are dropped once one came since the repair began: SAIC home stays the
     * last opened, and the escape's mark is kept.
     */
    private final Object homeLock = new Object();
    private volatile int restores;

    /** SAIC home put back since [gen] (the repair then stops where it is). */
    private boolean escaped(int gen) {
        if (restores == gen) return false;
        Log.w(TAG, "SAIC home put back during the repair: the repair stops there");
        return true;
    }

    /** What HOME opens is MG4Dash (its home screen or its boot screen). */
    static boolean opensDash(ComponentName opens) { return opens != null && DASH.equals(opens.getPackageName()); }

    /**
     * Audit A1: MG4Dash's crash guard put SAIC home ("auto"). Its code is recompiled once per install (whatever the
     * boot), its background woken; SAIC home stays the home. Never relaunched nor told the home again by the rescue: going
     * back to MG4Dash is the driver's (maintenance mode's banner, then the 30 s confirmation by a touch).
     */
    private void autoRepair(PackageManager pm) throws InterruptedException {
        if (recompiledForThisInstall(pm)) { Log.i(TAG, "MG4Dash's crash guard put SAIC home: already recompiled for this install, SAIC home left as it is"); return; }
        markBusy();
        Log.w(TAG, "MG4Dash's crash guard put SAIC home: recompiled once for this install, SAIC home left, back to MG4Dash the driver's");
        step("recompile");
        recompileStopped(pm);
        wakeDash();
    }

    /**
     * MG4Dash just installed, whatever the way: its updater handing over ([updated]), or USB / ADB (Android's
     * PACKAGE_REPLACED). The install's compiled code is replaced by a clean one while MG4Dash is stopped, once per
     * install (bad compiled code can also break a screen opened later, while driving, not only the start). Then, home:
     * relaunched as the home and watched, SAIC home if it does not start; not home: relaunched as it was only after its
     * own update (the driver was in it), otherwise left alone.
     */
    private void afterInstall(long delay, boolean updated) throws InterruptedException {
        pause(delay);
        PackageManager pm = getPackageManager();
        if (!installed(pm, DASH)) { Log.i(TAG, "install: MG4Dash absent"); return; }
        ComponentName stock = findStock(pm);
        boolean stockDisabled = stock != null && pm.getComponentEnabledSetting(stock) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        // Audit A1: after its crash guard ("auto"), recompiled but not relaunched as the home: back is the driver's
        boolean auto = "auto".equals(Settings.Global.getString(getContentResolver(), KEY_HOME));
        boolean home = !auto && dashIsHome(pm, stockDisabled);
        boolean shown = false;
        int gen = restores;
        try {
        if (!recompiledForThisInstall(pm)) {
            Log.i(TAG, "install (" + (updated ? "update" : "package replaced") + "): clean recompilation of MG4Dash (home " + home + ")");
            // #132: "Updating MG4Dash…" instead of Android's black "Phone is starting" while MG4Dash, the home, is stopped
            if (home) shown = showUpdating(pm, true);
            step("recompile");
            if (escaped(gen)) return;
            recompileStopped(pm);
        } else if (!updated) {
            Log.i(TAG, "install: already recompiled for this install, nothing to do");
            return;
        } else Log.i(TAG, "update: already recompiled for this install, relaunching it");
        // Not the home (maintenance mode, 19/11: MG4Dash then does nothing but wait for its three-finger gesture):
        // not relaunched, only its background woken so that the gesture works
        if (!home) { Log.i(TAG, "install: MG4Dash is not home" + (auto ? " (its crash guard's SAIC home)" : "") + ", not relaunched, its gesture woken"); wakeDash(); return; }
        step("setPreferred");
        synchronized (homeLock) { if (escaped(gen)) return; setPreferred(pm, DASH_HOME); }
        step("forceStop");
        if (escaped(gen)) return;
        forceStop(DASH);
        long t0 = SystemClock.elapsedRealtime();
        long wall0 = System.currentTimeMillis();
        step("relaunch");
        synchronized (homeLock) {
            if (escaped(gen)) return;
            relaunched(wall0);
            try {
                startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                        .setComponent(DASH_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                Log.w(TAG, "relaunch failed: " + e.getMessage());
            }
        }
        step("wait");
        pause(RETRY_WAIT_MS);
        step("verdict");
        if (escaped(gen)) return;
        boolean started = healthy(t0, wall0);
        // Audit A3: a HOME preference Android dropped during the install or the wait is set again (MG4Dash opened over
        // Android's chooser), as the boot's check does; then judged on what HOME opens (A1)
        if (started) synchronized (homeLock) { if (escaped(gen)) return; homeBack(pm, "install"); }
        ComponentName opens = started ? homeNow(pm) : null;
        if (opensDash(opens)) { Log.i(TAG, "install: MG4Dash started, HOME opens it"); return; }
        step("mark");
        synchronized (homeLock) {
            if (escaped(gen)) return;
            restoreStock(pm, stock, started ? "install: MG4Dash started but HOME opens " + opens : "MG4Dash not starting after its install");
        }
        } finally {
            if (shown) showUpdating(pm, false);
        }
    }

    /**
     * The "Updating MG4Dash…" screen ([UpdatingActivity], #132): a home of its own enabled and opened for the
     * recompilation, disabled again after it (never a home otherwise). Returns whether it was shown.
     */
    boolean showUpdating(PackageManager pm, boolean on) {
        ComponentName c = new ComponentName(this, UpdatingActivity.class);
        try {
            if (on) {
                pm.setComponentEnabledSetting(c, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
                startActivity(new Intent(Intent.ACTION_MAIN).setComponent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                Log.i(TAG, "update screen shown");
            } else {
                pm.setComponentEnabledSetting(c, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
                Log.i(TAG, "update screen off");
            }
            return true;
        } catch (Exception e) {
            Log.w(TAG, "update screen: " + e.getMessage());
            return false;
        }
    }

    /** MG4Dash's current install already recompiled by the rescue (this boot or an earlier one). */
    private boolean recompiledForThisInstall(PackageManager pm) {
        String v = Settings.Global.getString(getContentResolver(), KEY_RECOMPILED);
        String key = recompileKey(pm);
        return v != null && v.substring(0, Math.max(0, v.indexOf(':') + 1)).equals(key.substring(0, key.indexOf(':') + 1));
    }

    /**
     * MG4Dash is the home to look after: SAIC home disabled for it (as before), MG4Dash's own word that it is home
     * (Android forgets the preferred HOME after a crash loop), or MG4Dash the preferred HOME. Never when MG4Dash said it
     * is not home and SAIC home is enabled (the driver's choice, maintenance mode).
     */
    boolean dashIsHome(PackageManager pm, boolean stockDisabled) { return dashIsHome(this, pm, stockDisabled); }

    /** [dashIsHome] for any context (the boot's loop count and the watch use the same condition, #193 review). */
    static boolean dashIsHome(Context c, PackageManager pm, boolean stockDisabled) {
        if (stockDisabled) return true;
        String said = null;
        try { said = Settings.Global.getString(c.getContentResolver(), KEY_HOME); } catch (Exception ignored) { }
        if ("0".equals(said)) return false;
        // "auto": MG4Dash's own crash guard put SAIC home, not the driver: the home to bring back once repaired
        if ("1".equals(said) || "auto".equals(said)) return true;
        return DASH_HOME.equals(preferredHome(pm));
    }

    /** [dashIsHome], SAIC home's state read here. */
    static boolean dashIsHome(Context c) {
        try {
            PackageManager pm = c.getPackageManager();
            ComponentName stock = findStock(pm);
            boolean stockDisabled = stock != null && pm.getComponentEnabledSetting(stock) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            return dashIsHome(c, pm, stockDisabled);
        } catch (Exception e) {
            Log.w(TAG, "home: " + e.getMessage());
            return false;
        }
    }

    // ── Screen off at boot (#193 review) ──

    /** SAIC's own screen off (com.saicmotor.screen.off → its ScreenManager.screenSleep): Settings.System, 1 = off. */
    static final String SCREEN_OFF_STATE = "screen_off_state";

    /** Android's screen on (interactive); replaced in the tests through Robolectric's PowerManager. */
    static boolean interactive(Context c) {
        try { return c.getSystemService(android.os.PowerManager.class).isInteractive(); } catch (Exception e) { return true; }
    }

    /**
     * The screen is off: Android's own (not interactive: no activity resumed, so MG4Dash cannot draw its home) or SAIC's
     * (its backlight off, a black screen or its clock): nothing to judge MG4Dash on while it lasts.
     */
    static boolean screenOff(Context c) {
        if (!interactive(c)) return true;
        try { return Settings.System.getInt(c.getContentResolver(), SCREEN_OFF_STATE, -1) == 1; } catch (Exception e) { return false; }
    }

    @SuppressWarnings("deprecation")
    private static ComponentName preferredHome(PackageManager pm) {
        try {
            List<IntentFilter> filters = new ArrayList<>();
            List<ComponentName> names = new ArrayList<>();
            pm.getPreferredActivities(filters, names, null);
            for (int i = 0; i < filters.size(); i++) if (filters.get(i).hasCategory(Intent.CATEGORY_HOME)) return names.get(i);
        } catch (Exception e) {
            Log.w(TAG, "preferred home: " + e.getMessage());
        }
        return null;
    }

    /** MG4Dash recompiled by the rescue since its last install, during this boot: a second time would change nothing. */
    private boolean alreadyRecompiled(PackageManager pm) {
        String v = Settings.Global.getString(getContentResolver(), KEY_RECOMPILED);
        return v != null && v.equals(recompileKey(pm));
    }

    private String recompileKey(PackageManager pm) {
        long updated = 0;
        try { updated = pm.getPackageInfo(DASH, PackageManager.MATCH_DISABLED_COMPONENTS).lastUpdateTime; } catch (Exception ignored) { }
        return updated + ":" + Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    /**
     * Recompiles MG4Dash while it cannot run: as MG4Dash is home, Android relaunches it right after a stop: it then ran
     * during the recompilation, which damaged its code (trial of 31/10). So it is disabled meanwhile, with a marker in
     * case the power goes, and enabled again whatever happens.
     */
    private void recompileStopped(PackageManager pm) throws InterruptedException {
        putGlobal(KEY_RECOMPILED, recompileKey(pm));
        putGlobal(KEY_DISABLED, "1");
        try {
            WatchService.expectDeath();
            pm.setApplicationEnabledSetting(DASH, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, 0);
            pause(1000);
            forceStop(DASH);
            pause(1000);
            Log.i(TAG, "MG4Dash disabled, running: " + running(DASH));
            recompile(DASH);
        } finally {
            try {
                pm.setApplicationEnabledSetting(DASH, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
                putGlobal(KEY_DISABLED, null);
            } catch (Exception e) {
                Log.e(TAG, "enabling MG4Dash again: " + e.getMessage());
            }
        }
    }

    /** MG4Dash left disabled by a repair that did not finish (power cut): enabled again. */
    void undoInterruptedRepair() {
        try {
            if (Settings.Global.getString(getContentResolver(), KEY_DISABLED) == null) return;
            PackageManager pm = getPackageManager();
            if (installed(pm, DASH) && pm.getApplicationEnabledSetting(DASH) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                pm.setApplicationEnabledSetting(DASH, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
                Log.w(TAG, "MG4Dash was left disabled by an interrupted repair: enabled again");
            }
            putGlobal(KEY_DISABLED, null);
        } catch (Exception e) {
            Log.e(TAG, "undo interrupted repair: " + e.getMessage());
        }
    }

    private void putGlobal(String key, String value) {
        try { Settings.Global.putString(getContentResolver(), key, value); } catch (Exception e) { Log.w(TAG, key + ": " + e.getMessage()); }
    }

    /**
     * MG4Dash healthy: sign of life during this boot (after [afterElapsed] if ≥ 0), fewer than [CRASH_LIMIT] crashes
     * since [sinceWall] (0: since the head unit booted), and no crash of code that does not load since its sign of life.
     */
    boolean healthy(long afterElapsed, long sinceWall) throws InterruptedException {
        boolean alive = false;
        long aliveWall = -1;
        String v = Settings.Global.getString(getContentResolver(), KEY_ALIVE);
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (v != null) {
            String[] p = v.split(":");
            try {
                alive = p.length == 2 && Integer.parseInt(p[0]) == boot && Long.parseLong(p[1]) > afterElapsed;
                if (alive) aliveWall = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - Long.parseLong(p[1]));
            } catch (NumberFormatException ignored) { }
        }
        long since = sinceWall > 0 ? sinceWall : recent(System.currentTimeMillis() - SystemClock.elapsedRealtime(), System.currentTimeMillis());
        int crashes = crashes(since);
        int anrs = foregroundAnrs(since);
        boolean notLoading = alive && loadCrashAfter(Math.max(since, aliveWall));
        Log.i(TAG, "MG4Dash alive " + alive + " (" + v + ", boot " + boot + "), crashes " + crashes + ", frozen in front " + anrs
                + (notLoading ? ", code not loading since" : ""));
        if (!(alive && crashes < CRASH_LIMIT && anrs < ANR_LIMIT && !notLoading)) return false;
        // #193: drawn once then frozen (its sign of life already given, nobody touching the screen yet)
        if (frozen()) { Log.w(TAG, "MG4Dash gave its sign of life but its main thread no longer answers"); return false; }
        return true;
    }

    /**
     * MG4Dash running but its main thread not answering, twice [PING_GAP_MS] apart (a long start or a short stall is
     * not a freeze). Not running: nothing to ask (its sign of life and crashes decide).
     */
    boolean frozen() throws InterruptedException {
        if (!dashRunning()) return false;
        int pid = dashPid();
        if (responds()) return false;
        Log.w(TAG, "MG4Dash did not answer: asked again in " + PING_GAP_MS / 1000 + " s");
        // #193 review: Android killed it meanwhile for not answering (no ANR dialog in the car), and the home a new
        // process at once, not frozen yet: that was a freeze, the new one's answer says nothing about it. 08/12: seen
        // within a second (Android's chooser shows meanwhile), not after the whole gap; Android also leaves a process it marked "not responding" out of the running list
        // (seen on the car: -1 a second after the ping, before any kill)
        int now = pid;
        for (long waited = 0; waited < PING_GAP_MS; waited += PID_POLL_MS) {
            pause(PID_POLL_MS);
            now = dashRunning() ? dashPid() : -1;
            if (pid > 0 && now != pid) { Log.w(TAG, "MG4Dash's process changed after an unanswered ping (" + pid + " → " + now + "): killed, or marked not responding by Android"); return true; }
        }
        if (now < 0) return false;
        return !responds();
    }

    /**
     * 08/12: MG4Dash found fine while it is the home ("1": never in maintenance nor with another home) but HOME has no
     * preference left (Android clears a non-system home's after its crash or its "not responding"): made the home again
     * and opened, instead of Android's chooser.
     */
    void homeBack(PackageManager pm, String why) {
        String said = null;
        try { said = Settings.Global.getString(getContentResolver(), KEY_HOME); } catch (Exception ignored) { }
        if (!"1".equals(said)) return;
        ComponentName pref = preferredHome(pm);
        if (pref != null) return;
        setPreferred(pm, DASH_HOME);
        // Opened only over Android's chooser or nothing: another app in front (Android Auto, the camera, a call) stays
        ComponentName top = topActivity();
        if (!opensOver(top)) { Log.w(TAG, why + ": HOME without a preference: MG4Dash made the home again, " + top + " left in front"); return; }
        Log.w(TAG, why + ": HOME without a preference (Android's chooser): MG4Dash made the home again and opened");
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setComponent(DASH_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) { Log.w(TAG, "opening MG4Dash: " + e.getMessage()); }
    }

    /** Over what [homeBack] opens MG4Dash: Android's chooser, its FallbackHome, nothing at all (08/12). */
    static boolean opensOver(ComponentName top) {
        if (top == null) return true;
        String pkg = top.getPackageName(), cls = top.getClassName();
        return pkg.equals("android") || pkg.contains("lenspicker") || cls.contains("Resolver") || cls.endsWith("FallbackHome");
    }

    /** The activity in front; replaced in the tests. */
    @SuppressWarnings("deprecation")
    ComponentName topActivity() {
        try {
            List<ActivityManager.RunningTaskInfo> t = getSystemService(ActivityManager.class).getRunningTasks(1);
            return t == null || t.isEmpty() ? null : t.get(0).topActivity;
        } catch (Exception e) { Log.w(TAG, "top: " + e.getMessage()); return null; }
    }

    /** MG4Dash's process is running; replaced in the tests. */
    boolean dashRunning() { return running(DASH); }

    /** Wall time of the rescue's last relaunch of MG4Dash (its "not responding" before it are repaired ones). */
    static final String PREF_RELAUNCHED = "relaunched_wall";

    void relaunched(long wall) { getSharedPreferences("rescue", MODE_PRIVATE).edit().putLong(PREF_RELAUNCHED, wall).commit(); }

    /** What the watch counts from: the head unit's boot, or the rescue's last relaunch of MG4Dash if later. */
    long watchSince() {
        long boot = System.currentTimeMillis() - SystemClock.elapsedRealtime();
        return Math.max(boot, getSharedPreferences("rescue", MODE_PRIVATE).getLong(PREF_RELAUNCHED, 0));
    }

    /** MG4Dash's process id, -1 when not running; replaced in the tests. */
    int dashPid() {
        try {
            List<ActivityManager.RunningAppProcessInfo> list = getSystemService(ActivityManager.class).getRunningAppProcesses();
            if (list != null) for (ActivityManager.RunningAppProcessInfo p : list) if (DASH.equals(p.processName)) return p.pid;
        } catch (Exception e) { Log.w(TAG, "pid: " + e.getMessage()); }
        return -1;
    }

    /**
     * MG4Dash's main thread answers: an ordered broadcast to its PingReceiver, which sets the result on that thread.
     * A frozen one never does (Android then gives up on it and the result stays 0). Replaced in the tests.
     */
    boolean responds() throws InterruptedException {
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        int[] code = { 0 };
        try {
            sendOrderedBroadcast(new Intent(ACTION_PING).setComponent(PING_RECEIVER).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
                    null, new android.content.BroadcastReceiver() {
                        @Override public void onReceive(Context c, Intent i) { code[0] = getResultCode(); done.countDown(); }
                    }, null, 0, null, null);
        } catch (Exception e) {
            Log.w(TAG, "ping: " + e.getMessage());
            return true;
        }
        boolean back = done.await(PING_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        Log.i(TAG, "ping: " + (back ? "answer " + code[0] : "no answer in " + PING_WAIT_MS / 1000 + " s"));
        return back && code[0] == 1;
    }

    /**
     * MG4Dash's "not responding" while in front since [since] (wall clock), from Android's log (#193: a frozen home was
     * never counted, its sign of life given before it froze). Only MG4Dash's own and in front: one in the background
     * leaves the screen usable.
     */
    int foregroundAnrs(long since) {
        int n = 0;
        try {
            DropBoxManager db = getSystemService(DropBoxManager.class);
            for (String tag : new String[] { "system_app_anr", "data_app_anr" }) {
                long t = since;
                DropBoxManager.Entry e;
                while ((e = db.getNextEntry(tag, t)) != null) {
                    t = e.getTimeMillis();
                    String text = e.getText(1024);
                    e.close();
                    if (isForegroundAnr(text)) n++;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "anr log: " + e.getMessage());
        }
        return n;
    }

    /** Header of an ANR entry of MG4Dash while it was in front (Android writes "Foreground: Yes" in it). */
    static boolean isForegroundAnr(String text) {
        return text != null && text.contains("Process: " + DASH + "\n") && text.contains("\nForeground: Yes\n")
                // 1.9.1 review: one caused by the rescue's own ping is not counted ([frozen] asks twice and decides)
                && !text.contains("act=" + ACTION_PING + " ");
    }

    /** MG4Dash crashes since [since] (wall clock), from Android's crash log. */
    private int crashes(long since) {
        int n = 0;
        try {
            DropBoxManager db = getSystemService(DropBoxManager.class);
            // Native crashes too (#193 review: a crash in native code was never counted)
            for (String tag : new String[] { "system_app_crash", "data_app_crash", "system_app_native_crash", "data_app_native_crash" }) {
                long t = since;
                DropBoxManager.Entry e;
                while ((e = db.getNextEntry(tag, t)) != null) {
                    t = e.getTimeMillis();
                    String text = e.getText(512);
                    if (text != null && text.contains("Process: " + DASH + "\n")) n++;
                    e.close();
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "crash log: " + e.getMessage());
        }
        return n;
    }

    /** Text of a crash where MG4Dash's code does not load (damaged compiled code). */
    static boolean isLoadCrash(String text) {
        return text != null && text.contains("Process: " + DASH + "\n")
                && (text.contains("ClassNotFoundException") || text.contains("NoClassDefFoundError") || text.contains("Failed resolution of"));
    }

    /** A crash of MG4Dash's code not loading after [since] (wall clock). */
    private boolean loadCrashAfter(long since) {
        try {
            DropBoxManager db = getSystemService(DropBoxManager.class);
            for (String tag : new String[] { "system_app_crash", "data_app_crash" }) {
                long t = since;
                DropBoxManager.Entry e;
                while ((e = db.getNextEntry(tag, t)) != null) {
                    t = e.getTimeMillis();
                    String text = e.getText(4096);
                    e.close();
                    if (isLoadCrash(text)) return true;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "crash log: " + e.getMessage());
        }
        return false;
    }

    // ── #193: the way out with a USB key ──

    /**
     * A USB key with [USB_RESCUE_FILE] at its root: SAIC home back (re-enabled, preferred, opened; mg4dash_home 0), as
     * maintenance mode does, nothing uninstalled, the file neither changed nor erased. Once per insertion (a new boot
     * counts as one). Only when MG4Dash is home: SAIC home already in use is left as it is. [volume]: the key just
     * mounted; null: the keys already in (boot).
     */
    void usb(String volume) {
        List<java.io.File> roots = new ArrayList<>();
        if (volume != null) roots.addAll(usbRoots(volume));
        else roots.addAll(mountedRoots());
        for (java.io.File root : roots) {
            java.io.File f = new java.io.File(root, USB_RESCUE_FILE);
            if (!f.isFile()) continue;
            String id = root.getName();
            if (!firstForThisInsertion(id)) { Log.i(TAG, "USB key " + root + ": rescue file already handled for this insertion"); return; }
            PackageManager pm = getPackageManager();
            if (!installed(pm, DASH)) { Log.i(TAG, "USB key " + root + ": rescue file, MG4Dash absent"); return; }
            ComponentName stock = findStock(pm);
            boolean stockDisabled = stock != null && pm.getComponentEnabledSetting(stock) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
            if (!dashIsHome(pm, stockDisabled)) { Log.i(TAG, "USB key " + root + ": rescue file, SAIC home already in use"); return; }
            restoreStock(pm, stock, "rescue file " + f, "usb");
            return;
        }
        Log.i(TAG, "USB key " + (volume != null ? volume : "(at boot)") + ": no rescue file");
    }

    /** Where a mounted key [volume] (/storage/<id>) can be read: its own path, then vold's view of it. */
    static List<java.io.File> usbRoots(String volume) {
        List<java.io.File> out = new ArrayList<>();
        java.io.File v = new java.io.File(volume);
        out.add(v);
        out.add(new java.io.File("/mnt/media_rw", v.getName()));
        return out;
    }

    /** The removable volumes mounted now: /storage's own, internal storage excluded. */
    static List<java.io.File> mountedRoots() {
        List<java.io.File> out = new ArrayList<>();
        java.io.File[] list = new java.io.File("/storage").listFiles();
        if (list != null) for (java.io.File d : list) {
            if (d.getName().equals("emulated") || d.getName().equals("self")) continue;
            out.addAll(usbRoots(d.getPath()));
        }
        return out;
    }

    static final String PREF_USB_DONE = "usb_done";

    /** True the first time for the key [id] since it was inserted (or since the boot); marked then. */
    boolean firstForThisInsertion(String id) {
        android.content.SharedPreferences sp = getSharedPreferences("rescue", MODE_PRIVATE);
        String mark = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1) + ":" + id;
        java.util.Set<String> done = new java.util.HashSet<>(sp.getStringSet(PREF_USB_DONE, new java.util.HashSet<>()));
        if (done.contains(mark)) return false;
        done.add(mark);
        sp.edit().putStringSet(PREF_USB_DONE, done).commit();
        return true;
    }

    /** The key [volume] taken out: its next insertion counts again. */
    static void usbRemoved(Context c, String volume) {
        if (volume == null) return;
        String id = new java.io.File(volume).getName();
        android.content.SharedPreferences sp = c.getSharedPreferences("rescue", MODE_PRIVATE);
        java.util.Set<String> done = new java.util.HashSet<>(sp.getStringSet(PREF_USB_DONE, new java.util.HashSet<>()));
        if (done.removeIf(m -> m.endsWith(":" + id))) sp.edit().putStringSet(PREF_USB_DONE, done).commit();
    }

    /** Action of MG4Dash's WakeReceiver. */
    static final String ACTION_WAKE_DASH = "app.mg4dash.WAKE";

    /**
     * After a repair that does not relaunch MG4Dash (not the home): its background woken, as stopped it would have neither
     * its shortcuts strip nor its maintenance gesture (the driver's way back to it), nor even the boot. No activity opened.
     */
    void wakeDash() {
        try {
            sendBroadcast(new Intent(ACTION_WAKE_DASH).setComponent(new ComponentName(DASH, "app.mg4dash.system.WakeReceiver"))
                    .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES | Intent.FLAG_RECEIVER_FOREGROUND));
            Log.i(TAG, "MG4Dash's background woken");
        } catch (Exception e) {
            Log.w(TAG, "waking MG4Dash: " + e.getMessage());
        }
    }

    /** Set by MG4Dash while it keeps Radio Dash switched off for its maintenance mode (beside the car's own radio). */
    static final String KEY_RADIO_OFF = "mg4dash_radio_off";
    static final String RADIO_DASH = "com.saicmotor.radio";

    /** MG4Dash gone during its maintenance mode: Radio Dash, which it had switched off, switched on again. */
    void radioDashBack(PackageManager pm) {
        String off = null;
        try { off = android.provider.Settings.Global.getString(getContentResolver(), KEY_RADIO_OFF); } catch (Exception ignored) {}
        if (!"1".equals(off)) return;
        try {
            pm.setApplicationEnabledSetting(RADIO_DASH, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, 0);
            Log.i(TAG, "MG4Dash gone during its maintenance mode: Radio Dash switched on again");
        } catch (Exception e) { Log.w(TAG, "Radio Dash back: " + e.getMessage()); }
        putGlobal(KEY_RADIO_OFF, "0");
    }

    /** Set by MG4Dash up to 1.9.2-beta20 while its trial kept the car's own radio switched off (MG4Radio #6, older firmwares). */
    static final String KEY_STOCK_RADIO_OFF = "mg4dash_stock_radio_off";
    static final String STOCK_RADIO = "com.saicmotor.hmi.radio";
    /** The car's own radio service, switched off with the app since MG4Dash #215. */
    static final String STOCK_RADIO_SERVICE = "com.saicmotor.service.radio";

    /** MG4Dash gone while it kept the car's own radio switched off: that radio and its service switched on again. */
    void stockRadioBack(PackageManager pm) {
        String off = null;
        try { off = android.provider.Settings.Global.getString(getContentResolver(), KEY_STOCK_RADIO_OFF); } catch (Exception ignored) {}
        if (!"1".equals(off)) return;
        try {
            pm.setApplicationEnabledSetting(STOCK_RADIO, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, 0);
            Log.i(TAG, "MG4Dash gone: the car's own radio switched on again");
        } catch (Exception e) { Log.w(TAG, "stock radio back: " + e.getMessage()); }
        try {
            pm.setApplicationEnabledSetting(STOCK_RADIO_SERVICE, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, 0);
            Log.i(TAG, "MG4Dash gone: the car's own radio service switched on again");
        } catch (Exception e) { Log.w(TAG, "stock radio service back: " + e.getMessage()); }
        putGlobal(KEY_STOCK_RADIO_OFF, "0");
    }

    /** Radio Dash's bridge and its shortcut, under the names of the car's radio: their versionName (MG4Radio, bridge/). */
    static final String BRIDGE_PREFIX = "radiodash-";
    /** Integrated MG4Dash A9 radio bridge versionName prefix (com.saicmotor.radio). */
    static final String A9_BRIDGE_PREFIX = "mg4dash-radio-bridge-";
    /** Radio Dash absent for a moment while it is updated: looked for again after this before anything is removed. */
    static final long BRIDGE_RECHECK_MS = 20_000;

    /** Integrated MG4Dash _P bridge versions start here (v1..v3 belonged to standalone MG4Radio). */
    static final int P_DASH_BRIDGE_MIN_VER = 4;

    /**
     * MG4Dash / Radio Dash gone while a bridge still stands in for the car's radio: remove the bridge updates so
     * the car's own radio comes back.
     * - A9 bridge (`mg4dash-radio-bridge-*`): removed when `app.mg4dash` is gone.
     * - _P bridge v4+ (`radiodash-bridge-4+`, `radiodash-shortcut-4+`): removed when `app.mg4dash` is gone.
     * - Legacy _P bridge v1..v3: removed only when both `app.mg4dash` AND `com.saicmotor.radio` are gone.
     */
    void orphanBridge(PackageManager pm) throws InterruptedException {
        boolean dashGone = !installed(pm, "app.mg4dash");
        boolean radioGone = !installed(pm, RADIO_DASH);
        boolean hasA9Bridge = bridgeWith(pm, RADIO_DASH, A9_BRIDGE_PREFIX);
        boolean hasPBridge = bridge(pm, STOCK_RADIO_SERVICE) || bridge(pm, STOCK_RADIO);
        boolean hasDashPBridge = isDashPBridge(pm, STOCK_RADIO_SERVICE) || isDashPBridge(pm, STOCK_RADIO);
        boolean needRecheck = (hasA9Bridge && dashGone)
                || (hasDashPBridge && dashGone)
                || (hasPBridge && dashGone && radioGone);
        if (!needRecheck) return;

        pause(BRIDGE_RECHECK_MS);
        dashGone = !installed(pm, "app.mg4dash");
        radioGone = !installed(pm, RADIO_DASH);

        if (dashGone && bridgeWith(pm, RADIO_DASH, A9_BRIDGE_PREFIX)) {
            Log.w(TAG, "MG4Dash gone, " + RADIO_DASH + " is still its A9 bridge: the car's own radio put back");
            try { removeUpdate(RADIO_DASH); } catch (Exception e) { Log.w(TAG, "removing A9 bridge: " + e.getMessage()); }
        }
        for (String pkg : new String[]{STOCK_RADIO_SERVICE, STOCK_RADIO}) {
            if (!bridge(pm, pkg)) continue;
            boolean remove = isDashPBridge(pm, pkg) ? dashGone : (dashGone && radioGone);
            if (remove) {
                Log.w(TAG, "MG4Dash/Radio Dash gone, " + pkg + " is still a bridge: the car's own radio put back");
                try { removeUpdate(pkg); } catch (Exception e) { Log.w(TAG, "removing the bridge " + pkg + ": " + e.getMessage()); }
            }
        }
    }

    private static boolean isDashPBridge(PackageManager pm, String pkg) {
        String v = versionNameOf(pm, pkg);
        if (v == null || !v.startsWith(BRIDGE_PREFIX)) return false;
        int dash = v.lastIndexOf('-');
        if (dash < 0 || dash + 1 >= v.length()) return false;
        try {
            return Integer.parseInt(v.substring(dash + 1).trim()) >= P_DASH_BRIDGE_MIN_VER;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String versionNameOf(PackageManager pm, String pkg) {
        try {
            return pm.getPackageInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS | PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS).versionName;
        } catch (PackageManager.NameNotFoundException e) { return null; }
    }

    private static boolean bridge(PackageManager pm, String pkg) {
        return bridgeWith(pm, pkg, BRIDGE_PREFIX);
    }

    private static boolean bridgeWith(PackageManager pm, String pkg, String prefix) {
        String v = versionNameOf(pm, pkg);
        return v != null && v.startsWith(prefix);
    }

    /** Nothing waits for the answer: what is left is looked for again at the next check. [pkg]'s update removed, the car's own version back; package-private for the tests. */
    void removeUpdate(String pkg) {
        getPackageManager().getPackageInstaller().uninstall(pkg, android.app.PendingIntent.getBroadcast(this, pkg.hashCode(),
                new Intent("app.mg4dash.rescue.REMOVED").setPackage(getPackageName()), android.app.PendingIntent.FLAG_IMMUTABLE).getIntentSender());
    }

    /** VolumeOverlay.PKGS. */
    static final String[] VOLUME_OVERLAYS = {"app.mg4dash.overlay.volume", "app.mg4dash.overlay.volume.swi165", "app.mg4dash.overlay.volume.swi68", "app.mg4dash.overlay.volume.swi68r46",
        "app.mg4dash.overlay.volume.swi133"};

    /** CallOverlay.PKGS. */
    static final String[] CALL_OVERLAYS = {
        "app.mg4dash.overlay.call.a9_141", "app.mg4dash.overlay.call.a9_101", "app.mg4dash.overlay.call.a9_80", "app.mg4dash.overlay.call.a9_72",
        "app.mg4dash.overlay.call.swi68r46", "app.mg4dash.overlay.call.swi68", "app.mg4dash.overlay.call.swi165",
        "app.mg4dash.overlay.call.swi133r22", "app.mg4dash.overlay.call.swi133"
    };
    /** CallOverlay.A9_PKGS. */
    static final String[] CALL_A9_OVERLAYS = {
        "app.mg4dash.overlay.call.a9_141", "app.mg4dash.overlay.call.a9_101", "app.mg4dash.overlay.call.a9_80", "app.mg4dash.overlay.call.a9_72"
    };

    private static boolean isCallA9(String pkg) {
        for (String a9 : CALL_A9_OVERLAYS) if (a9.equals(pkg)) return true;
        return false;
    }

    /** Switches off any enabled call banner overlay; A9 btphone builds its windows once, so it is restarted if needed. */
    private void callOverlaysOff() {
        try {
            Object om = overlayManager();
            boolean restartA9 = false;
            for (String pkg : CALL_OVERLAYS) {
                Object info = om.getClass().getMethod("getOverlayInfo", String.class, int.class).invoke(om, pkg, 0);
                if (info == null || !Boolean.TRUE.equals(info.getClass().getMethod("isEnabled").invoke(info))) continue;
                om.getClass().getMethod("setEnabled", String.class, boolean.class, int.class).invoke(om, pkg, false, 0);
                Log.i(TAG, "car's call banner back: " + pkg + " disabled");
                if (isCallA9(pkg)) restartA9 = true;
            }
            if (restartA9) { SystemClock.sleep(700); restartBtPhone(); }
        } catch (Exception e) { Log.w(TAG, "car's call banner, overlay: " + (e.getCause() != null ? e.getCause() : e).getMessage()); }
    }

    /** HvacDrawerOverlay.PKGS. */
    static final String[] HVAC_DRAWER_OVERLAYS = {
        "app.mg4dash.overlay.hvacdrawer.swi68r46", "app.mg4dash.overlay.hvacdrawer.swi68",
        "app.mg4dash.overlay.hvacdrawer.swi165", "app.mg4dash.overlay.hvacdrawer.swi133r22",
        "app.mg4dash.overlay.hvacdrawer.swi133"
    };

    /** Switches off any enabled legacy HVAC drawer overlay when MG4Dash is removed or stock home restored. */
    private void hvacDrawerOverlaysOff() {
        try {
            Object om = overlayManager();
            for (String pkg : HVAC_DRAWER_OVERLAYS) {
                Object info = om.getClass().getMethod("getOverlayInfo", String.class, int.class).invoke(om, pkg, 0);
                if (info == null || !Boolean.TRUE.equals(info.getClass().getMethod("isEnabled").invoke(info))) continue;
                om.getClass().getMethod("setEnabled", String.class, boolean.class, int.class).invoke(om, pkg, false, 0);
                Log.i(TAG, "car's HVAC drawer back: " + pkg + " disabled");
            }
        } catch (Exception e) { Log.w(TAG, "car's HVAC drawer, overlay: " + (e.getCause() != null ? e.getCause() : e).getMessage()); }
    }

    /** Restarts com.saicmotor.btphone so its stock call layouts come back; replaced in the tests. */
    void restartBtPhone() {
        try {
            int uid = getPackageManager().getApplicationInfo("com.saicmotor.btphone", 0).uid;
            Object am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
            am.getClass().getMethod("killApplicationProcess", String.class, int.class).invoke(am, "com.saicmotor.btphone", uid);
            Log.i(TAG, "btphone restarted: the car's call banner back");
            SystemClock.sleep(300);
            if (!running("com.saicmotor.btphone")) {
                startService(new Intent().setComponent(new ComponentName("com.saicmotor.btphone", "com.saicmotor.btphone.service.PhoneService"))
                        .setPackage("com.saicmotor.btphone"));
            }
        } catch (Exception e) { Log.w(TAG, "btphone restart: " + (e.getCause() != null ? e.getCause() : e).getMessage()); }
    }

    /**
     * MG4Dash's volume bar empties the car's with an overlay of SystemUI (VolumeOverlay.kt): switched off for an MG4Dash
     * gone or stopped. 2.3.1-beta18 told SystemUI the 360 camera was shown instead: taken back.
     */
    private void carVolumeBar() {
        volumeOverlaysOff();
        try { sendBroadcast(new Intent("com.saicmotor.360camera.close").setPackage("com.android.systemui")); }
        catch (Exception e) { Log.w(TAG, "car's volume bar: " + e.getMessage()); }
    }

    /** The system's overlay manager; replaced in the tests. */
    Object overlayManager() throws Exception {
        Object b = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "overlay");
        return Class.forName("android.content.om.IOverlayManager$Stub").getMethod("asInterface", android.os.IBinder.class).invoke(null, b);
    }

    /** The overlays that are on switched off; nothing without any. The first one's SystemUI builds its bar once: restarted, or it would stay empty. */
    private void volumeOverlaysOff() {
        try {
            Object om = overlayManager();
            boolean restart = false;
            for (String pkg : VOLUME_OVERLAYS) {
                Object info = om.getClass().getMethod("getOverlayInfo", String.class, int.class).invoke(om, pkg, 0);
                if (info == null || !Boolean.TRUE.equals(info.getClass().getMethod("isEnabled").invoke(info))) continue;
                om.getClass().getMethod("setEnabled", String.class, boolean.class, int.class).invoke(om, pkg, false, 0);
                Log.i(TAG, "car's volume bar back: " + pkg + " disabled");
                if (pkg.equals(VOLUME_OVERLAYS[0])) restart = true;
            }
            // The system gives the resources back to the processes a moment later
            if (restart) { SystemClock.sleep(700); restartSystemUi(); }
        } catch (Exception e) { Log.w(TAG, "car's volume bar, overlay: " + (e.getCause() != null ? e.getCause() : e).getMessage()); }
    }

    /** As MG4Dash does it (SystemUiRace.kill): Android starts it again at once; replaced in the tests. */
    void restartSystemUi() {
        try {
            int uid = getPackageManager().getApplicationInfo("com.android.systemui", 0).uid;
            Object am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
            am.getClass().getMethod("killApplicationProcess", String.class, int.class).invoke(am, "com.android.systemui", uid);
            Log.i(TAG, "SystemUI restarted: the car's volume bar back");
        } catch (Exception e) { Log.w(TAG, "SystemUI restart: " + (e.getCause() != null ? e.getCause() : e).getMessage()); }
    }

    private void restoreStock(PackageManager pm, ComponentName stock, String why) { restoreStock(pm, stock, why, "stock"); }

    /** SAIC home back; [mark] tells MG4Dash why at its next start ("stock", "usb"). */
    private void restoreStock(PackageManager pm, ComponentName stock, String why, String mark) {
        synchronized (homeLock) { restores++; restoreStockLocked(pm, stock, why, mark); }
    }

    private void restoreStockLocked(PackageManager pm, ComponentName stock, String why, String mark) {
        Log.w(TAG, why + ": restoring SAIC home " + stock);
        // SAIC home from now on, not tried again at each boot (only a new install of MG4Dash gets checked again)
        putGlobal(KEY_HOME, "0");
        forceStop(DASH);
        carVolumeBar();
        callOverlaysOff();
        hvacDrawerOverlaysOff();
        if (stock == null) { Log.e(TAG, "no SAIC home found"); return; }
        pm.setComponentEnabledSetting(stock, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
        setPreferred(pm, stock);
        verifyStock(pm, stock);
        mark(mark);
        try {
            startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setComponent(stock).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Log.w(TAG, "opening SAIC home: " + e.getMessage());
        }
        // 1.9.1 review: force-stopped, MG4Dash would stay "stopped" until the next boot (no maintenance gesture, the
        // driver not told why); its background woken now takes the rescue's mark, enters maintenance and says why. No
        // activity of it opened.
        wakeDash();
    }

    /** MG4Dash's activities that declare HOME (MG4Dash's HomeSwitcher.OWN_HOMES enables them again). */
    static final ComponentName[] DASH_HOMES = {
            DASH_HOME, new ComponentName(DASH, "app.mg4dash.ui.BootSplashActivity"),
    };

    /** After SAIC home was put back: what HOME opens is it; once more; MG4Dash's home screens disabled; given up. */
    static final String VERIFY_OK = "ok", VERIFY_RETRY = "retry", VERIFY_DISABLE = "disable", VERIFY_FAILED = "failed", VERIFY_OTHER = "other";

    /**
     * #196, the decision alone: HOME [resolved] after SAIC home ([stock]) was put back, at the [tries]-th look. Still
     * MG4Dash: SAIC home enabled and preferred once more, then MG4Dash's own home screens disabled, then given up.
     * Something else (Android's chooser, nothing): told in the log, nothing more done.
     */
    static String afterRestore(ComponentName resolved, ComponentName stock, int tries) {
        if (resolved != null && resolved.equals(stock)) return VERIFY_OK;
        if (resolved == null || !DASH.equals(resolved.getPackageName())) return VERIFY_OTHER;
        return tries == 0 ? VERIFY_RETRY : tries == 1 ? VERIFY_DISABLE : VERIFY_FAILED;
    }

    /** What HOME opens now. */
    static ComponentName resolvedHome(PackageManager pm) {
        try {
            android.content.pm.ResolveInfo ri = pm.resolveActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                    PackageManager.MATCH_DEFAULT_ONLY);
            return ri == null || ri.activityInfo == null ? null : new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name);
        } catch (Exception e) {
            Log.w(TAG, "home resolved: " + e.getMessage());
            return null;
        }
    }

    /** #196: SAIC home really the home after it was put back; MG4Dash's home screens disabled as the last resort. */
    void verifyStock(PackageManager pm, ComponentName stock) {
        for (int tries = 0; tries < 3; tries++) {
            ComponentName now = resolvedHome(pm);
            String d = afterRestore(now, stock, tries);
            switch (d) {
                case VERIFY_OK:
                    Log.i(TAG, "verify: HOME opens SAIC home" + (tries > 0 ? " (after " + tries + " more tries)" : ""));
                    return;
                case VERIFY_OTHER:
                    Log.w(TAG, "verify: HOME opens " + now + ", not SAIC home " + stock);
                    return;
                case VERIFY_FAILED:
                    Log.e(TAG, "verify: HOME still opens MG4Dash " + now + " with its home screens disabled");
                    return;
                case VERIFY_RETRY:
                    Log.w(TAG, "verify: HOME still opens MG4Dash " + now + ": SAIC home enabled and preferred again");
                    break;
                default:
                    Log.w(TAG, "verify: HOME still opens MG4Dash " + now + ": its home screens disabled (enabled again by Replace SAIC home)");
                    for (ComponentName c : DASH_HOMES) {
                        try { pm.setComponentEnabledSetting(c, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP); }
                        catch (Exception e) { Log.w(TAG, "disabling " + c.getShortClassName() + ": " + e.getMessage()); }
                    }
            }
            try { pm.setComponentEnabledSetting(stock, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP); }
            catch (Exception e) { Log.w(TAG, "SAIC home: " + e.getMessage()); }
            setPreferred(pm, stock);
        }
    }

    private void mark(String what) {
        try {
            Settings.Global.putString(getContentResolver(), KEY_RESCUED, what + ":" + System.currentTimeMillis());
        } catch (Exception e) {
            Log.w(TAG, "mark: " + e.getMessage());
        }
    }

    /** SAIC home of this firmware (disabled included), excluding the first boot wizard. */
    static ComponentName findStock(PackageManager pm) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ComponentName best = null;
        int bestRank = 9;
        for (ResolveInfo ri : pm.queryIntentActivities(home, PackageManager.MATCH_DISABLED_COMPONENTS)) {
            String pkg = ri.activityInfo.packageName;
            if (!pkg.startsWith("com.saicmotor") || pkg.contains("setupwizard")) continue;
            int rank = pkg.equals("com.saicmotor.launcher") ? 0 : pkg.equals("com.saicmotor.hmi.launcher") ? 1 : 2;
            if (rank < bestRank) { bestRank = rank; best = new ComponentName(pkg, ri.activityInfo.name); }
        }
        return best;
    }

    @SuppressWarnings("deprecation")
    private static void setPreferred(PackageManager pm, ComponentName target) {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        List<ComponentName> set = new ArrayList<>();
        for (ResolveInfo ri : pm.queryIntentActivities(home, 0)) set.add(new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
        if (!set.contains(target)) set.add(target);
        try {
            for (ComponentName c : set) pm.clearPackagePreferredActivities(c.getPackageName());
            IntentFilter f = new IntentFilter(Intent.ACTION_MAIN);
            f.addCategory(Intent.CATEGORY_HOME);
            f.addCategory(Intent.CATEGORY_DEFAULT);
            pm.addPreferredActivity(f, IntentFilter.MATCH_CATEGORY_EMPTY, set.toArray(new ComponentName[0]), target);
        } catch (SecurityException e) {
            Log.w(TAG, "HOME preference refused: " + e.getMessage());
        }
    }

    private boolean running(String pkg) {
        ActivityManager am = getSystemService(ActivityManager.class);
        List<ActivityManager.RunningAppProcessInfo> list = am.getRunningAppProcesses();
        if (list != null) for (ActivityManager.RunningAppProcessInfo p : list) if (pkg.equals(p.processName)) return true;
        return false;
    }

    /** Installed, a disabled MG4Dash included (never taken for an uninstalled one). */
    static boolean installed(PackageManager pm, String pkg) {
        try {
            pm.getPackageInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS | PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS);
            return true;
        } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    /** Stops [pkg] at once (its windows and the screen's focus with it); package-private for the tests. */
    void forceStop(String pkg) {
        // Its own stop of MG4Dash: never taken for a death to check (08/12)
        if (DASH.equals(pkg)) WatchService.expectDeath();
        try {
            ActivityManager am = getSystemService(ActivityManager.class);
            Method m = am.getClass().getMethod("forceStopPackage", String.class);
            m.invoke(am, pkg);
        } catch (Exception e) {
            Log.w(TAG, "force stop: " + e.getMessage());
        }
    }

    /** Equivalent of "cmd package compile -m speed -f app.mg4dash"; replaced in the tests. */
    void recompile(String pkg) {
        try {
            Object pm = Class.forName("android.app.ActivityThread").getMethod("getPackageManager").invoke(null);
            for (Method m : pm.getClass().getMethods()) {
                if (m.getName().equals("performDexOptMode") && m.getParameterTypes().length == 6) {
                    Object ok = m.invoke(pm, pkg, false, "speed", true, true, null);
                    Log.i(TAG, "recompile: " + ok);
                    return;
                }
            }
            Log.w(TAG, "recompile: method not found");
        } catch (Throwable t) {
            Log.w(TAG, "recompile failed: " + (t.getCause() != null ? t.getCause() : t));
        }
    }

    /** Answer to MG4Dash's INIT: the rescue is installed and its code runs. */
    static void answerInit(Context c) {
        try {
            long v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
            Settings.Global.putString(c.getContentResolver(), KEY_OK, v + ":" + System.currentTimeMillis());
        } catch (Exception e) {
            Log.w(TAG, "init answer: " + e.getMessage());
        }
    }

    /** Test seam: called before each step of a repair ("recompile", "setPreferred", "forceStop", "relaunch", "wait", "verdict", "mark"). */
    void step(String name) { }

    /** What HOME opens now; replaced in the tests. */
    ComponentName homeNow(PackageManager pm) { return resolvedHome(pm); }

    /** Waits [ms]: the boot, the stop, MG4Dash's relaunch. Replaced in the tests. */
    void pause(long ms) throws InterruptedException { Thread.sleep(ms); }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
