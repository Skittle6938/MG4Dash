package app.mg4dash.rescue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The safety net when MG4Dash no longer starts (damaged compiled code, crash at launch): nothing done while it is fine,
 * a recompilation and a relaunch when it gave no sign of life or crash loops, SAIC home back when that is not enough,
 * and SAIC home back if MG4Dash was uninstalled while it had disabled it. The waits are skipped.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class RescueServiceTest {
    private static final String DASH = "app.mg4dash";
    private static final ComponentName DASH_HOME = new ComponentName(DASH, "app.mg4dash.MainActivity");
    private static final ComponentName SAIC_HOME = new ComponentName("com.saicmotor.launcher", "com.saicmotor.launcher.Launcher");
    private static final int BOOT = 7;

    /** The service with its waits skipped; [onRelaunch] plays what MG4Dash does while the rescue waits after relaunching it. */
    public static class Checked extends RescueService {
        Runnable onRelaunch = () -> {};
        final List<Long> pauses = new ArrayList<>();
        /** MG4Dash's process running, and its answers to the pings in order (then always [answersAfter]). */
        boolean running = false;
        final java.util.ArrayDeque<Boolean> answers = new java.util.ArrayDeque<>();
        boolean answersAfter = true;
        int pings = 0;
        /** What it did, in order: "stop <pkg>" and "open <component>" (#193 review: a frozen MG4Dash stopped first). */
        final List<String> events = new ArrayList<>();
        /** What happens right after it stops a package (MG4Dash's process dying). */
        Runnable onStop = () -> {};
        @Override void forceStop(String pkg) { events.add("stop " + pkg); super.forceStop(pkg); onStop.run(); }
        @Override public void startActivity(Intent intent) {
            events.add("open " + (intent.getComponent() == null ? null : intent.getComponent().flattenToShortString()));
            super.startActivity(intent);
        }
        @Override boolean dashRunning() { return running; }
        /** MG4Dash's process ids, in order (then always [pidAfter]). */
        final java.util.ArrayDeque<Integer> pids = new java.util.ArrayDeque<>();
        int pidAfter = 100;
        /** The activity in front (null: nothing). */
        ComponentName top = null;
        @Override ComponentName topActivity() { return top; }
        int pidLooks = 0;
        @Override int dashPid() { pidLooks++; return pids.isEmpty() ? pidAfter : pids.poll(); }
        /** The threads it would start, run by the test itself. */
        final List<Runnable> spawned = new ArrayList<>();
        boolean holdThreads = false;
        @Override void spawn(Runnable task, String name) { if (holdThreads) spawned.add(task); else super.spawn(task, name); }
        @Override boolean responds() { pings++; return answers.isEmpty() ? answersAfter : answers.poll(); }
        /** The volume bar's overlays that are on, and SystemUI's restarts. */
        final java.util.Set<String> overlays = new java.util.HashSet<>();
        int sysuiRestarts = 0;
        int btPhoneRestarts = 0;
        @Override Object overlayManager() { return new Overlays(overlays); }
        @Override void restartSystemUi() { sysuiRestarts++; }
        @Override void restartBtPhone() { btPhoneRestarts++; }
        final List<String> removed = new ArrayList<>();
        Runnable onPause = () -> {};
        @Override void removeUpdate(String pkg) { removed.add(pkg); }
        @Override void pause(long ms) {
            pauses.add(ms); onPause.run();
            if (ms == RETRY_WAIT_MS) {
                org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofSeconds(60));
                onRelaunch.run();
            }
        }
    }

    /** The calls of the system's overlay manager the rescue makes. */
    public static class Overlays {
        private final java.util.Set<String> on;
        Overlays(java.util.Set<String> on) { this.on = on; }
        public static class Info { private final boolean on; Info(boolean on) { this.on = on; } public boolean isEnabled() { return on; } }
        public Info getOverlayInfo(String pkg, int user) { return new Info(on.contains(pkg)); }
        public boolean setEnabled(String pkg, boolean enable, int user) { if (enable) on.add(pkg); else on.remove(pkg); return true; }
    }

    private Checked service;
    private PackageManager pm;
    private ShadowPackageManager spm;
    private ContentResolver cr;

    @Before public void setUp() {
        WatchService.resetForTests();
        service = Robolectric.buildService(Checked.class).create().get();
        pm = service.getPackageManager();
        spm = shadowOf(pm);
        cr = service.getContentResolver();
        Settings.Global.putInt(cr, Settings.Global.BOOT_COUNT, BOOT);
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMinutes(2));
    }

    // ── The car as the rescue finds it ──

    private void install(String pkg) {
        PackageInfo p = new PackageInfo();
        p.packageName = pkg;
        spm.installPackage(p);
    }

    private void home(ComponentName c) {
        if (!installed(c.getPackageName())) install(c.getPackageName());
        spm.addActivityIfNotPresent(c);
        IntentFilter f = new IntentFilter(Intent.ACTION_MAIN);
        f.addCategory(Intent.CATEGORY_HOME);
        f.addCategory(Intent.CATEGORY_DEFAULT);
        try { spm.addIntentFilterForActivity(c, f); } catch (Exception e) { throw new RuntimeException(e); }
    }

    private boolean installed(String pkg) {
        try { pm.getPackageInfo(pkg, 0); return true; } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    /** MG4Dash installed as home: SAIC home disabled, as MG4Dash leaves it. */
    private void dashIsHome() {
        home(SAIC_HOME);
        home(DASH_HOME);
        pm.setComponentEnabledSetting(SAIC_HOME, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
    }

    /** MG4Dash's sign of life (Rescue.alive): boot count and elapsed time. */
    private void alive(int boot) {
        Settings.Global.putString(cr, "mg4dash_alive", boot + ":" + SystemClock.elapsedRealtime());
    }

    /** Last times given to a crash before / after the relaunch: each new one strictly further out. */
    private long lastBefore = Long.MAX_VALUE, lastAfter = Long.MIN_VALUE;

    /**
     * A crash of [process] in Android's crash log, before MG4Dash's relaunch, or after it with [afterRelaunch]
     * (called from onRelaunch). Each at its own time: the crash log refuses two entries at the same millisecond.
     */
    private void crash(String process, boolean afterRelaunch) {
        long now = System.currentTimeMillis();
        // Strictly decreasing before the relaunch, strictly increasing after it, even when the clock moves by
        // exactly 1 ms between two calls (now - 1000 - seq used to collide then)
        long at = afterRelaunch ? (lastAfter = Math.max(now + 1, lastAfter + 1)) : (lastBefore = Math.min(now - 1000, lastBefore - 1));
        String text = "Process: " + process + "\nFlags: 0x0\n\njava.lang.ClassNotFoundException: app.mg4dash.LauncherApp\n";
        shadowOf(service.getSystemService(DropBoxManager.class)).addData("system_app_crash", at, text.getBytes(StandardCharsets.UTF_8));
    }

    private void crash(String process) { crash(process, false); }

    private String rescued() { return Settings.Global.getString(cr, "mg4dash_rescued"); }
    private boolean saicHomeEnabled() { return pm.getComponentEnabledSetting(SAIC_HOME) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED; }
    private ComponentName opened() {
        Intent i = shadowOf(service).getNextStartedActivity();
        return i == null ? null : i.getComponent();
    }

    private ComponentName preferredHome() {
        List<IntentFilter> filters = new ArrayList<>();
        List<ComponentName> names = new ArrayList<>();
        pm.getPreferredActivities(filters, names, null);
        for (int i = 0; i < filters.size(); i++) if (filters.get(i).hasCategory(Intent.CATEGORY_HOME)) return names.get(i);
        return null;
    }

    // ── Nothing to do ──

    @Test public void dashFineNothingIsDone() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.run(0);
        assertNull(rescued());
        assertFalse(saicHomeEnabled());
        assertNull(opened());
        assertEquals("MG4Dash never stopped", PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getApplicationEnabledSetting(DASH));
    }

    @Test public void dashNotHomeIsLeftAlone() throws Exception {
        // SAIC home (or another launcher) in use: MG4Dash's state does not matter
        home(SAIC_HOME);
        home(DASH_HOME);
        service.run(0);
        assertNull(rescued());
        assertNull(opened());
    }

    @Test public void nothingInstalledNothingDone() throws Exception {
        home(SAIC_HOME);
        service.run(0);
        assertNull(rescued());
        assertTrue(saicHomeEnabled());
    }

    @Test public void twoCrashesAreStillFine() throws Exception {
        dashIsHome();
        alive(BOOT);
        crash(DASH);
        crash(DASH);
        service.run(0);
        assertNull(rescued());
    }

    @Test public void otherAppsCrashesDoNotCount() throws Exception {
        dashIsHome();
        alive(BOOT);
        for (int i = 0; i < 5; i++) { crash("app.mg4dash.rescue"); crash("com.saicmotor.launcher"); }
        crash(DASH + "web");
        service.run(0);
        assertNull(rescued());
    }

    // ── MG4Dash uninstalled ──

    @Test public void dashUninstalledBringsSaicHomeBack() throws Exception {
        home(SAIC_HOME);
        pm.setComponentEnabledSetting(SAIC_HOME, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        service.overlays.add(RescueService.VOLUME_OVERLAYS[0]);
        service.run(0);
        assertTrue(saicHomeEnabled());
        assertTrue(service.overlays.isEmpty()); assertEquals(1, service.sysuiRestarts);
        assertEquals(SAIC_HOME, preferredHome());
        assertEquals(SAIC_HOME, opened());
        assertTrue(rescued(), rescued().startsWith("stock:"));
    }

    /** 1.9.1 review: force-stopped on the way to SAIC home, MG4Dash's background is woken (its maintenance, its notice). */
    @Test public void saicHomeBackWakesDash() throws Exception {
        dashIsHome();
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
        service.run(0, RescueService.MODE_LOOP, -1);
        assertTrue(rescued(), rescued() != null && rescued().startsWith("stock:"));
        boolean woken = false;
        for (Intent i : shadowOf(RuntimeEnvironment.getApplication()).getBroadcastIntents())
            if (RescueService.ACTION_WAKE_DASH.equals(i.getAction())) woken = true;
        assertTrue("MG4Dash woken", woken);
        assertNull("busy mark cleared", Settings.Global.getString(cr, RescueService.KEY_BUSY));
    }

    /** 1.9.1 review: the 5-minute ping writes nothing while MG4Dash answers. */
    @Test public void aRoutinePingWritesNoBusyMark() throws Exception {
        dashIsHome();
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
        Settings.Global.putString(cr, RescueService.KEY_BUSY, "keep");
        service.run(0, RescueService.MODE_WATCH, -1);
        assertEquals("untouched", "keep", Settings.Global.getString(cr, RescueService.KEY_BUSY));
    }

    /** Removed from outside, SAIC home never switched off: the car's volume bar is given back all the same. */
    @Test public void dashUninstalledGivesTheVolumeBarBack() throws Exception {
        home(SAIC_HOME);
        service.overlays.add(RescueService.VOLUME_OVERLAYS[0]);
        service.run(0);
        assertTrue(service.overlays.isEmpty()); assertEquals("its bar is built once", 1, service.sysuiRestarts);
        service.run(0);
        assertEquals("nothing more at the next boots", 1, service.sysuiRestarts);
        service.overlays.add(RescueService.VOLUME_OVERLAYS[1]);
        service.run(0);
        assertTrue(service.overlays.isEmpty()); assertEquals("the older one builds it each time", 1, service.sysuiRestarts);
    }

    @Test public void dashUninstalledGivesTheCallBannerBack() throws Exception {
        home(SAIC_HOME);
        service.overlays.add(RescueService.CALL_OVERLAYS[0]); // A9 overlay -> restarts btphone
        service.run(0);
        assertTrue(service.overlays.isEmpty());
        assertEquals("A9 btphone restarted once", 1, service.btPhoneRestarts);
        assertEquals("no SystemUI restart for A9 call overlay", 0, service.sysuiRestarts);

        service.overlays.add(RescueService.CALL_OVERLAYS[5]); // _P SystemUI overlay -> no restart
        service.run(0);
        assertTrue(service.overlays.isEmpty());
        assertEquals("no btphone restart for _P overlay", 1, service.btPhoneRestarts);
        assertEquals("no SystemUI restart for _P overlay", 0, service.sysuiRestarts);
    }

    @Test public void dashUninstalledTurnsOffHvacDrawerOverlay() throws Exception {
        home(SAIC_HOME);
        service.overlays.add(RescueService.HVAC_DRAWER_OVERLAYS[0]);
        service.overlays.add(RescueService.HVAC_DRAWER_OVERLAYS[4]);
        service.run(0);
        assertTrue(service.overlays.isEmpty());
        assertEquals("no btphone restart for HVAC drawer overlay", 0, service.btPhoneRestarts);
        assertEquals("no SystemUI restart for HVAC drawer overlay", 0, service.sysuiRestarts);
    }

    @Test public void dashUninstalledDuringMaintenanceSwitchesRadioDashOnAgain() throws Exception {
        // MG4Dash had switched Radio Dash off for its maintenance mode, then went (#123)
        home(SAIC_HOME);
        install("com.saicmotor.radio");
        pm.setApplicationEnabledSetting("com.saicmotor.radio", PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, 0);
        Settings.Global.putString(cr, "mg4dash_radio_off", "1");
        service.run(0);
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getApplicationEnabledSetting("com.saicmotor.radio"));
        assertEquals("0", Settings.Global.getString(cr, "mg4dash_radio_off"));
    }

    @Test public void dashUninstalledSwitchesTheStockRadioOnAgain() throws Exception {
        // MG4Dash's trial had switched the car's own radio off (MG4Radio #6), then MG4Dash went
        home(SAIC_HOME);
        install("com.saicmotor.hmi.radio");
        install("com.saicmotor.service.radio");
        pm.setApplicationEnabledSetting("com.saicmotor.hmi.radio", PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, 0);
        pm.setApplicationEnabledSetting("com.saicmotor.service.radio", PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, 0);
        Settings.Global.putString(cr, "mg4dash_stock_radio_off", "1");
        service.run(0);
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getApplicationEnabledSetting("com.saicmotor.hmi.radio"));
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getApplicationEnabledSetting("com.saicmotor.service.radio"));
        assertEquals("0", Settings.Global.getString(cr, "mg4dash_stock_radio_off"));
    }

    private void installVersion(String pkg, String versionName) {
        PackageInfo p = new PackageInfo();
        p.packageName = pkg; p.versionName = versionName;
        spm.installPackage(p);
    }

    @Test public void theBridgeGoesOnlyWithoutRadioDash() throws Exception {
        home(SAIC_HOME);
        installVersion("com.saicmotor.service.radio", "radiodash-bridge-3");
        installVersion("com.saicmotor.hmi.radio", "radiodash-shortcut-3");
        // Radio Dash there, even switched off and without MG4Dash: its bridge works on its own
        install("com.saicmotor.radio");
        pm.setApplicationEnabledSetting("com.saicmotor.radio", PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, 0);
        service.orphanBridge(pm);
        assertTrue(service.removed.isEmpty());
        spm.deletePackage("com.saicmotor.radio");
        service.orphanBridge(pm);
        assertEquals(java.util.Arrays.asList("com.saicmotor.service.radio", "com.saicmotor.hmi.radio"), service.removed);
    }

    @Test public void aRadioDashBeingUpdatedIsWaitedFor() throws Exception {
        home(SAIC_HOME);
        installVersion("com.saicmotor.service.radio", "radiodash-bridge-3");
        // Gone for the time of its update, back before the second look
        service.onPause = () -> install("com.saicmotor.radio");
        service.orphanBridge(pm);
        assertTrue(service.removed.isEmpty());
        assertTrue(service.pauses.contains(RescueService.BRIDGE_RECHECK_MS));
    }

    @Test public void theCarsOwnRadioIsNeverRemoved() throws Exception {
        home(SAIC_HOME);
        installVersion("com.saicmotor.service.radio", "1.0.1");
        installVersion("com.saicmotor.hmi.radio", null);
        service.orphanBridge(pm);
        assertTrue(service.removed.isEmpty());
    }

    @Test public void a9BridgeRemovedWhenDashIsGone() throws Exception {
        home(SAIC_HOME);
        installVersion("com.saicmotor.radio", "mg4dash-radio-bridge-1");
        service.orphanBridge(pm);
        assertEquals(java.util.Collections.singletonList("com.saicmotor.radio"), service.removed);
    }

    @Test public void a9BridgeKeptWhileDashIsInstalled() throws Exception {
        home(SAIC_HOME);
        install("app.mg4dash");
        installVersion("com.saicmotor.radio", "mg4dash-radio-bridge-1");
        service.orphanBridge(pm);
        assertTrue(service.removed.isEmpty());
    }

    @Test public void pBridgeV4RemovedWhenDashIsGoneEvenWithRadioPkg() throws Exception {
        home(SAIC_HOME);
        install("com.saicmotor.radio");
        installVersion("com.saicmotor.service.radio", "radiodash-bridge-4");
        installVersion("com.saicmotor.hmi.radio", "radiodash-shortcut-4");
        service.orphanBridge(pm);
        assertEquals(java.util.Arrays.asList("com.saicmotor.service.radio", "com.saicmotor.hmi.radio"), service.removed);
    }

    @Test public void legacyPBridgeV3RemovedWhenRadioGoneEvenWithDashInstalled() throws Exception {
        home(SAIC_HOME);
        install("app.mg4dash");
        installVersion("com.saicmotor.service.radio", "radiodash-bridge-3");
        installVersion("com.saicmotor.hmi.radio", "radiodash-shortcut-3");
        service.orphanBridge(pm);
        assertEquals(java.util.Arrays.asList("com.saicmotor.service.radio", "com.saicmotor.hmi.radio"), service.removed);
    }

    @Test public void radioDashLeftAloneWithoutTheMark() throws Exception {
        // Switched off by someone else (not MG4Dash's maintenance): never touched
        home(SAIC_HOME);
        install("com.saicmotor.radio");
        pm.setApplicationEnabledSetting("com.saicmotor.radio", PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, 0);
        service.run(0);
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, pm.getApplicationEnabledSetting("com.saicmotor.radio"));
    }

    // ── MG4Dash does not start ──

    @Test public void noSignOfLifeRecompilesAndRelaunches() throws Exception {
        dashIsHome();
        service.onRelaunch = () -> alive(BOOT);
        service.run(0);
        assertTrue(rescued(), rescued().startsWith("recompiled:"));
        // Enabled again after the recompilation, home again, relaunched; SAIC home still off
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getApplicationEnabledSetting(DASH));
        assertEquals(DASH_HOME, preferredHome());
        assertEquals(DASH_HOME, opened());
        assertFalse(saicHomeEnabled());
        assertTrue("waited for the relaunch", service.pauses.contains(RescueService.RETRY_WAIT_MS));
    }

    @Test public void signOfLifeFromAPreviousBootDoesNotCount() throws Exception {
        dashIsHome();
        alive(BOOT - 1);
        service.onRelaunch = () -> alive(BOOT);
        service.run(0);
        assertTrue(rescued(), rescued().startsWith("recompiled:"));
    }

    @Test public void damagedSignOfLifeDoesNotCount() throws Exception {
        dashIsHome();
        Settings.Global.putString(cr, "mg4dash_alive", "garbage");
        service.onRelaunch = () -> alive(BOOT);
        service.run(0);
        assertTrue(rescued(), rescued().startsWith("recompiled:"));
    }

    @Test public void crashLoopIsRescuedEvenWithASignOfLife() throws Exception {
        // It started, then crashed again and again (code damaged further in)
        dashIsHome();
        alive(BOOT);
        for (int i = 0; i < RescueService.CRASH_LIMIT; i++) crash(DASH);
        service.onRelaunch = () -> alive(BOOT);
        service.run(0);
        // The crashes before the relaunch no longer count after it
        assertTrue(rescued(), rescued().startsWith("recompiled:"));
    }

    @Test public void stillNotStartingBringsSaicHomeBack() throws Exception {
        dashIsHome();
        service.run(0);
        assertTrue(rescued(), rescued().startsWith("stock:"));
        assertTrue(saicHomeEnabled());
        assertEquals(SAIC_HOME, preferredHome());
        // SAIC home opened last, after MG4Dash's relaunch (the most recent comes first)
        assertEquals(SAIC_HOME, opened());
        assertEquals(DASH_HOME, opened());
        // MG4Dash itself stays enabled (Service mode, reinstall)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getApplicationEnabledSetting(DASH));
    }

    @Test public void signOfLifeFromBeforeTheRelaunchDoesNotCount() throws Exception {
        // Alive written before the relaunch then crashing: the rescue wants a new sign of life
        dashIsHome();
        alive(BOOT);
        for (int i = 0; i < RescueService.CRASH_LIMIT; i++) crash(DASH);
        service.onRelaunch = () -> { for (int i = 0; i < RescueService.CRASH_LIMIT; i++) crash(DASH, true); };
        service.run(0);
        assertTrue(rescued(), rescued().startsWith("stock:"));
    }

    @Test public void crashingAgainAfterTheRelaunchBringsSaicHomeBack() throws Exception {
        dashIsHome();
        service.onRelaunch = () -> { alive(BOOT); for (int i = 0; i < RescueService.CRASH_LIMIT; i++) crash(DASH, true); };
        service.run(0);
        assertTrue(rescued(), rescued().startsWith("stock:"));
    }

    // ── SAIC home of each firmware ──

    // ── #193: MG4Dash frozen in front ──

    private long lastAnr = Long.MAX_VALUE;

    /** A "not responding" of [process] in Android's log, in front or not, before the check. */
    private void anr(String process, boolean foreground) {
        long at = lastAnr = Math.min(System.currentTimeMillis() - 1000, lastAnr - 1);
        String text = "Process: " + process + "\nPID: 1234\nFlags: 0x0\nPackage: " + process + " v1 (1.0)\n"
                + "Foreground: " + (foreground ? "Yes" : "No") + "\nSubject: Input dispatching timed out\n";
        shadowOf(service.getSystemService(DropBoxManager.class)).addData("system_app_anr", at, text.getBytes(StandardCharsets.UTF_8));
    }

    @Test public void frozenInFrontIsRescuedEvenWithASignOfLife() throws Exception {
        dashIsHome();
        alive(BOOT);
        for (int i = 0; i < RescueService.ANR_LIMIT; i++) anr(DASH, true);
        service.onRelaunch = () -> alive(BOOT);
        service.run(0);
        assertTrue(rescued(), rescued().startsWith("recompiled:"));
    }

    @Test public void stillFrozenAfterTheRelaunchBringsSaicHomeBackOnce() throws Exception {
        dashIsHome();
        alive(BOOT);
        for (int i = 0; i < RescueService.ANR_LIMIT; i++) anr(DASH, true);
        // Relaunched, it draws again then freezes again (each ANR after the relaunch)
        service.onRelaunch = () -> {
            alive(BOOT);
            for (int i = 0; i < RescueService.ANR_LIMIT; i++)
                shadowOf(service.getSystemService(DropBoxManager.class)).addData("data_app_anr", System.currentTimeMillis() + 1 + i,
                        ("Process: " + DASH + "\nForeground: Yes\n").getBytes(StandardCharsets.UTF_8));
        };
        service.run(0);
        assertTrue(rescued(), rescued().startsWith("stock:"));
        assertTrue(saicHomeEnabled());
        assertEquals("0", Settings.Global.getString(cr, RescueService.KEY_HOME));
        // A second check of the same boot does nothing more: one restoration
        while (opened() != null) { }
        Settings.Global.putString(cr, "mg4dash_rescued", null);
        service.run(0);
        assertNull(rescued());
        assertNull(opened());
    }

    @Test public void oneFreezeIsStillFine() throws Exception {
        dashIsHome();
        alive(BOOT);
        for (int i = 0; i < RescueService.ANR_LIMIT - 1; i++) anr(DASH, true);
        service.run(0);
        assertNull(rescued());
    }

    @Test public void freezesInTheBackgroundOrOfOtherAppsDoNotCount() throws Exception {
        dashIsHome();
        alive(BOOT);
        for (int i = 0; i < 4; i++) { anr(DASH, false); anr("com.saicmotor.launcher", true); anr(DASH + ".rescue", true); }
        service.run(0);
        assertNull(rescued());
    }

    @Test public void noWatchInMaintenanceMode() throws Exception {
        // Maintenance: SAIC home enabled and MG4Dash said it is not home; no sign of life, frozen: left alone
        home(SAIC_HOME);
        home(DASH_HOME);
        Settings.Global.putString(cr, RescueService.KEY_HOME, "0");
        for (int i = 0; i < RescueService.ANR_LIMIT; i++) anr(DASH, true);
        service.run(0);
        assertNull(rescued());
        assertNull(opened());
    }

    @Test public void foregroundAnrHeader() {
        assertTrue(RescueService.isForegroundAnr("Process: app.mg4dash\nPID: 1\nForeground: Yes\n"));
        assertFalse(RescueService.isForegroundAnr("Process: app.mg4dash\nPID: 1\nForeground: No\n"));
        assertFalse(RescueService.isForegroundAnr("Process: app.mg4dash\nPID: 1\n"));
        assertFalse(RescueService.isForegroundAnr("Process: app.mg4dash.rescue\nForeground: Yes\n"));
        assertFalse(RescueService.isForegroundAnr(null));
        // 1.9.1 review: one caused by the rescue's own ping is not counted
        assertFalse(RescueService.isForegroundAnr("Process: app.mg4dash\nPID: 1\nForeground: Yes\n"
                + "Subject: Broadcast of Intent { act=app.mg4dash.PING flg=0x10000010 cmp=app.mg4dash/.system.PingReceiver }\n"));
        assertTrue(RescueService.isForegroundAnr("Process: app.mg4dash\nPID: 1\nForeground: Yes\n"
                + "Subject: Input dispatching timed out\n"));
    }

    /** 1.9.1 review: crashes and freezes counted over the last 10 minutes only. */
    @Test public void countedOverTenMinutes() {
        long now = 100_000_000L;
        assertEquals(now - RescueService.COUNT_WINDOW_MS, RescueService.recent(0, now));
        assertEquals(now - 60_000, RescueService.recent(now - 60_000, now));
    }

    // ── #193 review: every way MG4Dash, the home, can fail ──

    @Test public void drawnThenFrozenAtBootIsRescued() throws Exception {
        // Sign of life given (first frame), then the main thread froze before anybody touched the screen: no ANR yet
        dashIsHome();
        alive(BOOT);
        service.running = true;
        service.answers.add(false); service.answers.add(false);
        int[] looks = { -1 };
        service.onRelaunch = () -> { looks[0] = service.pidLooks; alive(BOOT); };
        service.run(0);
        assertTrue(rescued(), rescued().startsWith("recompiled:"));
        assertEquals("asked twice, 30 s apart, its process looked at every second", 1 + RescueService.PING_GAP_MS / RescueService.PID_POLL_MS, looks[0]);
    }

    @Test public void oneMissedAnswerIsNotAFreeze() throws Exception {
        // A long start or a short stall: answers the second time
        dashIsHome();
        alive(BOOT);
        service.running = true;
        service.answers.add(false); service.answers.add(true);
        service.run(0);
        assertNull(rescued());
        assertEquals(2, service.pings);
    }

    @Test public void notRunningIsNotAskedTheSignOfLifeDecides() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.running = false;
        service.answersAfter = false;
        service.run(0);
        assertNull(rescued());
        assertEquals(0, service.pings);
    }

    @Test public void frozenWhileInUseIsFoundByTheWatch() throws Exception {
        // #193 itself: froze right after a tap, long after the boot's check
        dashIsHome();
        alive(BOOT);
        service.running = true;
        service.answers.add(false); service.answers.add(false);
        service.onRelaunch = () -> alive(BOOT);
        service.run(0, RescueService.MODE_WATCH, -1);
        assertTrue(rescued(), rescued().startsWith("recompiled:"));
        assertEquals(DASH_HOME, preferredHome());
    }

    @Test public void frozenAgainInTheSameBootBringsSaicHomeBack() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.running = true;
        service.answers.add(false); service.answers.add(false);
        service.onRelaunch = () -> alive(BOOT);
        service.run(0, RescueService.MODE_WATCH, -1);
        assertTrue(rescued().startsWith("recompiled:"));
        // Frozen again later in the same boot
        service.answers.add(false); service.answers.add(false);
        service.run(0, RescueService.MODE_WATCH, -1);
        assertTrue(rescued(), rescued().startsWith("stock:"));
        assertTrue(saicHomeEnabled());
        assertEquals("0", Settings.Global.getString(cr, RescueService.KEY_HOME));
    }

    @Test public void stillFrozenAfterTheRelaunchBringsSaicHomeBackAtOnce() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.running = true;
        service.answersAfter = false;
        service.onRelaunch = () -> alive(BOOT);
        service.run(0, RescueService.MODE_WATCH, -1);
        assertTrue(rescued(), rescued().startsWith("stock:"));
    }

    @Test public void theWatchLeavesAnAnsweringDashAlone() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.running = true;
        // Crashes earlier in the boot do not matter to the watch: only whether it answers now
        for (int i = 0; i < RescueService.CRASH_LIMIT; i++) crash(DASH);
        service.run(0, RescueService.MODE_WATCH, -1);
        assertNull(rescued());
        assertNull(opened());
    }

    @Test public void noWatchInMaintenanceNorAfterTheCrashGuard() throws Exception {
        home(SAIC_HOME);
        home(DASH_HOME);
        service.running = true;
        service.answersAfter = false;
        Settings.Global.putString(cr, RescueService.KEY_HOME, "0");
        service.run(0, RescueService.MODE_WATCH, -1);
        assertNull(rescued());
        Settings.Global.putString(cr, RescueService.KEY_HOME, "auto");
        service.run(0, RescueService.MODE_WATCH, -1);
        assertNull(rescued());
        assertEquals(0, service.pings);
    }

    @Test public void nativeCrashesCount() throws Exception {
        dashIsHome();
        alive(BOOT);
        long now = System.currentTimeMillis();
        for (int i = 0; i < RescueService.CRASH_LIMIT; i++)
            shadowOf(service.getSystemService(DropBoxManager.class)).addData("system_app_native_crash",
                    now - 5000 - i, ("Process: " + DASH + "\nSignal 11 (SIGSEGV)\n").getBytes(StandardCharsets.UTF_8));
        service.onRelaunch = () -> alive(BOOT);
        service.run(0);
        assertTrue(rescued(), rescued().startsWith("recompiled:"));
    }

    @Test public void theScanWatchesOnlyTheRunningHome() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class);
        android.app.ActivityManager.RunningAppProcessInfo dash = new android.app.ActivityManager.RunningAppProcessInfo();
        dash.processName = DASH;
        shadowOf(am).setProcesses(java.util.Collections.singletonList(dash));
        Settings.Global.putString(c.getContentResolver(), RescueService.KEY_HOME, "1");
        assertTrue(BootReceiver.watched(c));
        Settings.Global.putString(c.getContentResolver(), RescueService.KEY_HOME, "0");
        assertFalse("maintenance", BootReceiver.watched(c));
        Settings.Global.putString(c.getContentResolver(), RescueService.KEY_HOME, "auto");
        assertFalse("crash guard's SAIC home", BootReceiver.watched(c));
        Settings.Global.putString(c.getContentResolver(), RescueService.KEY_HOME, "1");
        shadowOf(am).setProcesses(java.util.Collections.emptyList());
        assertFalse("not running: nothing to ask, and asking would start it", BootReceiver.watched(c));
    }

    @Test public void theScanStartsTheWatch() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        android.app.ActivityManager.RunningAppProcessInfo dash = new android.app.ActivityManager.RunningAppProcessInfo();
        dash.processName = DASH;
        shadowOf(c.getSystemService(android.app.ActivityManager.class)).setProcesses(java.util.Collections.singletonList(dash));
        Settings.Global.putString(c.getContentResolver(), RescueService.KEY_HOME, "1");
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCAN));
        Intent i = Started.next(RuntimeEnvironment.getApplication());
        assertNotNull(i);
        assertEquals(RescueService.MODE_WATCH, i.getStringExtra("mode"));
    }

    @Test public void nativeCrashLoopFoundByTheScan() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        Settings.Global.putString(c.getContentResolver(), RescueService.KEY_HOME, "1");
        long now = System.currentTimeMillis();
        for (int i = 0; i < RescueService.CRASH_LIMIT; i++)
            shadowOf(c.getSystemService(DropBoxManager.class)).addData("system_app_native_crash", now - 1000 - i,
                    ("Process: " + DASH + "\nSignal 11\n").getBytes(StandardCharsets.UTF_8));
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCAN));
        Intent i = Started.next(RuntimeEnvironment.getApplication());
        assertNotNull(i);
        assertEquals(RescueService.MODE_CRASH, i.getStringExtra("mode"));
    }

    @Test public void nativeCrashesInMaintenanceStartNothing() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        Settings.Global.putString(c.getContentResolver(), RescueService.KEY_HOME, "0");
        long now = System.currentTimeMillis();
        for (int i = 0; i < 5; i++)
            shadowOf(c.getSystemService(DropBoxManager.class)).addData("system_app_native_crash", now - 1000 - i,
                    ("Process: " + DASH + "\nSignal 11\n").getBytes(StandardCharsets.UTF_8));
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCAN));
        assertNull(Started.next(RuntimeEnvironment.getApplication()));
    }

    // ── The whole head unit restarting in a loop (case 11) ──

    @Test public void threeBootsWithoutHomeIn10MinPutSaicHomeBack() throws Exception {
        dashIsHome();
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
        long t = 1_800_000_000_000L;
        assertFalse(RescueService.bootLoop(service, t));
        assertFalse(RescueService.bootLoop(service, t + 3 * 60_000));
        assertTrue(RescueService.bootLoop(service, t + 6 * 60_000));
        service.run(0, RescueService.MODE_LOOP, -1);
        assertTrue(rescued(), rescued().startsWith("stock:"));
        assertTrue(saicHomeEnabled());
    }

    @Test public void shortTripsAreNotALoop() {
        // Car switched off before the boot's check each time, but MG4Dash drew its home during each boot
        long t = 1_800_000_000_000L;
        for (int i = 0; i < 5; i++) {
            Settings.Global.putInt(cr, Settings.Global.BOOT_COUNT, BOOT + i);
            Settings.Global.putString(cr, "mg4dash_alive", (BOOT + i - 1) + ":30000");
            assertFalse("boot " + i, RescueService.bootLoop(service, t + i * 60_000));
        }
    }

    @Test public void homeDrawnBeforeTheBootIsToldIsNotALoop() {
        // MG4Dash drew its home during this very boot, before BOOT_COMPLETED reached the rescue
        long t = 1_800_000_000_000L;
        for (int i = 0; i < 5; i++) {
            Settings.Global.putInt(cr, Settings.Global.BOOT_COUNT, BOOT + i);
            Settings.Global.putString(cr, "mg4dash_alive", (BOOT + i) + ":20000");
            assertFalse("boot " + i, RescueService.bootLoop(service, t + i * 60_000));
        }
    }

    @Test public void bootsSpreadOverMoreThan10MinAreNotALoop() {
        long t = 1_800_000_000_000L;
        for (int i = 0; i < 5; i++) assertFalse(RescueService.bootLoop(service, t + i * 6 * 60_000L));
    }

    @Test public void aHealthyCheckStartsTheCountAgain() throws Exception {
        dashIsHome();
        long t = 1_800_000_000_000L;
        RescueService.bootLoop(service, t);
        RescueService.bootLoop(service, t + 60_000);
        alive(BOOT);
        service.run(0);
        assertNull(rescued());
        assertFalse(RescueService.bootLoop(service, t + 120_000));
    }

    @Test public void noLoopRestoreInMaintenanceNorAfterTheCrashGuard() throws Exception {
        android.content.Context c = RuntimeEnvironment.getApplication();
        for (String home : new String[] { "0", "auto" }) {
            Settings.Global.putString(c.getContentResolver(), RescueService.KEY_HOME, home);
            for (int i = 0; i < 3; i++) new BootReceiver().onReceive(c, new Intent(Intent.ACTION_BOOT_COMPLETED));
            Intent i;
            while ((i = Started.next(RuntimeEnvironment.getApplication())) != null)
                assertFalse(home, RescueService.MODE_LOOP.equals(i.getStringExtra("mode")));
        }
    }

    @Test public void theThirdQuickBootStartsTheLoopRestore() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        Settings.Global.putString(c.getContentResolver(), RescueService.KEY_HOME, "1");
        boolean loop = false;
        for (int n = 0; n < 3; n++) {
            new BootReceiver().onReceive(c, new Intent(Intent.ACTION_BOOT_COMPLETED));
            Intent i;
            while ((i = Started.next(RuntimeEnvironment.getApplication())) != null)
                if (RescueService.MODE_LOOP.equals(i.getStringExtra("mode"))) loop = true;
        }
        assertTrue(loop);
    }

    @Test public void saicHomeOfTheFirmware() {
        home(new ComponentName("com.example.launcher", "com.example.Home"));
        home(new ComponentName("com.saicmotor.setupwizard", "com.saicmotor.setupwizard.Wizard"));
        home(new ComponentName("com.saicmotor.hmi.launcher", "com.saicmotor.hmi.launcher.Main"));
        assertEquals(new ComponentName("com.saicmotor.hmi.launcher", "com.saicmotor.hmi.launcher.Main"), RescueService.findStock(pm));
        // SWI69's own launcher wins, even disabled
        home(SAIC_HOME);
        pm.setComponentEnabledSetting(SAIC_HOME, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        assertEquals(SAIC_HOME, RescueService.findStock(pm));
    }

    @Test public void noSaicHome() {
        home(new ComponentName("com.example.launcher", "com.example.Home"));
        home(new ComponentName("com.saicmotor.setupwizard", "com.saicmotor.setupwizard.Wizard"));
        assertNull(RescueService.findStock(pm));
    }

    // ── Start ──

    /** The boot's check among the services started (the USB scan is started too). */
    static Intent bootCheck() {
        Intent i, found = null;
        while ((i = Started.next(RuntimeEnvironment.getApplication())) != null)
            if (!i.hasExtra("mode")) found = i;
        return found;
    }

    @Test public void bootStartsTheCheck() {
        new BootReceiver().onReceive(RuntimeEnvironment.getApplication(), new Intent(Intent.ACTION_BOOT_COMPLETED));
        Intent i = bootCheck();
        assertNotNull(i);
        assertEquals(RescueService.class.getName(), i.getComponent().getClassName());
        assertFalse(i.hasExtra("delay_ms"));
    }

    // ── #193 review F: the frozen MG4Dash stopped before it is relaunched, and before SAIC home opens ──

    @Test public void theWatchStopsTheFrozenDashBeforeRelaunchingIt() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.running = true;
        service.answers.add(false); service.answers.add(false);
        service.onRelaunch = () -> alive(BOOT);
        service.run(0, RescueService.MODE_WATCH, -1);
        int open = service.events.indexOf("open " + DASH_HOME.flattenToShortString());
        assertTrue(service.events.toString(), open > 0);
        assertEquals(service.events.toString(), "stop " + DASH, service.events.get(open - 1));
    }

    @Test public void theWatchStopsTheFrozenDashBeforeSaicHome() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.running = true;
        service.answersAfter = false;
        service.onRelaunch = () -> alive(BOOT);
        service.run(0, RescueService.MODE_WATCH, -1);
        int open = service.events.indexOf("open " + SAIC_HOME.flattenToShortString());
        assertTrue(service.events.toString(), open > 0);
        assertEquals(service.events.toString(), "stop " + DASH, service.events.get(open - 1));
        assertTrue(rescued().startsWith("stock:"));
    }

    // ── #193 review B: the watch and the loop count use the check's own home condition ──

    private void dashProcess(boolean on) {
        android.app.ActivityManager am = RuntimeEnvironment.getApplication().getSystemService(android.app.ActivityManager.class);
        android.app.ActivityManager.RunningAppProcessInfo p = new android.app.ActivityManager.RunningAppProcessInfo();
        p.processName = DASH;
        shadowOf(am).setProcesses(on ? java.util.Collections.singletonList(p) : java.util.Collections.emptyList());
    }

    @Test public void saicHomeDisabledWithoutMg4dashsWordIsWatched() throws Exception {
        // A first install's default state: SAIC home disabled, mg4dash_home not written yet (or 0 left by an old maintenance)
        android.content.Context c = RuntimeEnvironment.getApplication();
        dashIsHome();
        dashProcess(true);
        for (String said : new String[] { null, "0" }) {
            Settings.Global.putString(cr, RescueService.KEY_HOME, said);
            assertTrue(String.valueOf(said), BootReceiver.homeChosen(c));
            assertTrue(String.valueOf(said), BootReceiver.watched(c));
        }
        Settings.Global.putString(cr, RescueService.KEY_HOME, null);
        // The scan starts the watch, and the watch acts on a frozen MG4Dash
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCAN));
        Intent i = Started.next(RuntimeEnvironment.getApplication());
        assertNotNull(i);
        assertEquals(RescueService.MODE_WATCH, i.getStringExtra("mode"));
        alive(BOOT);
        service.running = true;
        service.answers.add(false); service.answers.add(false);
        service.onRelaunch = () -> alive(BOOT);
        service.run(0, RescueService.MODE_WATCH, -1);
        assertTrue(rescued(), rescued().startsWith("recompiled:"));
    }

    @Test public void preferredHomeAloneIsWatched() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        home(SAIC_HOME); home(DASH_HOME);
        IntentFilter f = new IntentFilter(Intent.ACTION_MAIN);
        f.addCategory(Intent.CATEGORY_HOME); f.addCategory(Intent.CATEGORY_DEFAULT);
        pm.addPreferredActivity(f, IntentFilter.MATCH_CATEGORY_EMPTY, new ComponentName[] { SAIC_HOME, DASH_HOME }, DASH_HOME);
        dashProcess(true);
        assertTrue(BootReceiver.watched(c));
        // The driver's maintenance (SAIC home enabled, "0") and the crash guard ("auto") are never watched
        Settings.Global.putString(cr, RescueService.KEY_HOME, "0");
        assertFalse(BootReceiver.watched(c));
        Settings.Global.putString(cr, RescueService.KEY_HOME, "auto");
        assertFalse(BootReceiver.watched(c));
    }

    @Test public void loopCountedWithTheSameCondition() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        dashIsHome();
        Settings.Global.putString(cr, RescueService.KEY_HOME, null);
        boolean loop = false;
        for (int n = 0; n < 3; n++) {
            new BootReceiver().onReceive(c, new Intent(Intent.ACTION_BOOT_COMPLETED));
            Intent i;
            while ((i = Started.next(RuntimeEnvironment.getApplication())) != null)
                if (RescueService.MODE_LOOP.equals(i.getStringExtra("mode"))) loop = true;
        }
        assertTrue(loop);
    }

    // ── #193 review A: a boot with the screen off is not judged until the screen is on ──

    private void screen(boolean on) {
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.os.PowerManager.class)).setIsInteractive(on);
    }

    private android.content.SharedPreferences rescuePrefs() {
        return RuntimeEnvironment.getApplication().getSharedPreferences("rescue", android.content.Context.MODE_PRIVATE);
    }

    private boolean alarmFor(String action) {
        android.app.AlarmManager am = RuntimeEnvironment.getApplication().getSystemService(android.app.AlarmManager.class);
        for (org.robolectric.shadows.ShadowAlarmManager.ScheduledAlarm a : shadowOf(am).getScheduledAlarms()) {
            Intent i = shadowOf(a.operation).getSavedIntent();
            if (action.equals(i.getAction())) return true;
        }
        return false;
    }

    @Test public void screenOffAtBootJudgesNothingAndCountsNoBoot() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        dashIsHome();
        screen(false);
        new BootReceiver().onReceive(c, new Intent(Intent.ACTION_BOOT_COMPLETED));
        assertNull("no check while the screen is off", bootCheck());
        assertEquals("boot not counted", "", rescuePrefs().getString(RescueService.PREF_BOOTS, ""));
        assertTrue("waiting for the screen", alarmFor(BootReceiver.ACTION_SCREEN_WAIT));
        assertTrue("the crash log and the ping go on", alarmFor(BootReceiver.ACTION_SCAN));
        // Still off a minute later: waits on
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMinutes(1));
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCREEN_WAIT));
        assertNull(bootCheck());
        // Screen on: the boot's path now, counted then
        screen(true);
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCREEN_WAIT));
        assertNotNull("checked once the screen is on", bootCheck());
        assertFalse("counted once the screen is on", rescuePrefs().getString(RescueService.PREF_BOOTS, "").isEmpty());
        // A late alarm afterwards starts nothing
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCREEN_WAIT));
        assertNull(bootCheck());
    }

    @Test public void screenOffForHalfAnHourJudgesNothingInThisBoot() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        dashIsHome();
        screen(false);
        new BootReceiver().onReceive(c, new Intent(Intent.ACTION_BOOT_COMPLETED));
        bootCheck();
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMinutes(31));
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCREEN_WAIT));
        assertNull(bootCheck());
        assertEquals("the wait is over", 0L, rescuePrefs().getLong(BootReceiver.PREF_SCREEN_UNTIL, -1));
        // Screen on later in that boot: nothing more (the watch takes over)
        screen(true);
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCREEN_WAIT));
        assertNull(bootCheck());
    }

    @Test public void saicsScreenOffFlagAlsoWaits() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        dashIsHome();
        Settings.System.putInt(cr, RescueService.SCREEN_OFF_STATE, 1);
        new BootReceiver().onReceive(c, new Intent(Intent.ACTION_BOOT_COMPLETED));
        assertNull(bootCheck());
        Settings.System.putInt(cr, RescueService.SCREEN_OFF_STATE, 0);
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCREEN_WAIT));
        assertNotNull(bootCheck());
    }

    @Test public void saicsFlagLeftBehindIsCheckedAfterTheWait() {
        // Android's screen on but SAIC's flag never cleared: checked at the end of the wait, never left unguarded
        android.content.Context c = RuntimeEnvironment.getApplication();
        dashIsHome();
        Settings.System.putInt(cr, RescueService.SCREEN_OFF_STATE, 1);
        new BootReceiver().onReceive(c, new Intent(Intent.ACTION_BOOT_COMPLETED));
        assertNull(bootCheck());
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMinutes(31));
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCREEN_WAIT));
        assertNotNull(bootCheck());
    }

    @Test public void theWatchGoesOnWithTheScreenOff() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        dashIsHome();
        dashProcess(true);
        screen(false);
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_SCAN));
        Intent i = Started.next(RuntimeEnvironment.getApplication());
        assertNotNull(i);
        assertEquals(RescueService.MODE_WATCH, i.getStringExtra("mode"));
    }

    @Test public void checkOnDemandKeepsItsDelay() {
        new BootReceiver().onReceive(RuntimeEnvironment.getApplication(), new Intent("app.mg4dash.rescue.CHECK").putExtra("delay_ms", 5_000L));
        Intent i = Started.next(RuntimeEnvironment.getApplication());
        assertEquals(5_000L, i.getLongExtra("delay_ms", -1));
    }

    @Test public void wakeAfterInstallStartsNothing() {
        // MG4Dash's INIT only takes the app out of the "stopped" state
        new BootReceiver().onReceive(RuntimeEnvironment.getApplication(), new Intent("app.mg4dash.rescue.INIT"));
        assertNull(Started.next(RuntimeEnvironment.getApplication()));
    }

    // ── #193 review 3: the ping on a frozen MG4Dash that Android kills and relaunches ──

    @Test public void aNewProcessAfterAnUnansweredPingIsAFreeze() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.running = true;
        // Unanswered, then Android killed it (10 s without an answer) and the home is a fresh process that answers
        service.answers.add(false); service.answers.add(true);
        service.pids.add(100); service.pids.add(200);
        service.onRelaunch = () -> alive(BOOT);
        service.run(0, RescueService.MODE_WATCH, -1);
        assertTrue(rescued(), rescued() != null && rescued().startsWith("recompiled:"));
    }

    @Test public void theSameProcessAnsweringTheSecondTimeIsNoFreeze() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.running = true;
        service.answers.add(false); service.answers.add(true);
        service.run(0, RescueService.MODE_WATCH, -1);
        assertNull(rescued());
    }

    @Test public void theWatchCountsFreezesInFrontSinceTheBoot() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.running = true;
        // Answers now: each freeze ended with Android killing it, and the ping fell on a fresh one
        service.answersAfter = true;
        for (int i = 0; i < RescueService.ANR_LIMIT; i++) anr(DASH, true);
        service.onRelaunch = () -> alive(BOOT);
        service.run(0, RescueService.MODE_WATCH, -1);
        assertTrue(rescued(), rescued() != null && rescued().startsWith("recompiled:"));
    }

    @Test public void freezesBeforeTheRescuesRelaunchAreNotCountedAgain() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.running = true;
        for (int i = 0; i < RescueService.ANR_LIMIT; i++) anr(DASH, true);
        service.relaunched(System.currentTimeMillis());
        service.run(0, RescueService.MODE_WATCH, -1);
        assertNull(rescued());
    }

    @Test public void freezesInTheBackgroundAreNotCountedByTheWatch() throws Exception {
        dashIsHome();
        alive(BOOT);
        service.running = true;
        for (int i = 0; i < RescueService.ANR_LIMIT + 1; i++) anr(DASH, false);
        service.run(0, RescueService.MODE_WATCH, -1);
        assertNull(rescued());
    }

    // ── #193 review 4: the service stops only when its last task ends ──

    @Test public void aUsbKeyDuringAPingNeverStopsTheCheck() {
        service.holdThreads = true;
        org.robolectric.shadows.ShadowService ss = shadowOf(service);
        service.onStartCommand(new Intent().putExtra("mode", RescueService.MODE_WATCH).putExtra("delay_ms", 0L), 0, 1);
        service.onStartCommand(new Intent().putExtra("mode", RescueService.MODE_USB).putExtra("volume", "/storage/none"), 0, 2);
        assertEquals(2, service.spawned.size());
        // The key's thread ends first: the check still runs, the service kept
        service.spawned.get(1).run();
        assertFalse("not stopped while the check runs", ss.isStoppedBySelf());
        // The check ends: stopped now, by the latest start
        service.spawned.get(0).run();
        assertTrue(ss.isStoppedBySelf());
        assertEquals(2, ss.getStopSelfId());
    }

    @Test public void aStartToldToTheRunningCheckKeepsItGoing() {
        service.holdThreads = true;
        org.robolectric.shadows.ShadowService ss = shadowOf(service);
        service.onStartCommand(new Intent().putExtra("mode", RescueService.MODE_WATCH).putExtra("delay_ms", 0L), 0, 1);
        service.onStartCommand(new Intent().putExtra("mode", RescueService.MODE_UPDATED).putExtra("delay_ms", 0L), 0, 2);
        assertEquals("told to the running check, no task of its own", 1, service.spawned.size());
        assertFalse(ss.isStoppedBySelf());
        service.spawned.get(0).run();
        assertTrue(ss.isStoppedBySelf());
        assertEquals(2, ss.getStopSelfId());
    }

    // ── #193 review 6: the crash log's mark written only when there was something to read ──

    @Test public void theScanWritesNothingWhenTheLogHasNothingNew() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        android.content.SharedPreferences sp = c.getSharedPreferences("rescue", android.content.Context.MODE_PRIVATE);
        sp.edit().remove(BootReceiver.PREF_SCANNED).commit();
        BootReceiver.scan(c);
        BootReceiver.scan(c);
        assertFalse("no write for nothing", sp.contains(BootReceiver.PREF_SCANNED));
        long at = System.currentTimeMillis() - 2000;
        shadowOf(c.getSystemService(DropBoxManager.class)).addData("data_app_crash", at,
                "Process: com.other\n\njava.lang.NullPointerException\n".getBytes(StandardCharsets.UTF_8));
        BootReceiver.scan(c);
        assertEquals("the latest entry read", at, sp.getLong(BootReceiver.PREF_SCANNED, 0));
    }

    // ── 08/12: Android forgets the home after MG4Dash's crash or "not responding" (its chooser) ──

    /** HOME's preference gone, as Android leaves it (AppErrors: a non-system home crashing or killed for not answering). */
    private void preferenceLost() {
        for (String pkg : new String[] { DASH, SAIC_HOME.getPackageName() }) pm.clearPackagePreferredActivities(pkg);
        assertNull(preferredHome());
    }

    private boolean openedDash() { return service.events.contains("open " + DASH_HOME.flattenToShortString()); }

    @Test public void lostPreferenceDashAnsweringIsTheHomeAgain() throws Exception {
        dashIsHome();
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
        alive(BOOT);
        preferenceLost();
        service.running = false; service.answersAfter = true;
        service.run(0, RescueService.MODE_DIED, -1);
        assertEquals(DASH_HOME, preferredHome());
        assertTrue(service.events.toString(), openedDash());
        assertNull(rescued());
        assertEquals("the ping starts it", 1, service.pings);
    }

    @Test public void lostPreferenceDashNotAnsweringGoesTheUsualWay() throws Exception {
        dashIsHome();
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
        alive(BOOT);
        preferenceLost();
        service.running = true;
        service.answers.add(false); service.answers.add(false); service.answers.add(false);
        service.onRelaunch = () -> alive(BOOT);
        service.run(0, RescueService.MODE_DIED, -1);
        assertTrue(rescued(), rescued() != null && rescued().startsWith("recompiled:"));
    }

    @Test public void lostPreferencePastTheLimitsGoesTheUsualWay() throws Exception {
        dashIsHome();
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
        alive(BOOT);
        preferenceLost();
        for (int i = 0; i < RescueService.ANR_LIMIT; i++) anr(DASH, true);
        service.running = true; service.answersAfter = true;
        service.onRelaunch = () -> alive(BOOT);
        service.run(0, RescueService.MODE_DIED, -1);
        assertTrue(rescued(), rescued() != null && rescued().startsWith("recompiled:"));
    }

    @Test public void lostPreferenceInMaintenanceIsLeft() throws Exception {
        for (String word : new String[] { "0", "auto" }) {
            setUp();
            home(SAIC_HOME); home(DASH_HOME);
            Settings.Global.putString(cr, RescueService.KEY_HOME, word);
            alive(BOOT);
            preferenceLost();
            service.running = true; service.answersAfter = true;
            service.run(0, RescueService.MODE_DIED, -1);
            assertNull(word, preferredHome());
            assertFalse(word, openedDash());
            assertNull(word, rescued());
        }
    }

    @Test public void aPreferenceKeptIsNeverTouched() throws Exception {
        dashIsHome();
        IntentFilter f = new IntentFilter(Intent.ACTION_MAIN);
        f.addCategory(Intent.CATEGORY_HOME); f.addCategory(Intent.CATEGORY_DEFAULT);
        pm.addPreferredActivity(f, IntentFilter.MATCH_CATEGORY_EMPTY, new ComponentName[] { DASH_HOME, SAIC_HOME }, DASH_HOME);
        assertEquals(DASH_HOME, preferredHome());
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
        alive(BOOT);
        service.running = true; service.answersAfter = true;
        service.run(0, RescueService.MODE_WATCH, -1);
        assertFalse(service.events.toString(), openedDash());
    }

    @Test public void theWatchAndTheCrashCheckAlsoBringTheHomeBack() throws Exception {
        for (String mode : new String[] { RescueService.MODE_WATCH, RescueService.MODE_CRASH, RescueService.MODE_BOOT }) {
            setUp();
            dashIsHome();
            Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
            alive(BOOT);
            preferenceLost();
            service.running = true; service.answersAfter = true;
            service.run(0, mode, -1);
            assertEquals(mode, DASH_HOME, preferredHome());
            assertTrue(mode, openedDash());
        }
    }

    @Test public void killedRightAfterAnUnansweredPingIsSeenWithinSeconds() throws Exception {
        dashIsHome();
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
        alive(BOOT);
        service.running = true;
        service.answers.add(false);
        // Android kills it 2 s later (10 s without an answer, counted from the ping)
        service.pids.add(100); service.pids.add(100); service.pids.add(-1);
        int[] looks = { -1 };
        service.onRelaunch = () -> { looks[0] = service.pidLooks; alive(BOOT); };
        service.run(0, RescueService.MODE_WATCH, -1);
        assertTrue(rescued(), rescued() != null && rescued().startsWith("recompiled:"));
        assertEquals("seen at the second look, 2 s after the ping", 3, looks[0]);
        assertFalse(service.pauses.contains(RescueService.PING_GAP_MS));
    }

    // ── 08/12: MG4Dash's alarm and its process's token ──

    @Test public void dashsAlarmRunsTheWatchAtOnce() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_CHECK).putExtra("mode", "watch").putExtra("delay_ms", 0L));
        Intent i = Started.next(RuntimeEnvironment.getApplication());
        assertEquals(RescueService.MODE_WATCH, i.getStringExtra("mode"));
        assertEquals(0L, i.getLongExtra("delay_ms", -1));
        // Any other mode is not taken from outside: the usual check
        new BootReceiver().onReceive(c, new Intent(BootReceiver.ACTION_CHECK).putExtra("mode", RescueService.MODE_UPDATED));
        assertNull(Started.next(RuntimeEnvironment.getApplication()).getStringExtra("mode"));
    }

    @Test public void theTokensDeathRunsTheCheckAtOnce() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        android.os.Binder token = new android.os.Binder();
        WatchService.watch(c, token);
        assertTrue(WatchService.watching());
        WatchService.died(c, token);
        Intent i = Started.next(RuntimeEnvironment.getApplication());
        assertEquals(RescueService.MODE_DIED, i.getStringExtra("mode"));
        assertEquals(0L, i.getLongExtra("delay_ms", -1));
        assertFalse(WatchService.watching());
    }

    @Test public void releasedInMaintenanceNoCheck() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        android.os.Binder old = new android.os.Binder(), now = new android.os.Binder();
        WatchService.watch(c, old);
        WatchService.watch(c, now);
        // The earlier process's token: nothing (a new MG4Dash already watched)
        WatchService.died(c, old);
        assertNull(Started.next(RuntimeEnvironment.getApplication()));
        WatchService.release();
        assertFalse(WatchService.watching());
        // Its process dying later, released: nothing either
        WatchService.died(c, now);
        assertNull(Started.next(RuntimeEnvironment.getApplication()));
    }

    // ── 08/12 review: deaths on purpose, what is in front, the rescue's own stop ──

    @Test public void theRescuesOwnStopIsNoDeathToCheck() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        android.os.Binder token = new android.os.Binder();
        WatchService.watch(c, token);
        service.forceStop(DASH);
        WatchService.died(c, token);
        assertNull("its own stop", Started.next(RuntimeEnvironment.getApplication()));
        // Later, a real death is checked again
        WatchService.watch(c, token);
        org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofMillis(WatchService.EXPECTED_MS + 1));
        WatchService.died(c, token);
        assertEquals(RescueService.MODE_DIED, Started.next(RuntimeEnvironment.getApplication()).getStringExtra("mode"));
    }

    @Test public void theRecompilationsStopIsNoDeathToCheck() throws Exception {
        android.content.Context c = RuntimeEnvironment.getApplication();
        dashIsHome();
        alive(BOOT);
        service.running = true;
        service.answers.add(false); service.answers.add(false);
        android.os.Binder token = new android.os.Binder();
        WatchService.watch(c, token);
        service.onStop = () -> { WatchService.died(c, token); WatchService.watch(c, token); };
        service.onRelaunch = () -> alive(BOOT);
        service.run(0);
        assertTrue(rescued(), rescued().startsWith("recompiled:"));
        Intent next;
        while ((next = Started.next(RuntimeEnvironment.getApplication())) != null)
            assertFalse("no died check", RescueService.MODE_DIED.equals(next.getStringExtra("mode")));
    }

    @Test public void killedByItsInstallIsNoDeathToCheck() {
        android.content.Context c = RuntimeEnvironment.getApplication();
        PackageInfo p = new PackageInfo();
        p.packageName = DASH;
        p.lastUpdateTime = System.currentTimeMillis() - 2_000;
        spm.installPackage(p);
        android.os.Binder token = new android.os.Binder();
        WatchService.watch(c, token);
        WatchService.died(c, token);
        assertNull(Started.next(RuntimeEnvironment.getApplication()));
    }

    @Test public void openedOnlyOverTheChooserOrNothing() {
        assertTrue(RescueService.opensOver(null));
        assertTrue(RescueService.opensOver(new ComponentName("com.android.support.car.lenspicker", "com.android.support.car.lenspicker.LensResolverActivity")));
        assertTrue(RescueService.opensOver(new ComponentName("android", "com.android.internal.app.ResolverActivity")));
        assertTrue(RescueService.opensOver(new ComponentName("com.android.settings", "com.android.settings.FallbackHome")));
        assertFalse(RescueService.opensOver(new ComponentName("com.allgo.app.androidauto", "com.andrerinas.openheadunit.main.MainActivity")));
        assertFalse(RescueService.opensOver(new ComponentName("com.saicmotor.btphone", "com.saicmotor.btphone.CallActivity")));
        assertFalse(RescueService.opensOver(new ComponentName("com.saicmotor.camera", "com.saicmotor.camera.RvcActivity")));
    }

    @Test public void anotherAppInFrontGetsOnlyThePreference() throws Exception {
        dashIsHome();
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
        alive(BOOT);
        preferenceLost();
        service.top = new ComponentName("com.allgo.app.androidauto", "com.andrerinas.openheadunit.main.MainActivity");
        service.running = true; service.answersAfter = true;
        service.run(0, RescueService.MODE_DIED, -1);
        assertEquals(DASH_HOME, preferredHome());
        assertFalse("Android Auto left in front", openedDash());
    }
}
