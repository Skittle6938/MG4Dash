package com.saicmotor.hmi.radio;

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
 * Le raccourci : au nom de l'écran radio d'origine (com.saicmotor.hmi.radio), toute ouverture de cet écran par
 * l'accueil, la barre système ou une touche ouvre Radio Dash, sans rien afficher. Si Radio Dash manque, une fenêtre
 * le dit et mène aux réglages Android de cette appli, où « Désinstaller les mises à jour » rend l'écran d'origine.
 *
 * L'accueil essaie aussi .MainActivity : cette classe sert aux deux noms (app.RadioHomeActivity en hérite).
 */
public class MainActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (open()) close(); else missing();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (open()) close();
    }

    private boolean open() {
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

    private void missing() {
        String[] t = texts(Locale.getDefault().getLanguage());
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setMessage(t[0])
                .setPositiveButton(t[1], new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface d, int which) { settings(); }
                })
                .setNegativeButton(t[2], null)
                .setOnDismissListener(new DialogInterface.OnDismissListener() {
                    @Override public void onDismiss(DialogInterface d) { close(); }
                })
                .show();
    }

    private void settings() {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException ignored) {
            // pas de page de réglages : la fenêtre se ferme seulement
        }
    }

    /** Message, bouton des réglages, bouton de fermeture. */
    static String[] texts(String language) {
        if ("fr".equals(language)) {
            return new String[] {
                "Radio Dash n'est pas installée. Pour retrouver la radio d'origine, ouvrez les réglages de cette appli, "
                        + "touchez « Désinstaller les mises à jour », puis redémarrez l'écran.",
                "Réglages", "Fermer"};
        }
        return new String[] {
            "Radio Dash is not installed. To get the stock radio back, open this app's settings, tap \"Uninstall "
                    + "updates\", then restart the screen.",
            "Settings", "Close"};
    }
}
