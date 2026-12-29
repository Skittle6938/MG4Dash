package com.saicmotor.service.radio;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import java.util.Map;

import app.mg4dash.radio.bridge.BridgeTable;

/**
 * Contrôle de la table du service radio d'usine (l'APK du système que le pont remplace) : ses numéros de fonctions et
 * de messages doivent être ceux du pont. Après une mise à jour SAIC, le pont reste en place (même numéro de version) ;
 * si la nouvelle table diffère, il passe en mode neutre. Lecture et comparaison : {@link BridgeTable}, que Radio Dash
 * utilise aussi avant d'installer le pont.
 */
final class Factory {
    private Factory() {}

    /**
     * PackageManager.MATCH_FACTORY_ONLY (API système d'Android 9, sans permission) : l'APK du système sous une mise à
     * jour.
     */
    private static final int MATCH_FACTORY_ONLY = 0x00200000;

    /**
     * Nul si la table d'usine est celle du pont, ou s'il n'y a pas d'APK d'usine (banc d'essai : le pont y est une appli
     * à part) ; sinon, ce qui diffère.
     */
    static String check(Context app, Journal journal) {
        String apk = factoryApk(app);
        if (apk == null) {
            journal.line("pas de service radio d'usine sous le pont : contrôle de table sauté");
            return null;
        }
        BridgeTable.Factory f = BridgeTable.read(apk);
        journal.line(f.diff == null ? "table du service d'usine identique (" + apk + ")" : "table d'usine : " + f.diff);
        return f.diff;
    }

    /** Écart entre les tables lues et celle du pont, ou nul. */
    static String compare(Map<String, Integer> app, Map<String, Integer> listener) {
        return BridgeTable.compare(app, listener);
    }

    /** L'APK du système sous la mise à jour (le pont), ou nul s'il n'y en a pas. */
    private static String factoryApk(Context app) {
        try {
            PackageInfo p = app.getPackageManager().getPackageInfo(app.getPackageName(), MATCH_FACTORY_ONLY);
            if (p == null || p.applicationInfo == null) return null;
            String apk = p.applicationInfo.sourceDir;
            return apk == null || apk.equals(app.getApplicationInfo().sourceDir) ? null : apk;
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }
}
