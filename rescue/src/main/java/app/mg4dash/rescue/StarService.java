package app.mg4dash.rescue;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

/**
 * #196: the rescue's own ear on the steering wheel, alive from the boot whatever MG4Dash does (#193: MG4Dash may freeze
 * before it binds the rescue). The car reports each key to every receiver registered in code, at once (not one after
 * the other: a frozen MG4Dash never holds it back): both stars held together for 10 s put SAIC home back
 * ([RescueService#MODE_STAR]). Started at boot, by MG4Dash's INIT, by the 5 min crash log alarm and by MG4Dash's bind;
 * a foreground service of minimal importance, nothing written.
 */
public class StarService extends Service {
    static final String TAG = RescueService.TAG;
    /** Sent by the system (uid 1000) for each wheel key: extras keycode, down, longpress. */
    static final String ACTION_KEY = "com.saic.keyevent.hardkey.report";
    /** What the keys' sender must hold: a signature permission of the platform. */
    static final String SENDER_PERMISSION = "android.permission.INJECT_EVENTS";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final StarChord chord = new StarChord();
    private final Runnable check = this::check;

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            onKey(code(i), i.getBooleanExtra("android.intent.extra.hardkey.down", false), i.getBooleanExtra("android.intent.extra.hardkey.longpress", false));
        }
    };

    static int code(Intent i) {
        return i.getIntExtra("android.intent.extra.hardkey.keycode", i.getIntExtra("keycode", i.getIntExtra("keyCode", -1)));
    }

    /** Starts it if it does not run yet (each start of a running one only keeps it). */
    static void start(Context c) {
        try { c.startForegroundService(new Intent(c, StarService.class)); }
        catch (Exception e) { Log.w(TAG, "stars: " + e.getMessage()); }
    }

    @Override public void onCreate() {
        super.onCreate();
        // 1.9.1 review: only a sender holding INJECT_EVENTS (the system, which reports the keys as uid 1000; no other
        // app can hold it) may press the stars for us
        registerReceiver(receiver, new IntentFilter(ACTION_KEY), SENDER_PERMISSION, null);
        Log.i(TAG, "stars: listening (both held " + StarChord.HOLD_MS / 1000 + " s: SAIC home back)");
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("rescue", "MG4Dash Rescue", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, "rescue")
                .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
                .setContentTitle("MG4Dash Rescue").build();
        startForeground(2, n);
        return START_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(check);
        try { unregisterReceiver(receiver); } catch (Exception ignored) { }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    /** A wheel key: the chord's time set again (or cancelled). */
    void onKey(int code, boolean down, boolean longPress) {
        if (StarChord.side(code) < 0) return;
        long now = SystemClock.elapsedRealtime();
        long due = chord.key(code, down, longPress, now);
        handler.removeCallbacks(check);
        if (due >= 0) {
            Log.i(TAG, "stars: both held, SAIC home back in " + (due - now) / 1000 + " s unless released");
            handler.postDelayed(check, Math.max(0, due - now));
        }
    }

    void check() {
        if (!chord.fire(SystemClock.elapsedRealtime())) return;
        Log.w(TAG, "stars: both held " + StarChord.HOLD_MS / 1000 + " s");
        try {
            startForegroundService(new Intent(this, RescueService.class).putExtra("mode", RescueService.MODE_STAR));
        } catch (Exception e) { Log.w(TAG, "stars: " + e.getMessage()); }
    }
}
