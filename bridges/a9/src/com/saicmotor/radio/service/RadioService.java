package com.saicmotor.radio.service;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;

import com.saicmotor.common.CommandParcelable;

import java.util.ArrayDeque;

import app.mg4dash.radio.bridge.BridgeProtocol;

/**
 * Lightweight A9 `com.saicmotor.IRadioService` (`com.android.car.radio.service.IRadioManager`) bridge.
 * Never touches the hardware tuner; relays only genuine radio-start `CommandParcelable` events
 * (`0x8001` / `0x8005`, ignoring CarPlay/Android Auto screen status `0x4014` and muted source `0x8006`)
 * and `IRadioManager` playback/focus/mute transactions (`MG4Link`, launcher, SystemUI) to MG4Dash's
 * `RadioBridgeService`.
 */
public final class RadioService extends Service {
    private static final String TAG = "MG4RadioServiceBridge";
    private static final String DESCRIPTOR = "com.android.car.radio.service.IRadioManager";

    // SAIC ModeManager CommandParcelable event codes (SWI69 RadioService.onStartCommand)
    private static final int EVENT_START_RADIO = 0x8001;
    private static final int EVENT_RESUME_RADIO = 0x8005;

    // Exact IRadioManager$Stub AIDL transaction codes (verified on SWI69 Radio_eh32_ll)
    private static final int TX_MUTE = 9;                    // boolean mute(boolean)
    private static final int TX_IS_MUTE = 10;                // boolean isMute()
    private static final int TX_UNMUTE = 11;                 // boolean unMute()
    private static final int TX_IS_MUTED = 12;               // boolean isMuted()
    private static final int TX_HAS_FOCUS = 18;              // boolean hasFocus()
    private static final int TX_ON_MEDIA_SESSION_PLAY = 30;  // void onMediaSessionPlay()
    private static final int TX_ON_MEDIA_SESSION_PAUSE = 31; // void onMediaSessionPause()
    private static final int TX_RESUME_RADIO_PLAYING = 47;   // void resumeRadioPlaying()

    private static final long RETRY_MS = 5_000L;
    private static final long PENDING_TTL_MS = 10_000L;

    private final Object bindLock = new Object();
    private HandlerThread workerThread;
    private volatile Handler worker;
    private volatile IBinder bridge;
    private boolean bound;
    private volatile boolean lastPlaying;
    private volatile boolean lastHasFocus;
    private final ArrayDeque<PendingCmd> pending = new ArrayDeque<PendingCmd>();

    private static final class PendingCmd {
        final String cmd;
        final long atMs;
        PendingCmd(String cmd, long atMs) { this.cmd = cmd; this.atMs = atMs; }
    }

    private final Binder eventsBinder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(BridgeProtocol.EVENTS_DESCRIPTOR);
                return true;
            }
            if (code != BridgeProtocol.EVENT) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(BridgeProtocol.EVENTS_DESCRIPTOR);
            if (!sameKey(Binder.getCallingUid())) throw new SecurityException("caller key mismatch");
            final String ev = data.readString();
            final Bundle args = data.readBundle(RadioService.class.getClassLoader());
            if (BridgeProtocol.EV_STATION.equals(ev) && args != null) {
                updateCachedState(args);
            }
            return true;
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, final IBinder service) {
            Handler h = worker;
            if (h == null) return;
            h.post(new Runnable() {
                @Override public void run() {
                    bridge = service;
                    hello(service);
                    fetchStateSync(service);
                    flushPending(service);
                }
            });
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            bridge = null;
            lastPlaying = false;
            lastHasFocus = false;
        }

        @Override public void onBindingDied(ComponentName name) {
            bridge = null;
            lastPlaying = false;
            lastHasFocus = false;
            unbindSafe();
            scheduleBind();
        }

        @Override public void onNullBinding(ComponentName name) {
            bridge = null;
            lastPlaying = false;
            lastHasFocus = false;
            unbindSafe();
            scheduleBind();
        }
    };

    private final Binder stub = new Binder() {
        @Override public String getInterfaceDescriptor() { return DESCRIPTOR; }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(DESCRIPTOR);
                return true;
            }
            if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) {
                return super.onTransact(code, data, reply, flags);
            }
            try { data.enforceInterface(DESCRIPTOR); } catch (SecurityException ignored) {}
            switch (code) {
                case TX_MUTE: {
                    boolean muteReq = data.readInt() != 0;
                    relayCommandAsync(muteReq ? BridgeProtocol.CMD_PAUSE : BridgeProtocol.CMD_PLAY);
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(muteReq ? 1 : 0);
                    }
                    return true;
                }
                case TX_UNMUTE: {
                    relayCommandAsync(BridgeProtocol.CMD_PLAY);
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(1);
                    }
                    return true;
                }
                case TX_IS_MUTE:
                case TX_IS_MUTED: {
                    ensureBound();
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(lastPlaying ? 0 : 1);
                    }
                    return true;
                }
                case TX_HAS_FOCUS: {
                    ensureBound();
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(lastHasFocus ? 1 : 0);
                    }
                    return true;
                }
                case TX_ON_MEDIA_SESSION_PLAY:
                case TX_RESUME_RADIO_PLAYING: {
                    relayCommandAsync(BridgeProtocol.CMD_PLAY);
                    if (reply != null) reply.writeNoException();
                    return true;
                }
                case TX_ON_MEDIA_SESSION_PAUSE: {
                    relayCommandAsync(BridgeProtocol.CMD_PAUSE);
                    if (reply != null) reply.writeNoException();
                    return true;
                }
                default: {
                    if (reply != null) {
                        reply.writeNoException();
                        reply.writeInt(0);
                    }
                    return true;
                }
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        workerThread = new HandlerThread("mg4-a9-iradio");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        bindBridge();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("command")) {
            try {
                intent.setExtrasClassLoader(CommandParcelable.class.getClassLoader());
                CommandParcelable cmd = intent.getParcelableExtra("command");
                if (cmd != null) {
                    int ev = cmd.getEvent();
                    if (ev == EVENT_START_RADIO || ev == EVENT_RESUME_RADIO) {
                        Log.i(TAG, "onStartCommand: relaying play for event=0x" + Integer.toHexString(ev));
                        relayCommandAsync(BridgeProtocol.CMD_PLAY);
                    } else {
                        Log.i(TAG, "onStartCommand: ignoring event=0x" + Integer.toHexString(ev));
                    }
                } else {
                    Log.w(TAG, "onStartCommand: null CommandParcelable");
                }
            } catch (Throwable t) {
                Log.w(TAG, "onStartCommand: command parse failed: " + t.getMessage());
            }
        }
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) {
        bindBridge();
        return stub;
    }

    @Override public void onDestroy() {
        unbindSafe();
        bridge = null;
        lastPlaying = false;
        lastHasFocus = false;
        worker = null;
        if (workerThread != null) {
            workerThread.quitSafely();
            workerThread = null;
        }
        super.onDestroy();
    }

    private void ensureBound() {
        if (bridge == null) bindBridge();
    }

    private void bindBridge() {
        boolean needSchedule = false;
        synchronized (bindLock) {
            if (bound) return;
            Intent i = new Intent().setClassName(BridgeProtocol.DASH_PACKAGE, BridgeProtocol.SERVICE_CLASS);
            try {
                bound = getApplicationContext().bindService(i, conn, Context.BIND_AUTO_CREATE);
            } catch (Throwable ignored) {
                bound = false;
            }
            needSchedule = !bound;
        }
        if (needSchedule) scheduleBind();
    }

    private void scheduleBind() {
        Handler h = worker;
        if (h != null) {
            h.postDelayed(new Runnable() {
                @Override public void run() { bindBridge(); }
            }, RETRY_MS);
        }
    }

    private void unbindSafe() {
        synchronized (bindLock) {
            if (!bound) return;
            try { getApplicationContext().unbindService(conn); } catch (IllegalArgumentException ignored) {}
            bound = false;
        }
    }

    private void updateCachedState(Bundle b) {
        if (b == null) return;
        lastPlaying = b.getInt(BridgeProtocol.STATE_KEY, BridgeProtocol.STATE_STOPPED) == BridgeProtocol.STATE_PLAYING;
        lastHasFocus = b.getBoolean(BridgeProtocol.SOURCE, false);
    }

    private void hello(IBinder b) {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
            d.writeInt(BridgeProtocol.VERSION);
            d.writeStrongBinder(eventsBinder);
            b.transact(BridgeProtocol.HELLO, d, r, 0);
            r.readException();
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    private void fetchStateSync(IBinder b) {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
            b.transact(BridgeProtocol.STATE, d, r, 0);
            r.readException();
            Bundle st = r.readBundle(RadioService.class.getClassLoader());
            if (st != null) updateCachedState(st);
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    private void relayCommandAsync(final String cmd) {
        Handler h = worker;
        if (h == null) return;
        h.post(new Runnable() {
            @Override public void run() {
                IBinder b = bridge;
                if (b == null) {
                    if (pending.size() >= 8) pending.pollFirst();
                    pending.addLast(new PendingCmd(cmd, SystemClock.elapsedRealtime()));
                    bindBridge();
                    return;
                }
                transactCmd(b, cmd);
            }
        });
    }

    private void flushPending(IBinder b) {
        long now = SystemClock.elapsedRealtime();
        PendingCmd c;
        while ((c = pending.pollFirst()) != null) {
            if (now - c.atMs <= PENDING_TTL_MS) transactCmd(b, c.cmd);
        }
    }

    private void transactCmd(IBinder b, String cmd) {
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
            d.writeString(cmd);
            d.writeBundle(new Bundle());
            b.transact(BridgeProtocol.COMMAND, d, r, 0);
            r.readException();
        } catch (Throwable ignored) {
        } finally {
            d.recycle();
            r.recycle();
        }
    }

    private boolean sameKey(int uid) {
        return uid == Process.myUid()
                || getPackageManager().checkSignatures(uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH;
    }
}
