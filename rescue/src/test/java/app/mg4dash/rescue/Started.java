package app.mg4dash.rescue;

import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;

/** The services a test started, the stars' ear (StarService, started at boot, INIT, SCAN and bind, #196) left aside. */
final class Started {
    private Started() { }

    static Intent next(Context c) {
        Intent i;
        while ((i = shadowOf((ContextWrapper) c).getNextStartedService()) != null) if (!star(i)) return i;
        return null;
    }

    static Intent peek(Context c) {
        Intent i;
        while ((i = shadowOf((ContextWrapper) c).peekNextStartedService()) != null) {
            if (!star(i)) return i;
            shadowOf((ContextWrapper) c).getNextStartedService();
        }
        return null;
    }

    private static boolean star(Intent i) {
        return i.getComponent() != null && i.getComponent().getClassName().equals(StarService.class.getName());
    }
}
