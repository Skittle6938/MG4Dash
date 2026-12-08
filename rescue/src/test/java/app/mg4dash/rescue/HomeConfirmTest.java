package app.mg4dash.rescue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.provider.Settings;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;

/**
 * #196: after "Replace SAIC home" MG4Dash must be confirmed by a touch within 30 s, the rescue keeping the time; after
 * any return to SAIC home, what HOME opens is checked, MG4Dash's own home screens disabled as the last resort.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class HomeConfirmTest {
    private static final String DASH = "app.mg4dash";
    private static final ComponentName DASH_HOME = new ComponentName(DASH, "app.mg4dash.MainActivity");
    private static final ComponentName SPLASH = new ComponentName(DASH, "app.mg4dash.ui.BootSplashActivity");
    private static final ComponentName SAIC_HOME = new ComponentName("com.saicmotor.launcher", "com.saicmotor.launcher.Launcher");
    private static final ComponentName CHOOSER = new ComponentName("android", "com.android.internal.app.ResolverActivity");

    private RescueService service;
    private PackageManager pm;
    private ShadowPackageManager spm;
    private ContentResolver cr;

    @Before public void setUp() {
        service = Robolectric.buildService(RescueService.class).create().get();
        pm = service.getPackageManager();
        spm = shadowOf(pm);
        cr = service.getContentResolver();
        Settings.Global.putInt(cr, Settings.Global.BOOT_COUNT, 7);
    }

    // ── the decisions alone ──

    @Test public void confirmDecisions() {
        Object[][] rows = {
                // value, boot, now, MG4Dash home → decision
                { null, 7, 1_000L, true, RescueService.CONFIRM_NONE },
                { "", 7, 1_000L, true, RescueService.CONFIRM_NONE },
                // Still within the window, then within its grace (a touch at the last second counts)
                { "7:40000", 7, 10_000L, true, RescueService.CONFIRM_WAIT },
                { "7:40000", 7, 41_000L, true, RescueService.CONFIRM_WAIT },
                // Past the window and its grace: SAIC home back
                { "7:40000", 7, 40_000L + RescueService.CONFIRM_GRACE_MS, true, RescueService.CONFIRM_RESTORE },
                // The car switched off before the touch: another boot's, SAIC home back at once
                { "6:40000", 7, 5_000L, true, RescueService.CONFIRM_RESTORE },
                // A deadline MG4Dash never wrote (far too late): the safe side
                { "7:999999", 7, 1_000L, true, RescueService.CONFIRM_RESTORE },
                // MG4Dash no longer the home (maintenance entered meanwhile, SAIC home already back): given up
                { "7:40000", 7, 10_000L, false, RescueService.CONFIRM_DROP },
                { "6:40000", 7, 10_000L, false, RescueService.CONFIRM_DROP },
                // Unreadable: given up, nothing done on its word
                { "x:40000", 7, 10_000L, true, RescueService.CONFIRM_DROP },
                { "7", 7, 10_000L, true, RescueService.CONFIRM_DROP },
                { "7:40000:1", 7, 10_000L, true, RescueService.CONFIRM_DROP },
        };
        for (Object[] r : rows) {
            assertEquals(java.util.Arrays.toString(r), r[4],
                    RescueService.confirmDecision((String) r[0], (int) r[1], (long) r[2], (boolean) r[3]));
        }
    }

    @Test public void restoreVerifications() {
        Object[][] rows = {
                // HOME resolved, tries → decision
                { SAIC_HOME, 0, RescueService.VERIFY_OK },
                { SAIC_HOME, 2, RescueService.VERIFY_OK },
                { DASH_HOME, 0, RescueService.VERIFY_RETRY },
                { SPLASH, 0, RescueService.VERIFY_RETRY },
                { DASH_HOME, 1, RescueService.VERIFY_DISABLE },
                { DASH_HOME, 2, RescueService.VERIFY_FAILED },
                // Android's chooser or nothing: only told
                { CHOOSER, 0, RescueService.VERIFY_OTHER },
                { null, 0, RescueService.VERIFY_OTHER },
        };
        for (Object[] r : rows) {
            assertEquals(java.util.Arrays.toString(r), r[2], RescueService.afterRestore((ComponentName) r[0], SAIC_HOME, (int) r[1]));
        }
    }

    // ── on the service ──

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

    /** SAIC home replaced: disabled, MG4Dash the home. */
    private void replaced() throws Exception {
        home(SAIC_HOME);
        home(DASH_HOME);
        pm.setComponentEnabledSetting(SAIC_HOME, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
    }

    private boolean saicHomeEnabled() { return pm.getComponentEnabledSetting(SAIC_HOME) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED; }
    private String rescued() { return Settings.Global.getString(cr, "mg4dash_rescued"); }
    private String confirm() { return Settings.Global.getString(cr, RescueService.KEY_CONFIRM); }

    @Test public void notConfirmedInTimePutsSaicHomeBack() throws Exception {
        replaced();
        Settings.Global.putString(cr, RescueService.KEY_CONFIRM, "7:-100000");
        service.confirmWatch();
        assertTrue(saicHomeEnabled());
        assertEquals("0", Settings.Global.getString(cr, RescueService.KEY_HOME));
        assertTrue(rescued(), rescued().startsWith("confirm:"));
        assertNull(confirm());
    }

    @Test public void switchedOffBeforeTheTouchPutsSaicHomeBackAtTheNextBoot() throws Exception {
        replaced();
        Settings.Global.putString(cr, RescueService.KEY_CONFIRM, "6:999999999");
        service.confirmWatch();
        assertTrue(saicHomeEnabled());
        assertTrue(rescued(), rescued().startsWith("confirm:"));
    }

    @Test public void confirmedLeavesMg4DashTheHome() throws Exception {
        replaced();
        service.confirmWatch();
        assertFalse(saicHomeEnabled());
        assertNull(rescued());
    }

    @Test public void maintenanceMeanwhileGivesUp() throws Exception {
        home(SAIC_HOME);
        home(DASH_HOME);
        Settings.Global.putString(cr, RescueService.KEY_HOME, "0");
        Settings.Global.putString(cr, RescueService.KEY_CONFIRM, "7:-100000");
        service.confirmWatch();
        assertNull(rescued());
        assertNull(confirm());
    }

    @Test public void theBootStartsTheConfirmationLeftWaiting() {
        assertFalse(BootReceiver.confirmPending(service));
        Settings.Global.putString(cr, RescueService.KEY_CONFIRM, "6:40000");
        assertTrue(BootReceiver.confirmPending(service));
    }

    @Test public void theRescueAnswersTheConfirmAction() {
        Intent started = null;
        new BootReceiver().onReceive(service, new Intent(BootReceiver.ACTION_CONFIRM));
        started = shadowOf(org.robolectric.RuntimeEnvironment.application).getNextStartedService();
        assertEquals(RescueService.MODE_CONFIRM, started.getStringExtra("mode"));
    }
}
