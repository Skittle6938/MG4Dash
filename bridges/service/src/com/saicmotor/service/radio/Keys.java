package com.saicmotor.service.radio;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Bundle;
import android.provider.Settings;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import app.mg4dash.radio.bridge.BridgeProtocol;

/**
 * Touches du volant, comme le service d'origine : la barre système SWI68 les diffuse (action {@link #ACTION}, extras
 * KEY_CODE, DOWN, LONG_PRESS) ; 5 suivant, 4 précédent, 3 la touche OK, 1 volume plus, 2 volume moins. Un appui court
 * se lit au relâchement, un appui long au moment où il est reconnu. Reçu sur le fil du pont.
 *
 * Différences voulues avec l'origine : elle n'agissait que si la dernière source déclarée valait 3, ce que Radio Dash
 * ne déclare qu'en DAB ; le pont agit dès que Radio Dash est la source, en AM, FM et DAB. Il ne relance pas la radio au
 * volume plus, comme le faisait l'origine : c'est la piste des plantages de MG4Radio #6. Il laisse le volant à MG4Dash
 * quand MG4Dash est installé et n'a pas écrit qu'il le lui laisse (clé Settings.Global {@link #WHEEL_KEY} à 1) : sans
 * cela, la même touche passerait deux fois. Comme l'origine, rien pendant l'écran d'appel ou la caméra 360.
 */
final class Keys extends BroadcastReceiver {
    static final String ACTION = "com.android.systemui.ACTION_HARD_KEY_EVENT";
    static final String WHEEL_KEY = "radiodash_pont_wheel";
    static final String MG4DASH = "app.mg4dash";
    static final int OK = 3, PREVIOUS = 4, NEXT = 5;
    /** Types d'appui (pressType de l'origine) : 1 court relâché, 2 long reconnu, 3 long relâché. */
    static final int NONE = 0, CLICK = 1, LONG = 2, LONG_RELEASED = 3;
    private static final String[] PRIORITY = {"com.saicmotor.service.btcall", "com.saicmotor.hmi.aroundview"};

    private final Pont pont;
    private boolean shortPress, longPress;
    private int preType;

    Keys(Pont pont) { this.pont = pont; }

    @Override public void onReceive(Context c, Intent i) {
        if (!ACTION.equals(i.getAction())) return;
        int code = i.getIntExtra("KEY_CODE", -1);
        int type = type(code, i.getBooleanExtra("DOWN", false), i.getBooleanExtra("LONG_PRESS", false));
        if (code != NEXT && code != PREVIOUS && code != OK) return;
        if (type != CLICK && type != LONG) return;
        try {
            act(code, type);
        } catch (RuntimeException e) {
            pont.journal().line("touche " + code + " : " + e);
        }
    }

    /** pressType de l'origine, plus son cas « long relâché » pour suivant et précédent. */
    int type(int code, boolean down, boolean isLong) {
        int type = NONE;
        if (shortPress && !down) type = CLICK;
        if (shortPress && down) type = LONG;
        if (longPress && !isLong) type = LONG_RELEASED;
        shortPress = down;
        longPress = isLong;
        if ((code == NEXT || code == PREVIOUS) && !down && !isLong && preType == LONG) type = LONG_RELEASED;
        if (code == NEXT || code == PREVIOUS) preType = type;
        return type;
    }

    private void act(int code, int type) {
        if (pont.neutral()) return;
        Context app = pont.context();
        if (!wheelIsMine(app)) return;
        Bundle state = pont.dash().state();
        if (state == null || !state.getBoolean(BridgeProtocol.SOURCE)) return;
        if (priorityScreen(app)) return;
        Bundle args = new Bundle();
        switch (code) {
            case NEXT:
            case PREVIOUS:
                if (type == CLICK) {
                    pont.dash().command(code == NEXT ? BridgeProtocol.CMD_NEXT : BridgeProtocol.CMD_PREVIOUS);
                } else {
                    args.putBoolean(BridgeProtocol.FORWARD, code == NEXT);
                    pont.dash().command(BridgeProtocol.CMD_SEEK, args);
                }
                break;
            case OK:
                if (type == CLICK && !inCall(app)) pont.dash().command(BridgeProtocol.CMD_TOGGLE);
                break;
            default:
                break;
        }
    }

    /** Faux si MG4Dash relaie déjà le volant à Radio Dash (installé, sans la clé qui le laisse au pont). */
    static boolean wheelIsMine(Context app) {
        try {
            if (Settings.Global.getInt(app.getContentResolver(), WHEEL_KEY, 0) == 1) return true;
        } catch (RuntimeException ignored) {
            // clé illisible : MG4Dash décide ci-dessous
        }
        try {
            return !app.getPackageManager().getApplicationInfo(MG4DASH, 0).enabled;
        } catch (PackageManager.NameNotFoundException e) {
            return true;
        }
    }

    static boolean inCall(Context app) {
        AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
        int mode = am == null ? AudioManager.MODE_NORMAL : am.getMode();
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION;
    }

    /**
     * Écran d'appel ou caméra 360 devant, comme DialogActivity.hasPriorityActivity de l'origine (piles d'activités du
     * système, permission MANAGE_ACTIVITY_STACKS de l'origine). Sans elle, on se rabat sur la tâche du dessus.
     */
    @SuppressWarnings("deprecation")
    static boolean priorityScreen(Context app) {
        try {
            Object am = ActivityManager.class.getMethod("getService").invoke(null);
            Method all = am.getClass().getMethod("getAllStackInfos");
            List<?> stacks = (List<?>) all.invoke(am);
            if (stacks != null) {
                for (Object s : stacks) {
                    Field visible = s.getClass().getField("visible");
                    Field top = s.getClass().getField("topActivity");
                    ComponentName c = (ComponentName) top.get(s);
                    if (visible.getBoolean(s) && c != null && priority(c.getPackageName())) return true;
                }
                return false;
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // pas de permission ou autre firmware : tâche du dessus ci-dessous
        }
        try {
            ActivityManager am = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.RunningTaskInfo> t = am == null ? null : am.getRunningTasks(1);
            return t != null && !t.isEmpty() && t.get(0).topActivity != null
                    && priority(t.get(0).topActivity.getPackageName());
        } catch (RuntimeException e) {
            return false;
        }
    }

    static boolean priority(String pkg) {
        for (String p : PRIORITY) if (p.equals(pkg)) return true;
        return false;
    }
}
