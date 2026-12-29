package android.hardware.radio;

import android.os.Handler;
import java.util.List;

/**
 * Compile-only stubs for SAIC/MTK Android 9 BroadcastRadio APIs in boot-framework.
 * Never packaged into the APK; resolved against the head unit framework at runtime.
 */
public final class RadioManager {
    public static final int BAND_INVALID = -1;
    public static final int BAND_AM = 0;
    public static final int BAND_FM = 1;
    public static final int BAND_FM_HD = 2;
    public static final int BAND_AM_HD = 3;
    public static final int BAND_DAB = 4;

    public static final int STATUS_OK = 0;
    public static final int STATUS_ERROR = Integer.MIN_VALUE;

    private RadioManager() {
        throw new RuntimeException("Stub!");
    }

    public int listModules(List<ModuleProperties> modules) {
        throw new RuntimeException("Stub!");
    }

    public RadioTuner openTuner(int moduleId, BandConfig config, boolean withAudio,
                                RadioTuner.Callback callback, Handler handler) {
        throw new RuntimeException("Stub!");
    }

    public DabTuner openDab(DabTuner.Callback callback, Handler handler) {
        throw new RuntimeException("Stub!");
    }

    public static class ModuleProperties {
        public int getId() {
            throw new RuntimeException("Stub!");
        }

        public BandDescriptor[] getBands() {
            throw new RuntimeException("Stub!");
        }
    }

    public static class BandDescriptor {
        public int getType() {
            throw new RuntimeException("Stub!");
        }

        public int getLowerLimit() {
            throw new RuntimeException("Stub!");
        }

        public int getUpperLimit() {
            throw new RuntimeException("Stub!");
        }
    }

    public static class FmBandDescriptor extends BandDescriptor {
    }

    public static class AmBandDescriptor extends BandDescriptor {
    }

    public static class BandConfig {
    }

    public static class FmBandConfig extends BandConfig {
        public static class Builder {
            public Builder(FmBandDescriptor descriptor) {
                throw new RuntimeException("Stub!");
            }

            public Builder setStereo(boolean state) {
                throw new RuntimeException("Stub!");
            }

            public Builder setRds(boolean state) {
                throw new RuntimeException("Stub!");
            }

            public FmBandConfig build() {
                throw new RuntimeException("Stub!");
            }
        }
    }

    public static class AmBandConfig extends BandConfig {
        public static class Builder {
            public Builder(AmBandDescriptor descriptor) {
                throw new RuntimeException("Stub!");
            }

            public Builder setStereo(boolean state) {
                throw new RuntimeException("Stub!");
            }

            public AmBandConfig build() {
                throw new RuntimeException("Stub!");
            }
        }
    }

    public static class ProgramInfo {
        public ProgramSelector getSelector() {
            throw new RuntimeException("Stub!");
        }

        public int getChannel() {
            throw new RuntimeException("Stub!");
        }

        public boolean isTuned() {
            throw new RuntimeException("Stub!");
        }

        public RadioMetadata getMetadata() {
            throw new RuntimeException("Stub!");
        }
    }

    public static class RdsConfig {
        public RdsConfig(boolean rds, boolean sf, boolean dist, boolean region, boolean ta, boolean af) {
            throw new RuntimeException("Stub!");
        }
    }
}
