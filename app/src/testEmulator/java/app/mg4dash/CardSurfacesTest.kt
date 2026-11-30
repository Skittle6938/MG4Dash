package app.mg4dash

import android.content.Context
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import app.mg4dash.ui.EmbeddedApp
import app.mg4dash.ui.ProjectionTileCard
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Cards sharing a place (30/11): a hidden card's SurfaceView is hidden with it, since on Android 9 it follows only its
 * own visibility and its surface came through the card shown at the same place (App and Android Auto cards, #158).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CardSurfacesTest {
    private val c: Context get() = RuntimeEnvironment.getApplication()

    private fun surfaces(v: View): List<SurfaceView> = when (v) {
        is SurfaceView -> listOf(v)
        is android.view.ViewGroup -> (0 until v.childCount).flatMap { surfaces(v.getChildAt(it)) }
        else -> emptyList()
    }

    /**
     * The App and Web app cards: the ActivityView's SurfaceView moved off the screen while hidden, its surface kept
     * (the app's sound goes on), and back in place when shown.
     */
    @Test fun embeddedAppSurfaceFollowsItsCard() {
        val av = FrameLayout(c).apply { addView(SurfaceView(c)) }
        val sv = av.getChildAt(0)
        EmbeddedApp.surfaceShown(av, false)
        assertEquals(EmbeddedApp.AWAY_PX, sv.translationX, 0f)
        assertEquals("never hidden: its surface stays", View.VISIBLE, sv.visibility)
        EmbeddedApp.surfaceShown(av, true)
        assertEquals(0f, sv.translationX, 0f)
        EmbeddedApp.surfaceShown(FrameLayout(c), false)   // no surface: nothing to do, no crash
    }

    /** The Android Auto card: its surface hidden with the card, back when shown. */
    @Test fun androidAutoCardSurfaceFollowsTheCard() {
        val card = ProjectionTileCard(c)
        val sv = surfaces(card).single()
        card.shown(false)
        assertEquals(View.INVISIBLE, sv.visibility)
        card.shown(true)
        assertEquals(View.VISIBLE, sv.visibility)
        card.shown(false)
    }
}
