package com.saicmotor.radio.view;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;

import java.util.Locale;

import app.mg4dash.radio.bridge.BridgeProtocol;

/**
 * Replaces the stock A9 radio screen: immediately opens MG4Dash's integrated Radio page.
 * If MG4Dash is missing, displays a dialog leading to App Info ("Uninstall updates").
 */
public class RadioMainActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (openDash()) close(); else showMissing();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (openDash()) close();
    }

    private boolean openDash() {
        Intent i = new Intent(BridgeProtocol.OPEN_ACTION)
                .setPackage(BridgeProtocol.DASH_PACKAGE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                Intent fb = new Intent(Intent.ACTION_MAIN)
                        .setClassName(BridgeProtocol.DASH_PACKAGE, BridgeProtocol.MAIN_ACTIVITY)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(fb);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                return false;
            }
        }
    }

    private void close() {
        finish();
        overridePendingTransition(0, 0);
    }

    private void showMissing() {
        boolean fr = "fr".equals(Locale.getDefault().getLanguage());
        String msg = fr
                ? "MG4Dash n'est pas installée. Pour retrouver la radio d'origine, ouvrez les réglages de cette appli, touchez « Désinstaller les mises à jour », puis redémarrez l'écran."
                : "MG4Dash is not installed. To get the stock radio back, open this app's settings, tap \"Uninstall updates\", then restart the screen.";
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage(msg)
                .setPositiveButton(fr ? "Réglages" : "Settings", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) {
                        try {
                            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", getPackageName(), null))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        } catch (Exception ignored) {}
                    }
                })
                .setNegativeButton(fr ? "Fermer" : "Close", null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override public void onDismiss(DialogInterface d) { close(); }
                })
                .show();
    }
}
