package app.mg4dash

import android.content.Context
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.settings.ProfileWindow
import app.mg4dash.settings.ProfileManager
import app.mg4dash.system.Profiles
import app.mg4dash.ui.SwitchView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowBluetoothDevice
import java.util.concurrent.TimeUnit

/** Profiles, step 10: the menu of the Settings banner and the New profile window. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ProfileWindowTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private fun idle() = repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }

    @Before fun clean() {
        listOf("mg4launcher", "mg4_sound_triggers", Profiles.FILE).forEach { ctx.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        ctx.getSharedPreferences("mg4launcher", Context.MODE_PRIVATE).edit().putBoolean("vertical_dock", true).commit()
    }

    private fun texts(v: View, out: MutableList<TextView> = mutableListOf()): List<TextView> {
        if (v is TextView) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) texts(v.getChildAt(i), out)
        return out
    }

    private fun descendants(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(descendants(v.getChildAt(i)))
    }

    private fun row(root: View, text: String) = generateSequence<View>(texts(root).first { it.text.toString() == text }) { it.parent as? View }
        .first { it.isClickable }

    @Test fun bannerShowsTheCurrentProfile() {
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get(); idle()
        assertTrue(texts(a.window.decorView).any { it.text.toString().startsWith("Profil : Principal") })
        // Shared settings marked
        assertTrue(texts(a.window.decorView).any { it.text.toString() == "Tous les profils" })
    }

    @Test fun selectingAndEditingAnotherProfileOnlyWritesWhenExplicitlyApplied() {
        val target = Profiles.create(ctx, "Hiver", false).first!!
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get()
        val category = app.mg4dash.system.ProfileCategory.DRIVING
        app.mg4dash.settings.ProfileManager(a) {}.show(); idle()
        val manager = ShadowDialog.getLatestDialog()
        row(manager.window!!.decorView, "Hiver").performClick()
        assertEquals("p1", Profiles.current(ctx).id)
        row(manager.window!!.decorView, a.getString(category.title)).performClick()
        val edit = ShadowDialog.getLatestDialog()
        row(edit.window!!.decorView, a.getString(R.string.dv_mode)).performClick()
        val pick = ShadowDialog.getLatestDialog()
        row(pick.window!!.decorView, a.getString(R.string.dm_eco)).performClick()
        assertTrue(Profiles.values(ctx, target.id, category).isEmpty())
        row(edit.window!!.decorView, a.getString(R.string.pf_save)).performClick()
        assertEquals(2, Profiles.values(ctx, target.id, category)[app.mg4dash.system.PresetField.MODE])
        assertFalse(Profiles.enabled(ctx, target.id, category))
        assertEquals("p1", Profiles.current(ctx).id)
        row(manager.window!!.decorView, a.getString(R.string.pf_activate)).performClick()
        assertEquals(target.id, Profiles.current(ctx).id)
    }

    @Test fun renameInPlaceValidatesTheNameAndKeepsTheSelectedProfileInactive() {
        val target = Profiles.create(ctx, "Hiver", false, "AA:BB").first!!
        Profiles.setPhone(ctx, target.id, target.phone, false)
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get()
        ProfileManager(a) {}.show(); idle()
        val manager = ShadowDialog.getLatestDialog()
        val root = manager.window!!.decorView
        row(root, "Hiver").performClick()
        fun edit(old: String): EditText {
            descendants(root).first { it.contentDescription == a.getString(R.string.pf_rename, old) }.performClick()
            return texts(root).filterIsInstance<EditText>().single()
        }
        val field = edit("Hiver")
        assertTrue(descendants(root).any { it is app.mg4dash.ui.CarKeyboard })
        field.setText("Principal")
        row(root, a.getString(R.string.pf_save)).performClick()
        assertNotNull(field.error)
        field.setText("Montagne")
        field.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE)
        assertTrue(manager.isShowing)
        assertFalse(descendants(root).any { it is app.mg4dash.ui.CarKeyboard })
        assertEquals(2, texts(root).count { it.text.toString() == "Montagne" })
        edit("Montagne").setText("Annulé")
        row(root, a.getString(R.string.cancel)).performClick()
        assertEquals(target.copy(name = "Montagne", phoneEnabled = false), Profiles.list(ctx).last())
        assertEquals("p1", Profiles.current(ctx).id)
    }

    @Test fun thePhoneRowChoosesChangesPausesAndRestoresAnAssociation() {
        val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
        val first = ShadowBluetoothDevice.newInstance("00:11:22:33:44:55")
        val second = ShadowBluetoothDevice.newInstance("00:11:22:33:44:66")
        shadowOf(first).setName("Téléphone A"); shadowOf(second).setName("Téléphone B")
        shadowOf(adapter).setBondedDevices(setOf(first, second))
        val id = Profiles.create(ctx, "Hiver", false).first!!.id
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get()
        ProfileManager(a) {}.show(); idle()
        val root = ShadowDialog.getLatestDialog().window!!.decorView
        row(root, "Hiver").performClick()
        val title = a.getString(R.string.pf_phone)
        fun switch() = descendants(row(root, title)).filterIsInstance<SwitchView>().single()
        fun pick(label: String) = row(ShadowDialog.getLatestDialog().window!!.decorView, label).performClick()
        fun profile() = Profiles.list(ctx).single { it.id == id }
        assertTrue(texts(root).indexOfFirst { it.text == a.getString(R.string.pf_comfort) } < texts(root).indexOfFirst { it.text == title })
        switch().performClick()
        ShadowDialog.getLatestDialog().dismiss()
        assertFalse(switch().on)
        switch().performClick(); pick("Téléphone A")
        assertEquals(first.address, profile().phone); assertTrue(switch().on)
        switch().performClick()
        assertFalse(profile().phoneEnabled); assertEquals(first.address, profile().phone)
        row(root, title).performClick(); pick("Téléphone B")
        assertEquals(second.address, profile().phone); assertFalse(switch().on)
        switch().performClick()
        assertTrue(profile().phoneEnabled); assertEquals(second.address, profile().phone)
        row(root, title).performClick(); pick(a.getString(R.string.pf_phone_none))
        assertEquals(null, profile().phone); assertFalse(switch().on)
        assertEquals("p1", Profiles.current(ctx).id)
    }

    /** A finger starts on a clickable choice, moves the list, and reaches the last item inside the window. */
    private fun swipeToLast(root: View, last: View) {
        root.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(430, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1000, 430)
        val scroll = generateSequence<View>(last) { it.parent as? View }.filterIsInstance<ScrollView>().first()
        assertTrue("the fixture must overflow", scroll.canScrollVertically(1))
        val start = scroll.height - 12f
        repeat(5) {
            val t = android.os.SystemClock.uptimeMillis()
            fun touch(action: Int, y: Float, dt: Long) {
                val e = MotionEvent.obtain(t, t + dt, action, scroll.width * 0.4f, y, 0)
                scroll.dispatchTouchEvent(e); e.recycle()
            }
            touch(MotionEvent.ACTION_DOWN, start, 0)
            for (i in 1..8) touch(MotionEvent.ACTION_MOVE, start - (start - 12) * i / 8, i * 24L)
            touch(MotionEvent.ACTION_UP, 12f, 240)
        }
        assertTrue("the swipe moved the list", scroll.scrollY > 0)
        val bounds = android.graphics.Rect()
        val sizes = generateSequence(last) { it.parent as? View }.joinToString { "${it.javaClass.simpleName}[${it.top}..${it.bottom},y=${it.scrollY}]" }
        assertTrue("the last choice is visible: $sizes", last.getGlobalVisibleRect(bounds))
        assertEquals("the whole choice fits", last.height, bounds.height())
    }

    @Test fun shortDrivingEditorAndItsModePickerScrollByTouchWithSaveInReach() {
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get()
        ProfileManager(a) {}.show(); idle()
        row(ShadowDialog.getLatestDialog().window!!.decorView, a.getString(R.string.pf_driving)).performClick()
        idle()
        val editor = ShadowDialog.getLatestDialog().window!!.decorView
        val last = row(editor, a.getString(R.string.vh_brake))
        swipeToLast(editor, last)
        assertTrue(row(editor, a.getString(R.string.pf_save)).getGlobalVisibleRect(android.graphics.Rect()))
        row(editor, a.getString(R.string.dv_mode)).performClick()
        idle()
        val picker = ShadowDialog.getLatestDialog().window!!.decorView
        val custom = row(picker, app.mg4dash.car.VehicleState.driveModeLabel(7))
        swipeToLast(picker, custom)
        custom.performClick()
        row(editor, a.getString(R.string.pf_save)).performClick()
        assertEquals(7, Profiles.values(ctx, "p1", app.mg4dash.system.ProfileCategory.DRIVING)[app.mg4dash.system.PresetField.MODE])
    }

    @Test fun newProfileWindow() {
        val a = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java).setup().get(); idle()
        var switched = 0
        ProfileWindow.create(a) { switched++ }
        idle()
        val d = ShadowDialog.getLatestDialog() as android.app.AlertDialog
        val name = texts(d.window!!.decorView).filterIsInstance<EditText>().first()
        // Empty: refused, the window stays
        texts(d.window!!.decorView).first { it.text.toString() == a.getString(app.mg4dash.R.string.pf_save) }.performClick(); idle()
        assertTrue(d.isShowing)
        assertTrue(texts(d.window!!.decorView).any { it.text.toString() == "Donnez un nom au profil." })
        // The same name as another: refused
        name.setText("principal"); texts(d.window!!.decorView).first { it.text.toString() == a.getString(app.mg4dash.R.string.pf_save) }.performClick(); idle()
        assertTrue(d.isShowing)
        // Creating a profile selects it for editing. Only explicit activation changes the driver.
        name.setText("Sophie"); texts(d.window!!.decorView).first { it.text.toString() == a.getString(app.mg4dash.R.string.pf_save) }.performClick(); idle()
        assertTrue(!d.isShowing)
        assertEquals("Principal", Profiles.current(ctx).name)
        assertTrue(Profiles.list(ctx).any { it.name == "Sophie" })
        assertEquals(1, switched)
    }
}
