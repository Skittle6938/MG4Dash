package android.hardware.radio;

import java.util.List;

/** Compile-only stub for AOSP Android 9 BroadcastRadio HAL 2.0 ProgramList. */
public final class ProgramList implements AutoCloseable {
    private ProgramList() {
        throw new RuntimeException("Stub!");
    }

    public interface OnCompleteListener {
        void onComplete();
    }

    public void addOnCompleteListener(OnCompleteListener listener) {
        throw new RuntimeException("Stub!");
    }

    public void removeOnCompleteListener(OnCompleteListener listener) {
        throw new RuntimeException("Stub!");
    }

    public List<RadioManager.ProgramInfo> toList() {
        throw new RuntimeException("Stub!");
    }

    @Override
    public void close() {
        throw new RuntimeException("Stub!");
    }

    public static final class Filter {
        public Filter() {
            throw new RuntimeException("Stub!");
        }
    }
}
