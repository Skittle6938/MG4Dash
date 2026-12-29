package android.hardware.radio;

public final class RadioRdsInfo {
    private RadioRdsInfo() {
        throw new RuntimeException("Stub!");
    }

    public static class MainInfo {
        public int getFrequency() { throw new RuntimeException("Stub!"); }
        public int getPiCode() { throw new RuntimeException("Stub!"); }
        public char[] getPsName() { throw new RuntimeException("Stub!"); }
    }

    public static class TAInfo {
        public int getFrequency() { throw new RuntimeException("Stub!"); }
        public char[] getPsName() { throw new RuntimeException("Stub!"); }
        public boolean getTaAssertStatus() { throw new RuntimeException("Stub!"); }
    }

    public static class CTInfo {
    }
}
