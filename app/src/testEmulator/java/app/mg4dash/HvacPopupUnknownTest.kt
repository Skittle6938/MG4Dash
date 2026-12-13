package app.mg4dash

import app.mg4dash.system.HvacPopupOverlay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 13/12: SystemUI unreadable at a cold start is unknown, never "does not fit" (which switched the climate popup off). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class HvacPopupUnknownTest {
    private val c get() = RuntimeEnvironment.getApplication()

    @After fun forget() { HvacPopupOverlay.readForTest = null }

    @Test fun unreadableIsUnknownThenReadAgain() {
        HvacPopupOverlay.readForTest = { throw IllegalStateException("SystemUI not ready") }
        assertNull(HvacPopupOverlay.fitsOrNull(c))
        assertFalse("the layout counts unknown as not hidden", HvacPopupOverlay.fits(c))
        HvacPopupOverlay.readForTest = { true }
        assertEquals("read again, not kept", true, HvacPopupOverlay.fitsOrNull(c))
        HvacPopupOverlay.readForTest = { false }
        assertEquals(false, HvacPopupOverlay.fitsOrNull(c))
    }
}
