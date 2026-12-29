package app.mg4dash.radio.core;

/**
 * Compatibility facade delegating to the canonical {@link app.mg4dash.ui.LogoBack} implementation
 * so MG4Dash and the cluster card share a single logo-backing algorithm.
 */
public final class LogoBack {
    private LogoBack() {}

    public static final int WHITE = app.mg4dash.ui.LogoBack.WHITE;
    public static final int BLACK = app.mg4dash.ui.LogoBack.BLACK;
    public static final int SOLID_ALPHA = app.mg4dash.ui.LogoBack.SOLID_ALPHA;
    public static final int EDGE_ALPHA = app.mg4dash.ui.LogoBack.EDGE_ALPHA;
    public static final int FAINT_ALPHA = app.mg4dash.ui.LogoBack.FAINT_ALPHA;
    public static final int TOLERANCE = app.mg4dash.ui.LogoBack.TOLERANCE;
    public static final int OFF_SHARE = app.mg4dash.ui.LogoBack.OFF_SHARE;
    public static final int NOT_BLACK = app.mg4dash.ui.LogoBack.NOT_BLACK;
    static final double LOST_RATIO = app.mg4dash.ui.LogoBack.LOST_RATIO;

    public static final class Shape {
        final Integer plate;
        final int[] edge, box;
        Shape(Integer plate, int[] edge, int[] box) { this.plate = plate; this.edge = edge; this.box = box; }
    }

    public static Shape shape(int[] px, int w, int h) {
        app.mg4dash.ui.LogoBack.Shape s = app.mg4dash.ui.LogoBack.INSTANCE.shape(px, w, h);
        return new Shape(s.getPlate(), s.getEdge(), s.getBox());
    }

    public static int backing(Shape s, int theme) {
        return app.mg4dash.ui.LogoBack.INSTANCE.backing(
            new app.mg4dash.ui.LogoBack.Shape(s.plate, s.edge, s.box), theme
        );
    }

    public static int coverHeight(int w, int h) { return app.mg4dash.ui.LogoBack.INSTANCE.coverHeight(w, h); }
    public static void asCover(int[] px, int w, int h) { app.mg4dash.ui.LogoBack.INSTANCE.asCover(px, w, h); }
    public static int[] box(int[] px, int w, int h) { return app.mg4dash.ui.LogoBack.INSTANCE.box(px, w, h); }
    public static Integer plate(int[] px, int w, int[] b) { return app.mg4dash.ui.LogoBack.INSTANCE.plate(px, w, b); }
    public static int[] along(int len, int d) { return app.mg4dash.ui.LogoBack.INSTANCE.along(len, d); }
    public static int[] edge(int[] px, int w, int[] b) { return app.mg4dash.ui.LogoBack.INSTANCE.edge(px, w, b); }
    public static int lost(int[] edge, int bg) { return app.mg4dash.ui.LogoBack.INSTANCE.lost(edge, bg); }
    static double meanRatio(int[] edge, int bg) { return app.mg4dash.ui.LogoBack.INSTANCE.meanRatio(edge, bg); }
    static double ratio(int a, int b) { return app.mg4dash.ui.LogoBack.INSTANCE.ratio(a, b); }
    static double luminance(int c) { return app.mg4dash.ui.LogoBack.INSTANCE.luminance(c); }
}
