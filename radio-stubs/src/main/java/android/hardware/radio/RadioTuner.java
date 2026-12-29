package android.hardware.radio;

import java.util.List;
import java.util.Map;

public abstract class RadioTuner {
    public static final int DIRECTION_UP = 0;
    public static final int DIRECTION_DOWN = 1;

    public abstract void close();

    public abstract int setConfiguration(RadioManager.BandConfig config);

    public abstract int step(int direction, boolean skipSubChannel);

    public abstract int scan(int direction, boolean skipSubChannel);

    public abstract int seek(int direction, boolean skipSubChannel);

    public abstract void tune(ProgramSelector selector);

    public abstract int cancel();

    public abstract void stop();

    public abstract int setMute(boolean mute);

    public abstract boolean getMute();

    public abstract int setRdsConfig(RadioManager.RdsConfig config);

    public abstract void cancelAnnouncement();

    public abstract boolean startBackgroundScan();

    public ProgramList getDynamicProgramList(ProgramList.Filter filter) {
        throw new RuntimeException("Stub!");
    }

    public Map<String, String> setParameters(Map<String, String> parameters) {
        throw new RuntimeException("Stub!");
    }

    public Map<String, String> getParameters(List<String> keys) {
        throw new RuntimeException("Stub!");
    }

    public abstract static class Callback {
        public void onError(int status) {}
        public void onConfigurationChanged(RadioManager.BandConfig config) {}
        public void onProgramInfoChanged(RadioManager.ProgramInfo info) {}
        public void onMetadataChanged(RadioMetadata metadata) {}
        public void onTrafficAnnouncement(boolean active) {}
        public void onEmergencyAnnouncement(boolean active) {}
        public void onAntennaState(boolean connected) {}
        public void onControlChanged(boolean control) {}
        public void onBackgroundScanAvailabilityChange(boolean isAvailable) {}
        public void onBackgroundScanComplete() {}
        public void onProgramListChanged() {}
        public void onParametersUpdated(Map<String, String> parameters) {}
        public void onTuneFailed(int result, ProgramSelector selector) {}
        public void onRdsMainInfoChanged(RadioRdsInfo.MainInfo mainInfo) {}
        public void onRdsRTTextChanged(String rtText) {}
        public void onRdsTAInfoChanged(RadioRdsInfo.TAInfo taInfo) {}
        public void onRdsCTInfoChanged(RadioRdsInfo.CTInfo ctInfo) {}
        public void onSignalInfoChanged(RadioSignal signal) {}
    }
}
