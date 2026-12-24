package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

// The self-check of kept ticking-chunk lists: order does not matter, membership and region do.
class ChunkTickListsTest {

    private final String a = new String("a");
    private final String b = new String("b");
    private final String c = new String("c");

    @Test
    void sameChunksInAnotherOrderMatch() {
        assertTrue(ChunkTickLists.sameMembers(Map.of(1, List.of(a, b)), List.of(c),
            Map.of(1, List.of(b, a)), List.of(c)));
    }

    @Test
    void aChunkInAnotherRegionOrMissingDoesNotMatch() {
        assertFalse(ChunkTickLists.sameMembers(Map.of(1, List.of(a), 2, List.of(b)), List.of(),
            Map.of(1, List.of(a, b)), List.of()));
        assertFalse(ChunkTickLists.sameMembers(Map.of(1, List.of(a, b)), List.of(),
            Map.of(1, List.of(a)), List.of()));
        assertFalse(ChunkTickLists.sameMembers(Map.of(1, List.of(a)), List.of(),
            Map.of(1, List.of(a)), List.of(c)));
    }

    @Test
    void anEqualButDifferentObjectDoesNotMatch() {
        assertFalse(ChunkTickLists.sameMembers(Map.of(1, List.of(a)), List.of(),
            Map.of(1, List.of(new String("a"))), List.of()));
    }
}
