package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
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

    @Test
    void sortsByTheMapsKeysInItsOrder() {
        Region one = new Region(1, 2);
        Region two = new Region(2, 2);
        Long2ObjectLinkedOpenHashMap<String> holders = new Long2ObjectLinkedOpenHashMap<>();
        for (long pos = 9; pos >= 0; pos--) {
            holders.put(pos, "h" + pos);
        }
        for (Map<Long, String> map : List.of(holders, new LinkedHashMap<>(holders))) {
            Map<Integer, List<String>> regional = new HashMap<>();
            List<String> unowned = new ArrayList<>();
            ChunkTickLists.sort(pos -> pos < 3 ? one : pos < 7 ? two : null, map, regional,
                unowned);
            assertEquals(Map.of(1, List.of("h2", "h1", "h0"), 2, List.of("h6", "h5", "h4", "h3")),
                regional);
            assertEquals(List.of("h9", "h8", "h7"), unowned);
        }
    }
}
