package app.mg4dash.ui

import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.LifecycleOwner
import app.mg4dash.car.VehicleState

/** Host shared by standalone PageActivity subclasses and MainActivity's inline PageDeck. */
interface PageHost {
    val activity: AppCompatActivity
    val pageLifecycle: LifecycleOwner
    val kit: Kit
    val header: LinearLayout
    val body: LinearLayout
    val simple: Boolean
    val closedForMaintenance: Boolean
    val textFloor: Float?
    /** Layer behind this page's content for full-page overlays (e.g. VehiclePage headlights/floor). */
    val backdropLayer: ViewGroup? get() = null
    /** Request recreation of this page (e.g. EnergyActivity limitBuilt changed). */
    fun requestRebuild()
}

/** Controller owning the view tree and lifecycle of one top-level page. */
interface PageContent {
    fun buildBody()
    fun render(s: VehicleState)
    fun onResume() {}
    fun onPause() {}
    fun onStop() {}
    fun onDestroy() {}
}
