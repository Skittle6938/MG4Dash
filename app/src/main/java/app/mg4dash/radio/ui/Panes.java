package app.mg4dash.radio.ui;

import java.util.Arrays;

/**
 * Place de chaque volet de l'écran de la radio, en pixels (calcul pur, sans vue).
 *  - Mode Simple (bêta 4+) : lecteur du côté de la barre, stations sur le reste, rangée du bas en trois blocs égaux.
 *  - Mode Complet (pré-bêta 4) : bandes + roue dentée au-dessus du lecteur, modes + horloge/réception/scan au-dessus
 *    des stations, et barre molette pleine largeur sous les stations en FM/AM Favoris.
 * Barre à droite : tout est retourné, le lecteur reste près du conducteur. Un rectangle : {gauche, haut, droite, bas}.
 */
public final class Panes {
    /** Marge de l'écran, espace entre deux volets, hauteur de la rangée du bas Simple (dp). */
    public static final int EDGE = 12, GAP = 13, ROW = 96;
    /** Hauteurs du bandeau haut et de la barre molette pleine largeur en mode Complet (dp). */
    public static final int TOP = 72, TOP_BOTTOM = 66, DIAL = 88, DIAL_BOTTOM = 82;
    /** Barre horizontale de MG4Dash en bas : marge de côté et place prise en hauteur (84 dp + marge du bas). */
    public static final int DOCK_SIDE = 16, DOCK_ROOM = 96;

    public final boolean simple;
    public final int[] player, stations, bands, centre, modes, gear, dial;

    private Panes(boolean simple, int[] player, int[] stations, int[] bands, int[] centre, int[] modes, int[] gear, int[] dial) {
        this.simple = simple;
        this.player = player;
        this.stations = stations;
        this.bands = bands;
        this.centre = centre;
        this.modes = modes;
        this.gear = gear;
        this.dial = dial;
    }

    /** Mode Simple par défaut (signature historique). */
    public static Panes of(int w, int h, float density, int barDp, boolean right) {
        return of(w, h, density, barDp, right, true, false, false);
    }

    public static Panes of(int w, int h, float density, int barDp, boolean right, boolean simple, boolean dialBar) {
        return of(w, h, density, barDp, right, simple, dialBar, false, true);
    }

    public static Panes of(int w, int h, float density, int barDp, boolean right, boolean simple, boolean dialBar, boolean fogTopLeft) {
        return of(w, h, density, barDp, right, simple, dialBar, fogTopLeft, true);
    }

    /**
     * @param barDp largeur de la barre verticale, 0 avec la barre horizontale en bas
     * @param right barre verticale à droite
     * @param simple vrai = disposition Simple (bêta 4+), faux = disposition Complet (pré-bêta 4)
     * @param dialBar en mode Complet, vrai = barre molette pleine largeur sous les stations
     * @param fogTopLeft en mode Complet, laisse la place au bouton antibrouillards en haut à gauche (barre droite ou dock en bas)
     * @param hasGear en mode Complet, vrai si le bouton Réglages est affiché à côté des bandes
     */
    public static Panes of(int w, int h, float density, int barDp, boolean right, boolean simple, boolean dialBar, boolean fogTopLeft, boolean hasGear) {
        int edge = px(EDGE, density), gap = px(GAP, density), row = px(ROW, density);
        boolean bottom = barDp <= 0;
        int bar = bottom ? 0 : edge + px(barDp, density) + gap, side = bottom ? px(DOCK_SIDE, density) : edge;
        int x0 = bottom ? side : right ? side : bar, x1 = w - (bottom ? side : right ? bar : side);
        int y1 = bottom ? h - px(DOCK_ROOM, density) - gap : h - edge;
        int block = Math.max(1, (x1 - x0 - 2 * gap) / 3);
        boolean mirrored = right && !bottom;
        if (simple) {
            int rowTop = y1 - row, paneBottom = rowTop - gap;
            // De la barre vers le bord : un bloc, un bloc, puis le reste (l'arrondi va au dernier)
            return new Panes(true,
                    at(x0, x1, 0, block, edge, paneBottom, mirrored),
                    at(x0, x1, block + gap, x1 - x0 - block - gap, edge, paneBottom, mirrored),
                    at(x0, x1, 0, block, rowTop, y1, mirrored),
                    at(x0, x1, block + gap, block, rowTop, y1, mirrored),
                    at(x0, x1, 2 * (block + gap), x1 - x0 - 2 * (block + gap), rowTop, y1, mirrored),
                    null, null);
        }

        // Mode Complet (pré-bêta 4)
        int topH = px(bottom ? TOP_BOTTOM : TOP, density);
        int topBottom = edge + topH, bodyTop = topBottom + gap;
        int bandFog = bottom && fogTopLeft ? px(72, density) : 0;
        int gearW = hasGear ? Math.min(topH, Math.max(1, block - bandFog - gap - 1)) : 0;
        int bandsW = hasGear ? Math.max(1, block - bandFog - gearW - gap) : Math.max(1, block - bandFog);
        int[] bandsR = at(x0, x1, bandFog, bandsW, edge, topBottom, mirrored);
        int[] gearR = hasGear ? at(x0, x1, bandFog + bandsW + gap, gearW, edge, topBottom, mirrored) : null;
        int[] playerR = at(x0, x1, 0, block, bodyTop, y1, mirrored);

        int rightFrom = block + gap;
        int rightW = Math.max(1, x1 - x0 - rightFrom);
        int fogInset = mirrored && fogTopLeft ? px(84, density) : 0;
        int modesW = Math.min(px(380, density), Math.max(1, (rightW - fogInset - gap) / 2));
        int centreW = Math.max(1, rightW - fogInset - modesW - gap);
        int[] modesR;
        int[] centreR;
        if (mirrored) {
            // Barre à droite : stations à gauche (x0..x0+rightW). Le bouton antibrouillards occupe le coin haut gauche.
            int headerLeft = x0 + fogInset;
            modesR = new int[]{headerLeft, edge, headerLeft + modesW, topBottom};
            centreR = new int[]{headerLeft + modesW + gap, edge, headerLeft + modesW + gap + centreW, topBottom};
        } else {
            modesR = at(x0, x1, rightFrom, modesW, edge, topBottom, false);
            centreR = at(x0, x1, rightFrom + modesW + gap, centreW, edge, topBottom, false);
        }

        int[] stationsR;
        int[] dialR;
        if (dialBar) {
            int avail = Math.max(2, y1 - bodyTop - gap);
            int dialH = Math.min(px(bottom ? DIAL_BOTTOM : DIAL, density), avail / 2);
            int dialTop = y1 - dialH;
            int stBottom = dialTop - gap;
            stationsR = at(x0, x1, rightFrom, rightW, bodyTop, stBottom, mirrored);
            dialR = at(x0, x1, rightFrom, rightW, dialTop, y1, mirrored);
        } else {
            stationsR = at(x0, x1, rightFrom, rightW, bodyTop, y1, mirrored);
            dialR = null;
        }
        return new Panes(false, playerR, stationsR, bandsR, centreR, modesR, gearR, dialR);
    }

    private static int[] at(int x0, int x1, int from, int width, int top, int bottom, boolean mirrored) {
        int left = mirrored ? x1 - from - width : x0 + from;
        return new int[] { left, top, left + width, bottom };
    }

    private static int px(int dp, float density) { return Math.round(dp * density); }

    public static int width(int[] r) { return r[2] - r[0]; }

    public static int height(int[] r) { return r[3] - r[1]; }

    /** Largeurs de [n] cases séparées de [gap] dans [width] pixels, sans perdre l'arrondi : bord gauche de la case [i]. */
    public static int cell(int width, int gap, int n, int i) {
        return Math.round(i * (width + gap) / (float) n);
    }

    /** Largeur de la case [i] (voir cell). */
    public static int cellWidth(int width, int gap, int n, int i) {
        return cell(width, gap, n, i + 1) - cell(width, gap, n, i) - gap;
    }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Panes)) return false;
        Panes p = (Panes) o;
        return simple == p.simple
                && Arrays.equals(player, p.player) && Arrays.equals(stations, p.stations)
                && Arrays.equals(bands, p.bands) && Arrays.equals(centre, p.centre)
                && Arrays.equals(modes, p.modes) && Arrays.equals(gear, p.gear)
                && Arrays.equals(dial, p.dial);
    }

    @Override public int hashCode() {
        int h = Boolean.hashCode(simple);
        h = 31 * h + Arrays.hashCode(player);
        h = 31 * h + Arrays.hashCode(modes);
        h = 31 * h + Arrays.hashCode(gear);
        h = 31 * h + Arrays.hashCode(dial);
        return h;
    }
}
