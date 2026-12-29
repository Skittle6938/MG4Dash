package app.mg4dash.radio.bridge;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;

import dalvik.system.PathClassLoader;

/**
 * Table du service radio d'origine des SWI68 et SWI133 (SDK com.saicmotor.sdk.radio), partagée par le pont et Radio
 * Dash : noms des fonctions dans l'ordre de leurs numéros, et numéros des messages que le pont envoie. Le pont s'en
 * sert pour répondre, Radio Dash pour reconnaître la voiture avant d'installer le pont : la table du service d'usine
 * doit être exactement celle-ci. Relevé : bridge/iface/saic-radio.txt (SWI68 R46 et R73, SWI133 R36 et R42).
 */
public final class BridgeTable {
    private BridgeTable() {}

    public static final String APP_STUB = "com.saicmotor.sdk.radio.IRadioAppService$Stub";
    public static final String LISTENER_STUB = "com.saicmotor.sdk.radio.IRadioListener$Stub";

    /** Fonctions : numéro = rang + 1. SWI133 ajoute les 6 dernières ; un appelant SWI68 ne les appelle jamais. */
    public static final String[] FUNCTIONS = {
        "addListener", "removeListener", "addCollection", "cancelCollection", "cancelDabCollection",
        "clearCollection", "getCollectionList", "tune", "tuneDab", "seek",
        "scan", "cancelSeek", "next", "previous", "step",
        "skip", "setSkipMode", "setMuted", "getCurrentRadioInfo", "getLastModeRadio",
        "getLastRadioInfo", "getRadioList", "orderProgram", "cancelOrderProgram", "recovery",
        "startRadioActivity", "srcPlayRadio", "srcPauseRadio", "getRadioCtInfo", "setFmAfConfig",
        "setFmTaConfig", "setFmRegionalConfig", "setFmEhhancedConfig", "setServiceFollowingConfig", "getFmAfConfig",
        "getFmTaConfig", "getFmRegionalConfig", "getFmEhhancedConfig", "getServiceFollowingConfig", "radioDabClose",
        "radioDabSwitchSource", "radioDabTune", "radioDabStep", "radioDabScan", "radioDabServiceFollow",
        "radioDabSetAnnouncement", "getAnnouncement", "radioDabStopAnnouncement", "radioDabQueryDabStationList",
        "setFollowingChange",
        "isTaAudioFocus", "getRadioDabLogo",
        // SWI133 seulement
        "saveAudioState", "resumeAudioState", "hasDabModule", "setStep", "getStep", "searchState",
    };
    public static final int SWI68_FUNCTIONS = 52;
    public static final int SWI133_FUNCTIONS = 58;

    /** Messages envoyés par le pont (mêmes numéros sur SWI68 et SWI133). */
    public static final int ON_PROGRAM_LIST_CHANGED = 2;
    public static final int ON_CURRENT_PROGRAM_CHANGED = 4;
    public static final int ON_DAB_SERVICE_LOGO_CHANGED = 14;

    /** Ce qu'on lit dans l'APK d'un service d'usine : nombre de fonctions (-1 si illisible) et écart avec la table. */
    public static final class Factory {
        public final int functions;
        /** Nul si la table est exactement celle du pont. */
        public final String diff;
        Factory(int functions, String diff) { this.functions = functions; this.diff = diff; }
        @Override public String toString() { return functions + " fonctions" + (diff == null ? "" : ", " + diff); }
    }

    /**
     * Table du service d'usine dont l'APK est donné : numéros lus dans les constantes TRANSACTION_ des classes Stub du
     * SDK radio de cet APK, chargées à part (jamais exécutées au-delà de leurs constantes).
     */
    public static Factory read(String apk) {
        try {
            ClassLoader loader = new PathClassLoader(apk, ClassLoader.getSystemClassLoader().getParent());
            Map<String, Integer> app = transactions(loader.loadClass(APP_STUB));
            return new Factory(app.size(), compare(app, transactions(loader.loadClass(LISTENER_STUB))));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            return new Factory(-1, "illisible (" + e + ")");
        }
    }

    /** Écart entre les tables lues et celle du pont (52 ou 58 fonctions), ou nul. */
    public static String compare(Map<String, Integer> app, Map<String, Integer> listener) {
        int n = app.size();
        if (n != SWI68_FUNCTIONS && n != SWI133_FUNCTIONS) return n + " fonctions";
        for (int i = 0; i < n; i++) {
            Integer code = app.get(FUNCTIONS[i]);
            if (code == null || code != i + 1) return FUNCTIONS[i] + " = " + code + " au lieu de " + (i + 1);
        }
        String[] sent = {"onProgramListChanged", "onCurrentProgramChanged", "onDabServiceLogoChanged"};
        int[] codes = {ON_PROGRAM_LIST_CHANGED, ON_CURRENT_PROGRAM_CHANGED, ON_DAB_SERVICE_LOGO_CHANGED};
        for (int i = 0; i < sent.length; i++) {
            Integer code = listener.get(sent[i]);
            if (code == null || code != codes[i]) return "message " + sent[i] + " = " + code + " au lieu de " + codes[i];
        }
        return null;
    }

    private static Map<String, Integer> transactions(Class<?> stub) throws IllegalAccessException {
        Map<String, Integer> m = new HashMap<>();
        for (Field f : stub.getDeclaredFields()) {
            if (!f.getName().startsWith("TRANSACTION_") || f.getType() != int.class) continue;
            if (!Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            m.put(f.getName().substring("TRANSACTION_".length()), f.getInt(null));
        }
        return m;
    }
}
