package android.hardware.radio;

import android.graphics.Bitmap;

public abstract class DabTuner {
    public abstract void close();

    public abstract void tune(int frequencyIndex, long serviceId, int ensembleId, int scids);

    public abstract void step(int direction);

    public abstract void scan(int direction);

    public abstract void serviceFollow(boolean enabled);

    public abstract void setAnnouncement(RadioDabInfo.AnnouncementInfo info);

    public abstract void stopAnnouncement();

    public abstract void switchSource(int source);

    public abstract void queryDabStationList();

    public abstract static class Callback {
        public void onDabMainInfoChanged(RadioDabInfo.MainInfo mainInfo) {}
        public void onDabStationListInfoChanged(RadioDabInfo.StationListInfo stationListInfo) {}
        public void onDabServiceLogoChanged(RadioDabInfo.ServiceLogoInfo serviceLogoInfo) {}
        public void onDabServiceInformationListChanged(RadioDabInfo.ServiceInformationList infoList) {}
        public void onDabSlideShowChanged(Bitmap bitmap) {}
        public void onDabDLSChanged(char[] dlsText) {}
        public void onDabDLSPlusChanged(RadioDabInfo.DLPlusInfo dlPlusInfo) {}
        public void onDabAnnouncementsStatusChanged(RadioDabInfo.AnnouncementStatusInfo statusInfo) {}
        public void onDabCTChanged(RadioDabInfo.CTInfo ctInfo) {}
        public void onDabEPGChanged(RadioDabInfo.EPGInfo epgInfo) {}
    }
}
