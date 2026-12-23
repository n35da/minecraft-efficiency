package org.texboobcat.tessellate.region;

import java.util.ArrayDeque;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

// Replays worker writes to level-global state on the main thread. Global compatibility tasks wait
// for all region work; region-scoped tasks wait only for their owner.
public final class DeferredMainThreadWork {

    // rerun marks a whole entity or block-entity tick queued again for the main thread. Those
    // are the only items a stopping server can drop: nothing ticks again after shutdown.
    private record Deferred(MainThreadBoundaries.Boundary boundary, String levelKey,
                            int regionId, String source, Runnable work, boolean global,
                            boolean rerun) {
        boolean ready() {
            return (!this.global || !RegionWorkers.anyTaskInFlight())
                && (this.levelKey == null || RegionTracker.regionIdle(this.levelKey, this.regionId));
        }
    }

    private static final Queue<Deferred> PENDING = new ConcurrentLinkedQueue<>();
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final java.util.concurrent.atomic.LongAdder SKIPPED_AT_SHUTDOWN =
        new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.AtomicInteger FAILED_AT_SHUTDOWN =
        new java.util.concurrent.atomic.AtomicInteger();

    // Incremented by every worker, so it must be atomic; see DeferredEntityCallbacks.
    private static final java.util.concurrent.atomic.LongAdder DEFERRED =
        new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.AtomicInteger OUTSTANDING =
        new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger PEAK_OUTSTANDING =
        new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger GLOBAL_OUTSTANDING =
        new java.util.concurrent.atomic.AtomicInteger();

    // Main thread only.
    private static long replayed;

    private DeferredMainThreadWork() {
    }

    public static void defer(Runnable work) {
        defer(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES, work);
    }

    public static void defer(MainThreadBoundaries.Boundary boundary, Runnable work) {
        defer(boundary, work, false);
    }

    public static void deferGlobal(MainThreadBoundaries.Boundary boundary, Runnable work) {
        defer(boundary, work, true);
    }

    // A whole tick that has to run on the main thread instead of a worker.
    public static void deferTickRerun(Runnable tick) {
        defer(MainThreadBoundaries.Boundary.MOD_COMPATIBILITY, tick, true, true);
    }

    private static void defer(MainThreadBoundaries.Boundary boundary, Runnable work,
                              boolean global) {
        defer(boundary, work, global, false);
    }

    private static void defer(MainThreadBoundaries.Boundary boundary, Runnable work,
                              boolean global, boolean rerun) {
        org.texboobcat.tessellate.guard.RegionThreadContext.Binding binding =
            org.texboobcat.tessellate.guard.RegionThreadContext.currentBinding();
        String levelKey = binding == null ? null : binding.levelKey();
        int regionId = binding == null ? -1 : binding.region().id();
        enqueue(boundary, levelKey, regionId,
            binding == null ? "global/main"
                : MainThreadBoundaries.source(levelKey, regionId), work, global, rerun);
    }

    public static void deferForRegion(String levelKey, int regionId, Runnable work) {
        deferForRegion(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
            levelKey, regionId, work);
    }

    public static void deferForRegion(MainThreadBoundaries.Boundary boundary, String levelKey,
                                      int regionId, Runnable work) {
        enqueue(boundary, levelKey, regionId,
            MainThreadBoundaries.source(levelKey, regionId), work, false, false);
    }

    private static void enqueue(MainThreadBoundaries.Boundary boundary, String levelKey,
                                int regionId, String source, Runnable work, boolean global,
                                boolean rerun) {
        int outstanding = OUTSTANDING.incrementAndGet();
        PEAK_OUTSTANDING.accumulateAndGet(outstanding, Math::max);
        PENDING.add(new Deferred(boundary, levelKey, regionId, source, work, global, rerun));
        if (global) {
            GLOBAL_OUTSTANDING.incrementAndGet();
        }
        DEFERRED.increment();
        MainThreadBoundaries.queued(boundary, source);
    }

    public static long deferredCount() {
        return DEFERRED.sum();
    }

    public static long replayedCount() {
        return replayed;
    }

    public static int pendingCount() {
        return OUTSTANDING.get();
    }

    public static int peakPendingCount() {
        return PEAK_OUTSTANDING.get();
    }

    // Replays everything queued. Main thread only.
    //
    // Drained into a local queue first, so work that defers again cannot spin here forever.
    public static void drain() {
        if (PENDING.isEmpty()) {
            return;
        }
        if (GLOBAL_OUTSTANDING.get() > 0 && !RegionWorkers.isWorkerThread()
            && RegionWorkers.anyTaskInFlight()) {
            RegionWorkers.awaitIdle();
        }
        Queue<Deferred> batch = new ArrayDeque<>();
        Deferred item;
        while ((item = PENDING.poll()) != null) {
            batch.add(item);
        }
        try {
            while ((item = batch.poll()) != null) {
                if (!item.ready()) {
                    PENDING.add(item);
                    continue;
                }
                replayOne(item);
            }
        } finally {
            requeueAhead(batch);
        }
    }

    private static void replayOne(Deferred item) {
        try {
            if (RegionTracker.shuttingDown()) {
                replayDuringShutdown(item);
                return;
            }
            MainThreadBoundaries.replay(item.boundary(), item.source(),
                () -> PhaseStats.measure(PhaseStats.Phase.DEFERRED_COMMITS, item.work()));
            replayed++;
        } finally {
            OUTSTANDING.decrementAndGet();
            if (item.global()) {
                GLOBAL_OUTSTANDING.decrementAndGet();
            }
        }
    }

    // While the server stops, whole-tick reruns are dropped (nothing will tick again) and every
    // other item runs on its own: a failure is logged and the next item runs, so the save that
    // follows is always reached.
    private static void replayDuringShutdown(Deferred item) {
        if (item.rerun()) {
            SKIPPED_AT_SHUTDOWN.increment();
            return;
        }
        try {
            MainThreadBoundaries.replay(item.boundary(), item.source(), item.work());
            replayed++;
        } catch (StackOverflowError | RuntimeException | LinkageError failure) {
            if (FAILED_AT_SHUTDOWN.incrementAndGet() <= 10) {
                LOGGER.error("tessellate: a queued {} item from {} failed while the server was "
                    + "stopping; skipping it so the world still saves", item.boundary().label(),
                    item.source(), failure);
            }
        }
    }

    public static long skippedAtShutdown() {
        return SKIPPED_AT_SHUTDOWN.sum();
    }

    public static int failedAtShutdown() {
        return FAILED_AT_SHUTDOWN.get();
    }

    // A replayed item threw. The failure goes on to the caller as before, but the items behind it
    // in this batch go back to the front of the queue instead of being dropped.
    private static void requeueAhead(Queue<Deferred> rest) {
        if (rest.isEmpty()) {
            return;
        }
        Queue<Deferred> later = new ArrayDeque<>();
        Deferred item;
        while ((item = PENDING.poll()) != null) {
            later.add(item);
        }
        PENDING.addAll(rest);
        PENDING.addAll(later);
        rest.clear();
    }

    public static void reset() {
        PENDING.clear();
        SKIPPED_AT_SHUTDOWN.reset();
        FAILED_AT_SHUTDOWN.set(0);
        DEFERRED.reset();
        replayed = 0;
        OUTSTANDING.set(0);
        PEAK_OUTSTANDING.set(0);
        GLOBAL_OUTSTANDING.set(0);
    }
}
