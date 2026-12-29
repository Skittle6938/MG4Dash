package com.saicmotor.service.radio;

import android.os.Bundle;

import app.mg4dash.radio.bridge.BridgeProtocol;
import app.mg4dash.radio.bridge.BridgeTable;

/**
 * Interface Binder du service radio d'origine (SDK com.saicmotor.sdk.radio, relevé dans les APK SWI68 R46 et R73, et
 * SWI133 R36 et R42) : noms, codes de transaction et ordre des champs. Le code SAIC (RadioOptionManager) relie ce
 * service par l'action {@link #BIND_ACTION} et le paquet com.saicmotor.service.radio.
 *
 * Fonctions : code = rang dans {@link #FUNCTIONS} + 1. SWI133 ajoute les 6 dernières ; un appelant SWI68 ne les
 * appelle jamais. Messages : code = rang + 1 ; SWI133 insère onScanAmNumber en 15e (les codes 15 et 16 de SWI68
 * deviennent 16 et 17) et ajoute onStepChange en 18e. Les messages que le pont envoie ont des codes communs.
 *
 * Le fichier bridge/iface/saic-radio.txt donne la même table, relevée dans le smali d'origine ; un test vérifie que les
 * deux concordent.
 */
final class Saic {
    private Saic() {}

    static final String APP = "com.saicmotor.sdk.radio.IRadioAppService";
    static final String LISTENER = "com.saicmotor.sdk.radio.IRadioListener";
    static final String TUNE_CALLBACK = "com.saicmotor.sdk.radio.ITuneCallback";
    static final String SEARCH_CALLBACK = "com.saicmotor.sdk.radio.ISearchCallback";
    static final String BIND_ACTION = "com.saicmotor.service.radio.radioservice";

    /** Fonctions, dans l'ordre de leurs numéros : table partagée avec Radio Dash, qui la contrôle avant d'installer. */
    static final String[] FUNCTIONS = BridgeTable.FUNCTIONS;
    static final int SWI68_FUNCTIONS = BridgeTable.SWI68_FUNCTIONS;

    /**
     * Ce que renvoie chaque fonction, dans l'ordre de {@link #FUNCTIONS} : V rien, Z booléen, I entier, L liste typée,
     * B RadioBean, P autre objet (nul dans une réponse neutre), M Bitmap. Sert aux réponses neutres.
     */
    static final String RETURNS = "VVVVVV" + "L" + "VVVVV" + "ZZ" + "VVVV" + "BBB" + "L" + "VV" + "ZZZ" + "V" + "P"
            + "VVVVV" + "ZZZZZ" + "VVVVVVV" + "P" + "VVV" + "Z" + "M"
            + "VVZVIV";

    static char returns(int code) {
        return code >= 1 && code <= RETURNS.length() ? RETURNS.charAt(code - 1) : 'V';
    }

    static int code(String function) {
        for (int i = 0; i < FUNCTIONS.length; i++) if (FUNCTIONS[i].equals(function)) return i + 1;
        throw new IllegalArgumentException(function);
    }

    static String name(int code) {
        return code >= 1 && code <= FUNCTIONS.length ? FUNCTIONS[code - 1] : "code " + code;
    }

    // Messages envoyés (codes identiques sur SWI68 et SWI133)
    static final int ON_PROGRAM_LIST_CHANGED = BridgeTable.ON_PROGRAM_LIST_CHANGED;
    static final int ON_CURRENT_PROGRAM_CHANGED = BridgeTable.ON_CURRENT_PROGRAM_CHANGED;
    static final int ON_DAB_SERVICE_LOGO_CHANGED = BridgeTable.ON_DAB_SERVICE_LOGO_CHANGED;
    /** Rappels ITuneCallback.onFinished(Z) et ISearchCallback.onSearchStateChange(I), synchrones tous les deux. */
    static final int ON_FINISHED = 1;
    static final int ON_SEARCH_STATE_CHANGE = 1;

    /** Écriture d'un Parcel, derrière une interface pour que les tests vérifient l'ordre exact des champs. */
    interface Out {
        void writeInt(int v);
        void writeLong(long v);
        void writeByte(byte v);
        void writeString(String v);
        void writeCharArray(char[] v);
    }

    /**
     * Un RadioBean (com.saicmotor.sdk.radio.bean.RadioBean) d'après une station de Radio Dash. Ordre de
     * RadioBean.writeToParcel ; listes vides et métadonnées nulles comme un RadioBean neuf de l'origine ; les tableaux
     * de caractères ne sont jamais nuls (les appelants en font des String sans tester).
     */
    static void writeRadioBean(Out o, Bundle s) {
        int type = s.getInt(BridgeProtocol.TYPE, 0);
        boolean dab = type == BridgeProtocol.TYPE_DAB;
        String name = text(s.getString(BridgeProtocol.NAME));
        o.writeByte((byte) (type != 0 ? 1 : 0));                            // mRadioEnable (faux pour un bean vide)
        o.writeString(name);                                                // mRadioName
        o.writeByte((byte) 0);                                              // mIsRds
        o.writeString(null);                                                // mRadioCover
        int khz = s.getInt(BridgeProtocol.KHZ);
        o.writeInt(dab && khz <= 0 ? 174928 : khz);                           // mFrequencyKhz (jamais 0 en DAB : combiné SWI68)
        o.writeInt(type);                                                   // mRadioType
        o.writeInt(s.getInt(BridgeProtocol.STATE_KEY, BridgeProtocol.STATE_STOPPED)); // mRadioState
        o.writeByte((byte) (s.getBoolean(BridgeProtocol.FAVORITE) ? 1 : 0)); // mIsCollection
        o.writeString(null);                                                // mSubStationName
        o.writeInt(0);                                                      // mRssi
        o.writeInt(dab ? s.getInt(BridgeProtocol.EID) : 0);                 // mEnsembleId
        o.writeLong(dab ? s.getLong(BridgeProtocol.SID) : 0L);              // mServiceId
        o.writeInt(0);                                                      // mPty
        o.writeInt(dab ? s.getInt(BridgeProtocol.SCIDS) : 0);               // mSecondaryServiceId
        o.writeInt(dab ? s.getInt(BridgeProtocol.INDEX) : 0);               // mFrequencyIndex
        o.writeCharArray(dab ? name.toCharArray() : new char[0]);           // mServiceName
        o.writeCharArray(dab ? ensemble(s).toCharArray() : new char[0]);  // mEnsembleName
        o.writeCharArray(new char[0]);                                      // mDlPlus
        o.writeCharArray(new char[0]);                                      // mDlsText : le texte DLS change sans message
        o.writeByte((byte) 0);                                              // mIsTitle
        o.writeInt(0);                                                      // mDabSlideShow : liste vide
        o.writeInt(0);                                                      // mSubRadios : liste vide
        o.writeString(null);                                                // mRadioMetadata : nul (writeParcelable)
    }

    /** Un RadioBean dans une réponse ou un message : drapeau 1 puis les champs (writeTypedObject). */
    static void writeTypedRadioBean(Out o, Bundle s) {
        if (s == null) { o.writeInt(0); return; }
        o.writeInt(1);
        writeRadioBean(o, s);
    }

    /** Liste de RadioBean (writeTypedList) : taille puis chaque élément avec son drapeau. */
    static void writeRadioBeanList(Out o, java.util.List<Bundle> list) {
        o.writeInt(list.size());
        for (Bundle s : list) writeTypedRadioBean(o, s);
    }

    /** RadioBean vide de l'origine (type 0, arrêt), quand Radio Dash n'a encore rien dit. */
    static Bundle empty() {
        Bundle b = new Bundle();
        b.putInt(BridgeProtocol.STATE_KEY, BridgeProtocol.STATE_STOPPED);
        return b;
    }

    private static String text(String s) { return s == null ? "" : s; }

    /**
     * La barre système cache une station DAB dont le nom d'ensemble est vide (elle n'affiche que le nom du service) :
     * une espace la garde visible quand Radio Dash ne connaît pas l'ensemble.
     */
    private static String ensemble(Bundle s) {
        String e = s.getString(BridgeProtocol.ENSEMBLE);
        return e == null || e.trim().isEmpty() ? " " : e;
    }
}
