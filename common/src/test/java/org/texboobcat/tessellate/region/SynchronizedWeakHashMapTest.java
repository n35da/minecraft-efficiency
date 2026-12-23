package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class SynchronizedWeakHashMapTest {

    @Test
    void manyThreadsPuttingAndReadingKeepEveryEntry() throws Exception {
        SynchronizedWeakHashMap<Object, Integer> map = new SynchronizedWeakHashMap<>();
        List<Object> keys = new ArrayList<>();
        for (int i = 0; i < 8 * 2000; i++) {
            keys.add(new Object());
        }
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            int lane = t;
            threads.add(new Thread(() -> {
                try {
                    for (int i = 0; i < 2000; i++) {
                        Object key = keys.get(lane * 2000 + i);
                        map.put(key, i);
                        map.get(keys.get((lane * 2000 + i * 7) % keys.size()));
                        map.getOrDefault(key, -1);
                    }
                } catch (Throwable e) {
                    failure.set(e);
                }
            }));
        }
        threads.forEach(Thread::start);
        for (Thread thread : threads) {
            thread.join();
        }
        assertTrue(failure.get() == null, String.valueOf(failure.get()));
        assertEquals(keys.size(), map.size());
    }
}
