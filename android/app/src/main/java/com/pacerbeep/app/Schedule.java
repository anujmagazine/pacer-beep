package com.pacerbeep.app;

/** When each sound happens. Times are milliseconds since the first run chime; the lead-in is negative. */
final class Schedule {
    static final int RUN = 0, WALK = 1, TICK = 2, DONE = 3;
    static final long LEAD_IN = 3000;
    final long run, walk, cycle;
    /** When the session finishes by itself, or 0 to carry on until stopped. */
    final long end;
    final boolean ticks;

    Schedule(int runSec, int walkSec, boolean ticks, int rounds) {
        run = runSec * 1000L; walk = walkSec * 1000L; cycle = run + walk; this.ticks = ticks;
        end = rounds * cycle;
    }

    boolean isRun(long t) { return Math.floorMod(t, cycle) < run; }

    /** Milliseconds left in the current run or walk. */
    long left(long t) { long in = Math.floorMod(t, cycle); return in < run ? run - in : cycle - in; }

    /** Total time spent in the run (or fast) sections. */
    long running(long t) { return Math.floorDiv(t, cycle) * run + Math.min(Math.floorMod(t, cycle), run); }

    /** The first sound strictly after t. */
    long next(long t) {
        if (t < 0) return Math.min(0, (Math.floorDiv(t, 1000L) + 1) * 1000);
        if (end > 0 && t >= end) return end;
        long left = left(t), change = t + left;
        long length = isRun(t) ? run : walk;
        if (ticks && length >= 8000) for (int s = 3; s >= 1; s--) if (left > s * 1000L) return change - s * 1000L;
        return change;
    }

    /** Which sound belongs to a time returned by next(). */
    int kind(long t) {
        if (t < 0) return TICK;
        if (end > 0 && t == end) return DONE;
        long in = Math.floorMod(t, cycle);
        return in == 0 ? RUN : in == run ? WALK : TICK;
    }
}
