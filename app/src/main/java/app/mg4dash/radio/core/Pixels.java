package app.mg4dash.radio.core;

import android.graphics.Bitmap;
import android.graphics.Color;

/**
 * Ce qu'il faut savoir d'une image pour bien la montrer : la forme d'un logo et ses tons (pour choisir son fond), sa couleur
 * vive (celle du bouton lecture), une image toute noire, et une image sans ses bandes noires.
 */
public final class Pixels {
    private Pixels() {}

    /** Forme de chaque logo (plaque, points du bord), calculée une fois. */
    private static final java.util.Map<Bitmap, LogoBack.Shape> shapes = new java.util.WeakHashMap<>();

    static LogoBack.Shape shapeOf(Bitmap logo) {
        synchronized (shapes) {
            LogoBack.Shape s = shapes.get(logo);
            if (s != null) return s;
        }
        int w = logo.getWidth(), h = logo.getHeight();
        int[] px = new int[w * h];
        logo.getPixels(px, 0, w, 0, 0, w, h);
        LogoBack.Shape s = LogoBack.shape(px, w, h);
        synchronized (shapes) { shapes.put(logo, s); }
        return s;
    }

    /** Luminosité (0 à 255) d'une couleur. */
    public static int luma(int color) {
        return (((color >> 16) & 0xFF) * 30 + ((color >> 8) & 0xFF) * 59 + (color & 0xFF) * 11) / 100;
    }

    /** Au-dessus de LIGHT_POINT un point est clair (blanc, jaune vif), sous DARK_POINT il est sombre (noir, bleu nuit). */
    public static final int LIGHT_POINT = 200, DARK_POINT = 60;

    /**
     * Ce qu'il faut savoir d'un logo pour lui choisir un fond, gardé avec lui : part des points opaques clairs et
     * part des points sombres (en millièmes), 1 si le logo est plein (moins de CLEAR_SHARE % de transparence dans
     * son cadre : il porte déjà son fond), et sa luminosité moyenne (-1 s'il n'a aucun point opaque).
     */
    public static int[] shades(Bitmap logo) {
        synchronized (shadesOf) {
            int[] known = shadesOf.get(logo);
            if (known != null) return known;
        }
        int w = logo.getWidth(), h = logo.getHeight(), step = Math.max(1, Math.max(w, h) / 40);
        int cols = (w + step - 1) / step, rows = (h + step - 1) / step;
        int[] px = new int[w * h];
        logo.getPixels(px, 0, w, 0, 0, w, h);
        int[] lumas = new int[cols * rows];
        int k = 0;
        for (int y = 0; y < h; y += step) {
            int rowOff = y * w;
            for (int x = 0; x < w; x += step) {
                int c = px[rowOff + x];
                lumas[k++] = (c >>> 24) < 128 ? -1 : luma(c);
            }
        }
        int[] out = shades(lumas, cols);
        synchronized (shadesOf) { shadesOf.put(logo, out); }
        return out;
    }
    private static final java.util.Map<Bitmap, int[]> shadesOf = new java.util.WeakHashMap<>();
    private static final java.util.Map<Bitmap, Boolean> blanks = new java.util.WeakHashMap<>();
    private static final java.util.Map<Bitmap, Integer> vivids = new java.util.WeakHashMap<>();
    private static final Integer NO_VIVID = 0;

    /**
     * Sous cette part (en %) de points transparents dans son cadre, un logo est plein : des coins arrondis
     * transparents (Voltage, environ 5 %) n'en font pas un logo transparent. Même règle que MG4Dash (12/12/2026) ;
     * les vrais logos transparents en ont 20 % et plus.
     */
    public static final int CLEAR_SHARE = 10;

    /** Même calcul sur une grille de luminosités (-1 = point transparent), rangée ligne par ligne. */
    public static int[] shades(int[] lumas, int cols) {
        int n = 0, light = 0, dark = 0, x0 = Integer.MAX_VALUE, x1 = -1, y0 = Integer.MAX_VALUE, y1 = -1;
        long sum = 0;
        for (int i = 0; i < lumas.length; i++) {
            int l = lumas[i];
            if (l < 0) continue;
            n++; sum += l;
            if (l >= LIGHT_POINT) light++; else if (l < DARK_POINT) dark++;
            int x = i % cols, y = i / cols;
            x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
        }
        if (n == 0) return new int[]{0, 0, 0, -1};
        int box = (x1 - x0 + 1) * (y1 - y0 + 1);
        return new int[]{light * 1000 / n, dark * 1000 / n, (box - n) * 100 < box * CLEAR_SHARE ? 1 : 0, (int) (sum / n)};
    }

    /** Fonds unis d'une case : celui du thème sombre et celui du thème clair. */
    public static final int CARD_DARK = 0xFF0B0E14, CARD_LIGHT = 0xFFFFFFFF;
    /** À partir de cette part (en millièmes) de points clairs, ou sombres, un logo se perdrait sur un fond du même ton. */
    public static final int LOST_SHARE = 150;

    /**
     * Fond uni posé sous un logo téléchargé dans une case (FM comme DAB+) : celui du thème, blanc en clair et presque
     * noir en sombre, sauf si le logo s'y perdrait. Un logo blanc (franceinfo) reste donc sur fond sombre en thème
     * clair, un logo noir sur fond blanc en thème sombre. Un logo plein porte déjà son fond : celui du thème.
     */
    public static int tileBacking(int lightShare, int darkShare, boolean filled, boolean lightTheme) {
        if (filled) return lightTheme ? CARD_LIGHT : CARD_DARK;
        if (lightTheme) return lightShare >= LOST_SHARE && lightShare >= darkShare ? CARD_DARK : CARD_LIGHT;
        return darkShare >= LOST_SHARE && darkShare > lightShare ? CARD_LIGHT : CARD_DARK;
    }

    public static int tileBacking(Bitmap logo, boolean lightTheme) {
        int[] s = shades(logo);
        return tileBacking(s[0], s[1], s[2] == 1, lightTheme);
    }

    /** Image presque uniformément noire. */
    public static boolean isBlank(Bitmap b) {
        synchronized (blanks) {
            Boolean known = blanks.get(b);
            if (known != null) return known;
        }
        int w = b.getWidth(), h = b.getHeight();
        int step = Math.max(1, w / 24), bright = 0, n = 0;
        int[] row = new int[w];
        for (int y = 0; y < h; y += step) {
            b.getPixels(row, 0, w, 0, y, w, 1);
            for (int x = 0; x < w; x += step) {
                int c = row[x]; n++;
                if (((c >> 16) & 0xFF) > 24 || ((c >> 8) & 0xFF) > 24 || (c & 0xFF) > 24) bright++;
            }
        }
        boolean res = n > 0 && bright * 50 < n;
        synchronized (blanks) { blanks.put(b, res); }
        return res;
    }

    /** Image sans ses bandes noires en haut et en bas (au plus 35 % retirés de chaque côté). */
    public static Bitmap cropBars(Bitmap b, int frameW, int frameH) {
        int h = b.getHeight(), w = b.getWidth();
        if (h < 20 || w < 20) return b;
        int max = h * 35 / 100, top = 0, bottom = 0;
        int[] row = new int[w];
        while (top < max && darkRow(b, top, row, w)) top++;
        while (bottom < max && darkRow(b, h - 1 - bottom, row, w)) bottom++;
        if (top + bottom < h / 20) return b;
        // Pas plus que ce qui garde l'image agrandie dans la largeur du panneau (jamais rognée sur les côtés)
        int minH = (int) (((long) w * frameH + frameW - 1) / frameW);
        int newH = Math.max(h - top - bottom, minH);
        if (newH >= h) return b;
        int cut = h - newH;
        int cutTop = Math.min(top, Math.round(cut * top / (float) (top + bottom)));
        return Bitmap.createBitmap(b, 0, cutTop, w, newH);
    }

    private static boolean darkRow(Bitmap b, int y, int[] row, int w) {
        b.getPixels(row, 0, w, 0, y, w, 1);
        int step = Math.max(1, w / 60), n = 0, bright = 0;
        for (int x = 0; x < w; x += step) {
            int c = row[x]; n++;
            if (((c >> 16) & 0xFF) > 28 || ((c >> 8) & 0xFF) > 28 || (c & 0xFF) > 28) bright++;
        }
        return bright * 20 <= n;   // au plus 5 % de pixels clairs
    }

    /** Couleur vive dominante : la teinte (par tranches de 30°) qui pèse le plus en saturation × luminosité. */
    static Integer vividColor(Bitmap b) {
        synchronized (vivids) {
            Integer known = vivids.get(b);
            if (known != null) return known == NO_VIVID ? null : known;
        }
        int bw = b.getWidth(), bh = b.getHeight();
        float[] w = new float[12], hsv = new float[3];
        float[][] sum = new float[12][3];
        int step = Math.max(1, bw / 80);
        int[] row = new int[bw];
        for (int y = 0; y < bh; y += step) {
            b.getPixels(row, 0, bw, 0, y, bw, 1);
            for (int x = 0; x < bw; x += step) {
                Color.colorToHSV(row[x], hsv);
                if (hsv[1] < 0.35f || hsv[2] < 0.45f) continue;
                int k = ((int) (hsv[0] / 30f)) % 12; float wt = hsv[1] * hsv[2];
                w[k] += wt; sum[k][0] += hsv[0] * wt; sum[k][1] += hsv[1] * wt; sum[k][2] += hsv[2] * wt;
            }
        }
        int best = 0;
        for (int k = 1; k < 12; k++) if (w[k] > w[best]) best = k;
        Integer out = w[best] == 0f ? null
                : Color.HSVToColor(new float[]{sum[best][0] / w[best], Math.max(0.65f, sum[best][1] / w[best]), Math.max(0.85f, sum[best][2] / w[best])});
        synchronized (vivids) { vivids.put(b, out == null ? NO_VIVID : out); }
        return out;
    }
}
