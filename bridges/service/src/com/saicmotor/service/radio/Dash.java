package com.saicmotor.service.radio;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;

import java.util.ArrayList;
import java.util.List;

import app.mg4dash.radio.bridge.BridgeProtocol;

/**
 * Liaison avec Radio Dash (service {@link BridgeProtocol#SERVICE_CLASS}), seulement si elle est signée de la même clé
 * que le pont. Tous les appels partent du fil du pont : les fils Binder du code SAIC ne parlent jamais à Radio Dash, ils
 * lisent ce que le pont a gardé (voir {@link Pont}). Radio Dash prévient le pont de chaque changement par
 * {@link Events} (sens unique) ; le pont relit alors ce qui a changé.
 */
final class Dash {
    interface Events {
        void station(Bundle station);
        void list(int type);
        void logo();
        void connected();
    }

    private static final long RETRY_MS = 5_000;
    private static final long RETRY_MAX_MS = 60_000;

    private final Context app;
    private final Handler handler;
    private final Events events;
    private final Journal journal;
    private IBinder remote;
    private boolean bound;
    private long retry = RETRY_MS;

    private final Binder eventsBinder = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
            if (code == INTERFACE_TRANSACTION) { reply.writeString(BridgeProtocol.EVENTS_DESCRIPTOR); return true; }
            if (code != BridgeProtocol.EVENT) return super.onTransact(code, data, reply, flags);
            data.enforceInterface(BridgeProtocol.EVENTS_DESCRIPTOR);
            // Seule Radio Dash (même clé) peut parler au pont par ce Binder
            if (!sameKey(Binder.getCallingUid())) throw new SecurityException("appelant non signé de la même clé");
            final String name = data.readString();
            final Bundle args = data.readBundle(Dash.class.getClassLoader());
            handler.post(new Runnable() { @Override public void run() { event(name, args == null ? new Bundle() : args); } });
            return true;
        }
    };

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, final IBinder service) {
            handler.post(new Runnable() { @Override public void run() { hello(service); } });
        }
        @Override public void onServiceDisconnected(ComponentName name) {
            handler.post(new Runnable() { @Override public void run() {
                remote = null;
                journal.line("Radio Dash déliée (le système la relie dès qu'elle repart)");
            } });
        }
        @Override public void onBindingDied(ComponentName name) {
            handler.post(new Runnable() { @Override public void run() {
                remote = null;
                journal.line("liaison à Radio Dash morte (mise à jour ?) : nouvelle liaison");
                unbind();
                retry = RETRY_MS;
                later();
            } });
        }
        @Override public void onNullBinding(ComponentName name) {
            handler.post(new Runnable() { @Override public void run() {
                journal.line("Radio Dash ne donne pas de service au pont (version trop ancienne ?)");
                unbind();
                later();
            } });
        }
    };

    private final Runnable bindTask = new Runnable() { @Override public void run() { bind(); } };

    Dash(Context app, Handler handler, Journal journal, Events events) {
        this.app = app;
        this.handler = handler;
        this.journal = journal;
        this.events = events;
    }

    void connect() { handler.post(bindTask); }

    // Fil du pont seulement, à partir d'ici

    boolean connected() { return remote != null; }

    /** La station en cours, ou nul si Radio Dash ne répond pas. */
    Bundle state() { return bundleCall(BridgeProtocol.STATE); }

    /** La dernière station écoutée, ou nul si Radio Dash ne répond pas. */
    Bundle last() { return bundleCall(BridgeProtocol.LAST); }

    /** Les stations d'un type, ou nul si Radio Dash ne répond pas. */
    List<Bundle> list(int type) {
        IBinder b = remote;
        if (b == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
            data.writeInt(type);
            b.transact(BridgeProtocol.LIST, data, reply, 0);
            reply.readException();
            ArrayList<Bundle> l = reply.createTypedArrayList(Bundle.CREATOR);
            return l != null ? l : new ArrayList<Bundle>();
        } catch (RemoteException | RuntimeException e) {
            journal.line("liste " + type + " de Radio Dash : " + e);
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** Le logo affiché par Radio Dash, ou nul (pas de logo, ou pas de réponse). */
    Bitmap logo() {
        IBinder b = remote;
        if (b == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
            b.transact(BridgeProtocol.LOGO, data, reply, 0);
            reply.readException();
            return reply.readInt() != 0 ? Bitmap.CREATOR.createFromParcel(reply) : null;
        } catch (RemoteException | RuntimeException e) {
            journal.line("logo de Radio Dash : " + e);
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** Une commande ; faux si Radio Dash n'est pas reliée ou la refuse. */
    boolean command(String name, Bundle args) {
        IBinder b = remote;
        if (b == null) return false;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
            data.writeString(name);
            data.writeBundle(args != null ? args : new Bundle());
            b.transact(BridgeProtocol.COMMAND, data, reply, 0);
            reply.readException();
            Bundle r = reply.readBundle(Dash.class.getClassLoader());
            return r != null && r.getBoolean(BridgeProtocol.OK);
        } catch (RemoteException | RuntimeException e) {
            journal.line("commande " + name + " : " + e);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    boolean command(String name) { return command(name, null); }

    private Bundle bundleCall(int code) {
        IBinder b = remote;
        if (b == null) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
            b.transact(code, data, reply, 0);
            reply.readException();
            return reply.readBundle(Dash.class.getClassLoader());
        } catch (RemoteException | RuntimeException e) {
            journal.line("appel " + code + " de Radio Dash : " + e);
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void bind() {
        if (bound) return;
        int check = app.getPackageManager().checkSignatures(app.getPackageName(), BridgeProtocol.DASH_PACKAGE);
        if (check != PackageManager.SIGNATURE_MATCH) {
            journal.line(check == PackageManager.SIGNATURE_UNKNOWN_PACKAGE
                    ? "Radio Dash absente : nouvel essai plus tard" : "Radio Dash signée d'une autre clé : pas de liaison");
            later();
            return;
        }
        Intent i = new Intent().setComponent(new ComponentName(BridgeProtocol.DASH_PACKAGE, BridgeProtocol.SERVICE_CLASS));
        try {
            bound = app.bindService(i, connection, Context.BIND_AUTO_CREATE | Context.BIND_IMPORTANT);
        } catch (SecurityException e) {
            bound = false;
        }
        if (!bound) {
            journal.line("liaison à Radio Dash refusée : nouvel essai plus tard");
            later();
        }
    }

    private void unbind() {
        if (!bound) return;
        try { app.unbindService(connection); } catch (IllegalArgumentException ignored) { /* déjà déliée */ }
        bound = false;
    }

    private void later() {
        handler.removeCallbacks(bindTask);
        handler.postDelayed(bindTask, retry);
        retry = Math.min(retry * 2, RETRY_MAX_MS);
    }

    private void hello(IBinder service) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(BridgeProtocol.DESCRIPTOR);
            data.writeInt(BridgeProtocol.VERSION);
            data.writeStrongBinder(eventsBinder);
            service.transact(BridgeProtocol.HELLO, data, reply, 0);
            reply.readException();
            int version = reply.readInt();
            remote = service;
            retry = RETRY_MS;
            journal.line("relié à Radio Dash (contrat " + version + ", pont " + BridgeProtocol.VERSION + ")");
            events.connected();
        } catch (RemoteException | RuntimeException e) {
            journal.line("Radio Dash ne répond pas au bonjour : " + e);
            unbind();
            later();
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    private void event(String name, Bundle args) {
        if (BridgeProtocol.EV_STATION.equals(name)) {
            events.station(args);
        } else if (BridgeProtocol.EV_LIST.equals(name)) {
            events.list(args.getInt(BridgeProtocol.TYPE));
        } else if (BridgeProtocol.EV_LOGO.equals(name)) {
            events.logo();
        }
        // Événement inconnu (Radio Dash plus récente) : ignoré
    }

    private boolean sameKey(int uid) {
        int me = android.os.Process.myUid();
        return uid == me || app.getPackageManager().checkSignatures(me, uid) == PackageManager.SIGNATURE_MATCH;
    }
}
