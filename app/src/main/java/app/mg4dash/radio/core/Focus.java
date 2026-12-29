package app.mg4dash.radio.core;

import android.content.Context;
import android.util.Log;

/**
 * Focus audio de la radio (RadioService.onAudioFocusChange). La radio d'origine reprend la lecture chaque fois que
 * le son lui revient, même après une perte définitive, et son traitement d'une perte temporaire (-2) appelle
 * closeRadio() → RadioTuner.setMute(false) même si la radio a été mise en pause. Sur SWI69, le gestionnaire de sources
 * de la voiture décide : rien ne change. Sur les anciens firmwares (lanceur com.saicmotor.hmi.launcher, SWI68 /
 * SWI133 / SWI165…), d'autres applis rendent et reprennent le son :
 *  - CarPlay (MG4Dash #99) ;
 *  - le SystemUI, qui demande puis rend un focus transitoire à chaque changement de rapport (marche arrière,
 *    MG4Radio #30 : avec la baisse de volume en marche arrière, setMute(false) réveillait une radio en pause).
 * Là, la radio ignore -2 / -3 / +1 dès qu'elle ne détient plus le focus (mHasAudioFocus) ou qu'elle a été mise en
 * pause par l'utilisateur (mStoppedByUser). Une perte définitive (-1) suit toujours le code d'origine (abandon du
 * focus). Quand la radio joue (focus actif et non en pause), tout se passe comme avant : reprise après un appel,
 * un guidage, Siri ou la marche arrière.
 */
public final class Focus {
    private static final String TAG = "RadioDash";
    private static Boolean legacy;

    private Focus() {}

    /**
     * @param hasFocus la radio détient le focus (RadioService.mHasAudioFocus) avant ce changement
     * @param stoppedByUser la radio a été mise en pause par l'utilisateur (RadioService.mStoppedByUser)
     * @return true pour ignorer ce changement de focus (le code d'origine n'est pas exécuté)
     */
    public static boolean skip(Context c, int change, boolean hasFocus, boolean stoppedByUser) {
        try {
            if (!legacy(c)) return false;
            switch (change) {
                case -1:
                    Log.i(TAG, "focus audio perdu (définitif)");
                    return false;
                case -2: case -3:
                    if (!hasFocus || stoppedByUser) {
                        Log.i(TAG, "focus audio perdu (temporaire) " + (!hasFocus ? "sans focus actif" : "en pause") + " : ignoré");
                        return true;
                    }
                    Log.i(TAG, "focus audio perdu (temporaire)");
                    return false;
                case 1:
                    if (!hasFocus || stoppedByUser) {
                        Log.i(TAG, "focus audio rendu " + (!hasFocus ? "sans focus actif" : "en pause") + " : pas de reprise");
                        return true;
                    }
                    Log.i(TAG, "focus audio rendu : reprise");
                    return false;
                default: return false;
            }
        } catch (Throwable t) {
            Log.w(TAG, "focus audio : " + t);
            return false;
        }
    }

    /** Ancien firmware : lanceur hmi.launcher (SWI68 / SWI165…) au lieu de celui de SWI69. */
    static boolean legacy(Context c) {
        if (legacy == null) {
            boolean l;
            try { c.getPackageManager().getPackageInfo("com.saicmotor.hmi.launcher", 0); l = true; }
            catch (Throwable t) { l = false; }
            legacy = l;
            Log.i(TAG, "focus audio : " + (l ? "ancien firmware, pas de reprise sans focus actif ni en pause" : "comportement d'origine"));
        }
        return legacy;
    }
}
