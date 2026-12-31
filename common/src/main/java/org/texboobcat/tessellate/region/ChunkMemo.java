package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.HashCommon;
import java.util.Arrays;
import javax.annotation.Nullable;

// Remembers answers about chunks for the length of one loop over the level's entities, where many
// entities share a chunk and the answer cannot change until the loop ends. A small table that two
// chunks can fight over: a lost answer is only looked up again. One thread; clear it before and
// after the loop.
public final class ChunkMemo<V> {

    private static final int SIZE = 2048;

    private final long[] chunks = new long[SIZE];
    private final Object[] answers = new Object[SIZE];
    private boolean used;

    // The remembered answer, or null if there is none.
    @Nullable
    @SuppressWarnings("unchecked")
    public V get(long chunkPos) {
        int slot = slot(chunkPos);
        return this.chunks[slot] == chunkPos ? (V) this.answers[slot] : null;
    }

    public void put(long chunkPos, V answer) {
        int slot = slot(chunkPos);
        this.chunks[slot] = chunkPos;
        this.answers[slot] = answer;
        this.used = true;
    }

    public void clear() {
        // Levels without entities leave it empty.
        if (this.used) {
            Arrays.fill(this.answers, null);
            this.used = false;
        }
    }

    private static int slot(long chunkPos) {
        return (int) HashCommon.mix(chunkPos) & SIZE - 1;
    }
}
