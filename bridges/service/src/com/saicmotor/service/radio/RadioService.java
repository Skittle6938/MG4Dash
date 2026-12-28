package com.saicmotor.service.radio;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

/**
 * Le service au nom de celui d'origine (même classe, même action com.saicmotor.service.radio.radioservice) : l'accueil,
 * la barre système et le combiné le relient comme avant et reçoivent le pont.
 */
public final class RadioService extends Service {
    @Override public void onCreate() {
        super.onCreate();
        Pont.get(this).start();
    }

    @Override public IBinder onBind(Intent intent) {
        return Pont.get(this).binder();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }
}
