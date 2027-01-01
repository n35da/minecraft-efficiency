package org.texboobcat.tessellate.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.InputStream;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;

class PerThreadFieldsTest {

    // Stands for the class that keeps the notes.
    public static final class Notes implements Callable<Object[]> {
        static final String CONSTANT = "same for all";
        static String HIT;
        static int HIT_TICK = 3;
        static boolean HITTING;
        static boolean HIT_USABLE = true;
        static long CLOCK = 5;
        static double PLACE;
        static String CAPTURED_MACHINE;

        // Leaves notes and returns what this thread found before.
        @Override
        public Object[] call() {
            Object[] found = {HIT, HIT_TICK, HITTING, HIT_USABLE, CLOCK, CAPTURED_MACHINE, CONSTANT,
                PLACE};
            HIT = Thread.currentThread().getName();
            HIT_TICK++;
            HITTING = !HITTING;
            HIT_USABLE = false;
            CLOCK++;
            PLACE += 0.5;
            CAPTURED_MACHINE = "drill";
            return found;
        }
    }

    // Stands for a class of the game with the mod's code in it.
    public static final class Reader implements Callable<String> {
        @Override
        public String call() {
            String hit = Notes.HIT;
            Notes.HIT = null;
            return hit;
        }
    }

    private static ClassNode read(Class<?> type) throws Exception {
        try (InputStream in = type.getResourceAsStream(
                type.getName().substring(type.getName().lastIndexOf('.') + 1) + ".class")) {
            ClassNode node = new ClassNode();
            new ClassReader(in.readAllBytes()).accept(node, 0);
            return node;
        }
    }

    private static final class Loader extends ClassLoader {
        private Loader() {
            super(PerThreadFieldsTest.class.getClassLoader());
        }

        // Loads the changed class under its own name, before the unchanged one can be asked for.
        private final java.util.Map<String, byte[]> changed = new java.util.HashMap<>();

        private void add(ClassNode node) {
            ClassWriter writer = new ClassWriter(0);
            node.accept(writer);
            changed.put(node.name.replace('/', '.'), writer.toByteArray());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            byte[] bytes = changed.remove(name);
            return bytes != null ? defineClass(name, bytes, 0, bytes.length)
                : findLoadedClass(name) != null ? findLoadedClass(name)
                : super.loadClass(name, resolve);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyThreadHasItsOwnNotes() throws Exception {
        ClassNode notes = read(Notes.class);
        ClassNode reader = read(Reader.class);
        List<String> owners = List.of(notes.name);
        // HIT, HIT_TICK and HITTING: read and written, and one first value; the flag's write; PLACE.
        assertEquals(13, PerThreadFields.rewrite(notes, owners));
        assertEquals(2, PerThreadFields.rewrite(reader, owners));
        Loader loader = new Loader();
        loader.add(notes);
        loader.add(reader);
        Callable<Object[]> note = (Callable<Object[]>) loader.loadClass(Notes.class.getName())
            .getDeclaredConstructor().newInstance();
        Callable<String> read = (Callable<String>) loader.loadClass(Reader.class.getName())
            .getDeclaredConstructor().newInstance();

        ExecutorService other = Executors.newSingleThreadExecutor(task -> new Thread(task, "other"));
        try {
            assertEquals(List.of("null", "3", "false", "true", "5", "null", "same for all",
                "0.0"),
                strings(note.call()));
            assertEquals(List.of("null", "3", "false", "false", "6", "drill", "same for all",
                "0.0"),
                strings(other.submit(note).get()));
            String here = Thread.currentThread().getName();
            assertEquals(List.of(here, "4", "true", "false", "7", "drill", "same for all",
                "0.5"),
                strings(note.call()));
            assertEquals("other", other.submit(read).get());
            assertEquals(here, read.call());
            assertNull(other.submit(read).get());
            other.submit(note).get();
            other.submit(PerThreadFields::forget).get();
            assertEquals(List.of("null", "3"), strings(other.submit(note).get()).subList(0, 2));
        } finally {
            other.shutdownNow();
        }
    }

    private static List<String> strings(Object[] values) {
        return java.util.Arrays.stream(values).map(String::valueOf).toList();
    }
}
