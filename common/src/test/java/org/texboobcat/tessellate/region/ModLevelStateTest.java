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
