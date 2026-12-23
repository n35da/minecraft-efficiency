package org.texboobcat.tessellate.region;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModLevelStateTest {

    static class BaseLevel {
        private final Set<String> naturalist$mobParts = new HashSet<>(Set.of("tail", "head"));
        private final Set<String> otherMod$things = new HashSet<>();
        private final List<String> naturalist$notASet = new ArrayList<>();

        Set<String> parts() {
            return naturalist$mobParts;
        }

        Set<String> others() {
            return otherMod$things;
        }
    }

    static final class ServerLevelLike extends BaseLevel {
    }

    @Test
    void knownSetBecomesConcurrentWithTheSameContents() {
        ServerLevelLike level = new ServerLevelLike();
        assertEquals(1, ModLevelState.makeConcurrent(level));
        assertInstanceOf(ConcurrentHashMap.KeySetView.class, level.parts());
        assertEquals(Set.of("tail", "head"), level.parts());
        assertInstanceOf(HashSet.class, level.others());
    }

    static final class ModdedLevel {
        private final java.util.Map<String, Integer> mymod$counts = new java.util.HashMap<>(
            java.util.Map.of("a", 1));
        private final Set<String> mymod$tags = new HashSet<>(Set.of("x"));
        private final List<String> entities = new ArrayList<>();
        private final java.util.Map<String, Integer> other$withNull = new java.util.HashMap<>();
        private final String mymod$name = "not a collection";

        ModdedLevel() {
            other$withNull.put("k", null);
        }
    }

    @Test
    void configuredSetsAndMapsBecomeConcurrent() throws Exception {
        ModdedLevel level = new ModdedLevel();
        assertEquals(2, ModLevelState.makeConcurrent(level,
            List.of("mymod$counts", "mymod$tags", "other$withNull", "entities")));
        assertInstanceOf(ConcurrentHashMap.class, field(level, "mymod$counts"));
        assertEquals(java.util.Map.of("a", 1), field(level, "mymod$counts"));
        assertInstanceOf(ConcurrentHashMap.KeySetView.class, field(level, "mymod$tags"));
        // A null value cannot go into a ConcurrentHashMap, and a List is neither a Set nor a Map.
        assertInstanceOf(java.util.HashMap.class, field(level, "other$withNull"));
        assertInstanceOf(ArrayList.class, field(level, "entities"));
    }

    @Test
    void onlyModFieldsHoldingPlainCollectionsAreReported() throws Exception {
        ModdedLevel level = new ModdedLevel();
        assertTrue(ModLevelState.isModCollection(
            ModdedLevel.class.getDeclaredField("mymod$tags"), level.mymod$tags));
        // Vanilla's names carry no '$'.
        assertTrue(!ModLevelState.isModCollection(
            ModdedLevel.class.getDeclaredField("entities"), level.entities));
        assertTrue(!ModLevelState.isModCollection(
            ModdedLevel.class.getDeclaredField("mymod$name"), level.mymod$name));
        assertTrue(!ModLevelState.isModCollection(
            ModdedLevel.class.getDeclaredField("mymod$tags"), ConcurrentHashMap.newKeySet()));
        assertTrue(!ModLevelState.isModCollection(
            ModdedLevel.class.getDeclaredField("mymod$tags"), Set.of("x")));
    }

    private static Object field(Object owner, String name) throws Exception {
        java.lang.reflect.Field f = owner.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }

    @Test
    void secondCallChangesNothing() {
        ServerLevelLike level = new ServerLevelLike();
        ModLevelState.makeConcurrent(level);
        assertEquals(0, ModLevelState.makeConcurrent(level));
    }

    @Test
    void iteratingWhileAnotherThreadAddsDoesNotThrow() throws Exception {
        ServerLevelLike level = new ServerLevelLike();
        ModLevelState.makeConcurrent(level);
        Thread writer = new Thread(() -> {
            for (int i = 0; i < 20_000; i++) {
                level.parts().add("p" + i);
                level.parts().remove("p" + (i - 1));
            }
        });
        writer.start();
        int seen = 0;
        while (writer.isAlive()) {
            for (String ignored : level.parts()) {
                seen++;
            }
        }
        writer.join();
        assertTrue(seen > 0);
    }
}
