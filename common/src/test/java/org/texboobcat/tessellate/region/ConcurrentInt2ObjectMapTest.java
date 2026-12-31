package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class ConcurrentInt2ObjectMapTest {

    @Test
    void valuesComeInTheOrderOfVanillasLinkedMap() {
        ConcurrentInt2ObjectMap<String> map = new ConcurrentInt2ObjectMap<>();
        Int2ObjectLinkedOpenHashMap<String> vanilla = new Int2ObjectLinkedOpenHashMap<>();
        Random random = new Random(7);
        for (int i = 0; i < 20_000; i++) {
            int key = random.nextInt(500);
            if (random.nextInt(3) == 0) {
                assertEquals(vanilla.remove(key), map.remove(key));
            } else {
                String value = "v" + i;
                assertEquals(vanilla.put(key, value), map.put(key, value));
            }
            assertEquals(vanilla.get(key), map.get(key));
            if (i % 50 == 0) {
                assertEquals(new ArrayList<>(vanilla.values()), new ArrayList<>(map.values()));
                assertEquals(vanilla.size(), map.size());
            }
        }
        map.clear();
        assertTrue(map.isEmpty());
        assertFalse(map.values().iterator().hasNext());
    }

    @Test
    void aWalkSkipsValuesRemovedOrReplacedSinceItBegan() {
        ConcurrentInt2ObjectMap<String> map = new ConcurrentInt2ObjectMap<>();
        for (int i = 0; i < 6; i++) {
            map.put(i, "v" + i);
        }
        Iterator<String> walk = map.values().iterator();
        assertEquals("v0", walk.next());
        map.remove(1);
        map.remove(2);
        map.put(4, "new");
        map.put(9, "v9");
        assertEquals("v3", walk.next());
        assertEquals("v5", walk.next());
        assertFalse(walk.hasNext());
        assertThrows(NoSuchElementException.class, walk::next);
        assertEquals(List.of("v0", "v3", "new", "v5", "v9"), new ArrayList<>(map.values()));
    }

    @Test
    void groupsHoldTheirValuesInOrder() {
        ConcurrentInt2ObjectMap<Object> map = new ConcurrentInt2ObjectMap<>();
        Random random = new Random(3);
        List<Class<?>> kinds = List.of(String.class, Integer.class, Long.class, Double.class);
        for (int round = 0; round < 200; round++) {
            for (int i = 0; i < 5; i++) {
                int key = random.nextInt(60);
                switch (random.nextInt(4)) {
                    case 0 -> map.remove(key);
                    case 1 -> map.put(key, "v" + key);
                    case 2 -> map.put(key, (Object) Integer.valueOf(key));
                    default -> map.put(key, (Object) Long.valueOf(key));
                }
            }
            for (Class<?> kind : kinds) {
                List<Object> wanted = new ArrayList<>(map.values());
                wanted.removeIf(v -> v.getClass() != kind);
                assertEquals(wanted, new ArrayList<>(map.valuesOf(kind, Object::getClass)));
                List<Object> others = new ArrayList<>(map.values());
                others.removeIf(v -> v.getClass() == kind);
                for (int again = 0; again < 2; again++) {
                    assertEquals(others, new ArrayList<>(
                        map.valuesOfGroups(k -> k != kind, Object::getClass)));
                }
            }
            assertEquals(new ArrayList<>(map.values()),
                new ArrayList<>(map.valuesOfGroups(k -> true, Object::getClass)));
            assertEquals(List.of(),
                new ArrayList<>(map.valuesOfGroups(k -> false, Object::getClass)));
        }
        map.clear();
        map.put(1, "one");
        map.put(2, "two");
        Iterator<Object> walk = map.valuesOf(String.class, Object::getClass).iterator();
        map.remove(2);
        assertEquals("one", walk.next());
        assertFalse(walk.hasNext());
    }

    @Test
    void aWalkCanRemove() {
        ConcurrentInt2ObjectMap<String> map = new ConcurrentInt2ObjectMap<>();
        for (int i = 0; i < 4; i++) {
            map.put(i, "v" + i);
        }
        Iterator<String> walk = map.values().iterator();
        assertThrows(IllegalStateException.class, walk::remove);
        walk.next();
        walk.next();
        walk.remove();
        assertNull(map.get(1));
        assertEquals("v2", walk.next());
        assertEquals(List.of("v0", "v2", "v3"), new ArrayList<>(map.values()));
    }

    @Test
    void walksWhileOthersWrite() throws InterruptedException {
        ConcurrentInt2ObjectMap<Integer> map = new ConcurrentInt2ObjectMap<>();
        for (int i = 0; i < 100; i++) {
            map.put(i, Integer.valueOf(i));
        }
        AtomicBoolean stop = new AtomicBoolean();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        List<Thread> writers = new ArrayList<>();
        for (int w = 0; w < 3; w++) {
            int base = 1000 * (w + 1);
            Thread writer = new Thread(() -> {
                try {
                    for (int i = 0; !stop.get(); i++) {
                        map.put(base + i % 200, Integer.valueOf(i));
                        map.remove(base + (i * 7) % 200);
                    }
                } catch (Throwable t) {
                    failure.set(t);
                }
            });
            writer.start();
            writers.add(writer);
        }
        for (int i = 0; i < 2_000; i++) {
            int expected = 0;
            for (Integer value : map.values()) {
                if (expected < 100) {
                    assertEquals(expected++, value);
                }
            }
            assertEquals(100, expected);
        }
        stop.set(true);
        for (Thread writer : writers) {
            writer.join();
        }
        assertNull(failure.get());
        int walked = 0;
        for (Integer ignored : map.values()) {
            walked++;
        }
        assertEquals(map.size(), walked);
    }
}
