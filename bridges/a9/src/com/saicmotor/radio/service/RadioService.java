package com.saicmotor.radio.service;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import app.mg4dash.radio.bridge.BridgeProtocol;

/**
 * Neutral stub for `com.saicmotor.IRadioService` (`com.android.car.radio.service.IRadioManager`)
 * so legacy system callers (diag/eol) never crash and never touch the hardware tuner.
 * Also relays SAIC `0x8001` source-switch intents to MG4Dash's integrated RadioEngine.
 */
public final class RadioService extends Service {
    private static final String DESCRIPTOR = "com.android.car.radio.service.IRadioManager";

    private final Binder stub = new Binder() {
        @Override public String getInterfaceDescriptor() { return DESCRIPTOR; }

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) {
                reply.writeString(DESCRIPTOR);
                return true;
            }
            if (code >= FIRST_CALL_TRANSACTION && code <= LAST_CALL_TRANSACTION) {
                try { data.enforceInterface(DESCRIPTOR); } catch (SecurityException ignored) {}
                if (reply != null) {
                    reply.writeNoException();
                    reply.writeInt(0);
                }
                return true;
            }
            return super.onTransact(code, data, reply, flags);
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("command")) {
            relayPlayToDash();
        }
        return START_NOT_STICKY;
    }

    private void relayPlayToDash() {
        final Context app = getApplicationContext();
        final Intent i = new Intent().setClassName(BridgeProtocol.DASH_PACKAGE, BridgeProtocol.SERVICE_CLASS);
        try {
            app.bindService(i, new ServiceConnection() {
                @Override public void onServiceConnected(ComponentName name, final IBinder service) {
                    new Thread(new Runnable() {
                        @Override public void run() {
                            Parcel d = Parcel.obtain(), r = Parcel.obtain();
                            try {
                                d.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
                                d.writeString(BridgeProtocol.CMD_PLAY);
                                d.writeBundle(new Bundle());
                                service.transact(BridgeProtocol.COMMAND, d, r, 0);
                                r.readException();
                            } catch (Throwable ignored) {
                            } finally {
                                d.recycle();
                                r.recycle();
                                try { app.unbindService(thisConn()); } catch (IllegalArgumentException ignored) {}
                            }
                        }
                    }, "mg4-a9-play-relay").start();
                }

                private ServiceConnection thisConn() { return this; }

                @Override public void onServiceDisconnected(ComponentName name) {}
            }, Context.BIND_AUTO_CREATE);
        } catch (Throwable ignored) {}
    }

    @Override public IBinder onBind(Intent intent) {
        return stub;
    }
}
