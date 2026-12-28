package app.mg4dash.radio.core;

/**
 * Indicateur de réception DAB+ du lecteur (MG4Radio #22) : 4 barres à la place de l'antenne devant le nom du multiplex.
 *
 * Mesure : la trame 0c du tuner, toutes les 2 s en DAB+ (voir Reception et DabFallback) ; octet 1 = qualité du son en %
 * (100 reçu, 0 coupé), octet 2 = état (0 bon, 1 dégradé, 2 perdu). Barres : 4 dès 90 %, 3 dès 70 %, 2 dès 40 %, 1 en
 * dessous ; orange quand l'état est dégradé ; toutes éteintes, avec « Non reçue », quand la station est perdue (état 2
 * ou qualité 0).
 *
 * L'antenne reste tant que rien de sûr n'est mesuré : pendant les 8 s qui suivent un accord (trame 01, la qualité y
 * reste à 0 le temps de caler), sauf si une vraie mesure arrive avant ; pareil au début de chaque lecture du journal
 * du tuner (reset : un accord a pu passer sans être vu, par exemple en passant de FM à DAB+ ou en changeant de
 * station au volant radio fermée) ; et sans mesure depuis 6 s (lecture du tuner pas encore lancée, ou arrêtée).
 */
public final class Signal {
    private Signal() {}

    /** Ce que montre l'indicateur : l'antenne, des barres (bonne réception), orange (dégradée) ou éteintes (perdue). */
    public static final int UNKNOWN = -1, GOOD = 0, WEAK = 1, LOST = 2;
    /** Plus de mesure depuis ce temps : l'antenne revient (une mesure toutes les 2 s en DAB+). */
    public static final long STALE_MS = 6_000;
    /** Barres orange (réception dégradée) et texte « Non reçue » (station perdue), comme sur la maquette. */
    public static final int WEAK_COLOR = 0xFFFFB300, LOST_COLOR = 0xFFFF6B6B;

    /** Barres allumées pour une qualité en % : 4 dès 90, 3 dès 70, 2 dès 40, 1 au-dessous, 0 si le son est coupé. */
    public static int bars(int quality) {
        if (quality >= 90) return 4;
        if (quality >= 70) return 3;
        if (quality >= 40) return 2;
        return quality > 0 ? 1 : 0;
    }

    /** État d'une mesure : perdue (état 2 ou qualité 0), dégradée (état 1), sinon bonne. */
    public static int state(int quality, int status) {
        if (status == 2 || quality <= 0) return LOST;
        return status == 1 ? WEAK : GOOD;
    }

    /**
     * {état, barres allumées} à montrer à l'instant now (même horloge que les mesures : SystemClock.elapsedRealtime) ;
     * {UNKNOWN, 0} pour l'antenne. frameAt = 0 : aucune mesure ; tunedAt = 0 : aucun accord vu.
     */
    public static int[] shown(long now, long frameAt, int quality, int status, long tunedAt) {
        if (frameAt <= 0 || now - frameAt > STALE_MS) return new int[]{UNKNOWN, 0};
        boolean settling = tunedAt > 0 && now - tunedAt < DabFallback.SETTLE_MS;
        if (settling && (frameAt < tunedAt || quality <= 0)) return new int[]{UNKNOWN, 0};
        int s = state(quality, status);
        return new int[]{s, s == LOST ? 0 : bars(quality)};
    }

    // ── Dernière mesure, écrite par le fil de lecture du tuner ────────────────

    /** {heure, qualité, état} de la dernière trame 0c ; null avant la première. */
    private static volatile long[] last;
    private static volatile long tunedAt;

    /** Fil de lecture du tuner (Reception.read) : chaque trame « Respond#86 » ; rien d'écrit nulle part. */
    public static void frame(int[] f, long now) {
        if (f == null || f.length < 1) return;
        if (f[0] == 0x01) { tunedAt = now; return; }
        if (f[0] != 0x0c) return;
        last = new long[]{now, f.length > 1 ? f[1] : 0, f.length > 2 ? f[2] : 0};
    }

    /**
     * Début d'une lecture du journal du tuner (Reception.read, à chaque logcat lancé) : ce qui s'est passé avant n'a
     * pas été vu. L'ancienne mesure est oubliée et le délai d'un accord s'ouvre : l'antenne reste jusqu'à une vraie
     * mesure, au plus DabFallback.SETTLE_MS, au lieu de « Non reçue » pendant que la station cale.
     */
    public static void reset(long now) {
        tunedAt = now;
        last = null;
    }

    /** Ce que montre l'indicateur maintenant (voir shown). */
    public static int[] now(long now) {
        long[] l = last;
        return l == null ? new int[]{UNKNOWN, 0} : shown(now, l[0], (int) l[1], (int) l[2], tunedAt);
    }

    /** Qualité DAB+ en % (0..100) si une mesure récente est disponible, -1 sinon. */
    public static int quality(long now) {
        long[] l = last;
        if (l == null || shown(now, l[0], (int) l[1], (int) l[2], tunedAt)[0] == UNKNOWN) return -1;
        return (int) Math.max(0, Math.min(100, l[1]));
    }
}
