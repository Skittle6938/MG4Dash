package app.mg4dash.radio.bridge;

/**
 * Shared IPC contract between MG4Dash's integrated radio engine and all radio bridge APKs:
 * - A9 (SWI69, SWI131, SWI132, SWI86, SWI173): `com.saicmotor.radio` (versionCode 2)
 * - _P (SWI68, SWI133, SWI165 R11): `com.saicmotor.service.radio` + `com.saicmotor.hmi.radio` (versionCode 1)
 */
public final class BridgeProtocol {
    private BridgeProtocol() {}

    public static final String DASH_PACKAGE = "app.mg4dash";
    public static final String OPEN_ACTION = "app.mg4dash.ACTION_OPEN_RADIO";
    public static final String MAIN_ACTIVITY = "app.mg4dash.MainActivity";
    public static final String SERVICE_CLASS = "app.mg4dash.radio.bridge.RadioBridgeService";
    public static final String DESCRIPTOR = "app.mg4dash.radiodash.Bridge";
    public static final String EVENTS_DESCRIPTOR = "app.mg4dash.radiodash.BridgeEvents";
    public static final int VERSION = 1;

    // Transactions: bridge -> MG4Dash
    public static final int HELLO = 1;
    public static final int STATE = 2;
    public static final int LAST = 3;
    public static final int LIST = 4;
    public static final int LOGO = 5;
    public static final int COMMAND = 6;
    public static final int TILE_LOGO = 7;

    // One-way event: MG4Dash -> bridge
    public static final int EVENT = 1;

    // SAIC station types and states
    public static final int TYPE_AM = 1, TYPE_FM = 2, TYPE_COLLECTION = 3, TYPE_DAB = 4;
    public static final int TYPE_AM_ALL = 11, TYPE_FM_ALL = 12, TYPE_DAB_ALL = 14;
    public static final int TYPE_AM_FAVS = 21, TYPE_FM_FAVS = 22, TYPE_DAB_FAVS = 24;
    public static final int STATE_LOADING = 0, STATE_PLAYING = 1, STATE_STOPPED = 2;

    // Station bundle keys
    public static final String TYPE = "type";
    public static final String BAND = "band";
    public static final String KHZ = "khz";
    public static final String NAME = "name";
    public static final String RT = "rt";
    public static final String STATE_KEY = "state";
    public static final String SID = "sid";
    public static final String EID = "eid";
    public static final String SCIDS = "scids";
    public static final String INDEX = "index";
    public static final String ENSEMBLE = "ensemble";
    public static final String FAVORITE = "favorite";
    public static final String PI = "pi";
    public static final String LOGO_KEY = "logoKey";
    public static final String ORDER_KEY = "orderKey";
    public static final String OTHER_CITY = "otherCity";
    public static final String ART_IS_LOGO = "artIsLogo";
    public static final String FAV_ONLY = "favOnly";
    public static final String SCANNING = "scanning";
    public static final String SIGNAL_STATE = "signalState";
    public static final String SIGNAL_BARS = "signalBars";
    public static final String BANDS = "bands";
    public static final String SOURCE = "source";
    public static final String ANNOUNCEMENT = "announcement";
    public static final String DAB_MODULE = "dabModule";

    // Commands
    public static final String CMD_NEXT = "next";
    public static final String CMD_PREVIOUS = "previous";
    public static final String CMD_TUNE = "tune";
    public static final String CMD_TUNE_DAB = "tuneDab";
    public static final String CMD_PLAY = "play";
    public static final String CMD_PAUSE = "pause";
    public static final String CMD_TOGGLE = "toggle";
    public static final String CMD_SEEK = "seek";
    public static final String CMD_STOP_ANNOUNCEMENT = "stopAnnouncement";
    public static final String CMD_NEUTRAL = "neutral";
    public static final String CMD_SET_BAND = "setBand";
    public static final String CMD_TOGGLE_FAVORITE = "toggleFavorite";
    public static final String CMD_SET_FAV_ONLY = "setFavOnly";
    public static final String CMD_REORDER_FAVORITES = "reorderFavorites";
    public static final String CMD_SCAN = "scan";
    public static final String CMD_STEP = "step";
    public static final String CMD_SET_AM_NAME = "setAmName";
    public static final String CMD_VIEWING = "viewing";
    public static final String CMD_RDS_GET = "rdsGet";
    public static final String CMD_RDS_SET = "rdsSet";
    public static final String FORWARD = "forward";
    public static final String TEXT = "text";
    public static final String OK = "ok";
    public static final String ORDER_KEYS = "orderKeys";
    public static final String STOP = "stop";
    public static final String ACTIVE = "active";
    public static final String KEY = "key";
    public static final String VALUE = "value";

    // Events
    public static final String EV_STATION = "station";
    public static final String EV_LIST = "list";
    public static final String EV_LOGO = "logo";
}
