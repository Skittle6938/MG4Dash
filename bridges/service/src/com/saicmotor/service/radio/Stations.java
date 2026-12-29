package com.saicmotor.service.radio;

import android.content.SharedPreferences;
import android.os.Bundle;

import java.util.List;

import app.mg4dash.radio.bridge.BridgeProtocol;

/**
 * Stations du pont (Bundle aux clés de {@link BridgeProtocol}) : comparaisons, et la dernière station écoutée gardée
 * sur disque pour que l'accueil la montre dès l'allumage, avant que Radio Dash soit reliée.
 */
final class Stations {
    private Stations() {}

    /** Ce qui désigne une station (pas son état). */
    private static final String[] IDENTITY = {
        BridgeProtocol.TYPE, BridgeProtocol.KHZ, BridgeProtocol.NAME, BridgeProtocol.SID, BridgeProtocol.EID,
        BridgeProtocol.SCIDS, BridgeProtocol.INDEX, BridgeProtocol.ENSEMBLE,
    };
    private static final String LAST = "last.";

    /** Même station, même état, même favori : rien de neuf à dire aux écouteurs. */
    static boolean same(Bundle a, Bundle b) {
        return sameStation(a, b)
                && a.getInt(BridgeProtocol.STATE_KEY, -1) == b.getInt(BridgeProtocol.STATE_KEY, -1)
                && a.getBoolean(BridgeProtocol.FAVORITE) == b.getBoolean(BridgeProtocol.FAVORITE);
    }

    static boolean sameStation(Bundle a, Bundle b) {
        if (a == null || b == null) return a == b;
        for (String k : IDENTITY) {
            Object x = a.get(k);
            Object y = b.get(k);
            if (x == null ? y != null : !x.equals(y)) return false;
        }
        return true;
    }

    static boolean sameList(List<Bundle> a, List<Bundle> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!same(a.get(i), b.get(i))) return false;
        return true;
    }

    /** La station seule, à l'arrêt (getLastModeRadio avant que Radio Dash ait accordé quoi que ce soit). */
    static Bundle lastOf(Bundle s) {
        Bundle l = new Bundle();
        for (String k : IDENTITY) copy(s, l, k);
        l.putInt(BridgeProtocol.STATE_KEY, BridgeProtocol.STATE_STOPPED);
        return l;
    }

    /**
     * Ce que le pont montre pour l'état {@code s} de Radio Dash : {@code s} quand elle a une station ; sinon la
     * dernière station écoutée avec l'état, la source et le tuner DAB de {@code s} ; sinon {@code s} (vierge).
     */
    static Bundle effective(Bundle s, Bundle last) {
        if (s.getInt(BridgeProtocol.TYPE) != 0 || last == null) return s;
        Bundle e = new Bundle(last);
        e.putInt(BridgeProtocol.STATE_KEY, s.getInt(BridgeProtocol.STATE_KEY, BridgeProtocol.STATE_STOPPED));
        e.putBoolean(BridgeProtocol.SOURCE, s.getBoolean(BridgeProtocol.SOURCE));
        e.putBoolean(BridgeProtocol.ANNOUNCEMENT, s.getBoolean(BridgeProtocol.ANNOUNCEMENT));
        if (s.containsKey(BridgeProtocol.DAB_MODULE)) {
            e.putBoolean(BridgeProtocol.DAB_MODULE, s.getBoolean(BridgeProtocol.DAB_MODULE));
        }
        return e;
    }

    /** La dernière station gardée, ou nul. */
    static Bundle read(SharedPreferences p) {
        int type = p.getInt(LAST + BridgeProtocol.TYPE, 0);
        if (type == 0) return null;
        Bundle b = new Bundle();
        b.putInt(BridgeProtocol.TYPE, type);
        b.putInt(BridgeProtocol.KHZ, p.getInt(LAST + BridgeProtocol.KHZ, 0));
        b.putString(BridgeProtocol.NAME, p.getString(LAST + BridgeProtocol.NAME, ""));
        if (type == BridgeProtocol.TYPE_DAB) {
            b.putLong(BridgeProtocol.SID, p.getLong(LAST + BridgeProtocol.SID, 0));
            b.putInt(BridgeProtocol.EID, p.getInt(LAST + BridgeProtocol.EID, 0));
            b.putInt(BridgeProtocol.SCIDS, p.getInt(LAST + BridgeProtocol.SCIDS, 0));
            b.putInt(BridgeProtocol.INDEX, p.getInt(LAST + BridgeProtocol.INDEX, 0));
            b.putString(BridgeProtocol.ENSEMBLE, p.getString(LAST + BridgeProtocol.ENSEMBLE, ""));
        }
        b.putInt(BridgeProtocol.STATE_KEY, BridgeProtocol.STATE_STOPPED);
        return b;
    }

    /** Écrit seulement quand la station change (choix de l'utilisateur), pas à chaque état. */
    static void write(SharedPreferences p, Bundle s) {
        p.edit()
                .putInt(LAST + BridgeProtocol.TYPE, s.getInt(BridgeProtocol.TYPE))
                .putInt(LAST + BridgeProtocol.KHZ, s.getInt(BridgeProtocol.KHZ))
                .putString(LAST + BridgeProtocol.NAME, text(s.getString(BridgeProtocol.NAME)))
                .putLong(LAST + BridgeProtocol.SID, s.getLong(BridgeProtocol.SID))
                .putInt(LAST + BridgeProtocol.EID, s.getInt(BridgeProtocol.EID))
                .putInt(LAST + BridgeProtocol.SCIDS, s.getInt(BridgeProtocol.SCIDS))
                .putInt(LAST + BridgeProtocol.INDEX, s.getInt(BridgeProtocol.INDEX))
                .putString(LAST + BridgeProtocol.ENSEMBLE, text(s.getString(BridgeProtocol.ENSEMBLE)))
                .apply();
    }

    private static void copy(Bundle from, Bundle to, String k) {
        Object v = from.get(k);
        if (v instanceof Integer) to.putInt(k, (Integer) v);
        else if (v instanceof Long) to.putLong(k, (Long) v);
        else if (v instanceof String) to.putString(k, (String) v);
    }

    private static String text(String s) { return s == null ? "" : s; }
}
