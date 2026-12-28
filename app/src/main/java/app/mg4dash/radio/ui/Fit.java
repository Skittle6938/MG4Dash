package app.mg4dash.radio.ui;

import android.graphics.Paint;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

/** Textes dessinés par Radio Dash (lecteur, cases, rangée du bas) : la plus grande taille qui tient, puis « … ». */
public final class Fit {
    private Fit() {}

    /** Resserrement le plus fort des lettres, avant de couper un nom trop long. */
    private static final float TIGHT = 0.82f;

    static final Typeface LIGHT = Typeface.create("sans-serif-light", Typeface.NORMAL);
    static final Typeface REGULAR = Typeface.create("sans-serif", Typeface.NORMAL);
    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    public static TextPaint paint(Typeface face, float px, int color) {
        TextPaint p = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        p.setTypeface(face);
        p.setTextSize(px);
        p.setColor(color);
        return p;
    }

    /** Chiffres de même largeur : l'heure et la fréquence ne bougent pas d'un chiffre à l'autre. */
    public static TextPaint digits(TextPaint p) {
        p.setFontFeatureSettings("tnum");
        return p;
    }

    /** Taille entre [min] et [max] pixels à laquelle [s] tient dans [width], [min] s'il ne tient pas ; [p] garde cette taille. */
    public static float size(Paint p, String s, float max, float min, float width) {
        p.setTextSize(max);
        float w = p.measureText(s);
        if (w <= width || w <= 0) return max;
        float size = Math.max(min, (float) Math.floor(max * width / w));
        p.setTextSize(size);
        while (size > min && p.measureText(s) > width) {
            size = Math.max(min, size - 1);
            p.setTextSize(size);
        }
        return size;
    }

    /**
     * [s] à la plus grande taille qui tient (voir size). Trop long à la plus petite, ses lettres se resserrent un peu, puis
     * il est coupé par « … » : « Rire & Chansons » reste entier dans une case étroite.
     */
    public static String line(TextPaint p, String s, float max, float min, float width) {
        p.setTextScaleX(1);
        size(p, s, max, min, width);
        float w = p.measureText(s);
        if (w <= width) return s;
        // Pas à pas : la largeur de chaque lettre est arrondie, elle ne suit pas exactement le resserrement
        for (float k = Math.min(1, (width - 1) / w); ; k -= 0.02f) {
            p.setTextScaleX(Math.max(TIGHT, k));
            if (p.measureText(s) <= width) return s;
            if (k <= TIGHT) break;
        }
        return TextUtils.ellipsize(s, p, Math.max(0, width), TextUtils.TruncateAt.END).toString();
    }

    /** Texte sur [lines] lignes au plus, coupé par « … » au-delà. */
    public static StaticLayout block(TextPaint p, String s, float width, int lines) {
        return StaticLayout.Builder.obtain(s, 0, s.length(), p, Math.max(1, (int) width))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).setLineSpacing(0, 1.06f)
                .setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).build();
    }

    /** Hauteur d'une ligne, sans marge en plus. */
    public static float height(Paint p) {
        Paint.FontMetrics m = p.getFontMetrics();
        return m.descent - m.ascent;
    }

    /** Ligne de base d'un texte centré en hauteur sur [y]. */
    public static float middle(Paint p, float y) {
        Paint.FontMetrics m = p.getFontMetrics();
        return y - (m.ascent + m.descent) / 2;
    }
}
