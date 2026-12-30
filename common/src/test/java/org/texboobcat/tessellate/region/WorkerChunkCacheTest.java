package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WorkerChunkCacheTest {

    private final Set<String> unloaded = new HashSet<>();
    private final WorkerChunkCache<String> cache = new WorkerChunkCache<>(c -> !unloaded.contains(c));
    private final Object level = new Object();

    @Test
    void hitsOnlyWithinTheSameBarrierAndLevel() {
        cache.put(level, 1L, "a", 7L);
        assertSame("a", cache.get(level, 1L, 7L));
        assertNull(cache.get(level, 2L, 7L), "another position");
        assertNull(cache.get(new Object(), 1L, 7L), "another level");
        assertNull(cache.get(level, 1L, 7L), "a level change clears the cache");
        cache.put(level, 1L, "a", 7L);
        assertNull(cache.get(level, 1L, 8L), "the next barrier");
    }

    @Test
    void anUnloadedChunkIsNeverReturned() {
        cache.put(level, 1L, "a", 1L);
        unloaded.add("a");
        assertNull(cache.get(level, 1L, 1L));
        unloaded.clear();
        assertNull(cache.get(level, 1L, 1L), "the stale entry was dropped");
    }

    @Test
    void keepsTheLastFourAndReplacesTheSamePosition() {
        for (long p = 0; p < 5; p++) {
            cache.put(level, p, "c" + p, 3L);
        }
        assertNull(cache.get(level, 0L, 3L), "the oldest was evicted");
        for (long p = 1; p < 5; p++) {
            assertEquals("c" + p, cache.get(level, p, 3L));
        }
        cache.put(level, 2L, "new", 3L);
        assertSame("new", cache.get(level, 2L, 3L));
        assertEquals("c3", cache.get(level, 3L, 3L));
    }
}
