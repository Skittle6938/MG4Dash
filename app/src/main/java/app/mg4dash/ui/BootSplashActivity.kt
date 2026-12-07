package app.mg4dash.ui

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserManager
import android.view.View

/**
 * Startup screen, instead of Android's "Phone is starting".
 *
 * As long as the session is not unlocked (file-based encryption), Android only shows
 * "directBootAware" home screens: this one (priority −1, above Android's waiting screen at
 * −1000 but below MG4Dash home at 0, which stays the normal home). It reads nothing from
 * encrypted storage: it animates, then opens MG4Dash home as soon as unlocked.
 */
class BootSplashActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var done = false

    private val unlocked = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { openHome() }
    }

    /** Safety net: the state is also checked every second. */
    private val poll = object : Runnable {
        override fun run() { if (isUnlocked()) openHome() else handler.postDelayed(this, 1000) }
    }

    private fun isUnlocked() = try { (getSystemService(Context.USER_SERVICE) as UserManager).isUserUnlocked } catch (_: Throwable) { true }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Already unlocked (home requested later): directly MG4Dash home
        if (isUnlocked()) { openHome(); return }
        // The last profile's own picture (images-fond): alone, filling the screen; else MG4Dash's animated logo
        val picture = try { app.mg4dash.system.Backgrounds.splash(this)?.let { android.graphics.BitmapFactory.decodeFile(it.absolutePath) } } catch (_: Throwable) { null }
        val v = if (picture != null) android.widget.ImageView(this).apply {
            setImageBitmap(picture); scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; setBackgroundColor(android.graphics.Color.BLACK)
        } else SplashView(this).apply {
            version = try { packageManager.getPackageInfo(packageName, 0).versionName.substringBefore('-') } catch (_: Throwable) { "" }
        }
        setContentView(v)
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        (v as? SplashView)?.start()
        try { registerReceiver(unlocked, IntentFilter(Intent.ACTION_USER_UNLOCKED)) } catch (_: Throwable) {}
        handler.postDelayed(poll, 1000)
    }

    private fun openHome() {
        if (done) return
        done = true
        handler.removeCallbacks(poll)
        val main = ComponentName(this, "app.mg4dash.MainActivity")
        // Only a refusal counts (absent, disabled, not allowed), never a delay: a slow start or unlock is a healthy car.
        // Anything else (nothing shown, a freeze, a loop) is MG4Dash Rescue's alone, the one that puts SAIC home back
        val opened = try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(main)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            true
        } catch (e: Throwable) { app.mg4dash.system.Log.w("BootSplash", "MG4Dash home not opened: ${e.message}"); false }
        val maintenance = try { app.mg4dash.system.Maintenance.on(this) } catch (_: Throwable) { false }
        if (fallsBackToStock(opened, maintenance)) {
            // #193: this black screen was left as the home; SAIC home instead, as the crash guard does
            app.mg4dash.system.Log.w("BootSplash", "MG4Dash home could not open: SAIC home back")
            try { app.mg4dash.system.HomeSwitcher.switchToStock(applicationContext, auto = true) } catch (_: Throwable) {}
        }
        finish()
    }

    companion object {
        /** SAIC home put back when MG4Dash home could not be opened, never in maintenance mode (SAIC home already). */
        internal fun fallsBackToStock(opened: Boolean, maintenance: Boolean): Boolean = !opened && !maintenance
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(poll)
        try { unregisterReceiver(unlocked) } catch (_: Throwable) {}
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {}
}
