package app.mg4dash

import app.mg4dash.ui.CallBarRoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The car's call bar kept off the vertical menu bar (#161): its window found in the list, the gap the bar leaves. */
class CallBarRoomTest {
    // As read on the car (SWI69 R45, 01/12): the answered call's bar, the incoming call's banner, MG4Dash
    private val dump = """
        Window #3 Window{c4a9b41 u0 com.saicmotor.btphone}:
            mOwnerUid=1000 mShowToOwnerOnly=false package=com.saicmotor.btphone appop=NONE
            mAttrs={(0,0)(wrapxwrap) vm=0.15 gr=TOP END CENTER sim={adjust=pan} ty=STATUS_BAR_PANEL fmt=TRANSLUCENT or=SCREEN_ORIENTATION_LANDSCAPE
            mViewVisibility=0x0 mHaveFrame=true mObscured=false
            mHasSurface=true isReadyForDisplay()=true mWindowRemovalAllowed=false
            mFrame=[1559,108][1920,288] last=[1559,108][1920,288]
        Window #6 Window{55632a3 u0 com.saicmotor.btphone}:
            mOwnerUid=1000 mShowToOwnerOnly=false package=com.saicmotor.btphone appop=NONE
            mAttrs={(0,0)(fillxwrap) gr=TOP CENTER sim={adjust=pan} ty=SYSTEM_DIALOG fmt=TRANSLUCENT or=SCREEN_ORIENTATION_LANDSCAPE
            mViewVisibility=0x0 mHaveFrame=true mObscured=false
            mHasSurface=true isReadyForDisplay()=true mWindowRemovalAllowed=false
            mFrame=[0,0][1920,403] last=[0,0][1920,403]
        Window #7 Window{ada5247 u0 app.mg4dash/app.mg4dash.MainActivity}:
            package=app.mg4dash appop=NONE
            mAttrs={(0,0)(fillxfill) ty=BASE_APPLICATION
            mViewVisibility=0x0 mHaveFrame=true
            mHasSurface=true isReadyForDisplay()=true
            mFrame=[0,0][1920,720] last=[0,0][1920,720]
    """.trimIndent().lines()

    @Test fun onlyTheAnsweredCallsBarIsFound() {
        val f = CallBarRoom.phoneFrames(dump)
        assertEquals("the banner is left alone", 1, f.size)
        assertEquals(listOf(1559, 108, 1920, 288), f[0].toList())
        assertTrue("hidden", CallBarRoom.phoneFrames(dump.map { it.replace("mViewVisibility=0x0", "mViewVisibility=0x8") }).isEmpty())
    }

    @Test fun theBandCoveredOnTheBar() {
        val right = intArrayOf(1814, 12, 1906, 708)
        val call = intArrayOf(1559, 108, 1920, 288)
        assertEquals(listOf(96, 276), CallBarRoom.band(right, listOf(call))!!.toList())
        assertNull("bar on the left", CallBarRoom.band(intArrayOf(14, 12, 106, 708), listOf(call)))
        assertNull("no call", CallBarRoom.band(right, emptyList()))
        assertNull("the phone's own screen", CallBarRoom.band(right, listOf(intArrayOf(0, 0, 1920, 720))))
    }

    /** Settings stays above the call bar, the others start at its bottom. */
    @Test fun theGapEndsAtTheBandsBottom() {
        val (k, g) = CallBarRoom.gap(space = 690, n = 6, top = 90, bottom = 270)!!
        assertEquals(1, k)
        val icon = (690 - g) / 6f
        assertTrue("Settings above the band", icon <= 90)
        assertEquals("the next icon at the band's bottom", 270f, icon + g, 1.5f)
        assertEquals("band at the very top: none above", 0, CallBarRoom.gap(690, 6, 0, 180)!!.first)
        assertNull(CallBarRoom.gap(690, 0, 90, 270))
    }
}
