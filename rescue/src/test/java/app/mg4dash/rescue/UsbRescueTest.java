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
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.Settings;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPackageManager;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

/**
 * #193: the way out with neither the touch screen nor ADB: a USB key with mg4dash_rescue.txt at its root puts SAIC
 * home back, once per insertion, only when MG4Dash is home, nothing uninstalled and the file left as it is.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class UsbRescueTest {
    private static final String DASH = "app.mg4dash";
    private static final ComponentName DASH_HOME = new ComponentName(DASH, "app.mg4dash.MainActivity");
    private static final ComponentName SAIC_HOME = new ComponentName("com.saicmotor.launcher", "com.saicmotor.launcher.Launcher");

    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private RescueService service;
    private PackageManager pm;
    private ShadowPackageManager spm;
    private ContentResolver cr;
    private File key;

    @Before public void setUp() throws Exception {
        service = Robolectric.buildService(RescueService.class).create().get();
        pm = service.getPackageManager();
        spm = shadowOf(pm);
        cr = service.getContentResolver();
        Settings.Global.putInt(cr, Settings.Global.BOOT_COUNT, 7);
        key = tmp.newFolder("1234-ABCD");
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

    private void dashIsHome() throws Exception {
        home(SAIC_HOME);
        home(DASH_HOME);
        pm.setComponentEnabledSetting(SAIC_HOME, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        Settings.Global.putString(cr, RescueService.KEY_HOME, "1");
    }

    private File rescueFile() throws Exception {
        File f = new File(key, RescueService.USB_RESCUE_FILE);
        Files.write(f.toPath(), "SAIC home please".getBytes());
        return f;
    }

    private boolean saicHomeEnabled() { return pm.getComponentEnabledSetting(SAIC_HOME) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED; }
    private String rescued() { return Settings.Global.getString(cr, "mg4dash_rescued"); }
    private ComponentName opened() {
        Intent i = shadowOf(service).getNextStartedActivity();
        return i == null ? null : i.getComponent();
    }

    @Test public void theRescueFilePutsSaicHomeBack() throws Exception {
        dashIsHome();
        File f = rescueFile();
        long size = f.length(), time = f.lastModified();
        service.usb(key.getPath());
        assertTrue(saicHomeEnabled());
        assertEquals(SAIC_HOME, opened());
        assertEquals("0", Settings.Global.getString(cr, RescueService.KEY_HOME));
        assertTrue(rescued(), rescued().startsWith("usb:"));
        // Nothing uninstalled nor disabled, the file left as it is
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getApplicationEnabledSetting(DASH));
        assertTrue(f.isFile());
        assertEquals(size, f.length());
        assertEquals(time, f.lastModified());
    }

    @Test public void onceForEachInsertion() throws Exception {
        dashIsHome();
        rescueFile();
        service.usb(key.getPath());
        assertEquals(SAIC_HOME, opened());
        // The driver chose MG4Dash again, key still in: not done again
        dashIsHome();
        Settings.Global.putString(cr, "mg4dash_rescued", null);
        service.usb(key.getPath());
        assertFalse(saicHomeEnabled());
        assertNull(rescued());
        // Taken out and put in again: done again
        RescueService.usbRemoved(service, key.getPath());
        service.usb(key.getPath());
        assertTrue(saicHomeEnabled());
        // A new boot counts as a new insertion
        dashIsHome();
        Settings.Global.putInt(cr, Settings.Global.BOOT_COUNT, 8);
        service.usb(key.getPath());
        assertTrue(saicHomeEnabled());
    }

    @Test public void aKeyWithoutTheFileChangesNothing() throws Exception {
        dashIsHome();
        Files.write(new File(key, "mg4dash_rescue.txt.bak").toPath(), new byte[] { 1 });
        service.usb(key.getPath());
        assertFalse(saicHomeEnabled());
        assertNull(rescued());
        assertNull(opened());
    }

    @Test public void saicHomeAlreadyInUseIsLeftAlone() throws Exception {
        // Maintenance mode: SAIC home enabled, MG4Dash said it is not home
        home(SAIC_HOME);
        home(DASH_HOME);
        Settings.Global.putString(cr, RescueService.KEY_HOME, "0");
        rescueFile();
        service.usb(key.getPath());
        assertNull(rescued());
        assertNull(opened());
    }

    @Test public void readableThroughVoldsViewToo() {
        List<File> roots = RescueService.usbRoots("/storage/1234-ABCD");
        assertEquals(new File("/storage/1234-ABCD"), roots.get(0));
        assertEquals(new File("/mnt/media_rw/1234-ABCD"), roots.get(1));
    }

    @Test public void mountingAKeyStartsTheRescueOnIt() {
        Intent mounted = new Intent(Intent.ACTION_MEDIA_MOUNTED, Uri.parse("file:///storage/1234-ABCD"));
        new BootReceiver().onReceive(RuntimeEnvironment.getApplication(), mounted);
        Intent i = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertNotNull(i);
        assertEquals(RescueService.MODE_USB, i.getStringExtra("mode"));
        assertEquals("/storage/1234-ABCD", i.getStringExtra("volume"));
    }

    @Test public void bootAlsoLooksAtTheKeysAlreadyIn() {
        // The keys already in, then the boot's check (#193 review: the keys first, whatever the screen)
        new BootReceiver().onReceive(RuntimeEnvironment.getApplication(), new Intent(Intent.ACTION_BOOT_COMPLETED));
        Intent usb = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertNotNull(usb);
        assertEquals(RescueService.MODE_USB, usb.getStringExtra("mode"));
        assertFalse(usb.hasExtra("volume"));
        Intent check = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertNotNull(check);
        assertNull("the boot's check", check.getStringExtra("mode"));
    }

    @Test public void theKeysAreReadEvenWithTheScreenOff() {
        shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.os.PowerManager.class)).setIsInteractive(false);
        new BootReceiver().onReceive(RuntimeEnvironment.getApplication(), new Intent(Intent.ACTION_BOOT_COMPLETED));
        Intent usb = shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService();
        assertNotNull(usb);
        assertEquals(RescueService.MODE_USB, usb.getStringExtra("mode"));
        assertNull("no check while the screen is off", shadowOf(RuntimeEnvironment.getApplication()).getNextStartedService());
    }

    @Test public void theManifestListensToMountedKeys() {
        Intent mounted = new Intent(Intent.ACTION_MEDIA_MOUNTED, Uri.parse("file:///storage/1234-ABCD"))
                .setPackage(RuntimeEnvironment.getApplication().getPackageName());
        List<ResolveInfo> r = pm.queryBroadcastReceivers(mounted, 0);
        assertEquals(1, r.size());
        assertEquals(BootReceiver.class.getName(), r.get(0).activityInfo.name);
        Intent removed = new Intent(Intent.ACTION_MEDIA_REMOVED, Uri.parse("file:///storage/1234-ABCD"))
                .setPackage(RuntimeEnvironment.getApplication().getPackageName());
        assertEquals(1, pm.queryBroadcastReceivers(removed, 0).size());
    }
}
