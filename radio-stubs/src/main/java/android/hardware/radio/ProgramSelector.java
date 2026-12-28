package android.hardware.radio;

public final class ProgramSelector {
    public static final int PROGRAM_TYPE_AM = 1;
    public static final int PROGRAM_TYPE_FM = 2;

    private ProgramSelector() {
        throw new RuntimeException("Stub!");
    }

    public static ProgramSelector createAmFmSelector(int band, int frequencyKhz) {
        throw new RuntimeException("Stub!");
    }

    public int getProgramType() {
        throw new RuntimeException("Stub!");
    }
}
