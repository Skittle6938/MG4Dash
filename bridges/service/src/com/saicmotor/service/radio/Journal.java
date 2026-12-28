package com.saicmotor.service.radio;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Journal du pont : toujours dans logcat (balise {@link #TAG}) ; dans un fichier tournant de 64 Ko (radiodash_pont.log, plus
 * radiodash_pont.old.log) seulement quand la clé Settings.Global {@link #KEY} vaut 1, pour ne pas user la mémoire de la voiture
 * hors des essais. Ce qu'il doit montrer aux essais : qui appelle quelle fonction (un appelant inconnu, la voix par
 * exemple, qui tomberait sur une réponse neutre), les fonctions lentes, la liaison avec Radio Dash.
 */
final class Journal {
    static final String TAG = "RadioDashPont";
    static final String KEY = "radiodash_pont_log";
    private static final long MAX_BYTES = 64 * 1024;
    /** Une fonction réelle plus lente que cela est notée à chaque fois. */
    static final long SLOW_MS = 200;

    private final Context app;
    private final File file;
    private final File old;
    /** Fonction réelle déjà notée pour cet appelant : la première fois seulement (fonction + uid). */
    private final Set<String> seen = new HashSet<>();

    Journal(Context app) {
        this.app = app;
        File dir = app.getFilesDir();
        file = new File(dir, "radiodash_pont.log");
        old = new File(dir, "radiodash_pont.old.log");
    }

    void line(String text) {
        Log.i(TAG, text);
        if (!toFile()) return;
        String l = new SimpleDateFormat("dd/MM HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " " + text + "\n";
        synchronized (this) {
            try {
                if (file.length() > MAX_BYTES) {
                    if (old.exists() && !old.delete()) Log.w(TAG, "journal : ancien fichier non effacé");
                    if (!file.renameTo(old)) Log.w(TAG, "journal : fichier non tourné");
                }
                FileOutputStream o = new FileOutputStream(file, true);
                try { o.write(l.getBytes(StandardCharsets.UTF_8)); } finally { o.close(); }
            } catch (IOException e) {
                Log.w(TAG, "journal : " + e);
            }
        }
    }

    /**
     * Un appel du code SAIC. Neutre (fonction que le pont ne tient pas) : toujours noté. Réel : la première fois pour
     * chaque appelant, puis seulement s'il est lent.
     */
    void call(String function, int uid, long ms, boolean neutral) {
        boolean first;
        synchronized (seen) { first = seen.add(function + "/" + uid); }
        if (!neutral && !first && ms < SLOW_MS) return;
        line((neutral ? "appel neutre " : "appel ") + function + " de " + caller(uid) + " (" + ms + " ms)");
    }

    private String caller(int uid) {
        try {
            String[] p = app.getPackageManager().getPackagesForUid(uid);
            if (p != null && p.length > 0) return p.length == 1 ? p[0] : p[0] + " +" + (p.length - 1);
        } catch (RuntimeException ignored) {
            // nom introuvable : l'uid suffit
        }
        return "uid " + uid;
    }

    private boolean toFile() {
        try {
            return Settings.Global.getInt(app.getContentResolver(), KEY, 0) == 1;
        } catch (RuntimeException e) {
            return false;
        }
    }
}
