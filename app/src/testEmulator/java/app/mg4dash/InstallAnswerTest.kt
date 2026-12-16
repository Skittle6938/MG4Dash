package app.mg4dash

import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.ResolveInfo
import android.net.Uri
import app.mg4dash.system.InstallAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Code scanning #812/#813: the installer's answer to MG4Dash's web installs. Only the answer of this install counts, and
 * the confirmation window it asks for is opened only when it is the system installer's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class InstallAnswerTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val installer = "com.android.packageinstaller"
    private val confirm = "android.content.pm.action.CONFIRM_PERMISSIONS"

    private fun add(intent: Intent, pkg: String, cls: String, system: Boolean) {
        val ri = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = pkg; name = cls
                applicationInfo = ApplicationInfo().apply { packageName = pkg; flags = if (system) ApplicationInfo.FLAG_SYSTEM else 0 }
            }
            match = IntentFilter.MATCH_CATEGORY_EMPTY
        }
        shadowOf(ctx.packageManager).addResolveInfoForIntent(intent, ri)
    }

    /** The system installer, as Android finds it for an APK. */
    private fun systemInstaller() {
        @Suppress("DEPRECATION")
        val install = Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(Uri.parse("content://x/a.apk"), "application/vnd.android.package-archive")
        add(install, installer, "$installer.InstallStart", true)
    }

    private fun answer(asked: Intent, token: String = "t") = InstallAnswer.tagged(Intent("app.mg4dash.WEB_ENGINE_RESULT"), token)
        .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
        .putExtra(Intent.EXTRA_INTENT, asked)

    @Test fun onlyTheAnswerOfThisInstallCounts() {
        val ours = InstallAnswer.tagged(Intent("a"), "secret")
        assertTrue(InstallAnswer.ours(ours, "secret"))
        assertFalse("another token", InstallAnswer.ours(InstallAnswer.tagged(Intent("a"), "guess"), "secret"))
        assertFalse("no token", InstallAnswer.ours(Intent("a"), "secret"))
        assertTrue("a new token each time", InstallAnswer.newToken() != InstallAnswer.newToken())
    }

    @Test fun theSystemInstallersWindowIsOpened() {
        systemInstaller()
        val asked = Intent(confirm).setPackage(installer).putExtra(PackageInstaller.EXTRA_SESSION_ID, 42)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        add(asked, installer, "$installer.PackageInstallerActivity", true)
        assertTrue(InstallAnswer.confirm(ctx, answer(asked)))
        val started = shadowOf(ctx).nextStartedActivity
        assertEquals(installer, started.component?.packageName)
        assertEquals(confirm, started.action)
        assertEquals(42, started.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1))
        assertEquals("no URI grant carried over", 0, started.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertTrue(started.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun anotherAppsWindowIsNotOpened() {
        systemInstaller()
        val other = Intent("evil.OPEN").setPackage("com.example.other")
        add(other, "com.example.other", "com.example.other.Main", false)
        assertFalse(InstallAnswer.confirm(ctx, answer(other)))
        assertNull(shadowOf(ctx).nextStartedActivity)
    }

    @Test fun aSystemAppThatIsNotTheInstallerIsNotOpened() {
        systemInstaller()
        val settings = Intent("android.settings.SETTINGS").setPackage("com.android.settings")
        add(settings, "com.android.settings", "com.android.settings.Settings", true)
        assertFalse(InstallAnswer.confirm(ctx, answer(settings)))
        assertNull(shadowOf(ctx).nextStartedActivity)
    }

    @Test fun nothingOpenedWithoutASystemInstallerOrAWindow() {
        val asked = Intent(confirm).setPackage(installer)
        add(asked, installer, "$installer.PackageInstallerActivity", true)
        assertFalse("no system installer found", InstallAnswer.confirm(ctx, answer(asked)))
        systemInstaller()
        assertFalse("no window asked", InstallAnswer.confirm(ctx, Intent("x").putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)))
        assertNull(shadowOf(ctx).nextStartedActivity)
    }
}
