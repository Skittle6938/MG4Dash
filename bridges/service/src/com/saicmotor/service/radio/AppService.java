package com.saicmotor.service.radio;

import android.graphics.Bitmap;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;
import android.os.SystemClock;

import app.mg4dash.radio.bridge.BridgeProtocol;

/**
 * IRadioAppService tel que l'origine le sert (format relevé dans son Stub, voir {@link Saic}), écrit à la main : la
 * même lecture des arguments et la même réponse, fonction par fonction.
 *
 * Réelles (appelées sur SWI68 par l'accueil, la barre système ou le combiné) : écouteurs, station en cours et dernière
 * station, listes, logo, suivant et précédent, accord FM et DAB, arrêt, touche source, ouverture de l'écran, annonce
 * trafic ; plus les 6 fonctions propres à SWI133. Les autres reçoivent une réponse neutre (faux, liste vide, rien) et
 * une ligne de journal à chaque appel. Toute erreur, même dans la lecture des arguments, donne une réponse neutre :
 * jamais d'erreur renvoyée à l'appelant. Aucun appel ici n'attend Radio Dash ni un écouteur (voir {@link Pont}).
 */
final class AppService extends Binder {
    private final Pont pont;

    AppService(Pont pont) { this.pont = pont; }

    @Override public String getInterfaceDescriptor() { return Saic.APP; }

    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException {
        if (code == INTERFACE_TRANSACTION) {
            reply.writeString(Saic.APP);
            return true;
        }
        if (code < FIRST_CALL_TRANSACTION || code > LAST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
        long t0 = SystemClock.elapsedRealtime();
        int uid = Binder.getCallingUid();
        String function = Saic.name(code);
        int start = reply == null ? 0 : reply.dataPosition();
        boolean real = false;
        try {
            data.enforceInterface(Saic.APP);
            real = !pont.neutral() && call(function, data, reply, uid);
            if (!real) neutral(code, data, reply, uid);
        } catch (Throwable e) {
            pont.journal().line("erreur dans " + function + " : " + e);
            if (reply != null) {
                reply.setDataSize(start);
                reply.setDataPosition(start);
                neutralReply(code, reply);
            }
            real = false;
        }
        pont.journal().call(function, uid, SystemClock.elapsedRealtime() - t0, !real);
        return true;
    }

    /** Les fonctions réelles ; faux pour les autres (réponse neutre à faire). */
    private boolean call(String function, Parcel data, Parcel reply, int uid) {
        Bundle args = new Bundle();
        switch (function) {
            case "addListener":
                pont.addListener(data.readStrongBinder(), uid);
                reply.writeNoException();
                return true;
            case "removeListener":
                pont.removeListener(data.readStrongBinder());
                reply.writeNoException();
                return true;
            case "getCurrentRadioInfo":
                reply.writeNoException();
                Saic.writeTypedRadioBean(new Listeners.ParcelOut(reply), pont.current());
                return true;
            case "getLastModeRadio":
                reply.writeNoException();
                Saic.writeTypedRadioBean(new Listeners.ParcelOut(reply), pont.lastStation());
                return true;
            case "getRadioList":
                int type = data.readInt();
                reply.writeNoException();
                Saic.writeRadioBeanList(new Listeners.ParcelOut(reply), pont.stations(type));
                return true;
            case "getRadioDabLogo":
                Bitmap logo = pont.currentLogo();
                reply.writeNoException();
                if (logo == null) {
                    reply.writeInt(0);
                } else {
                    reply.writeInt(1);
                    logo.writeToParcel(reply, Parcelable.PARCELABLE_WRITE_RETURN_VALUE);
                }
                return true;
            case "next":
            case "previous":
                data.readInt();
                boolean moved = pont.command("next".equals(function) ? BridgeProtocol.CMD_NEXT : BridgeProtocol.CMD_PREVIOUS, null);
                reply.writeNoException();
                reply.writeInt(moved ? 1 : 0);
                return true;
            case "tune":
                args.putInt(BridgeProtocol.TYPE, data.readInt());
                args.putInt(BridgeProtocol.KHZ, data.readInt());
                pont.command(BridgeProtocol.CMD_TUNE, args);
                reply.writeNoException();
                return true;
            case "tuneDab":
                args.putInt(BridgeProtocol.INDEX, data.readInt());
                args.putLong(BridgeProtocol.SID, data.readLong());
                args.putInt(BridgeProtocol.EID, data.readInt());
                args.putInt(BridgeProtocol.SCIDS, data.readInt());
                pont.command(BridgeProtocol.CMD_TUNE_DAB, args);
                reply.writeNoException();
                return true;
            case "setMuted":
                // L'origine arrête la radio quel que soit l'argument (bouton stop de l'accueil)
                data.readInt();
                data.readInt();
                pont.command(BridgeProtocol.CMD_PAUSE, null);
                reply.writeNoException();
                return true;
            case "srcPlayRadio":
                // Comme l'origine : rien pendant un appel téléphonique
                boolean play = !Keys.inCall(pont.context()) && pont.command(BridgeProtocol.CMD_PLAY, null);
                reply.writeNoException();
                reply.writeInt(play ? 1 : 0);
                return true;
            case "srcPauseRadio":
                pont.pauseIfSource();
                reply.writeNoException();
                return true;
            case "startRadioActivity":
                boolean opened = pont.open();
                reply.writeNoException();
                reply.writeInt(opened ? 1 : 0);
                return true;
            case "isTaAudioFocus":
                // Radio Dash montre sa propre fenêtre d'annonce : la barre système n'en ouvre jamais une deuxième
                reply.writeNoException();
                reply.writeInt(0);
                return true;
            case "radioDabStopAnnouncement":
                pont.command(BridgeProtocol.CMD_STOP_ANNOUNCEMENT, null);
                reply.writeNoException();
                return true;
            // SWI133
            case "saveAudioState":
                data.readInt();
                pont.saveAudio();
                reply.writeNoException();
                return true;
            case "resumeAudioState":
                data.readInt();
                pont.resumeAudio();
                reply.writeNoException();
                return true;
            case "hasDabModule":
                reply.writeNoException();
                reply.writeInt(pont.dabModule() ? 1 : 0);
                return true;
            case "setStep":
                data.readInt();
                data.readInt();
                reply.writeNoException();
                return true;
            case "getStep":
                data.readInt();
                reply.writeNoException();
                reply.writeInt(STEP);
                return true;
            case "searchState":
                data.readInt();
                IBinder search = data.readStrongBinder();
                reply.writeNoException();
                pont.callback(search, Saic.SEARCH_CALLBACK, Saic.ON_SEARCH_STATE_CHANGE, 0, uid);
                return true;
            default:
                return false;
        }
    }

    /** Pas de recherche en cours, ni de pas d'accord : getStep renvoie 9, dont le code SAIC tire la plage AM. */
    static final int STEP = 9;

    /**
     * Réponse neutre. Les fonctions qui passent un rappel (recherche, pas à pas) le reçoivent quand même, avec « fini,
     * rien trouvé », pour qu'un appelant n'attende pas sans fin.
     */
    private void neutral(int code, Parcel data, Parcel reply, int uid) {
        String function = Saic.name(code);
        IBinder callback = null;
        String descriptor = Saic.TUNE_CALLBACK;
        int callbackCode = Saic.ON_FINISHED;
        switch (function) {
            case "scan":
                data.readInt();
                data.readInt();
                callback = data.readStrongBinder();
                break;
            case "step":
            case "skip":
                data.readInt();
                callback = data.readStrongBinder();
                break;
            case "searchState":
                data.readInt();
                callback = data.readStrongBinder();
                descriptor = Saic.SEARCH_CALLBACK;
                callbackCode = Saic.ON_SEARCH_STATE_CHANGE;
                break;
            default:
                break;
        }
        neutralReply(code, reply);
        if (callback != null) pont.callback(callback, descriptor, callbackCode, 0, uid);
    }

    /** Réponse neutre selon ce que renvoie la fonction ({@link Saic#RETURNS}). */
    static void neutralReply(int code, Parcel reply) {
        if (reply == null) return;
        reply.writeNoException();
        switch (Saic.returns(code)) {
            case 'Z':   // faux
            case 'L':   // liste vide
            case 'P':   // objet nul
            case 'M':   // pas de Bitmap
                reply.writeInt(0);
                break;
            case 'I':   // getStep, la seule fonction qui renvoie un entier
                reply.writeInt(STEP);
                break;
            case 'B':   // une station vierge à l'arrêt, jamais nulle
                Saic.writeTypedRadioBean(new Listeners.ParcelOut(reply), Saic.empty());
                break;
            default:    // rien
                break;
        }
    }
}
