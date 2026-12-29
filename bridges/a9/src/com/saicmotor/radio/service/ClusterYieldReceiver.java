package com.saicmotor.radio.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import app.mg4dash.radio.bridge.BridgeProtocol;

/**
 * Relays MG4Control's CLUSTER_YIELD broadcasts (which target `com.saicmotor.radio`)
 * straight to `app.mg4dash` so the integrated radio's cluster overlay yields cleanly.
 */
public final class ClusterYieldReceiver extends BroadcastReceiver {
    private static final String TAG = "MG4RadioBridge";
    public static final String ACTION_YIELD_LINK = "com.allgo.app.androidauto.CLUSTER_YIELD";
    public static final String ACTION_YIELD_RADIO = "com.saicmotor.radio.CLUSTER_YIELD";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        if (!ACTION_YIELD_LINK.equals(action) && !ACTION_YIELD_RADIO.equals(action)) return;
        boolean hidden = intent.getBooleanExtra("hidden", true);
        String page = intent.getStringExtra("page");
        Intent fwd = new Intent(action);
        fwd.setPackage(BridgeProtocol.DASH_PACKAGE);
        fwd.putExtra("hidden", hidden);
        if (page != null) fwd.putExtra("page", page);
        fwd.addFlags(Intent.FLAG_RECEIVER_FOREGROUND | Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
        try {
            context.sendBroadcast(fwd);
            Log.i(TAG, "relay CLUSTER_YIELD hidden=" + hidden + " page=" + page + " -> " + BridgeProtocol.DASH_PACKAGE);
        } catch (Throwable t) {
            Log.w(TAG, "relay CLUSTER_YIELD failed: " + t.getMessage());
        }
    }
}
