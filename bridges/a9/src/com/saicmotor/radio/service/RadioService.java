package com.saicmotor.radio.service;

import android.app.Service;
import android.content.Intent;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

/**
 * Neutral stub for `com.saicmotor.IRadioService` (`com.android.car.radio.service.IRadioManager`)
 * so legacy system callers (diag/eol) never crash and never touch the hardware tuner.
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

    @Override public IBinder onBind(Intent intent) {
        return stub;
    }
}
