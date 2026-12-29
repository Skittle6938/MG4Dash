package com.saicmotor.service.radio;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.RemoteCallbackList;
import android.os.SystemClock;
import android.util.SparseArray;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import app.mg4dash.radio.bridge.BridgeProtocol;

/**
 * Les écouteurs du code SAIC (IRadioListener de l'accueil, de la barre système, du combiné) et les trois messages que
 * le service d'origine leur envoie vraiment et qu'ils lisent : station en cours, liste de stations, logo DAB.
 * Relevé dans le smali R46 et R73 : onSearching et onFollowingNotify ne partent jamais de l'origine, le pont non plus.
 * Jamais : onRdsMessageChange (la barre système afficherait la radio arrêtée), onPlaybackStateChanged, le logo
 * « launcher », ni les annonces trafic (Radio Dash ouvre déjà sa propre fenêtre).
 *
 * Ces messages attendent la réponse de l'appelant (pas « oneway ») : chaque appli appelante a son propre fil
 * ({@link Lane}), pour qu'une appli bloquée ne retarde ni les autres ni le pont. Toute erreur d'envoi est attrapée.
 * Un écouteur dont l'appli meurt est retiré par RemoteCallbackList ; s'il meurt juste après un message du pont, le pont
 * le compte (voir {@link Guard}).
 */
final class Listeners {
    /** Ce que le code SAIC attend dans un message, écrit directement dans le Parcel. */
    interface Message { void write(Parcel data); }

    /** Morts d'appelant suivant de près un message du pont : trop en peu de temps, le pont passe en mode neutre. */
    interface Guard { void tooManyDeaths(String detail); }

    /** Une mort d'appelant moins de 5 s après un message compte. */
    static final long DEATH_AFTER_MESSAGE_MS = 5_000;
    /** Trois morts comptées en 2 minutes : mode neutre. */
    static final int DEATHS = 3;
    static final long DEATHS_WINDOW_MS = 120_000;

    /** Un fil par appli appelante (uid). */
    private static final class Lane {
        final Handler handler;
        Lane(int uid) {
            HandlerThread t = new HandlerThread("pont-" + uid);
            t.start();
            handler = new Handler(t.getLooper());
        }
    }

    private static final class Listener implements IInterface {
        final IBinder binder;
        final int uid;
        final Lane lane;
        /** Fin du dernier message remis (horloge depuis le démarrage), 0 si aucun. */
        volatile long lastMessage;
        Listener(IBinder binder, int uid, Lane lane) {
            this.binder = binder;
            this.uid = uid;
            this.lane = lane;
        }
        @Override public IBinder asBinder() { return binder; }
    }

    private final Journal journal;
    private final Guard guard;
    private final SparseArray<Lane> lanes = new SparseArray<>();
    private final ArrayDeque<Long> deaths = new ArrayDeque<>();
    private volatile boolean closed;

    private final RemoteCallbackList<Listener> list = new RemoteCallbackList<Listener>() {
        @Override public void onCallbackDied(Listener l) {
            died(l);
        }
    };

    Listeners(Journal journal, Guard guard) {
        this.journal = journal;
        this.guard = guard;
    }

    /** Nouvel écouteur ; le premier envoi (station, listes, logo) est à faire par {@link #send}. Nul si fermé. */
    Object add(IBinder b, int uid) {
        if (closed || b == null) return null;
        Listener l = new Listener(b, uid, lane(uid));
        return list.register(l) ? l : null;
    }

    void remove(IBinder b) {
        if (b != null) list.unregister(new Listener(b, 0, null));
    }

    int count() { return list.getRegisteredCallbackCount(); }

    /** Plus aucun message, écouteurs oubliés (mode neutre). */
    void close() {
        closed = true;
        list.kill();
    }

    /** onCurrentProgramChanged(RadioBean, int état). Jamais de station nulle : l'accueil et la barre la lisent sans vérifier. */
    static Message current(final Bundle station) {
        return new Message() {
            @Override public void write(Parcel data) {
                Bundle s = station != null ? station : Saic.empty();
                Saic.writeTypedRadioBean(new ParcelOut(data), s);
                data.writeInt(s.getInt(BridgeProtocol.STATE_KEY, BridgeProtocol.STATE_STOPPED));
            }
            @Override public String toString() { return "station"; }
        };
    }

    /** onProgramListChanged(List&lt;RadioBean&gt;, int type). */
    static Message programs(final List<Bundle> stations, final int type) {
        return new Message() {
            @Override public void write(Parcel data) {
                Saic.writeRadioBeanList(new ParcelOut(data), stations);
                data.writeInt(type);
            }
            @Override public String toString() { return "liste " + type; }
        };
    }

    /** onDabServiceLogoChanged(Bitmap) : le logo, ou nul (l'origine envoie nul quand il n'y en a pas). */
    static Message logo(final Bitmap logo) {
        return new Message() {
            @Override public void write(Parcel data) {
                if (logo == null) { data.writeInt(0); return; }
                data.writeInt(1);
                logo.writeToParcel(data, 0);
            }
            @Override public String toString() { return "logo"; }
        };
    }

    /** À tous les écouteurs, chacun sur le fil de son appli. */
    void broadcast(int code, Message m) {
        if (closed) return;
        List<Listener> all = new ArrayList<>();
        int n = list.beginBroadcast();
        try {
            for (int i = 0; i < n; i++) all.add(list.getBroadcastItem(i));
        } finally {
            list.finishBroadcast();
        }
        for (Listener l : all) post(l, code, m);
    }

    /** À un seul écouteur, rendu par {@link #add}. */
    void send(Object listener, int code, Message m) {
        if (!closed && listener instanceof Listener) post((Listener) listener, code, m);
    }

    /**
     * Un rappel du code SAIC (ITuneCallback.onFinished, ISearchCallback.onSearchStateChange : un entier, synchrone), sur
     * le fil de l'appli appelante, après la réponse à son appel.
     */
    void call(final IBinder to, final String descriptor, final int code, final int value, final int uid) {
        if (to == null) return;
        lane(uid).handler.post(new Runnable() { @Override public void run() {
            Parcel data = Parcel.obtain();
            Parcel reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(descriptor);
                data.writeInt(value);
                to.transact(code, data, reply, 0);
                reply.readException();
            } catch (Exception e) {
                journal.line("rappel " + descriptor + " non remis à uid " + uid + " : " + e);
            } finally {
                data.recycle();
                reply.recycle();
            }
        } });
    }

    private void post(final Listener l, final int code, final Message m) {
        l.lane.handler.post(new Runnable() { @Override public void run() { deliver(l, code, m); } });
    }

    private void deliver(Listener l, int code, Message m) {
        if (closed) return;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(Saic.LISTENER);
            m.write(data);
            l.binder.transact(code, data, reply, 0);
            reply.readException();
        } catch (Exception e) {
            // RemoteException, appli morte, réponse d'erreur de l'appelant : rien ne doit remonter
            journal.line("message " + m + " non remis à uid " + l.uid + " : " + e);
        } finally {
            l.lastMessage = SystemClock.elapsedRealtime();
            data.recycle();
            reply.recycle();
        }
    }

    private void died(Listener l) {
        long now = SystemClock.elapsedRealtime();
        long since = l.lastMessage == 0 ? -1 : now - l.lastMessage;
        if (since < 0 || since > DEATH_AFTER_MESSAGE_MS) {
            journal.line("écouteur de uid " + l.uid + " parti");
            return;
        }
        int count;
        synchronized (deaths) {
            deaths.addLast(now);
            while (!deaths.isEmpty() && now - deaths.peekFirst() > DEATHS_WINDOW_MS) deaths.removeFirst();
            count = deaths.size();
        }
        journal.line("appli uid " + l.uid + " morte " + since + " ms après un message du pont (" + count + " en 2 min)");
        if (count >= DEATHS) guard.tooManyDeaths(count + " morts d'appelant juste après un message, en moins de 2 minutes");
    }

    private Lane lane(int uid) {
        synchronized (lanes) {
            Lane l = lanes.get(uid);
            if (l == null) {
                l = new Lane(uid);
                lanes.put(uid, l);
            }
            return l;
        }
    }

    /** {@link Saic.Out} sur un vrai Parcel. */
    static final class ParcelOut implements Saic.Out {
        private final Parcel p;
        ParcelOut(Parcel p) { this.p = p; }
        @Override public void writeInt(int v) { p.writeInt(v); }
        @Override public void writeLong(long v) { p.writeLong(v); }
        @Override public void writeByte(byte v) { p.writeByte(v); }
        @Override public void writeString(String v) { p.writeString(v); }
        @Override public void writeCharArray(char[] v) { p.writeCharArray(v); }
    }
}
