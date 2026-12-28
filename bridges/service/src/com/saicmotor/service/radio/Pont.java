package com.saicmotor.service.radio;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.SparseArray;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.mg4dash.radio.bridge.BridgeProtocol;

/**
 * Le pont : tient la place du service radio d'origine pour l'accueil, la barre système et le combiné, et passe tout à
 * Radio Dash. N'ouvre jamais le tuner et ne touche pas aux données de l'origine (favoris, stations) : ses fichiers
 * portent des noms à lui, que l'origine retrouve intacts au retour.
 *
 * Fils : les fils Binder du code SAIC ({@link AppService}) ne lisent que ce que le pont garde ici et ne parlent jamais
 * à Radio Dash ; le fil du pont parle à Radio Dash, tient ces valeurs à jour et reçoit les touches du volant ; chaque
 * appli appelante reçoit ses messages sur son propre fil ({@link Listeners}).
 *
 * Mode neutre : le pont répond « rien » à tout et n'envoie plus aucun message. Il y passe si la table de fonctions du
 * service d'usine n'est plus celle du pont (mise à jour SAIC), ou si des applis appelantes meurent juste après ses
 * messages ; il le dit à Radio Dash, qui retire alors le pont et propose de redémarrer l'écran.
 */
final class Pont implements Dash.Events, Listeners.Guard {
    private static final String PREFS = "radiodash_pont";
    /** Commande reçue avant que Radio Dash soit reliée : passée à la liaison si elle a moins de 30 s. */
    private static final long PENDING_MS = 30_000;
    private static final int[] TYPES = {BridgeProtocol.TYPE_AM, BridgeProtocol.TYPE_FM, BridgeProtocol.TYPE_DAB};

    private static Pont instance;

    static synchronized Pont get(Context c) {
        if (instance == null) instance = new Pont(c.getApplicationContext());
        return instance;
    }

    private final Context app;
    private final Handler handler;
    private final Journal journal;
    private final Listeners listeners;
    private final Dash dash;
    private final AppService binder;
    private final SharedPreferences prefs;
    private boolean started;

    private volatile boolean neutral;
    private volatile String neutralReason;
    private volatile Bundle station;
    private volatile Bundle last;
    private volatile Bitmap logo;
    private final SparseArray<List<Bundle>> lists = new SparseArray<>();
    /** SWI133 : lecture en cours au moment de saveAudioState (mise en veille). */
    private volatile boolean savedPlaying;

    // Fil du pont seulement
    private String pendingName;
    private Bundle pendingArgs;
    private long pendingAt;

    private Pont(Context app) {
        this.app = app;
        HandlerThread t = new HandlerThread("pont");
        t.start();
        handler = new Handler(t.getLooper());
        journal = new Journal(app);
        listeners = new Listeners(journal, this);
        dash = new Dash(app, handler, journal, this);
        binder = new AppService(this);
        prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        last = Stations.read(prefs);
        station = Stations.effective(Saic.empty(), last);
        String version = version();
        String reason = prefs.getString("neutral", null);
        if (reason != null && version.equals(prefs.getString("neutral.version", null))) {
            neutral = true;
            neutralReason = reason;
            listeners.close();
        }
    }

    /** Une seule fois par processus : touches du volant, liaison à Radio Dash, contrôle de la table d'usine. */
    synchronized void start() {
        if (started) return;
        started = true;
        journal.line("pont " + version() + " démarré" + (neutral ? ", en mode neutre : " + neutralReason : ""));
        app.registerReceiver(new Keys(this), new IntentFilter(Keys.ACTION), null, handler);
        dash.connect();
        if (!neutral) {
            handler.post(new Runnable() { @Override public void run() {
                String diff = Factory.check(app, journal);
                if (diff != null) goNeutral("table du service d'usine différente : " + diff);
            } });
        }
    }

    IBinder binder() { return binder; }
    Context context() { return app; }
    Journal journal() { return journal; }
    Dash dash() { return dash; }
    boolean neutral() { return neutral; }
    void post(Runnable r) { handler.post(r); }

    // Lu par les fils Binder du code SAIC : jamais d'appel à Radio Dash ici

    /**
     * La station en cours, jamais nulle ni vierge une fois une station connue : tant que Radio Dash n'a rien accordé,
     * c'est la dernière station écoutée, avec l'état de Radio Dash (la carte de l'accueil et la barre ne restent pas
     * vides). Sans aucune station connue, une station vierge à l'arrêt, comme l'origine.
     */
    Bundle current() { return station; }

    /**
     * getLastModeRadio : comme l'origine, la station en cours ; jamais vide, sinon l'accueil cherche une liste puis
     * accorde 87,5 MHz.
     */
    Bundle lastStation() {
        Bundle s = station;
        if (s.getInt(BridgeProtocol.TYPE) != 0) return s;
        Bundle l = last;
        return l != null ? l : s;
    }

    List<Bundle> stations(int type) {
        synchronized (lists) {
            List<Bundle> l = lists.get(type);
            return l != null ? l : Collections.<Bundle>emptyList();
        }
    }

    Bitmap currentLogo() { return logo; }

    boolean dabModule() { return station.getBoolean(BridgeProtocol.DAB_MODULE, true); }

    boolean playing() {
        Bundle s = station;
        return s.getBoolean(BridgeProtocol.SOURCE) && s.getInt(BridgeProtocol.STATE_KEY) == BridgeProtocol.STATE_PLAYING;
    }

    void saveAudio() { savedPlaying = playing(); }

    void resumeAudio() {
        if (savedPlaying) command(BridgeProtocol.CMD_PLAY, null);
        savedPlaying = false;
    }

    /**
     * Une commande pour Radio Dash, passée sur le fil du pont sans attendre. Faux en mode neutre. Avant la liaison, la
     * dernière commande attend jusqu'à 30 s (appui sur l'accueil juste après l'allumage).
     */
    boolean command(final String name, final Bundle args) {
        if (neutral) return false;
        handler.post(new Runnable() { @Override public void run() {
            if (neutral) return;
            if (dash.connected()) {
                dash.command(name, args);
            } else {
                pendingName = name;
                pendingArgs = args;
                pendingAt = SystemClock.elapsedRealtime();
            }
        } });
        return true;
    }

    /** Pause, seulement si Radio Dash est la source en cours (touche source vers une autre source). */
    void pauseIfSource() {
        if (neutral) return;
        handler.post(new Runnable() { @Override public void run() {
            Bundle s = dash.connected() ? dash.state() : null;
            if (s != null && s.getBoolean(BridgeProtocol.SOURCE)) dash.command(BridgeProtocol.CMD_PAUSE);
        } });
    }

    /** Ouvre l'écran de Radio Dash. */
    boolean open() {
        if (neutral) return false;
        Intent i = new Intent(BridgeProtocol.OPEN_ACTION)
                .setPackage(BridgeProtocol.DASH_PACKAGE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            app.startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                Intent fb = new Intent(Intent.ACTION_MAIN)
                        .setClassName(BridgeProtocol.DASH_PACKAGE, BridgeProtocol.MAIN_ACTIVITY)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app.startActivity(fb);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                journal.line("MG4Dash screen not found: " + e);
                return false;
            }
        }
    }

    /** Nouvel écouteur : comme l'origine, il reçoit tout de suite la station, les trois listes et le logo. */
    void addListener(IBinder b, int uid) {
        if (neutral) return;
        Object l = listeners.add(b, uid);
        if (l == null) return;
        Bundle s = station;
        if (s.getInt(BridgeProtocol.TYPE) != 0) listeners.send(l, Saic.ON_CURRENT_PROGRAM_CHANGED, Listeners.current(s));
        for (int type : TYPES) listeners.send(l, Saic.ON_PROGRAM_LIST_CHANGED, Listeners.programs(stations(type), type));
        listeners.send(l, Saic.ON_DAB_SERVICE_LOGO_CHANGED, Listeners.logo(logo));
    }

    void removeListener(IBinder b) { listeners.remove(b); }

    /** Un rappel du code SAIC (ITuneCallback, ISearchCallback), sur le fil de l'appli appelante. */
    void callback(IBinder to, String descriptor, int code, int value, int uid) {
        listeners.call(to, descriptor, code, value, uid);
    }

    // Dash.Events, fil du pont

    @Override public void connected() {
        if (neutral) {
            tellNeutral();
            return;
        }
        Bundle s = dash.state();
        if (s != null) setStation(s, true);
        Bundle l = dash.last();
        if (l != null && l.getInt(BridgeProtocol.TYPE) != 0) setLast(l);
        for (int type : TYPES) refreshList(type, true);
        logo = dash.logo();
        listeners.broadcast(Saic.ON_DAB_SERVICE_LOGO_CHANGED, Listeners.logo(logo));
        if (pendingName != null) {
            if (SystemClock.elapsedRealtime() - pendingAt < PENDING_MS) dash.command(pendingName, pendingArgs);
            pendingName = null;
            pendingArgs = null;
        }
    }

    @Override public void station(Bundle s) {
        if (!neutral) setStation(s, false);
    }

    @Override public void list(int type) {
        if (!neutral) refreshList(type, false);
    }

    @Override public void logo() {
        if (neutral) return;
        logo = dash.logo();
        listeners.broadcast(Saic.ON_DAB_SERVICE_LOGO_CHANGED, Listeners.logo(logo));
    }

    private void setStation(Bundle s, boolean always) {
        if (s.getInt(BridgeProtocol.TYPE) != 0) setLast(s);
        Bundle e = Stations.effective(s, last);
        Bundle old = station;
        station = e;
        if (always || !Stations.same(old, e)) {
            listeners.broadcast(Saic.ON_CURRENT_PROGRAM_CHANGED, Listeners.current(e));
        }
    }

    private void setLast(Bundle s) {
        Bundle old = last;
        if (Stations.sameStation(old, s)) return;
        last = Stations.lastOf(s);
        Stations.write(prefs, s);
    }

    private void refreshList(int type, boolean always) {
        List<Bundle> l = dash.list(type);
        if (l == null) return;
        List<Bundle> old;
        synchronized (lists) {
            old = lists.get(type);
            lists.put(type, Collections.unmodifiableList(new ArrayList<>(l)));
        }
        if (always || old == null || !Stations.sameList(old, l)) {
            listeners.broadcast(Saic.ON_PROGRAM_LIST_CHANGED, Listeners.programs(stations(type), type));
        }
    }

    // Mode neutre

    /** Listeners.Guard : appelé d'un fil Binder de mort d'appli ; la suite se fait sur le fil du pont. */
    @Override public void tooManyDeaths(final String detail) {
        handler.post(new Runnable() { @Override public void run() { goNeutral(detail); } });
    }

    private void goNeutral(String reason) {
        if (neutral) return;
        neutral = true;
        neutralReason = reason;
        listeners.close();
        prefs.edit().putString("neutral", reason).putString("neutral.version", version()).apply();
        journal.line("mode neutre : " + reason);
        tellNeutral();
    }

    private void tellNeutral() {
        Bundle a = new Bundle();
        a.putString(BridgeProtocol.TEXT, neutralReason);
        if (!dash.command(BridgeProtocol.CMD_NEUTRAL, a)) journal.line("mode neutre : Radio Dash prévenue à la liaison");
    }

    private String version() {
        try {
            String v = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionName;
            return v != null ? v : "?";
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }
}
