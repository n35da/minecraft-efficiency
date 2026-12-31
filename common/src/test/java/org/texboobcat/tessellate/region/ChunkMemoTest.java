package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ChunkMemoTest {

    @Test
    void neverAnswersForAnotherChunk() {
        ChunkMemo<Long> memo = new ChunkMemo<>();
        assertNull(memo.get(0L));
        int kept = 0;
        for (int x = -60; x < 60; x++) {
            for (int z = -60; z < 60; z++) {
                long pos = (long) z << 32 | x & 0xFFFFFFFFL;
                assertNull(memo.get(pos));
                memo.put(pos, pos);
                assertEquals(pos, memo.get(pos));
            }
        }
        for (int x = -60; x < 60; x++) {
            for (int z = -60; z < 60; z++) {
                long pos = (long) z << 32 | x & 0xFFFFFFFFL;
                Long answer = memo.get(pos);
                if (answer != null) {
                    assertEquals(pos, answer);
                    kept++;
                }
            }
        }
        assertTrue(kept > 1000, "kept " + kept);
        memo.clear();
        assertNull(memo.get(0L));
    }
}
