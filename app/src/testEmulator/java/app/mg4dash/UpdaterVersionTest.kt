package app.mg4dash

import app.mg4dash.system.Updater
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Version order for updates: 1.3.7-beta < 1.4.0 < 1.4.1-beta0 < 1.4.1-beta1 < 1.4.1. */
class UpdaterVersionTest {
    @Test fun order() {
        assertTrue(Updater.isNewer("1.4.0", "1.3.7-beta"))
        assertTrue(Updater.isNewer("1.4.1-beta0", "1.4.0"))
        assertTrue(Updater.isNewer("1.4.1-beta1", "1.4.1-beta0"))
        assertTrue(Updater.isNewer("1.4.1-beta10", "1.4.1-beta9"))
        assertTrue(Updater.isNewer("1.4.1", "1.4.1-beta3"))
        assertFalse(Updater.isNewer("1.4.1-beta3", "1.4.1"))
        assertFalse(Updater.isNewer("1.4.0", "1.4.0"))
        assertFalse(Updater.isNewer("1.4.1-beta0", "1.4.1-beta0"))
        assertTrue(Updater.isNewer("0.8.10", "0.8.2"))
    }

    /** A local build (docs/RELEASE.md): 1.9.0-dev is offered 1.9.0 and the later betas, not the earlier ones. */
    @Test fun localBuildIsJustBelowItsVersion() {
        assertTrue(Updater.isNewer("1.9.0", "1.9.0-dev"))
        assertTrue(Updater.isNewer("1.9.1-beta1", "1.9.0-dev"))
        assertTrue(Updater.isNewer("1.9.1", "1.9.0-dev"))
        assertFalse(Updater.isNewer("1.9.0-beta16", "1.9.0-dev"))
        assertFalse(Updater.isNewer("1.8.0", "1.9.0-dev"))
        // A beta built locally: that beta and the next ones
        assertTrue(Updater.isNewer("1.9.1-beta1", "1.9.1-beta1-dev"))
        assertTrue(Updater.isNewer("1.9.1-beta2", "1.9.1-beta1-dev"))
        assertFalse(Updater.isNewer("1.9.0", "1.9.1-beta1-dev"))
    }

    @Test fun notesLanguage() {
        val md = "**Beta 1** english\n\n<details><summary>Français</summary>\n\n**Beta 1** français\n</details>\n<details><summary>Deutsch</summary>\ndeutsch\n</details>"
        org.junit.Assert.assertEquals("**Beta 1** english", Updater.localNotes(md, "en"))
        org.junit.Assert.assertEquals("**Beta 1** français", Updater.localNotes(md, "fr"))
        org.junit.Assert.assertEquals("deutsch", Updater.localNotes(md, "de"))
        org.junit.Assert.assertEquals("**Beta 1** english", Updater.localNotes(md, "it"))
        org.junit.Assert.assertEquals("old notes", Updater.localNotes("old notes", "fr"))
    }

    /** "Try again" after a failed download (02/12): the same release only while still newer, otherwise a new check. */
    @Test fun tryAgainOnlyForANewerRelease() {
        val r = Updater.Release("1.8.1-beta6", "u", 1L, "")
        val failed = Updater.State.Failed("no answer", r)
        org.junit.Assert.assertEquals(r, Updater.retries(failed, installed = "1.8.1-beta5"))
        org.junit.Assert.assertNull("installed meanwhile", Updater.retries(failed, installed = "1.8.1-beta6"))
        org.junit.Assert.assertNull("an older failure", Updater.retries(failed, installed = "1.8.1-beta7"))
        org.junit.Assert.assertNull("nothing failed", Updater.retries(Updater.State.Idle, installed = "1.8.1-beta5"))
    }

    /** A failed check tried once more only with updates on Wi-Fi only (02/12). */
    @Test fun checkRetriedOnWifiOnly() {
        assertTrue(Updater.retryCheck(wifiOnly = true))
        assertFalse(Updater.retryCheck(wifiOnly = false))
        assertTrue("10 s per network for the name", app.mg4dash.system.Download.DNS_MS == 10_000L)
    }
}
