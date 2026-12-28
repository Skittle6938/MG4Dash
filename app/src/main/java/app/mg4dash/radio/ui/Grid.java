package app.mg4dash.radio.ui;

/**
 * Forme de la grille des stations de la case de droite (favoris ou toutes les stations), sans vue Android pour être
 * testée sur la JVM.
 */
public final class Grid {
    private Grid() {}

    /** Largeur visée d'une case ordinaire : 5 colonnes sur la carte élargie, 3 sur celle de 640 dp. */
    public static final int TILE_DP = 215;
    /** Au plus ce nombre de stations, la carte élargie les montre en 2 rangées de BIG_COLUMNS grandes cases (MG4Radio #21). */
    public static final int BIG_MAX = 8, BIG_COLUMNS = 4;

    /**
     * {colonnes, rangées visibles}. D'ordinaire des cases d'environ 215 dp et 3 rangées visibles avant de faire défiler.
     * De 1 à 8 stations sur la carte élargie (plus de 4 colonnes) : 2 rangées de 4 grandes cases qui remplissent la case,
     * au lieu d'une rangée et demie en haut et du vide dessous (MG4Radio #21). La carte de 640 dp garde ses 3 colonnes :
     * 4 y feraient des cases plus petites.
     * @param tilePx TILE_DP en pixels
     */
    public static int[] shape(int gridWidthPx, int tilePx, int stations) {
        int cols = Math.max(3, Math.round(gridWidthPx / (float) Math.max(1, tilePx)));
        if (stations > 0 && stations <= BIG_MAX && cols > BIG_COLUMNS) return new int[]{BIG_COLUMNS, 2};
        return new int[]{cols, 3};
    }
}
