package dev.ohneb.afkcinematics.core.director;

/** Session-relative nanoseconds. A stalled client or a screenshot pauses every deadline together. */
final class SessionClock {
    private static final long MAX_STEP = 1_000_000_000L;
    private long previous, elapsed;
    private boolean started;
    private int holds;

    boolean advance(long now) {
        // nanoTime has an arbitrary origin and may wrap. Only its differences are meaningful.
        long step = started ? now - previous : 0;
        if (step < 0) return false;
        if (!held() && step <= MAX_STEP) elapsed += step;
        previous = now;
        started = true;
        return true;
    }

    long now() { return elapsed; }
    boolean held() { return holds > 0; }
    void hold() { holds++; }
    void release() { if (held()) holds--; }
}
