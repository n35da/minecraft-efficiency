package org.texboobcat.tessellate.diag;

import java.util.concurrent.atomic.AtomicLong;

/** Counts calls that a test-only wrapper sees, as another mod's wrapper would (review-mt23 R4). */
public final class WrapperProbe {

    private static final AtomicLong CALLS = new AtomicLong();
    private static final AtomicLong WORKER_CALLS = new AtomicLong();

    private WrapperProbe() {
    }

    public static void record(boolean onWorker) {
        CALLS.incrementAndGet();
        if (onWorker) {
            WORKER_CALLS.incrementAndGet();
        }
    }

    public static long calls() {
        return CALLS.get();
    }

    public static long workerCalls() {
        return WORKER_CALLS.get();
    }
}
