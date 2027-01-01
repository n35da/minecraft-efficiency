package org.texboobcat.tessellate.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.TreeSet;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;

class SharedCollectionsTest {

    // Stands for a mod's class.
    public static final class ModCaches {
        static final Map<String, Integer> COUNTS = new HashMap<>();
        static final List<String> NAMES = new ArrayList<>();
        static final HashMap<String, Integer> CONCRETE = new HashMap<>();
        static final Map<String, Integer> UNTOUCHED = new HashMap<>();
        static final WeakHashMap<String, Integer> WEAK = new WeakHashMap<>();
        static final ArrayDeque<String> STACK = new ArrayDeque<>();
        static final WeakHashMap<String, Integer> FILLED = new WeakHashMap<>(Map.of("c", 1));

        public static Object[] nested() {
            Map<String, Object> outer = new HashMap<>();
            outer.computeIfAbsent("map", key -> new HashMap<>());
            outer.computeIfAbsent("set", key -> new HashSet<>());
            outer.put("put", new HashSet<>());
            HashSet<String> own = new HashSet<>();
            own.add("d");
            outer.put("own", own);
            return new Object[] {outer.get("map"), outer.get("set"), outer.get("put"),
                outer.get("own")};
        }

        public static Object[] all() {
            COUNTS.computeIfAbsent("a", key -> 1);
            NAMES.add("b");
            return new Object[] {COUNTS, NAMES, CONCRETE, UNTOUCHED, WEAK, STACK, FILLED};
        }
    }

    // Stands for what a mod saves with a world.
    public static final class ModData {
        private final Map<String, Integer> counts;
        private final Set<String> names = new HashSet<>();
        private final Map<String, Integer> filled = new HashMap<>(Map.of("c", 1));

        public ModData() {
            this.counts = new HashMap<>();
            this.counts.put("a", 1);
        }

        public static Object[] all() {
            ModData data = new ModData();
            data.names.add("b");
            return new Object[] {data.counts, data.names, data.filled};
        }
    }

    private static ClassNode read(Class<?> type) throws IOException {
        try (InputStream in = type.getResourceAsStream(
                type.getName().substring(type.getName().lastIndexOf('.') + 1) + ".class")) {
            ClassNode node = new ClassNode();
            new ClassReader(in.readAllBytes()).accept(node, 0);
            return node;
        }
    }

    private static final class Loader extends ClassLoader {
        private Loader() {
            super(SharedCollectionsTest.class.getClassLoader());
        }

        private Class<?> define(ClassNode node) {
            ClassWriter writer = new ClassWriter(0);
            node.accept(writer);
            byte[] bytes = writer.toByteArray();
            return defineClass(null, bytes, 0, bytes.length);
        }
    }

    @Test
    void wrapsWhatItCanAndNamesTheRest() throws Exception {
        ClassNode node = read(ModCaches.class);
        assertEquals(List.of("FILLED", "GONE", "gone()"), SharedCollections.guard(node,
            List.of("COUNTS", "NAMES", "CONCRETE", "WEAK", "STACK", "FILLED", "GONE", "all()",
                "gone()")));
        assertEquals(List.of("GONE", "gone()"), SharedCollections.missing(node,
            List.of("COUNTS", "CONCRETE", "GONE", "all()", "gone()")));
        Method method = new Loader().define(node).getMethod("all");
        assertTrue(Modifier.isSynchronized(method.getModifiers()));
        Object[] all = (Object[]) method.invoke(null);
        assertEquals(Collections.synchronizedMap(new HashMap<>()).getClass(), all[0].getClass());
        assertEquals(Map.of("a", 1), all[0]);
        assertEquals(Collections.synchronizedList(new ArrayList<>()).getClass(), all[1].getClass());
        assertEquals(List.of("b"), all[1]);
        assertEquals(SharedHashMap.class, all[2].getClass());
        assertEquals(HashMap.class, all[3].getClass());
        assertEquals(SharedWeakHashMap.class, all[4].getClass());
        assertEquals(PerThreadDeque.class, all[5].getClass());
        assertEquals(WeakHashMap.class, all[6].getClass());
    }

    @Test
    void theCollectionsInsideAMapAreConcurrent() throws Exception {
        ClassNode node = read(ModCaches.class);
        assertEquals(List.of("all*"), SharedCollections.guard(node, List.of("nested*", "all*")));
        Object[] nested = (Object[]) new Loader().define(node).getMethod("nested").invoke(null);
        assertEquals(ConcurrentHashMap.class, nested[0].getClass());
        assertEquals(ConcurrentHashMap.KeySetView.class, nested[1].getClass());
        assertEquals(ConcurrentHashMap.KeySetView.class, nested[2].getClass());
        assertEquals(HashSet.class, nested[3].getClass());
    }

    @Test
    void aFieldWithAPlusHoldsAConcurrentOne() throws Exception {
        ClassNode node = read(ModData.class);
        List<String> names = List.of("counts+", "names+", "filled+", "gone+");
        assertEquals(List.of("gone+"), SharedCollections.missing(node, names));
        assertEquals(List.of("filled+", "gone+"), SharedCollections.guard(node, names));
        Object[] all = (Object[]) new Loader().define(node).getMethod("all").invoke(null);
        assertEquals(ConcurrentHashMap.class, all[0].getClass());
        assertEquals(Map.of("a", 1), all[0]);
        assertEquals(ConcurrentHashMap.KeySetView.class, all[1].getClass());
        assertEquals(Set.of("b"), all[1]);
        assertEquals(HashMap.class, all[2].getClass());
    }

    @Test
    void eachThreadHasItsOwnStack() throws Exception {
        ArrayDeque<String> stack = new PerThreadDeque<>();
        stack.push("cow");
        stack.push("pig");
        String[] seen = new String[2];
        Thread other = new Thread(() -> {
            seen[0] = stack.peek();
            stack.push("zombie");
            seen[1] = stack.peek();
        });
        other.start();
        other.join();
        assertNull(seen[0]);
        assertEquals("zombie", seen[1]);
        assertEquals("pig", stack.peek());
        assertTrue(stack.remove("cow"));
        assertEquals("pig", stack.pop());
        assertTrue(stack.isEmpty());
        assertThrows(NoSuchElementException.class, stack::pop);
    }

    @Test
    void theWeakMapKeepsEveryEntryOfSeveralThreads() throws Exception {
        WeakHashMap<Integer, Integer> map = new SharedWeakHashMap<>();
        List<Integer> keys = new ArrayList<>();
        for (int i = 0; i < 80_000; i++) {
            keys.add(i);
        }
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            int from = t * 20_000;
            Thread thread = new Thread(() -> {
                for (int i = from; i < from + 20_000; i++) {
                    map.put(keys.get(i), i);
                    map.merge(keys.get(i), 1, Integer::sum);
                }
            });
            threads.add(thread);
            thread.start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        assertEquals(80_000, map.size());
        for (int i = 0; i < 80_000; i++) {
            assertEquals(i + 1, map.get(keys.get(i)));
        }
    }

    @Test
    void theMixinNamesTheSameClasses() throws IOException {
        ClassReader reader;
        try (InputStream in = SharedCollections.class.getClassLoader().getResourceAsStream(
                "org/texboobcat/tessellate/mixin/compat/SharedCollectionsMixin.class")) {
            assertNotNull(in);
            reader = new ClassReader(in.readAllBytes());
        }
        ClassNode mixin = new ClassNode();
        reader.accept(mixin, ClassReader.SKIP_CODE);
        Set<Object> targets = new TreeSet<>();
        for (AnnotationNode annotation : mixin.invisibleAnnotations) {
            if (annotation.desc.endsWith("/Mixin;")) {
                targets.addAll((List<?>) annotation.values.get(
                    annotation.values.indexOf("targets") + 1));
            }
        }
        assertEquals(new TreeSet<Object>(SharedCollections.GUARDED.keySet()), targets);
    }
}
