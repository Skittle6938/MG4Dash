package app.mg4dash.radio.core;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Carte média carrée affichée par-dessus la page média du combiné d'instrumentation (style identique à ClusterMediaCard
 * de MG4Link, sans boutons car le combiné n'est pas tactile). Toutes les mesures sont en pixels du combiné, mis à
 * l'échelle depuis 260 px. Supporte en option le fondu des bords et coins identique à ClusterGuidanceCard de MG4Link.
 */
public final class ClusterCard {
    private static final int BACKGROUND = 0xFF06252C;
    private static final int ACCENT = 0xFF00D2FF;
    private static final int DARK_BACK = 0xFF0C0E11;
    private static final int LIGHT_BACK = 0xFFACB3BC;

    private final float scale;
    final CardView view;
    private final ImageView art;
    private final TextView placeholder;
    private final TextView title;
    private final TextView subtitle;

    private String boundTitle;
    private String boundSubtitle;
    private Bitmap boundCover;
    private boolean boundIsLogo;
    private boolean coverBound;

    ClusterCard(Context context, int side) {
        scale = side / 260f;
        final float radius = px(ClusterPolicy.CORNER_RADIUS);
        view = new CardView(context);
        view.setCardBackground(BACKGROUND);
        view.setClipToOutline(true);
        view.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), radius);
            }
        });

        art = new ImageView(context);
        view.addView(art, new FrameLayout.LayoutParams(side, side));

        placeholder = new TextView(context);
        placeholder.setText("♪");
        placeholder.setGravity(Gravity.CENTER);
        placeholder.setTextColor(ACCENT);
        placeholder.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(90f));
        view.addView(placeholder, new FrameLayout.LayoutParams(side, px(190f)));

        View shade = new View(context);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xE6060A10, 0xB3060A10, 0x00060A10}));
        view.addView(shade, new FrameLayout.LayoutParams(side, px(150f), Gravity.BOTTOM));

        title = line(context, 20f, Color.WHITE, 42f, true);
        title.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        title.setMarqueeRepeatLimit(2);
        title.setSelected(true);
        subtitle = line(context, 15f, 0xFFE6E6EA, 20f, false);
    }

    private TextView line(Context context, float size, int color, float bottom, boolean bold) {
        TextView t = new TextView(context);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, px(size));
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        lp.leftMargin = px(16f);
        lp.rightMargin = px(16f);
        lp.bottomMargin = px(bottom);
        view.addView(t, lp);
        return t;
    }

    private int px(float v) {
        return Math.round(v * scale);
    }

    void bind(String stationTitle, String sub, Bitmap cover, boolean isLogo, boolean fadedEdges) {
        view.setFadedEdges(fadedEdges);
        String safeTitle = stationTitle == null ? "" : stationTitle;
        String safeSub = sub == null ? "" : sub;
        if (!safeTitle.equals(boundTitle)) {
            boundTitle = safeTitle;
            title.setText(safeTitle);
        }
        if (!safeSub.equals(boundSubtitle)) {
            boundSubtitle = safeSub;
            subtitle.setText(safeSub);
            subtitle.setVisibility(safeSub.isEmpty() ? View.GONE : View.VISIBLE);
            int bottom = px(safeSub.isEmpty() ? 20f : 42f);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) title.getLayoutParams();
            if (lp.bottomMargin != bottom) {
                lp.bottomMargin = bottom;
                title.setLayoutParams(lp);
            }
        }
        if (!coverBound || boundCover != cover || boundIsLogo != isLogo) {
            coverBound = true;
            boundCover = cover;
            boundIsLogo = isLogo;
            if (cover == null || cover.isRecycled()) {
                art.setImageDrawable(null);
                art.clearColorFilter();
                art.setVisibility(View.GONE);
                placeholder.setVisibility(View.VISIBLE);
                art.setPadding(0, 0, 0, 0);
                view.setCardBackground(BACKGROUND);
            } else if (isLogo) {
                art.setVisibility(View.VISIBLE);
                placeholder.setVisibility(View.GONE);
                art.setScaleType(ImageView.ScaleType.FIT_CENTER);
                art.setPadding(px(20f), px(20f), px(20f), px(76f));
                art.setImageBitmap(cover);
                int back = DARK_BACK;
                try {
                    back = Pixels.tileBacking(cover, false) == Pixels.CARD_DARK ? DARK_BACK : LIGHT_BACK;
                    back = LogoBack.backing(Pixels.shapeOf(cover), back);
                } catch (Throwable ignored) {}
                int avgLuma = sampleAverageLuma(cover, back);
                applyDim(avgLuma);
                view.setCardBackground(ClusterPolicy.dimColor(back, avgLuma));
            } else {
                art.setVisibility(View.VISIBLE);
                placeholder.setVisibility(View.GONE);
                art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                art.setPadding(0, 0, 0, 0);
                art.setImageBitmap(cover);
                applyDim(sampleAverageLuma(cover, BACKGROUND));
                view.setCardBackground(BACKGROUND);
            }
        }
    }

    private void applyDim(int avgLuma) {
        int tint = ClusterPolicy.dimMultiplyColor(avgLuma);
        if (tint != 0) art.setColorFilter(tint, PorterDuff.Mode.MULTIPLY);
        else art.clearColorFilter();
    }

    private static int sampleAverageLuma(Bitmap bmp, int fallbackBack) {
        if (bmp == null || bmp.isRecycled()) return 0;
        int w = bmp.getWidth(), h = bmp.getHeight();
        if (w <= 0 || h <= 0) return 0;
        int br = Color.red(fallbackBack), bg = Color.green(fallbackBack), bb = Color.blue(fallbackBack);
        long sum = 0;
        try {
            for (int iy = 0; iy < 8; iy++) {
                int y = Math.min(h - 1, (iy * h + h / 2) / 8);
                for (int ix = 0; ix < 8; ix++) {
                    int x = Math.min(w - 1, (ix * w + w / 2) / 8);
                    int p = bmp.getPixel(x, y);
                    int a = Color.alpha(p);
                    int r = Color.red(p), g = Color.green(p), b = Color.blue(p);
                    if (a < 255) {
                        r = (r * a + br * (255 - a)) / 255;
                        g = (g * a + bg * (255 - a)) / 255;
                        b = (b * a + bb * (255 - a)) / 255;
                    }
                    sum += (299 * r + 587 * g + 114 * b) / 1000;
                }
            }
        } catch (Throwable ignored) {
            return 0;
        }
        return (int) (sum / 64);
    }

    void release() {
        view.release();
    }

    private static Bitmap sharedFadeMask;
    private static int sharedMaskW, sharedMaskH;
    private static float sharedMaskScale;

    final class CardView extends FrameLayout {
        private int cardBgColor = BACKGROUND;
        private boolean fadedEdges;
        private Bitmap fadeMask;
        private int maskW;
        private int maskH;
        private static int sharedFadeColor;
        private int vignetteColor;
        private final Paint bgPaint = new Paint();
        private final Paint vignettePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        CardView(Context context) {
            super(context);
        }

        void setCardBackground(int color) {
            cardBgColor = color;
            if (!fadedEdges) {
                setBackgroundColor(color);
            } else {
                invalidate();
            }
        }

        void setFadedEdges(boolean fade) {
            if (fadedEdges == fade) return;
            fadedEdges = fade;
            if (fade) {
                setBackground(null);
                setClipToOutline(false);
            } else {
                // Ne pas appeler recycle() tant que CardView est attachée au RenderThread (Android 9).
                fadeMask = null;
                maskW = 0;
                maskH = 0;
                setBackgroundColor(cardBgColor);
                setClipToOutline(true);
            }
            invalidate();
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            if (!fadedEdges) {
                super.dispatchDraw(canvas);
                return;
            }
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) {
                super.dispatchDraw(canvas);
                return;
            }
            // Cluster background is opaque: draw solid fill, children, then cached inverse edge-vignette
            // with standard SRC_OVER (zero per-frame saveLayer FBO thrashing during 60 fps marquee).
            bgPaint.setColor(cardBgColor);
            canvas.drawRect(0f, 0f, w, h, bgPaint);
            super.dispatchDraw(canvas);
            Bitmap vignette = ensureFadeMask(w, h);
            if (vignette != null) canvas.drawBitmap(vignette, 0f, 0f, vignettePaint);
        }

        private Bitmap ensureFadeMask(int w, int h) {
            if (fadeMask != null && !fadeMask.isRecycled() && maskW == w && maskH == h && vignetteColor == cardBgColor) {
                return fadeMask;
            }
            if (sharedFadeMask != null && !sharedFadeMask.isRecycled()
                    && sharedMaskW == w && sharedMaskH == h && sharedMaskScale == scale
                    && sharedFadeColor == cardBgColor) {
                fadeMask = sharedFadeMask;
                maskW = w;
                maskH = h;
                vignetteColor = cardBgColor;
                return fadeMask;
            }
            recycleMask();
            int side = Math.min(w, h);
            float fadeRadius = ClusterPolicy.FADE_CORNER_RADIUS * scale;
            float fadeWidth = ClusterPolicy.EDGE_FADE * scale;
            int bgRgb = cardBgColor & 0x00FFFFFF;
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                int row = y * w;
                for (int x = 0; x < w; x++) {
                    int invAlpha = 255 - ClusterPolicy.fadeAlpha(x, y, side, fadeRadius, fadeWidth);
                    pixels[row + x] = (invAlpha << 24) | bgRgb;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, w, 0, 0, w, h);
            sharedFadeMask = bmp;
            sharedMaskW = w;
            sharedMaskH = h;
            sharedMaskScale = scale;
            sharedFadeColor = cardBgColor;
            vignetteColor = cardBgColor;
            fadeMask = bmp;
            maskW = w;
            maskH = h;
            return bmp;
        }

        private void recycleMask() {
            // Laisser le GC d'Android 9 libérer le bitmap sans risque de course avec RenderThread.
            fadeMask = null;
            maskW = 0;
            maskH = 0;
        }

        void release() {
            recycleMask();
        }
    }
}
