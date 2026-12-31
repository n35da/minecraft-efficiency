package org.texboobcat.tessellate.region;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

// Each region worker's last few full chunks, so repeated block reads in the same chunk skip the
// chunk-holder map (q41: the workers' own chunk lookups took about a tenth of their busy time).
// Vanilla's main thread has the same kind of cache in ServerChunkCache.getChunk.
//
// An entry is used only within the barrier it was stored in (the epoch) and only while the chunk
// still says it is loaded: the chunk map changes only on the main thread between barriers, and
// unloading marks the chunk unloaded first. Only full chunks are kept, and a miss is never kept.
// One instance per worker thread, used by that thread alone.
public final class WorkerChunkCache<C> {

    public static final boolean ENABLED =
        !"false".equals(System.getProperty("tessellate.workerChunkCache"));

    private static final int SIZE = 4;
    private static final List<Counts> ALL_COUNTS = new CopyOnWriteArrayList<>();

    private final Predicate<C> loaded;
    private final long[] positions = new long[SIZE];
    private final Object[] chunks = new Object[SIZE];
    private Object level;
    private long epoch = -1;
    private int next;
    private final Counts counts = new Counts();

    // Written by the cache's own thread alone, more than a hundred thousand times a tick, so a
    // plain field; the report may read a slightly old number.
    private static final class Counts {
        private long hits;
        private long misses;
    }

    public WorkerChunkCache(Predicate<C> loaded) {
        this.loaded = loaded;
        ALL_COUNTS.add(this.counts);
    }

    // The cached chunk, or null when this thread has none for that position in this barrier.
    @SuppressWarnings("unchecked")
    public C get(Object level, long chunkPos, long currentEpoch) {
        if (currentEpoch != this.epoch || level != this.level) {
            clear(level, currentEpoch);
            this.counts.misses++;
            return null;
        }
        for (int i = 0; i < SIZE; i++) {
            Object chunk = this.chunks[i];
            if (chunk != null && this.positions[i] == chunkPos) {
                if (this.loaded.test((C) chunk)) {
                    this.counts.hits++;
                    return (C) chunk;
                }
                this.chunks[i] = null;
                break;
            }
        }
        this.counts.misses++;
        return null;
    }

    public void put(Object level, long chunkPos, C chunk, long currentEpoch) {
        if (currentEpoch != this.epoch || level != this.level) {
            clear(level, currentEpoch);
        }
        for (int i = 0; i < SIZE; i++) {
            if (this.chunks[i] != null && this.positions[i] == chunkPos) {
                this.chunks[i] = chunk;
                return;
            }
        }
        this.positions[this.next] = chunkPos;
        this.chunks[this.next] = chunk;
        this.next = (this.next + 1) & (SIZE - 1);
    }

    private void clear(Object level, long currentEpoch) {
        Arrays.fill(this.chunks, null);
        this.level = level;
        this.epoch = currentEpoch;
        this.next = 0;
    }

    public static long hits() {
        return ALL_COUNTS.stream().mapToLong(c -> c.hits).sum();
    }

    public static long misses() {
        return ALL_COUNTS.stream().mapToLong(c -> c.misses).sum();
    }
}
