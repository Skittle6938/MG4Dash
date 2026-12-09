package app.mg4dash.rescue;

/**
 * #196: both steering wheel stars held together for [HOLD_MS] puts SAIC home back, with neither the touch screen nor
 * ADB. The decision alone, timed by the rescue itself from each star's press and release (SWI69, 08/12 on the car:
 * the "long press" flag comes for one star only when both are held, and nothing more until the release).
 */
final class StarChord {
    static final long HOLD_MS = 10_000;
    /** Both presses within this of each other: together (on the car: 3 ms apart). */
    static final long TOGETHER_MS = 2_000;
    /** Left "*": 17 on SWI69, 5 on older firmwares; right "*": 286 on SWI69, 18 elsewhere (MG4Dash's StarKey). */
    static final int LEFT = 17, LEFT_ALT = 5, RIGHT = 286, RIGHT_ALT = 18;

    private long leftDown = -1, rightDown = -1;
    private boolean fired;

    /** 0 left star, 1 right star, -1 another key. */
    static int side(int code) {
        if (code == LEFT || code == LEFT_ALT) return 0;
        if (code == RIGHT || code == RIGHT_ALT) return 1;
        return -1;
    }

    /** A key reported at [now], its "long press" flag unknown: taken as the long press report (the first time kept). */
    long key(int code, boolean down, long now) { return key(code, down, true, now); }

    /**
     * A key reported at [now] (elapsed realtime), [longPress] its "long press" flag; returns when the chord is due, or -1.
     * Audit A5: a press without the flag while the star seemed held means its release was lost: a new hold from now (the
     * old time kept made a chord out of a star released long ago, and missed the next real one).
     */
    long key(int code, boolean down, boolean longPress, long now) {
        int s = side(code);
        if (s >= 0) {
            if (down) {
                // The "long press" report is a second press: the first one's time is kept
                if (s == 0 && (leftDown < 0 || !longPress)) { if (leftDown != now) fired = false; leftDown = now; }
                if (s == 1 && (rightDown < 0 || !longPress)) { if (rightDown != now) fired = false; rightDown = now; }
            } else {
                if (s == 0) leftDown = -1; else rightDown = -1;
                fired = false;
            }
        }
        return due();
    }

    /** When both stars, pressed together and still held, make the chord; -1 if they do not (or it already acted). */
    long due() {
        if (fired || leftDown < 0 || rightDown < 0) return -1;
        if (Math.abs(leftDown - rightDown) > TOGETHER_MS) return -1;
        return Math.max(leftDown, rightDown) + HOLD_MS;
    }

    /** At [now]: true once when the chord is due (both released before it can act again). */
    boolean fire(long now) {
        long d = due();
        if (d < 0 || now < d) return false;
        fired = true;
        return true;
    }
}
