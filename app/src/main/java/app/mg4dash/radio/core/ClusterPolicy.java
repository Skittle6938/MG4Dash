package app.mg4dash.radio.core;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Règles d'affichage de la carte média Radio Dash sur le combiné d'instrumentation (MG4Radio #35 #11), alignées sur
 * ClusterMediaPolicy et ClusterYield de MG4Link. Logique pure (sans Android) pour être testée sur la JVM.
 */
public final class ClusterPolicy {
    private ClusterPolicy() {}

    /** Broadcast d'arbitrage partagé avec MG4Link et les applis tierces (ex. MG4 Control). */
    public static final String ACTION_YIELD_LINK = "com.allgo.app.androidauto.CLUSTER_YIELD";
    /** Broadcast d'arbitrage propre à Radio Dash. */
    public static final String ACTION_YIELD_RADIO = "app.mg4dash.radiodash.CLUSTER_YIELD";
    /** Broadcast d'arbitrage ciblé sur le paquet radio SAIC (relayé par le bridge A9). */
    public static final String ACTION_YIELD_SAIC_RADIO = "com.saicmotor.radio.CLUSTER_YIELD";

    public static final String EXTRA_HIDDEN = "hidden";
    public static final String EXTRA_PAGE = "page";

    public static final long YIELD_HOLD_MS = 60_000L;

    /** IPK_CLUSTER_TAB_BTN_STS : page affichée par le combiné (1 navigation, 2 média). */
    public static final int TAB_PROPERTY = 0x21407b18;
    /** SENSOR_TYPE_GEAR_STS : rapport brut (1 P, 2 R, 3 N, 4 D). */
    public static final int GEAR_PROPERTY = 0x2140156e;
    public static final int TAB_MEDIA = 2;
    public static final long TAB_FRESH_MS = 1_000L;
    public static final int RAW_REVERSE = 2;
    public static final int MAX_SIDE = 260;

    /** Réglage Settings.Global (désactivé par défaut, activé uniquement à "1"). */
    public static final String PREF_KEY = "radiodash_cluster_art";
    /** Réglage Settings.Global pour les bords fondus (désactivé par défaut, activé à "1"). */
    public static final String FADE_KEY = "radiodash_cluster_fade";

    /** Rayon des coins nets (ClusterMediaCard), des coins fondus (ClusterVideo.CLUSTER_CORNER) et largeur du fondu, sur 260 px. */
    public static final float CORNER_RADIUS = 14f;
    public static final float FADE_CORNER_RADIUS = 12f;
    public static final float EDGE_FADE = 16f;

    /** Assombrissement adaptatif des pochettes/logos trop lumineux sur le combiné (#35). */
    public static final int DIM_LUMA_START = 140;
    public static final int DIM_MIN_CHANNEL = 168;

    /** Valeurs PlaybackState sans Android : évite toute dépendance Android pour les tests JVM. */
    public static final int STATE_NONE = 0;
    public static final int STATE_STOPPED = 1;
    public static final int STATE_PAUSED = 2;
    public static final int STATE_PLAYING = 3;
    public static final int STATE_BUFFERING = 6;
    public static final int STATE_ERROR = 7;

    /** Codes sources audio SAIC : radio = 1..4 ; 5 BT, 6/7 USB, 50 CarPlay, 70 Android Auto. */
    public static final int RADIO_SRC_MIN = 1;
    public static final int RADIO_SRC_MAX = 4;

    private static final AtomicLong mediaYieldUntilMs = new AtomicLong(0L);

    public static boolean enabled(String value) {
        return value != null && "1".equals(value.trim());
    }

    public static boolean fadeEnabled(String value) {
        return value != null && "1".equals(value.trim());
    }

    /** Vrai si la source audio voiture connue appartient à une autre source que la radio (BT/USB/CarPlay/AA). */
    public static boolean isOtherCarSource(Integer carSource) {
        return carSource != null && carSource > 0 && (carSource < RADIO_SRC_MIN || carSource > RADIO_SRC_MAX);
    }

    /** Vrai si la radio détient le focus, est en lecture/pause/buffering et qu'aucune autre source/session n'est active. */
    public static boolean hasRadioFocus(boolean radioManagerFocus, int playbackState, boolean otherSessionPlaying, Integer carSource) {
        if (!radioManagerFocus || otherSessionPlaying || isOtherCarSource(carSource)) return false;
        return playbackState == STATE_PLAYING || playbackState == STATE_PAUSED || playbackState == STATE_BUFFERING;
    }

    /** Même logique que ClusterMediaPolicy.isOtherPlayingSession de MG4Link. */
    public static boolean isOtherPlayingSession(String packageName, boolean isPlaying, String ownPackageName) {
        return isPlaying && packageName != null && !packageName.trim().isEmpty() && !packageName.equals(ownPackageName);
    }

    /** Alpha (0..255) du masque SDF smoothstep identique à ClusterGuidanceCard.backdrop de MG4Link. */
    public static int fadeAlpha(float x, float y, int side, float radius, float fadeWidth) {
        if (side <= 0) return 0;
        float half = side / 2f;
        float qx = Math.abs(x + 0.5f - half) - (half - radius);
        float qy = Math.abs(y + 0.5f - half) - (half - radius);
        float dist = (float) Math.hypot(Math.max(qx, 0f), Math.max(qy, 0f)) + Math.min(Math.max(qx, qy), 0f) - radius;
        float linear = fadeWidth > 0f ? (-dist / fadeWidth) : (0.5f - dist);
        if (linear <= 0f) return 0;
        if (linear >= 1f) return 255;
        float alpha = fadeWidth > 0f ? linear * linear * (3f - 2f * linear) : linear;
        return Math.max(0, Math.min(255, Math.round(alpha * 255f)));
    }

    /** Canal multiplicateur (DIM_MIN_CHANNEL..255) pour atténuer les pochettes/logos trop lumineux sur le combiné. */
    public static int dimChannel(int avgLuma) {
        int luma = Math.max(0, Math.min(255, avgLuma));
        if (luma <= DIM_LUMA_START) return 255;
        float t = (float) (luma - DIM_LUMA_START) / (255 - DIM_LUMA_START);
        int c = Math.round(255f - t * (255 - DIM_MIN_CHANNEL));
        return Math.max(DIM_MIN_CHANNEL, Math.min(255, c));
    }

    /** Couleur de filtre PorterDuff.MULTIPLY (0 si aucun assombrissement nécessaire). */
    public static int dimMultiplyColor(int avgLuma) {
        int c = dimChannel(avgLuma);
        if (c >= 255) return 0;
        return 0xFF000000 | (c << 16) | (c << 8) | c;
    }

    /** Assombrit une couleur ARGB avec le même facteur que le filtre MULTIPLY (ex. fond uni de logo). */
    public static int dimColor(int argb, int avgLuma) {
        int c = dimChannel(avgLuma);
        if (c >= 255) return argb;
        int a = (argb >>> 24) & 0xFF;
        int r = (((argb >>> 16) & 0xFF) * c + 127) / 255;
        int g = (((argb >>> 8) & 0xFF) * c + 127) / 255;
        int b = ((argb & 0xFF) * c + 127) / 255;
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Une demande sur "navigation" seule laisse la page média libre ; tout le reste cède la place. */
    public static boolean affectsMedia(String page) {
        return !"navigation".equals(page);
    }

    /** Enregistre une demande de retrait/retour ; vrai si l'état effectif change. */
    public static boolean requestYield(boolean hidden, String page, long nowMs) {
        if (!affectsMedia(page)) return false;
        boolean was = yielded(nowMs);
        mediaYieldUntilMs.set(hidden ? nowMs + YIELD_HOLD_MS : 0L);
        return was != yielded(nowMs);
    }

    public static boolean yielded(long nowMs) {
        return nowMs < mediaYieldUntilMs.get();
    }

    public static void resetYield() {
        mediaYieldUntilMs.set(0L);
    }

    public static boolean visible(boolean enabled, boolean hasFocus, boolean hasContent, boolean yielded,
                           Integer tab, long tabAgeMs, Integer gearRaw, boolean screenOn) {
        return enabled && hasFocus && hasContent && !yielded && screenOn
                && tab != null && tab == TAB_MEDIA && tabAgeMs <= TAB_FRESH_MS
                && (gearRaw == null || gearRaw != RAW_REVERSE);
    }

    /** Position et côté du carré dans la zone libre à droite des compteurs du combiné (même formule que MG4Link). */
    public static int[] bounds(int width, int height) {
        int side = Math.max(0, Math.min(MAX_SIDE, Math.min(width, height)));
        int x = width >= 424 + side ? (width + 424 - side) / 2 : (width - side) / 2;
        int y = height >= 32 + side ? (height + 32 - side) / 2 : (height - side) / 2;
        return new int[]{x, y, side};
    }
}
