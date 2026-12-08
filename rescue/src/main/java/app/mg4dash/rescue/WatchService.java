package app.mg4dash.rescue;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.util.Log;

/**
 * 08/12: MG4Dash, the home (not in maintenance), binds here and hands a token of its process. Its process dying (a
 * crash, or Android killing it for not answering, which also makes Android forget the home and show its chooser) is
 * seen at once: the check runs without waiting for the 5 min watch. No foreground service, nothing written: only the
 * link, while MG4Dash keeps it.
 */
public class WatchService extends Service {
    static final String TAG = RescueService.TAG;
    /** MG4Dash hands its token / takes it back (maintenance). */
    static final int WATCH = IBinder.FIRST_CALL_TRANSACTION, RELEASE = IBinder.FIRST_CALL_TRANSACTION + 1;
    static final String DESCRIPTOR = "app.mg4dash.rescue.Watch";

    private static final Object lock = new Object();
    /** A death the rescue causes itself (its stop, its recompilation) until then (elapsed time): not checked. */
    static final long EXPECTED_MS = 15_000;
    private static volatile long expectedUntil = 0;
    /** MG4Dash replaced this recently (an install kills it): the update's own handling, not a death to check. */
    static final long INSTALL_MS = 30_000;
    private static IBinder token;
    private static IBinder.DeathRecipient recipient;

    private final Binder binder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code != WATCH && code != RELEASE) return super.onTransact(code, data, reply, flags);
            // MG4Dash and the rescue share the system uid: nobody else
            if (Binder.getCallingUid() != Process.myUid()) return false;
            data.enforceInterface(DESCRIPTOR);
            if (code == WATCH) watch(getApplicationContext(), data.readStrongBinder());
            else release();
            if (reply != null) reply.writeNoException();
            return true;
        }
    };

    @Override public IBinder onBind(Intent intent) {
        // #196: a rescue updated since the boot gets its stars' ear at MG4Dash's bind, not only at the next boot
        StarService.start(this);
        return binder;
    }

    /** The token of MG4Dash's process watched (the earlier one let go). */
    static void watch(Context context, IBinder t) {
        if (t == null) return;
        synchronized (lock) {
            if (t == token) return;
            unlink();
            IBinder.DeathRecipient r = () -> died(context, t);
            try { t.linkToDeath(r, 0); }
            catch (RemoteException e) { Log.w(TAG, "watch: MG4Dash already gone"); checkNow(context); return; }
            token = t; recipient = r;
        }
        Log.i(TAG, "watch: MG4Dash's process watched");
    }

    /** The rescue is about to stop MG4Dash itself. */
    static void expectDeath() { expectedUntil = android.os.SystemClock.elapsedRealtime() + EXPECTED_MS; }

    /** MG4Dash in maintenance (or not the home), or about to stop on purpose: no longer watched. */
    static void release() {
        synchronized (lock) { unlink(); }
        Log.i(TAG, "watch: MG4Dash's process no longer watched");
    }

    private static void unlink() {
        if (token != null && recipient != null) {
            try { token.unlinkToDeath(recipient, 0); } catch (Exception ignored) { }
        }
        token = null; recipient = null;
    }

    /** MG4Dash's process died: the check at once (its own conditions: the home, not in maintenance, the limits). */
    static void died(Context context, IBinder t) {
        synchronized (lock) {
            // Released (maintenance) or an earlier process's token: nothing
            if (t != token) return;
            token = null; recipient = null;
        }
        if (android.os.SystemClock.elapsedRealtime() < expectedUntil) { Log.i(TAG, "watch: MG4Dash stopped by the rescue itself"); return; }
        if (justInstalled(context)) { Log.i(TAG, "watch: MG4Dash stopped by its install"); return; }
        Log.w(TAG, "watch: MG4Dash's process died: checked now");
        checkNow(context);
    }

    private static void checkNow(Context context) {
        try {
            context.startForegroundService(new Intent(context, RescueService.class)
                    .putExtra("mode", RescueService.MODE_DIED).putExtra("delay_ms", 0L));
        } catch (Exception e) { Log.w(TAG, "died: " + e.getMessage()); }
    }

    private static boolean justInstalled(Context context) {
        try {
            long t = context.getPackageManager().getPackageInfo("app.mg4dash", 0).lastUpdateTime;
            return System.currentTimeMillis() - t < INSTALL_MS;
        } catch (Exception e) { return false; }
    }

    /** For the tests. */
    static void resetForTests() { synchronized (lock) { unlink(); } expectedUntil = 0; }

    /** For the tests. */
    static boolean watching() { synchronized (lock) { return token != null; } }
}
