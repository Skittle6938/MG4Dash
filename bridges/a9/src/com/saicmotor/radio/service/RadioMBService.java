package com.saicmotor.radio.service;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.service.media.MediaBrowserService;

import java.util.Collections;
import java.util.List;

import app.mg4dash.radio.bridge.BridgeProtocol;

/**
 * Lightweight A9 MediaBrowserService relay.
 * Never opens the hardware tuner; mirrors MG4Dash's integrated RadioEngine via RadioBridgeService
 * and forwards steering wheel / launcher / SystemUI commands straight to MG4Dash.
 */
public final class RadioMBService extends MediaBrowserService {
    private static final long RETRY_MS = 5_000L;
    private static final long ACTIONS = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
            | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
            | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_FAST_FORWARD
            | PlaybackState.ACTION_REWIND;

    private HandlerThread workerThread;
    private Handler worker;
    private MediaSession session;
    private volatile IBinder bridge;
    private boolean bound;
    private volatile Bundle lastStation = new Bundle();
    private volatile Bitmap lastLogo;

    private final Binder eventsBinder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(BridgeProtocol.EVENTS_DESCRIPTOR); return true; }
            if (code != BridgeProtocol.EVENT) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(BridgeProtocol.EVENTS_DESCRIPTOR);
            if (!sameKey(Binder.getCallingUid())) throw new SecurityException("caller key mismatch");
            final String ev = data.readString();
            final Bundle args = data.readBundle(RadioMBService.class.getClassLoader());
            worker.post(new Runnable() {
                @Override public void run() {
                    if (BridgeProtocol.EV_STATION.equals(ev) && args != null) {
                        lastStation = args;
                        publish();
                    } else if (BridgeProtocol.EV_LOGO.equals(ev)) {
                        fetchLogo();
                        publish();
                    }
                }
            });
            return true;
        }
    };

    private final ServiceConnection conn = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, final IBinder service) {
            worker.post(new Runnable() {
                @Override public void run() {
                    bridge = service;
                    hello();
                    fetchState();
                    fetchLogo();
                    publish();
                }
            });
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            bridge = null;
        }

        @Override public void onBindingDied(ComponentName name) {
            bridge = null;
            unbindSafe();
            scheduleBind();
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        workerThread = new HandlerThread("mg4-a9-mbs");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        session = new MediaSession(this, "MG4DashA9RadioBridge");
        Bundle extras = new Bundle();
        extras.putBoolean("radiodash.set_band", true);
        session.setExtras(extras);
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { sendCmd(BridgeProtocol.CMD_PLAY, null); }
            @Override public void onPause() { sendCmd(BridgeProtocol.CMD_PAUSE, null); }
            @Override public void onSkipToNext() { sendCmd(BridgeProtocol.CMD_NEXT, null); }
            @Override public void onSkipToPrevious() { sendCmd(BridgeProtocol.CMD_PREVIOUS, null); }
            @Override public void onFastForward() {
                Bundle b = new Bundle();
                b.putBoolean(BridgeProtocol.FORWARD, true);
                sendCmd(BridgeProtocol.CMD_SEEK, b);
            }
            @Override public void onRewind() {
                Bundle b = new Bundle();
                b.putBoolean(BridgeProtocol.FORWARD, false);
                sendCmd(BridgeProtocol.CMD_SEEK, b);
            }
            @Override public void onCustomAction(String action, Bundle args) {
                if ("__ACTION_SET_BAND__".equals(action) && args != null) {
                    String bandStr = args.getString("band", "FM");
                    int band = "DAB".equalsIgnoreCase(bandStr) ? 4 : "AM".equalsIgnoreCase(bandStr) ? 0 : 1;
                    Bundle b = new Bundle();
                    b.putInt(BridgeProtocol.BAND, band);
                    sendCmd(BridgeProtocol.CMD_SET_BAND, b);
                } else if ("__ACTION_NEXT_SOURCE__".equals(action)) {
                    sendCmd(BridgeProtocol.CMD_SET_BAND, nextBandArgs(1));
                } else if ("__ACTION_PREV_SOURCE__".equals(action)) {
                    sendCmd(BridgeProtocol.CMD_SET_BAND, nextBandArgs(-1));
                }
            }
        });
        session.setActive(true);
        setSessionToken(session.getSessionToken());
        bindBridge();
    }

    private Bundle nextBandArgs(int dir) {
        int cur = lastStation.getInt(BridgeProtocol.BAND, 4);
        int[] bands = lastStation.getIntArray(BridgeProtocol.BANDS);
        if (bands == null || bands.length == 0) bands = new int[]{4, 1};
        int idx = 0;
        for (int i = 0; i < bands.length; i++) if (bands[i] == cur) idx = i;
        int target = bands[(idx + dir + bands.length) % bands.length];
        Bundle b = new Bundle();
        b.putInt(BridgeProtocol.BAND, target);
        return b;
    }

    @Override public BrowserRoot onGetRoot(String clientPackageName, int clientUid, Bundle rootHints) {
        return new BrowserRoot("radio_root", null);
    }

    @Override public void onLoadChildren(String parentId, Result<List<MediaBrowser.MediaItem>> result) {
        result.sendResult(Collections.<MediaBrowser.MediaItem>emptyList());
    }

    @Override public void onDestroy() {
        unbindSafe();
        if (session != null) session.release();
        if (workerThread != null) workerThread.quitSafely();
        super.onDestroy();
    }

    private void bindBridge() {
        if (bound) return;
        Intent i = new Intent().setClassName(BridgeProtocol.DASH_PACKAGE, BridgeProtocol.SERVICE_CLASS);
        try {
            bound = bindService(i, conn, Context.BIND_AUTO_CREATE);
        } catch (Throwable ignored) {
            bound = false;
        }
        if (!bound) scheduleBind();
    }

    private void scheduleBind() {
        if (worker != null) worker.postDelayed(new Runnable() {
            @Override public void run() { bindBridge(); }
        }, RETRY_MS);
    }

    private void unbindSafe() {
        if (!bound) return;
        try { unbindService(conn); } catch (IllegalArgumentException ignored) {}
        bound = false;
    }

    private void hello() {
        IBinder b = bridge;
        if (b == null) return;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
            d.writeInt(BridgeProtocol.VERSION);
            d.writeStrongBinder(eventsBinder);
            b.transact(BridgeProtocol.HELLO, d, r, 0);
            r.readException();
        } catch (Throwable ignored) {}
        finally { d.recycle(); r.recycle(); }
    }

    private void fetchState() {
        IBinder b = bridge;
        if (b == null) return;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
            b.transact(BridgeProtocol.STATE, d, r, 0);
            r.readException();
            Bundle st = r.readBundle(RadioMBService.class.getClassLoader());
            if (st != null) lastStation = st;
        } catch (Throwable ignored) {}
        finally { d.recycle(); r.recycle(); }
    }

    private void fetchLogo() {
        IBinder b = bridge;
        if (b == null) return;
        Parcel d = Parcel.obtain(), r = Parcel.obtain();
        try {
            d.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
            b.transact(BridgeProtocol.LOGO, d, r, 0);
            r.readException();
            lastLogo = r.readInt() != 0 ? Bitmap.CREATOR.createFromParcel(r) : null;
        } catch (Throwable ignored) {}
        finally { d.recycle(); r.recycle(); }
    }

    private void sendCmd(final String name, final Bundle args) {
        if (worker == null) return;
        worker.post(new Runnable() {
            @Override public void run() {
                IBinder b = bridge;
                if (b == null) { bindBridge(); return; }
                Parcel d = Parcel.obtain(), r = Parcel.obtain();
                try {
                    d.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
                    d.writeString(name);
                    d.writeBundle(args != null ? args : new Bundle());
                    b.transact(BridgeProtocol.COMMAND, d, r, 0);
                    r.readException();
                } catch (Throwable ignored) {}
                finally { d.recycle(); r.recycle(); }
            }
        });
    }

    private void publish() {
        if (session == null) return;
        Bundle s = lastStation;
        boolean playing = s.getInt(BridgeProtocol.STATE_KEY, BridgeProtocol.STATE_STOPPED) == BridgeProtocol.STATE_PLAYING;
        session.setPlaybackState(new PlaybackState.Builder()
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, 0L, 1f)
                .setActions(ACTIONS)
                .build());
        int type = s.getInt(BridgeProtocol.TYPE, BridgeProtocol.TYPE_FM);
        String bandLabel = type == BridgeProtocol.TYPE_DAB ? "DAB" : type == BridgeProtocol.TYPE_AM ? "AM" : "FM";
        String title = s.getString(BridgeProtocol.NAME, "");
        String rt = s.getString(BridgeProtocol.RT, "");
        MediaMetadata.Builder mb = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, rt)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, bandLabel)
                .putString("radiodash.art_kind", s.getBoolean(BridgeProtocol.ART_IS_LOGO, true) ? "logo" : "slide");
        Bitmap bmp = lastLogo;
        if (bmp != null && !bmp.isRecycled()) mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, bmp);
        session.setMetadata(mb.build());
    }

    private boolean sameKey(int uid) {
        return uid == Process.myUid()
                || getPackageManager().checkSignatures(uid, Process.myUid()) == PackageManager.SIGNATURE_MATCH;
    }
}
