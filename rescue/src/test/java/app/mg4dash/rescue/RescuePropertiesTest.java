package app.mg4dash.rescue;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.robolectric.Shadows.shadowOf;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.DropBoxManager;
import android.os.SystemClock;
import android.provider.Settings;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;
import org.robolectric.shadows.ShadowSystemClock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;

/**
 * Audit phase 2, the rescue zone as properties: each one runs [CASES] cases drawn from a seeded generator (the seed
 * printed, and the smallest failing case found given in the message). Plain JUnit, no dependency (the rescue module
 * has none).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class RescuePropertiesTest {
    /** 10 000 cases each; -PrescueCases=… for a quicker run while working on it. */
    static final int CASES = Integer.getInteger("rescue.cases", 10_000);
    private static final String DASH = "app.mg4dash";
    private static final ComponentName DASH_HOME = new ComponentName(DASH, "app.mg4dash.MainActivity");
    private static final ComponentName SAIC_HOME = new ComponentName("com.saicmotor.launcher", "com.saicmotor.launcher.Launcher");
    private static final ComponentName CHOOSER = new ComponentName("android", "com.android.internal.app.ResolverActivity");
    private static final int BOOT = 7;

    /** The seed: -Drescue.seed=… replays a run, otherwise a fixed one (the run is then the same every time). */
    static long seed(String name) {
        String s = System.getProperty("rescue.seed");
        if (s != null && s.isEmpty()) s = null;
        long v = s != null ? Long.parseLong(s) : 0x5EED_0000L + name.hashCode();
        System.out.println("property " + name + ": seed " + v + ", " + CASES + " cases");
        return v;
    }

    /** The smallest failing case seen so far (by its size), and how many failed. */
    static final class Smallest {
        String text; int size = Integer.MAX_VALUE; int failures;
        void offer(int size, String text) { failures++; if (size < this.size) { this.size = size; this.text = text; } }
        void check(String name, long seed) {
            if (failures > 0) fail(name + ": " + failures + "/" + CASES + " cases fail (seed " + seed + "); smallest: " + text);
        }
    }

    // ── The harness: a rescue whose waits, recompilation and HOME are played by the test ──

    public static class Harness extends RescueService {
        /** Played at the 60 s wait after the relaunch (MG4Dash's start). */
        Runnable onRelaunch = () -> {};
        /** Played at each repair step. */
        java.util.function.Consumer<String> onStep = s -> {};
        /** What HOME opens when no preference is set (Android's chooser: null). */
        ComponentName simHome = null;
        int recompiles;
        final List<String> steps = new ArrayList<>();
        @Override void pause(long ms) {
            if (ms == RETRY_WAIT_MS) {
                ShadowSystemClock.advanceBy(Duration.ofSeconds(60));
                onRelaunch.run();
            }
        }
        @Override void recompile(String pkg) { recompiles++; }
        @Override void step(String name) { steps.add(name); onStep.accept(name); }
        @Override ComponentName homeNow(PackageManager pm) {
            ComponentName p = preferred(pm);
            return p != null ? p : simHome;
        }
        @Override boolean dashRunning() { return false; }
        @Override ComponentName topActivity() { return null; }
        @Override boolean responds() { return true; }
        @Override void spawn(Runnable task, String name) { task.run(); }
    }

    @SuppressWarnings("deprecation")
    static ComponentName preferred(PackageManager pm) {
        List<IntentFilter> filters = new ArrayList<>();
        List<ComponentName> names = new ArrayList<>();
        pm.getPreferredActivities(filters, names, null);
        for (int i = 0; i < filters.size(); i++) if (filters.get(i).hasCategory(Intent.CATEGORY_HOME)) return names.get(i);
        return null;
    }

    private PackageManager pm;
    private ShadowPackageManager spm;
    private ContentResolver cr;

    @Before public void setUp() {
        WatchService.resetForTests();
        pm = RuntimeEnvironment.getApplication().getPackageManager();
        spm = shadowOf(pm);
        cr = RuntimeEnvironment.getApplication().getContentResolver();
        Settings.Global.putInt(cr, Settings.Global.BOOT_COUNT, BOOT);
        home(SAIC_HOME);
        home(DASH_HOME);
    }

    private void home(ComponentName c) {
        try { pm.getPackageInfo(c.getPackageName(), 0); }
        catch (PackageManager.NameNotFoundException e) {
            PackageInfo p = new PackageInfo();
            p.packageName = c.getPackageName();
            p.lastUpdateTime = 1_000L;
            spm.installPackage(p);
        }
        spm.addActivityIfNotPresent(c);
        IntentFilter f = new IntentFilter(Intent.ACTION_MAIN);
        f.addCategory(Intent.CATEGORY_HOME);
        f.addCategory(Intent.CATEGORY_DEFAULT);
        try { spm.addIntentFilterForActivity(c, f); } catch (Exception e) { throw new RuntimeException(e); }
    }

    /** A fresh car for each case: the rescue's settings and preferences, the HOME preference, the components. */
    private Harness fresh(String homeWord, boolean saicDisabled) {
        WatchService.resetForTests();
        for (String k : new String[] { RescueService.KEY_HOME, "mg4dash_rescued", "mg4dash_alive", RescueService.KEY_RECOMPILED,
                RescueService.KEY_CONFIRM, RescueService.KEY_DISABLED, RescueService.KEY_BUSY })
            Settings.Global.putString(cr, k, null);
        RuntimeEnvironment.getApplication().getSharedPreferences("rescue", android.content.Context.MODE_PRIVATE).edit().clear().commit();
        pm.clearPackagePreferredActivities(DASH);
        pm.clearPackagePreferredActivities(SAIC_HOME.getPackageName());
        pm.setComponentEnabledSetting(DASH_HOME, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
        pm.setApplicationEnabledSetting(DASH, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, 0);
        pm.setComponentEnabledSetting(SAIC_HOME, saicDisabled ? PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
        if (homeWord != null) Settings.Global.putString(cr, RescueService.KEY_HOME, homeWord);
        // Each case well after the one before (its crashes out of the counted window)
        ShadowSystemClock.advanceBy(Duration.ofMinutes(11));
        while (shadowOf(RuntimeEnvironment.getApplication()).getNextStartedActivity() != null) { }
        return Robolectric.buildService(Harness.class).create().get();
    }

    private void alive() { Settings.Global.putString(cr, "mg4dash_alive", BOOT + ":" + SystemClock.elapsedRealtime()); }

    /** Each crash at its own time (the log refuses two at the same millisecond). */
    private long lastCrash;

    private void loadCrashNow() {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(1));
        String text = "Process: " + DASH + "\nFlags: 0x0\n\njava.lang.NoClassDefFoundError: Failed resolution of: Lapp/mg4dash/R$style;\n";
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(DropBoxManager.class))
                .addData("system_app_crash", lastCrash = Math.max(System.currentTimeMillis(), lastCrash + 1), text.getBytes(StandardCharsets.UTF_8));
    }

    private String rescued() { return Settings.Global.getString(cr, "mg4dash_rescued"); }

    /** The activity opened last (Robolectric gives the most recent first), the others taken out with it. */
    private ComponentName lastOpened() {
        Intent i = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedActivity();
        while (shadowOf(RuntimeEnvironment.getApplication()).getNextStartedActivity() != null) { }
        return i == null ? null : i.getComponent();
    }

    private void prefer(ComponentName target) {
        pm.clearPackagePreferredActivities(DASH);
        pm.clearPackagePreferredActivities(SAIC_HOME.getPackageName());
        if (target == null) return;
        IntentFilter f = new IntentFilter(Intent.ACTION_MAIN);
        f.addCategory(Intent.CATEGORY_HOME);
        f.addCategory(Intent.CATEGORY_DEFAULT);
        pm.addPreferredActivity(f, IntentFilter.MATCH_CATEGORY_EMPTY, new ComponentName[] { SAIC_HOME, DASH_HOME }, target);
    }

    // ── A1: "recompiled" only when HOME opens MG4Dash afterwards ──

    /** What MG4Dash does once relaunched by the rescue. */
    static final String[] OUTCOMES = {
            "drawn",        // full start, home drawn: sign of life, HOME opens it
            "maintenance",  // a start in maintenance mode: (old app) sign of life, its home choice undone (SAIC preferred)
            "chooser",      // sign of life, the HOME preference lost (Android's chooser)
            "dead",         // nothing
            "loadcrash",    // sign of life then its code does not load
    };
    static final String[] A1_MODES = { RescueService.MODE_BOOT, RescueService.MODE_CRASH, RescueService.MODE_UPDATED };

    @Test public void a1RecompiledOnlyWhenHomeOpensMg4Dash() throws Exception {
        long seed = seed("A1");
        Random r = new Random(seed);
        Smallest s = new Smallest();
        for (int n = 0; n < CASES; n++) {
            String word = r.nextBoolean() ? "auto" : "1";
            boolean saicDisabled = word.equals("1") && r.nextBoolean();
            String mode = A1_MODES[r.nextInt(A1_MODES.length)];
            String outcome = OUTCOMES[r.nextInt(OUTCOMES.length)];
            boolean aliveBefore = r.nextBoolean();
            String c = "{home " + word + (saicDisabled ? ", SAIC disabled" : "") + ", mode " + mode + ", alive before " + aliveBefore + ", relaunch " + outcome + "}";
            int size = (word.equals("auto") ? 0 : 1) + Arrays.asList(OUTCOMES).indexOf(outcome) + Arrays.asList(A1_MODES).indexOf(mode) + (aliveBefore ? 1 : 0) + (saicDisabled ? 1 : 0);
            Harness h = fresh(word, saicDisabled);
            if (aliveBefore) alive();
            if (mode.equals(RescueService.MODE_CRASH)) loadCrashNow();
            h.onRelaunch = () -> {
                switch (outcome) {
                    case "drawn": alive(); h.simHome = DASH_HOME; break;
                    case "maintenance": alive(); prefer(SAIC_HOME); break;
                    case "chooser": alive(); prefer(null); h.simHome = CHOOSER; break;
                    case "loadcrash": alive(); loadCrashNow(); break;
                    default: break;
                }
            };
            h.run(0, mode, -1);
            String mark = rescued();
            ComponentName opens = h.homeNow(pm);
            boolean opensDash = opens != null && DASH.equals(opens.getPackageName());
            if (mark != null && mark.startsWith("recompiled:") && !opensDash) {
                s.offer(size, c + " → marked " + mark.substring(0, mark.indexOf(':')) + " while HOME opens " + opens);
            } else if ("auto".equals(word) && "1".equals(Settings.Global.getString(cr, RescueService.KEY_HOME)) && !opensDash) {
                s.offer(size, c + " → told the home again (\"1\") while HOME opens " + opens);
            }
        }
        s.check("A1", seed);
    }

    // ── A2: an escape at any step of a repair wins ──

    static final String[] STEPS = { "recompile", "setPreferred", "forceStop", "relaunch", "wait", "verdict", "mark" };
    static final String[] ESCAPES = { "star", "usb", "confirm" };

    @Test public void a2AnEscapeAtAnyStepOfARepairWins() throws Exception {
        long seed = seed("A2");
        Random r = new Random(seed);
        Smallest s = new Smallest();
        File key = new File(RuntimeEnvironment.getApplication().getCacheDir(), "usbkey");
        key.mkdirs();
        new java.io.FileOutputStream(new File(key, RescueService.USB_RESCUE_FILE)).close();
        int injected = 0;
        for (int n = 0; n < CASES; n++) {
            String escape = ESCAPES[r.nextInt(ESCAPES.length)];
            String at = STEPS[r.nextInt(STEPS.length)];
            boolean updated = r.nextBoolean();
            boolean starts = r.nextBoolean();
            boolean saicDisabled = r.nextBoolean();
            String c = "{" + (updated ? "update" : "boot check") + (saicDisabled ? ", SAIC disabled" : "") + ", MG4Dash " + (starts ? "starts" : "never starts")
                    + ", escape " + escape + " before step " + at + "}";
            int size = Arrays.asList(STEPS).indexOf(at) + Arrays.asList(ESCAPES).indexOf(escape) + (updated ? 1 : 0) + (starts ? 0 : 1) + (saicDisabled ? 1 : 0);
            Harness h = fresh("1", saicDisabled);
            boolean[] done = { false };
            h.onStep = step -> {
                if (done[0] || !step.equals(at)) return;
                done[0] = true;
                // The escape, on its own thread in the car, here between two steps of the repair
                switch (escape) {
                    case "star": h.star(); break;
                    case "usb": h.usb(key.getPath()); break;
                    default:
                        Settings.Global.putString(cr, RescueService.KEY_CONFIRM, BOOT + ":" + (SystemClock.elapsedRealtime() - 100_000));
                        try { h.confirmWatch(); } catch (InterruptedException e) { throw new RuntimeException(e); }
                }
            };
            h.onRelaunch = () -> { if (starts) { alive(); h.simHome = DASH_HOME; } };
            h.run(0, updated ? RescueService.MODE_UPDATED : RescueService.MODE_BOOT, -1);
            if (!done[0]) continue;
            injected++;
            String mark = rescued();
            ComponentName last = lastOpened();
            String word = Settings.Global.getString(cr, RescueService.KEY_HOME);
            List<String> wrong = new ArrayList<>();
            if (!SAIC_HOME.equals(last)) wrong.add("last opened " + last);
            if (mark == null || !mark.startsWith(escape + ":")) wrong.add("mark " + mark);
            if (!"0".equals(word)) wrong.add("home word " + word);
            if (!SAIC_HOME.equals(preferred(pm))) wrong.add("preferred " + preferred(pm));
            if (!wrong.isEmpty()) s.offer(size, c + " → " + wrong + " (steps " + h.steps + ")");
        }
        System.out.println("A2: " + injected + " cases reached their step");
        assertTrue("the steps are reached", injected > CASES / 3);
        s.check("A2", seed);
    }

    // ── A3: every mode told during a check runs exactly once after it; afterInstall leaves MG4Dash the HOME ──

    static final String[] MODES = { RescueService.MODE_BOOT, RescueService.MODE_UPDATED, RescueService.MODE_CRASH,
            RescueService.MODE_WATCH, RescueService.MODE_DIED, RescueService.MODE_LOOP };

    /** Only records the modes it runs, and tells the next ones while it runs. */
    public static class Queue extends RescueService {
        final List<String> ran = new ArrayList<>();
        List<List<String>> toldDuring = new ArrayList<>();
        @Override void run(long delay, String mode, long sinceElapsed) {
            int k = ran.size();
            ran.add(mode);
            if (k < toldDuring.size()) for (String m : toldDuring.get(k)) request(m, 0);
        }
    }

    /** The model: told [first], then during the k-th check the modes [toldDuring.get(k)]. */
    static List<String> expectedRuns(String first, List<List<String>> toldDuring) {
        List<String> ran = new ArrayList<>();
        LinkedHashSet<String> pending = new LinkedHashSet<>();
        String running = first;
        int k = 0;
        while (running != null) {
            ran.add(running);
            if (k < toldDuring.size()) for (String m : toldDuring.get(k)) if (!m.equals(running)) pending.add(m);
            k++;
            if (pending.isEmpty()) running = null;
            else { running = pending.iterator().next(); pending.remove(running); }
        }
        return ran;
    }

    @Test public void a3EveryModeToldDuringACheckRunsOnceAfter() throws Exception {
        long seed = seed("A3 queue");
        Random r = new Random(seed);
        Smallest s = new Smallest();
        for (int n = 0; n < CASES; n++) {
            String first = MODES[r.nextInt(MODES.length)];
            List<List<String>> told = new ArrayList<>();
            int checks = 1 + r.nextInt(4);
            int size = 0;
            for (int k = 0; k < checks; k++) {
                List<String> during = new ArrayList<>();
                for (int j = r.nextInt(4); j > 0; j--) { String m = MODES[r.nextInt(MODES.length)]; during.add(m); size += 1 + Arrays.asList(MODES).indexOf(m); }
                told.add(during);
            }
            Queue q = Robolectric.buildService(Queue.class).create().get();
            q.toldDuring = told;
            assertTrue(q.request(first, 0));
            q.runAll(0, first, -1);
            List<String> want = expectedRuns(first, told);
            boolean free = q.request(RescueService.MODE_BOOT, 0);
            if (!want.equals(q.ran) || !free)
                s.offer(size, "first " + first + ", told during each check " + told + " → ran " + q.ran + ", expected " + want + (free ? "" : ", never free again"));
        }
        s.check("A3 queue", seed);
    }

    @Test public void a3AfterInstallLeavesMg4DashTheHome() throws Exception {
        long seed = seed("A3 home");
        Random r = new Random(seed);
        Smallest s = new Smallest();
        String[] lose = { "never", "during the wait", "at the verdict" };
        for (int n = 0; n < CASES; n++) {
            boolean saicDisabled = r.nextBoolean();
            String when = lose[r.nextInt(lose.length)];
            boolean secondTell = r.nextBoolean();
            String c = "{" + (saicDisabled ? "SAIC disabled" : "SAIC enabled") + ", preference lost " + when + (secondTell ? ", update told twice" : "") + "}";
            int size = Arrays.asList(lose).indexOf(when) + (saicDisabled ? 1 : 0) + (secondTell ? 1 : 0);
            Harness h = fresh("1", saicDisabled);
            h.simHome = CHOOSER;
            h.onRelaunch = () -> { alive(); if (when.equals("during the wait")) prefer(null); };
            h.onStep = step -> { if (step.equals("verdict") && when.equals("at the verdict")) prefer(null); };
            h.run(0, RescueService.MODE_UPDATED, -1);
            if (secondTell) { prefer(null); h.run(0, RescueService.MODE_UPDATED, -1); }
            String mark = rescued();
            boolean stock = mark != null && mark.startsWith("stock:") || "0".equals(Settings.Global.getString(cr, RescueService.KEY_HOME));
            // MG4Dash starts fine each time: it stays the home, HOME preference included (never SAIC home for a lost preference)
            if (stock || !DASH_HOME.equals(preferred(pm)))
                s.offer(size, c + " → MG4Dash fine, mark " + mark + ", home word \"" + Settings.Global.getString(cr, RescueService.KEY_HOME) + "\", HOME preference " + preferred(pm));
        }
        s.check("A3 home", seed);
    }

    // ── A5: the stars' chord, and the confirmation's decision ──

    static final int L = StarChord.LEFT, R = StarChord.RIGHT, OTHER = 297;

    /** One key report: [kind] 0 press, 1 long-press report, 2 release; [lost] a release that never came. */
    static final class Ev {
        final int code, kind; final long t; final boolean lost;
        Ev(int code, int kind, long t, boolean lost) { this.code = code; this.kind = kind; this.t = t; this.lost = lost; }
        @Override public String toString() {
            String c = code == L ? "L" : code == R ? "R" : String.valueOf(code);
            return c + (kind == 0 ? "↓" : kind == 1 ? "↓long" : lost ? "↑lost" : "↑") + "@" + t;
        }
    }

    /** A random sequence of wheel keys: presses, releases (some lost), long-press reports while held, other keys. */
    static List<Ev> keys(Random r, int count) {
        List<Ev> out = new ArrayList<>();
        boolean[] down = new boolean[2];
        long t = r.nextInt(3);
        for (int i = 0; i < count; i++) {
            // Mostly short gaps (together), sometimes long holds
            int g = r.nextInt(10);
            t += g < 4 ? 1 + r.nextInt(2_500) : g < 8 ? 1 + r.nextInt(12_000) : 1 + r.nextInt(40_000);
            int what = r.nextInt(10);
            if (what == 0) { out.add(new Ev(OTHER, r.nextInt(3) == 2 ? 2 : 0, t, false)); continue; }
            int side = r.nextInt(2), code = side == 0 ? (r.nextInt(5) == 0 ? StarChord.LEFT_ALT : L) : (r.nextInt(5) == 0 ? StarChord.RIGHT_ALT : R);
            if (!down[side]) { out.add(new Ev(code, 0, t, false)); down[side] = true; }
            else if (what < 4) out.add(new Ev(code, 1, t, false));
            else { out.add(new Ev(code, 2, t, r.nextInt(4) == 0)); down[side] = false; }
        }
        return out;
    }

    /**
     * The model: each press starts a hold of its star (a press while it seemed held means its release was lost), a
     * release ends it; both holds started within [StarChord#TOGETHER_MS] make a chord, due [StarChord#HOLD_MS] after
     * the later press, that acts once if neither hold ends nor starts again before then.
     */
    static List<Long> expectedFires(List<Ev> evs) {
        List<Long> fires = new ArrayList<>();
        long[] since = { -1, -1 };
        long firedFor0 = Long.MIN_VALUE, firedFor1 = Long.MIN_VALUE;
        for (int i = 0; i <= evs.size(); i++) {
            long next = i < evs.size() ? evs.get(i).t : Long.MAX_VALUE;
            if (since[0] >= 0 && since[1] >= 0 && Math.abs(since[0] - since[1]) <= StarChord.TOGETHER_MS) {
                long due = Math.max(since[0], since[1]) + StarChord.HOLD_MS;
                if (due <= next && !(firedFor0 == since[0] && firedFor1 == since[1])) { fires.add(due); firedFor0 = since[0]; firedFor1 = since[1]; }
            }
            if (i == evs.size()) break;
            Ev e = evs.get(i);
            int side = StarChord.side(e.code);
            if (side < 0 || e.lost) continue;
            if (e.kind == 0) since[side] = e.t;
            else if (e.kind == 2) since[side] = -1;
        }
        return fires;
    }

    /** As the car sends them: a long-press report only while its star is held (pressed, its release not seen). */
    static boolean wellFormed(List<Ev> evs) {
        boolean[] held = new boolean[2];
        for (Ev e : evs) {
            int side = StarChord.side(e.code);
            if (side < 0) continue;
            if (e.kind == 0) held[side] = true;
            else if (e.kind == 1 && !held[side]) return false;
            else if (e.kind == 2 && !e.lost) held[side] = false;
        }
        return true;
    }

    /** The service's way: after each star key the check set again at the time due, then acted on at that time. */
    static List<Long> chordFires(List<Ev> evs) {
        StarChord c = new StarChord();
        List<Long> fires = new ArrayList<>();
        long check = -1;
        for (int i = 0; i <= evs.size(); i++) {
            long next = i < evs.size() ? evs.get(i).t : Long.MAX_VALUE;
            if (check >= 0 && check <= next) { if (c.fire(check)) fires.add(check); check = -1; }
            if (i == evs.size()) break;
            Ev e = evs.get(i);
            if (StarChord.side(e.code) < 0 || e.lost) continue;
            long due = c.key(e.code, e.kind != 2, e.kind == 1, e.t);
            check = due >= 0 ? Math.max(due, e.t) : -1;
        }
        return fires;
    }

    @Test public void a5StarsActOncePerTenSecondHold() {
        long seed = seed("A5 stars");
        Random r = new Random(seed);
        Smallest s = new Smallest();
        for (int n = 0; n < CASES; n++) {
            List<Ev> evs = keys(r, 1 + r.nextInt(12));
            if (!expectedFires(evs).equals(chordFires(evs))) {
                // Shrink: drop events one by one while it still fails
                List<Ev> small = new ArrayList<>(evs);
                boolean shrunk = true;
                while (shrunk) {
                    shrunk = false;
                    for (int i = 0; i < small.size(); i++) {
                        List<Ev> t = new ArrayList<>(small);
                        t.remove(i);
                        if (wellFormed(t) && !expectedFires(t).equals(chordFires(t))) { small = t; shrunk = true; break; }
                    }
                }
                s.offer(small.size(), small + " → fired at " + chordFires(small) + ", expected " + expectedFires(small));
            }
        }
        s.check("A5 stars", seed);
    }

    @Test public void a5ConfirmDecisionIsMonotoneInTime() {
        long seed = seed("A5 confirm");
        Random r = new Random(seed);
        Smallest s = new Smallest();
        long[] specials = { 0, 1, RescueService.CONFIRM_MS, 2 * RescueService.CONFIRM_MS, Long.MAX_VALUE / 2, Long.MAX_VALUE, Long.MIN_VALUE, -1 };
        for (int n = 0; n < CASES; n++) {
            int boot = BOOT;
            int b = r.nextInt(5) == 0 ? BOOT - 1 : BOOT;
            long deadline = r.nextInt(8) == 0 ? specials[r.nextInt(specials.length)] : r.nextInt(400_000) - 50_000;
            String value = r.nextInt(20) == 0 ? (r.nextBoolean() ? "x:" + deadline : String.valueOf(deadline)) : b + ":" + deadline;
            boolean dashHome = r.nextInt(6) != 0;
            long seen = r.nextInt(300_000);
            long t1 = seen + r.nextInt(300_000);
            long t2 = r.nextInt(6) == 0 ? Long.MAX_VALUE / 2 : t1 + r.nextInt(300_000);
            String d1 = RescueService.confirmDecision(value, boot, t1, dashHome, seen);
            String d2 = RescueService.confirmDecision(value, boot, t2, dashHome, seen);
            if (RescueService.CONFIRM_RESTORE.equals(d1) && !RescueService.CONFIRM_RESTORE.equals(d2)) {
                int size = (int) Math.min(Integer.MAX_VALUE, Math.abs(deadline) / 1000 + t1 / 1000);
                s.offer(size, "value " + value + ", boot " + boot + ", MG4Dash home " + dashHome + ", first seen " + seen
                        + ": restore at " + t1 + " but " + d2 + " at " + t2);
            }
        }
        s.check("A5 confirm", seed);
    }
}
