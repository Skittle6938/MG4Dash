package app.mg4dash.radio.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.ScrollView;

/**
 * Barre de défilement des stations, au bord du volet : la seule marque qu'il y a d'autres stations dessous (le propriétaire
 * ne veut pas de fondu en bas des listes). Absente quand tout tient. Posée au premier plan du volet.
 */
public final class ScrollMark extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private int top = -1, height;

    ScrollMark(float density, int color) {
        d = density;
        paint.setColor(color);
    }

    /** Suit la liste ; ne redessine que si la barre bouge. */
    void follow(ScrollView list) {
        View content = list.getChildCount() == 0 ? null : list.getChildAt(0);
        int room = list.getHeight(), all = content == null ? 0 : content.getHeight() + list.getPaddingTop() + list.getPaddingBottom();
        int track = Math.round(room - 40 * d), t = -1, h = 0;
        if (content != null && room > 0 && track > 0 && all > room + 1) {
            h = Math.max(Math.round(48 * d), Math.round(track * (room / (float) all)));
            int max = all - room, y = Math.max(0, Math.min(max, list.getScrollY()));
            t = Math.round(20 * d + (track - h) * (y / (float) max));
        }
        if (t == top && h == height) return;
        top = t;
        height = h;
        invalidateSelf();
    }

    @Override public void draw(Canvas c) {
        if (top < 0) return;
        Rect b = getBounds();
        float right = b.right - 7 * d, y = b.top + top;
        c.drawRoundRect(right - 6 * d, y, right, y + height, 3 * d, 3 * d, paint);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }

    @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
