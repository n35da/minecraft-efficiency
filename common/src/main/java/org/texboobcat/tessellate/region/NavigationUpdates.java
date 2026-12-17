package org.texboobcat.tessellate.region;

import java.util.concurrent.atomic.LongAdder;

// Counts the re-path passes that workers handed to the main thread after changing a block's
// collision shape, and the main-thread time they took.
public final class NavigationUpdates {
    private static final LongAdder PASSES = new LongAdder();
    private static final LongAdder NANOS = new LongAdder();

    private NavigationUpdates() {
    }

    public static void record(long nanos) {
        PASSES.increment();
        NANOS.add(nanos);
    }

    public static long passes() {
        return PASSES.sum();
    }

    public static double millis() {
        return NANOS.sum() / 1_000_000.0;
    }

    public static void reset() {
        PASSES.reset();
        NANOS.reset();
    }
}
