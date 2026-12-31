package org.texboobcat.tessellate.region;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

// Cumulative proof of where regional work actually ran and whether it overlapped.
public final class PhaseStats {

    interface WorkerMarker {
    }

    public enum Phase {
        SCHEDULED_TICKS("scheduled"),
        SCHEDULED_BLOCK_TICKS("scheduled-blocks"),
        SCHEDULED_FLUID_TICKS("scheduled-fluids"),
        CHUNK_TICKS("chunks"),
        NATURAL_SPAWNING("spawning"),
        BLOCK_EVENTS("block-events"),
        BLOCK_EVENT_PACKETS("block-event-packets"),
        ENTITIES("entities"),
        BLOCK_ENTITIES("block-entities"),
        PATHFINDING("pathfinding"),
        DEFERRED_COMMITS("deferred-commits"),
        // Main thread: building the natural-spawn state (vanilla's and the parallel snapshot).
        SPAWN_STATE("spawn-state"),
        // Main thread: waiting for every region of the full region tick (barrier mode); the
        // slowest region decides it.
        REGION_WAIT("region-wait"),
        // Main thread: sorting the ticking chunks into regions before the chunk tick (q24).
        COLLECT_CHUNKS("collect-chunks"),
        // Main thread: vanilla's entity tracking, ChunkMap.tick() (q24).
        ENTITY_TRACKING("entity-tracking"),
        // Main thread, inside collect-chunks: vanilla's spawn candidates and their set (q26).
        SPAWN_CANDIDATES("spawn-candidates"),
        // Main thread, inside collect-chunks: asking each kept holder for its ticking chunk (q26).
        TICKING_CHUNKS("ticking-chunks"),
        // Main thread: waiting for the parallel spawn tasks, which since mt.32 also ask the
        // holders and pick their chunks (review-mt32).
        SPAWN_WAIT("spawn-wait"),
        // Main thread: moving scheduled-tick containers to their regions' schedulers after chunk
        // loads or region changes (q30).
        REHOME_CONTAINERS("rehome-containers"),
        // Main thread, vanilla's own steps that no other timer covers (q35): network packets,
        // autosave, the player list, datapack functions, chunk sending, chunk-ticket updates,
        // the chunk map's load, save and unload work, and entity-section bookkeeping.
        NETWORK("network"),
        AUTOSAVE("autosave"),
        PLAYER_LIST("player-list"),
        FUNCTIONS("functions"),
        CHUNK_SENDING("chunk-sending"),
        CHUNK_TICKETS("chunk-tickets"),
        CHUNK_MAP("chunk-map"),
        // Main thread, inside chunk-map and autosave: writing changed chunks down for the disk
        // (q59: chunk-map took 6 ms a tick with players spread out, and nothing said on what).
        CHUNK_SAVES("chunk-saves"),
        ENTITY_SECTIONS("entity-sections"),
        // Main thread, inside spawn-state: vanilla's createState, and the parallel spawner's
        // snapshot of it (mt.38: q40 had spawn-state at about 2.8 ms a tick when spread out).
        SPAWN_STATE_VANILLA("spawn-state-vanilla"),
        SPAWN_SNAPSHOT("spawn-snapshot");

        private final String label;

        Phase(String label) {
            this.label = label;
        }

        public String label() {
            return this.label;
        }
    }

    public record Snapshot(Phase phase, long workerCalls, long mainCalls,
                           long workerNanos, long mainNanos, long waitNanos,
                           int active, int maxConcurrent, long failures) {
    }

    private static final Counter[] COUNTERS = Arrays.stream(Phase.values())
        .map(ignored -> new Counter())
        .toArray(Counter[]::new);

    private PhaseStats() {
    }

    public static long begin(Phase phase) {
        Counter counter = counter(phase);
        if (Thread.currentThread() instanceof WorkerMarker) {
            counter.workerCalls.increment();
        } else {
            counter.mainCalls.increment();
        }
        int active = counter.active.incrementAndGet();
        counter.maxConcurrent.accumulateAndGet(active, Math::max);
        return System.nanoTime();
    }

    public static void end(Phase phase, long startedNanos) {
        Counter counter = counter(phase);
        long elapsed = Math.max(0L, System.nanoTime() - startedNanos);
        if (Thread.currentThread() instanceof WorkerMarker) {
            counter.workerNanos.add(elapsed);
        } else {
            counter.mainNanos.add(elapsed);
        }
        counter.active.decrementAndGet();
    }

    public static void measure(Phase phase, Runnable work) {
        long start = begin(phase);
        try {
            work.run();
        } catch (Throwable failure) {
            failed(phase);
            throw failure;
        } finally {
            end(phase, start);
        }
    }

    // A batch measured with one begin/end that stood for `extra` more calls than the one begin
    // counted, so call counts in reports keep meaning "items processed".
    public static void addCalls(Phase phase, long extra) {
        if (extra <= 0) {
            return;
        }
        Counter counter = counter(phase);
        if (Thread.currentThread() instanceof WorkerMarker) {
            counter.workerCalls.add(extra);
        } else {
            counter.mainCalls.add(extra);
        }
    }

    public static void addWait(Phase phase, long nanos) {
        counter(phase).waitNanos.add(Math.max(0L, nanos));
    }

    public static void failed(Phase phase) {
        counter(phase).failures.increment();
    }

    public static Snapshot snapshot(Phase phase) {
        Counter counter = counter(phase);
        return new Snapshot(phase, counter.workerCalls.sum(), counter.mainCalls.sum(),
            counter.workerNanos.sum(), counter.mainNanos.sum(), counter.waitNanos.sum(),
            counter.active.get(), counter.maxConcurrent.get(), counter.failures.sum());
    }

    public static List<Snapshot> snapshots() {
        return Arrays.stream(Phase.values()).map(PhaseStats::snapshot).toList();
    }

    public static void reset() {
        for (Counter counter : COUNTERS) {
            counter.reset();
        }
    }

    private static Counter counter(Phase phase) {
        return COUNTERS[phase.ordinal()];
    }

    private static final class Counter {
        private final LongAdder workerCalls = new LongAdder();
        private final LongAdder mainCalls = new LongAdder();
        private final LongAdder workerNanos = new LongAdder();
        private final LongAdder mainNanos = new LongAdder();
        private final LongAdder waitNanos = new LongAdder();
        private final AtomicInteger active = new AtomicInteger();
        private final AtomicInteger maxConcurrent = new AtomicInteger();
        private final LongAdder failures = new LongAdder();

        private void reset() {
            this.workerCalls.reset();
            this.mainCalls.reset();
            this.workerNanos.reset();
            this.mainNanos.reset();
            this.waitNanos.reset();
            this.active.set(0);
            this.maxConcurrent.set(0);
            this.failures.reset();
        }
    }
}
