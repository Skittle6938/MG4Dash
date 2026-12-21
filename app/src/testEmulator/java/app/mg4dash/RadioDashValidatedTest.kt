package app.mg4dash

import app.mg4dash.system.RadioDashUpdater
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Radio Dash validated on the firmwares it was tested on (19/11, discussion #111: SWI68 R46 restarted): SWI69, plus
 * single revisions confirmed by a driver's compatibility report (25/11, #110). Elsewhere it is offered after a warning.
 */
class RadioDashValidatedTest {
    @Test fun validatedFirmwares() {
        assertTrue(RadioDashUpdater.validatedOn("SWI69-29958-1300R70"))
        assertTrue(RadioDashUpdater.validatedOn("SWI69-12345"))
        // Confirmed by a driver after several days (MG4Radio #7): that revision only
        assertTrue(RadioDashUpdater.validatedOn("SWI165-29176-1100R11"))
    }

    @Test fun notValidatedFirmwares() {
        for (fw in listOf("SWI131-1-R27", "SWI132-1-R43", "SWI173-1", "SWI181-1")) assertFalse(fw, RadioDashUpdater.validatedOn(fw, "1.6.5-beta.25", true))
        assertFalse(RadioDashUpdater.validatedOn("SWI165-1-R67"))
        assertFalse(RadioDashUpdater.validatedOn("SWI165-29176-1100R12"))
        assertFalse(RadioDashUpdater.validatedOn("SWI165-29176"))
        assertFalse(RadioDashUpdater.validatedOn(null))
        assertFalse(RadioDashUpdater.validatedOn("?"))
        // Not SWI690 or another name starting the same way
        assertFalse(RadioDashUpdater.validatedOn("SWI690-1-R70"))
    }

    /** SWI68 and SWI133 (MG4Radio #30): from the first Radio Dash that takes the place of their radio on. */
    @Test fun otherRadioAppFromTheBridgeOn() {
        for (fw in listOf("SWI68-29958-1300R46", "SWI68-29958-1300R73", "SWI133-29958-1300R36")) {
            for (v in listOf("1.6.5-beta.20", "1.6.5-beta.25", "1.6.5", "1.7.0")) for (beta in listOf(true, false)) assertTrue("$fw $v", RadioDashUpdater.validatedOn(fw, v, beta))
            for (v in listOf("1.6.4", "1.6.5-beta.19", "1.6.5-beta.2")) for (beta in listOf(true, false)) assertFalse("$fw $v", RadioDashUpdater.validatedOn(fw, v, beta))
            // Not looked up yet: the latest beta is new enough, the latest stable is not
            assertTrue(fw, RadioDashUpdater.validatedOn(fw, null, true))
            assertFalse(fw, RadioDashUpdater.validatedOn(fw, null, false))
        }
        // The others: any version, as before
        for (fw in listOf("SWI69-1-R45", "SWI165-29176-1100R11")) for (v in listOf(null, "1.6.4")) assertTrue(RadioDashUpdater.validatedOn(fw, v, false))
    }

    /** What the daily check announces, and on which cars it asks GitHub. */
    @Test fun announcedOnlyWhereValidated() {
        fun r(v: String) = app.mg4dash.system.Updater.Release(v, "u", 0L, "")
        fun offered(fw: String, installed: Boolean, v: String) = app.mg4dash.ui.UpdatePrompt.offered(RadioDashUpdater.validatedOn(fw), installed,
            { RadioDashUpdater.validatedOn(fw, it, false) }) { r(v) }?.version
        org.junit.Assert.assertNull(offered("SWI68-1-R46", false, "1.6.4"))
        org.junit.Assert.assertEquals("1.6.5", offered("SWI68-1-R46", false, "1.6.5"))
        org.junit.Assert.assertEquals("1.6.4", offered("SWI68-1-R46", true, "1.6.4"))
        org.junit.Assert.assertEquals("1.6.4", offered("SWI69-1-R45", false, "1.6.4"))
        app.mg4dash.ui.UpdatePrompt.offered(false, false, { true }) { throw AssertionError("asked for nothing") }
    }

    @Test fun oneConfirmedRevisionAddedInOneLine() {
        val tested = listOf("SWI69", "SWI133 R30")
        assertTrue(RadioDashUpdater.validatedOn("SWI133-29958-1300R30", tested))
        assertTrue(RadioDashUpdater.validatedOn("swi133-1-r30", tested))
        assertTrue(RadioDashUpdater.validatedOn("SWI69-29958-1300R70", tested))
        // Another revision of the same generation is not confirmed
        assertFalse(RadioDashUpdater.validatedOn("SWI133-29958-1300R31", tested))
        assertFalse(RadioDashUpdater.validatedOn("SWI133-29958", tested))
        assertFalse(RadioDashUpdater.validatedOn("SWI68-29958-1300R30", tested))
    }
}
