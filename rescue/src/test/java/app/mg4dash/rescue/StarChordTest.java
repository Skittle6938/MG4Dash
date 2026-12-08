package app.mg4dash.rescue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.SystemClock;
import android.provider.Settings;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowPackageManager;



/** #196: both steering wheel stars held together 10 s put SAIC home back, timed by the rescue itself. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class StarChordTest {
    private static final int L = StarChord.LEFT, R = StarChord.RIGHT, OTHER = 297;

    /** Each row: keys as {code, down (1/0), time}, then the time to look at, and whether the chord acts. */
    @Test public void chords() {
        Object[][] rows = {
                // Both pressed together and held 10 s (the car: 3 ms apart, the long press report of one only)
                { new long[][] { { L, 1, 0 }, { R, 1, 3 }, { R, 1, 503 } }, 10_003L, true },
                // Not yet at 10 s
                { new long[][] { { L, 1, 0 }, { R, 1, 3 } }, 10_002L, false },
                // Pressed 1.5 s apart: still together, timed from the second
                { new long[][] { { L, 1, 0 }, { R, 1, 1_500 } }, 11_500L, true },
                { new long[][] { { L, 1, 0 }, { R, 1, 1_500 } }, 11_000L, false },
                // Pressed 3 s apart: not together
                { new long[][] { { L, 1, 0 }, { R, 1, 3_000 } }, 60_000L, false },
                // One released before 10 s
                { new long[][] { { L, 1, 0 }, { R, 1, 3 }, { L, 0, 9_000 } }, 10_003L, false },
                // Released and pressed again together: timed from the new presses
                { new long[][] { { L, 1, 0 }, { R, 1, 3 }, { L, 0, 5_000 }, { L, 1, 6_000 } }, 10_003L, false },
                { new long[][] { { L, 1, 0 }, { R, 1, 3 }, { L, 0, 1_000 }, { L, 1, 1_500 } }, 11_500L, true },
                // Pressed again long after the other: not together
                { new long[][] { { L, 1, 0 }, { R, 1, 3 }, { L, 0, 2_000 }, { L, 1, 3_000 } }, 60_000L, false },
                // One star held alone
                { new long[][] { { L, 1, 0 }, { L, 1, 500 } }, 60_000L, false },
                { new long[][] { { R, 1, 0 }, { R, 1, 500 } }, 60_000L, false },
                // Other keys change nothing
                { new long[][] { { L, 1, 0 }, { OTHER, 1, 1 } }, 60_000L, false },
                { new long[][] { { L, 1, 0 }, { R, 1, 3 }, { OTHER, 0, 5_000 } }, 10_003L, true },
                // Older firmwares' codes
                { new long[][] { { StarChord.LEFT_ALT, 1, 0 }, { StarChord.RIGHT_ALT, 1, 10 } }, 10_010L, true },
        };
        for (Object[] r : rows) {
            StarChord c = new StarChord();
            for (long[] k : (long[][]) r[0]) c.key((int) k[0], k[1] == 1, k[2]);
            assertEquals(java.util.Arrays.deepToString((long[][]) r[0]) + " at " + r[1], r[2], c.fire((long) r[1]));
        }
    }

    @Test public void actsOnceUntilReleased() {
        StarChord c = new StarChord();
        c.key(L, true, 0); c.key(R, true, 3);
        assertTrue(c.fire(10_003));
        assertEquals(false, c.fire(20_000));
        c.key(L, false, 21_000); c.key(R, false, 21_010);
        c.key(L, true, 22_000); c.key(R, true, 22_001);
        assertTrue(c.fire(32_001));
    }

    // ── the service ──

    private static final String DASH = "app.mg4dash";
    private static final ComponentName DASH_HOME = new ComponentName(DASH, "app.mg4dash.MainActivity");
    private static final ComponentName SAIC_HOME = new ComponentName("com.saicmotor.launcher", "com.saicmotor.launcher.Launcher");
    private PackageManager pm;
    private ShadowPackageManager spm;
    private ContentResolver cr;

    @Before public void setUp() {
        pm = RuntimeEnvironment.application.getPackageManager();
        spm = shadowOf(pm);
        cr = RuntimeEnvironment.application.getContentResolver();
        Settings.Global.putInt(cr, Settings.Global.BOOT_COUNT, 7);
    }

    private void home(ComponentName c) throws Exception {
        PackageInfo p = new PackageInfo();
        p.packageName = c.getPackageName();
        try { pm.getPackageInfo(p.packageName, 0); } catch (PackageManager.NameNotFoundException e) { spm.installPackage(p); }
        spm.addActivityIfNotPresent(c);
        IntentFilter f = new IntentFilter(Intent.ACTION_MAIN);
        f.addCategory(Intent.CATEGORY_HOME);
        f.addCategory(Intent.CATEGORY_DEFAULT);
        spm.addIntentFilterForActivity(c, f);
    }

    private void replaced() throws Exception {
        home(SAIC_HOME);
        home(DASH_HOME);
        pm.setComponentEnabledSetting(SAIC_HOME, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
    }

    private Intent key(int code, boolean down) {
        return new Intent(StarService.ACTION_KEY).putExtra("android.intent.extra.hardkey.keycode", code)
                .putExtra("android.intent.extra.hardkey.down", down).putExtra("android.intent.extra.hardkey.longpress", false);
    }

    @Test public void theServiceHearsTheCarsKeyReportAndAsksForSaicHome() {
        // The car's keys come from the system, which holds the sender's permission
        shadowOf(RuntimeEnvironment.application).grantPermissions(StarService.SENDER_PERMISSION);
        StarService s = Robolectric.buildService(StarService.class).create().startCommand(0, 1).get();
        RuntimeEnvironment.application.sendBroadcast(key(L, true));
        RuntimeEnvironment.application.sendBroadcast(key(R, true));
        ShadowLooper.idleMainLooper();
        ShadowLooper.idleMainLooper(9, java.util.concurrent.TimeUnit.SECONDS);
        assertNull(shadowOf(RuntimeEnvironment.application).peekNextStartedService());
        ShadowLooper.idleMainLooper(2, java.util.concurrent.TimeUnit.SECONDS);
        Intent started = shadowOf(RuntimeEnvironment.application).getNextStartedService();
        assertEquals(RescueService.MODE_STAR, started.getStringExtra("mode"));
        s.onDestroy();
    }

    /** 1.9.1 review: an app without the platform's permission cannot press the stars for us. */
    @Test public void anotherAppCannotPressTheStars() {
        shadowOf(RuntimeEnvironment.application).denyPermissions(StarService.SENDER_PERMISSION);
        StarService s = Robolectric.buildService(StarService.class).create().startCommand(0, 1).get();
        RuntimeEnvironment.application.sendBroadcast(key(L, true));
        RuntimeEnvironment.application.sendBroadcast(key(R, true));
        ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.SECONDS);
        assertNull(shadowOf(RuntimeEnvironment.application).peekNextStartedService());
        s.onDestroy();
    }

    @Test public void releasedBeforeTenSecondsAsksForNothing() {
        StarService s = Robolectric.buildService(StarService.class).create().startCommand(0, 1).get();
        RuntimeEnvironment.application.sendBroadcast(key(L, true));
        RuntimeEnvironment.application.sendBroadcast(key(R, true));
        ShadowLooper.idleMainLooper(5, java.util.concurrent.TimeUnit.SECONDS);
        RuntimeEnvironment.application.sendBroadcast(key(R, false));
        ShadowLooper.idleMainLooper(20, java.util.concurrent.TimeUnit.SECONDS);
        assertNull(shadowOf(RuntimeEnvironment.application).peekNextStartedService());
        s.onDestroy();
    }

    @Test public void saicHomeBackWhenMg4DashIsTheHome() throws Exception {
        replaced();
        RescueService r = Robolectric.buildService(RescueService.class).create().get();
        r.star();
        assertTrue(pm.getComponentEnabledSetting(SAIC_HOME) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED);
        assertEquals("0", Settings.Global.getString(cr, RescueService.KEY_HOME));
        String rescued = Settings.Global.getString(cr, "mg4dash_rescued");
        assertTrue(rescued, rescued.startsWith("star:"));
    }

    @Test public void nothingInMaintenanceNorAfterTheCrashGuard() throws Exception {
        for (String word : new String[] { "0", "auto" }) {
            home(SAIC_HOME);
            home(DASH_HOME);
            pm.setComponentEnabledSetting(SAIC_HOME, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
            Settings.Global.putString(cr, RescueService.KEY_HOME, word);
            Settings.Global.putString(cr, "mg4dash_rescued", null);
            Robolectric.buildService(RescueService.class).create().get().star();
            assertNull(word, Settings.Global.getString(cr, "mg4dash_rescued"));
            assertEquals(word, word, Settings.Global.getString(cr, RescueService.KEY_HOME));
        }
    }

    @Test public void mg4DashAbsentNothing() {
        Robolectric.buildService(RescueService.class).create().get().star();
        assertNull(Settings.Global.getString(cr, "mg4dash_rescued"));
    }

    @Test public void theEarStartsAtBootInitScanAndBind() {
        for (String action : new String[] { Intent.ACTION_BOOT_COMPLETED, BootReceiver.ACTION_INIT, BootReceiver.ACTION_SCAN }) {
            shadowOf(RuntimeEnvironment.application).clearStartedServices();
            new BootReceiver().onReceive(RuntimeEnvironment.application, new Intent(action));
            boolean star = false;
            Intent i;
            while ((i = shadowOf(RuntimeEnvironment.application).getNextStartedService()) != null)
                if (i.getComponent() != null && i.getComponent().getClassName().endsWith(".StarService")) star = true;
            assertTrue(action, star);
        }
        shadowOf(RuntimeEnvironment.application).clearStartedServices();
        WatchService w = Robolectric.buildService(WatchService.class).create().get();
        w.onBind(new Intent());
        Intent i = shadowOf(w).getNextStartedService();
        assertEquals(StarService.class.getName(), i.getComponent().getClassName());
    }

    @Test public void stickyInTheForeground() {
        StarService s = Robolectric.buildService(StarService.class).create().get();
        assertEquals(android.app.Service.START_STICKY, s.onStartCommand(new Intent(), 0, 1));
        assertTrue(shadowOf(s).isForegroundStopped() == false);
        assertEquals(2, shadowOf(s).getLastForegroundNotificationId());
        s.onDestroy();
    }
}
