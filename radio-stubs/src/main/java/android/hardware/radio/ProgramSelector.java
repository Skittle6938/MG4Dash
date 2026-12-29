package android.hardware.radio;

public final class ProgramSelector {
    public static final int PROGRAM_TYPE_AM = 1;
    public static final int PROGRAM_TYPE_FM = 2;

    public static final int IDENTIFIER_TYPE_AMFM_FREQUENCY = 1;
    public static final int IDENTIFIER_TYPE_RDS_PI = 2;

    public ProgramSelector(int programType, Identifier primaryId, Identifier[] secondaryIds, long[] vendorIds) {
        throw new RuntimeException("Stub!");
    }

    public static ProgramSelector createAmFmSelector(int band, int frequencyKhz) {
        throw new RuntimeException("Stub!");
    }

    public int getProgramType() {
        throw new RuntimeException("Stub!");
    }

    public Identifier getPrimaryId() {
        throw new RuntimeException("Stub!");
    }

    public long getFirstId(int type) {
        throw new RuntimeException("Stub!");
    }

    public static final class Identifier {
        public Identifier(int type, long value) {
            throw new RuntimeException("Stub!");
        }

        public int getType() {
            throw new RuntimeException("Stub!");
        }

        public long getValue() {
            throw new RuntimeException("Stub!");
        }
    }
}
