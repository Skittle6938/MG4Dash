package app.mg4dash.radio.core;

import java.util.Arrays;

/**
 * Fond posé sous un logo téléchargé (collection de logos, FM comme DAB+) dans le lecteur. Règle du propriétaire
 * (14/12/2026), la même que dans le widget média de MG4Dash :
 *  - plaque, c'est-à-dire un logo plein à bords droits et de couleur uniforme tout le tour (un carré, un rectangle) :
 *    la couleur de son bord, le logo se prolonge dans sa couleur ;
 *  - toute autre forme : le fond du thème de Dash, sauf si au moins la moitié des points du bord du logo s'y perdent
 *    (contraste WCAG sous {@link #LOST_RATIO}) : alors blanc ou presque noir, celui sur lequel il s'en perd le moins.
 * Calcul sur les points ARGB du logo rangés ligne par ligne (testé sur la JVM, sans Android).
 */
public final class LogoBack {
    private LogoBack() {}

    /** Blanc et presque noir (le noir des cases et du lecteur) quand le fond du thème ne va pas. */
    public static final int WHITE = 0xFFFFFFFF, BLACK = 0xFF0B0E14;
    /** Alpha d'un point plein (bords d'une plaque) et d'un point du logo (bord d'une autre forme). */
    public static final int SOLID_ALPHA = 250, EDGE_ALPHA = 128;
    /** Sous cet alpha, un point du tout premier rang n'est qu'un reste d'anticrénelage : sa couleur n'est pas jugée. */
    public static final int FAINT_ALPHA = 32;
    /** Écart toléré sur chaque canal autour de la couleur du bord d'une plaque. */
    public static final int TOLERANCE = 24;
    /** Au plus cette part (en %) de points du bord d'une plaque hors de sa couleur. */
    public static final int OFF_SHARE = 2;
    /** Contraste (rapport WCAG) sous lequel un point du bord se perd sur le fond. */
    static final double LOST_RATIO = 2.0;
    /** Points pris le long d'un côté. */
    private static final int SAMPLES = 48;

    /**
     * Ce qu'il faut savoir d'un logo, calculé une fois : couleur de plaque (null si ce n'en est pas une), bord, et cadre
     * de ses points visibles (null s'il n'y en a aucun) : un logo entouré de vide se dessine aussi grand que les autres.
     */
    public static final class Shape {
        final Integer plate;
        final int[] edge, box;
        Shape(Integer plate, int[] edge, int[] box) { this.plate = plate; this.edge = edge; this.box = box; }
    }

    public static Shape shape(int[] px, int w, int h) {
        int[] box = box(px, w, h);
        if (box == null) return new Shape(null, new int[0], null);
        return new Shape(plate(px, w, box), edge(px, w, box), box);
    }

    /** Fond du logo sur un thème dont le fond est theme (opaque). */
    public static int backing(Shape s, int theme) {
        if (s.plate != null) return s.plate;
        int n = s.edge.length;
        if (n == 0 || lost(s.edge, theme) * 2 < n) return theme;
        int white = lost(s.edge, WHITE), black = lost(s.edge, BLACK);
        if (white != black) return white < black ? WHITE : BLACK;
        return meanRatio(s.edge, WHITE) >= meanRatio(s.edge, BLACK) ? WHITE : BLACK;
    }

    // ── Logo publié à MG4Dash comme une pochette (DAB+, voir Art.cover) ───────

    /** Hauteur de l'image publiée : un carré pour un logo plus large que 4/3 (bannière de 112 × 32), sinon la sienne. */
    public static int coverHeight(int w, int h) { return w * 3 > h * 4 ? w : h; }

    /** Bleu posé sur un point presque noir : assez pour ne plus compter comme noir, trop peu pour se voir. */
    public static final int NOT_BLACK = 40;

    /**
     * Retouche invisible d'un logo posé sur son fond (points opaques rangés ligne par ligne), pour qu'il passe tel quel
     * les contrôles que MG4Dash fait sur une pochette, dans toutes ses versions :
     *  - bandes noires du haut et du bas retirées, l'image agrandie d'autant (MediaStyle.cropBars) : sur un fond presque
     *    noir, un logo large remplirait la carte, derrière les textes. Première et dernière lignes un peu bleues ;
     *  - image presque toute noire écartée (MediaStyle.isBlank) : la première ligne suffit aussi ;
     *  - image d'une seule couleur à sept endroits écartée (MediaHub.blank, pour les vignettes vides du Bluetooth) : le
     *    cas d'un logo large qui laisse voir son fond en son milieu. Un seul de ces points décalé.
     */
    public static void asCover(int[] px, int w, int h) {
        for (int x = 0, last = (h - 1) * w; x < w; x++) {
            px[x] = notBlack(px[x]);
            px[last + x] = notBlack(px[last + x]);
        }
        int centre = px[h / 2 * w + w / 2];
        int[][] points = {{w / 4, h / 4}, {3 * w / 4, h / 4}, {w / 4, 3 * h / 4}, {3 * w / 4, 3 * h / 4}, {w / 2, h / 4}, {w / 2, 3 * h / 4}};
        for (int[] p : points) if (!close(px[p[1] * w + p[0]], centre)) return;
        int blue = centre & 0xFF;
        px[h / 4 * w + w / 4] = (centre & 0xFFFFFF00) | (blue < 128 ? blue + 16 : blue - 16);
    }

    private static int notBlack(int c) {
        return ((c >> 16) & 0xFF) > 28 || ((c >> 8) & 0xFF) > 28 || (c & 0xFF) > 28 ? c : (c & 0xFFFFFF00) | NOT_BLACK;
    }

    private static boolean close(int a, int b) {
        return Math.abs(((a >> 16) & 0xFF) - ((b >> 16) & 0xFF)) < 8 && Math.abs(((a >> 8) & 0xFF) - ((b >> 8) & 0xFF)) < 8
                && Math.abs((a & 0xFF) - (b & 0xFF)) < 8;
    }

    /** Cadre des points visibles (alpha > 0) : {x0, y0, x1, y1} ; null s'il n'y en a aucun. */
    public static int[] box(int[] px, int w, int h) {
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                if (px[row + x] >>> 24 == 0) continue;
                if (x < x0) x0 = x;
                if (x > x1) x1 = x;
                if (y < y0) y0 = y;
                y1 = y;
            }
        }
        return x1 < 0 ? null : new int[]{x0, y0, x1, y1};
    }

    /**
     * Couleur du bord d'une plaque ; null si le logo n'en est pas une. Points pris sur trois anneaux du cadre : le
     * tout premier rang (sa couleur seulement, s'il n'est pas presque transparent), le deuxième et celui à d points du
     * bord (d = 2 % du petit côté, au moins 2), tous deux pleins. Les deux premiers anneaux s'arrêtent à d des coins,
     * le troisième va jusqu'à (d, d) de chaque coin. Un coin arrondi de rayon plus de d + 1 + √(2d) environ n'est pas
     * droit : le point (d, 1) du deuxième anneau sort du logo (10 points sur un logo de 320, où d = 6).
     */
    static Integer plate(int[] px, int w, int[] b) {
        int bw = b[2] - b[0] + 1, bh = b[3] - b[1] + 1;
        if (bw < 16 || bh < 16) return null;
        int d = Math.max(2, Math.round(Math.min(bw, bh) * 0.02f));
        int[] across = along(bw, d), down = along(bh, d);
        int[] pts = new int[3 * 2 * (across.length + down.length)];
        int n = 0;
        for (int inset : new int[]{0, 1, d}) {
            for (int t : across) {
                n = keep(pts, n, px[(b[1] + inset) * w + b[0] + t], inset);
                n = keep(pts, n, px[(b[3] - inset) * w + b[0] + t], inset);
                if (n < 0) return null;
            }
            for (int t : down) {
                n = keep(pts, n, px[(b[1] + t) * w + b[0] + inset], inset);
                n = keep(pts, n, px[(b[1] + t) * w + b[2] - inset], inset);
                if (n < 0) return null;
            }
        }
        if (n == 0) return null;
        int r = median(pts, n, 16), g = median(pts, n, 8), bl = median(pts, n, 0);
        int off = 0;
        for (int i = 0; i < n; i++) {
            int c = pts[i];
            if (Math.abs(((c >> 16) & 0xFF) - r) > TOLERANCE || Math.abs(((c >> 8) & 0xFF) - g) > TOLERANCE
                    || Math.abs((c & 0xFF) - bl) > TOLERANCE) off++;
        }
        if (off * 100 > n * OFF_SHARE) return null;
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    /**
     * Point d'un anneau gardé pour la couleur. Rang 0 : un point presque transparent est laissé de côté. Rangs
     * suivants : un point qui n'est pas plein fait échouer la plaque (-1, qui reste -1 ensuite).
     */
    private static int keep(int[] pts, int n, int c, int inset) {
        if (n < 0) return n;
        int a = c >>> 24;
        if (inset == 0) {
            if (a < FAINT_ALPHA) return n;
        } else if (a < SOLID_ALPHA) return -1;
        pts[n] = c;
        return n + 1;
    }

    /** Positions le long d'un côté de longueur len : de d à len - 1 - d, les deux bouts compris. */
    public static int[] along(int len, int d) {
        int last = len - 1 - d;
        if (last < d) return new int[0];
        int step = Math.max(1, len / SAMPLES);
        int[] out = new int[(last - d) / step + 2];
        int k = 0;
        for (int t = d; t < last; t += step) out[k++] = t;
        out[k++] = last;
        return Arrays.copyOf(out, k);
    }

    private static int median(int[] pts, int n, int shift) {
        int[] v = new int[n];
        for (int i = 0; i < n; i++) v[i] = (pts[i] >> shift) & 0xFF;
        Arrays.sort(v);
        return v[n / 2];
    }

    /** Points du bord : le premier et le dernier point du logo (alpha >= EDGE_ALPHA) de chaque ligne et de chaque colonne. */
    public static int[] edge(int[] px, int w, int[] b) {
        int bw = b[2] - b[0] + 1, bh = b[3] - b[1] + 1;
        int sy = Math.max(1, bh / SAMPLES), sx = Math.max(1, bw / SAMPLES);
        int[] out = new int[2 * ((bh + sy - 1) / sy + (bw + sx - 1) / sx)];
        int n = 0;
        for (int y = b[1]; y <= b[3]; y += sy) {
            int row = y * w, first = -1, last = -1;
            for (int x = b[0]; x <= b[2]; x++) if (px[row + x] >>> 24 >= EDGE_ALPHA) { first = x; break; }
            if (first < 0) continue;
            for (int x = b[2]; x >= first; x--) if (px[row + x] >>> 24 >= EDGE_ALPHA) { last = x; break; }
            out[n++] = px[row + first];
            out[n++] = px[row + last];
        }
        for (int x = b[0]; x <= b[2]; x += sx) {
            int first = -1, last = -1;
            for (int y = b[1]; y <= b[3]; y++) if (px[y * w + x] >>> 24 >= EDGE_ALPHA) { first = y; break; }
            if (first < 0) continue;
            for (int y = b[3]; y >= first; y--) if (px[y * w + x] >>> 24 >= EDGE_ALPHA) { last = y; break; }
            out[n++] = px[first * w + x];
            out[n++] = px[last * w + x];
        }
        return Arrays.copyOf(out, n);
    }

    /** Nombre de points du bord perdus sur ce fond. */
    public static int lost(int[] edge, int bg) {
        int n = 0;
        for (int c : edge) if (ratio(c, bg) < LOST_RATIO) n++;
        return n;
    }

    static double meanRatio(int[] edge, int bg) {
        if (edge.length == 0) return 0;
        double s = 0;
        for (int c : edge) s += ratio(c, bg);
        return s / edge.length;
    }

    /** Rapport de contraste WCAG entre deux couleurs (alpha ignoré), de 1 à 21. */
    static double ratio(int a, int b) {
        double la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    /** Luminance relative WCAG (sRGB linéarisé). */
    static double luminance(int c) {
        return 0.2126 * linear((c >> 16) & 0xFF) + 0.7152 * linear((c >> 8) & 0xFF) + 0.0722 * linear(c & 0xFF);
    }

    private static double linear(int v) {
        double s = v / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }
}
