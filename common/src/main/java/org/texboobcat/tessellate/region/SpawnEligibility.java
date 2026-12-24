package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.LongSet;

// Which chunks may spawn mobs and gain inhabited time this tick: vanilla's spawn candidates whose
// chunk is ticking and has a non-spectator player within 128 blocks of its centre. Asked only for
// ticking chunks, so "ticking" holds already. Either an explicit set (vanilla's list, or a
// self-check tick), or the rule itself: this tick's copy of the candidate set and of the player
// positions, both taken on the main thread when the chunks are collected, so every thread that
// asks later in the tick gets the answer vanilla's collection would have given then (mt.36: the
// holder lookups for all candidates no longer run on the main thread).
public final class SpawnEligibility {

    public static final SpawnEligibility NONE = new SpawnEligibility(it.unimi.dsi.fastutil.longs.LongSets.EMPTY_SET, null, null, 0);

    private final LongSet set;
    private final double[] xs;
    private final double[] zs;
    private final int players;

    private SpawnEligibility(LongSet set, double[] xs, double[] zs, int players) {
        this.set = set;
        this.xs = xs;
        this.zs = zs;
        this.players = players;
    }

    // Exactly these chunks.
    public static SpawnEligibility of(LongSet chunks) {
        return new SpawnEligibility(chunks, null, null, 0);
    }

    // Candidates near one of the players; the caller hands over arrays it no longer changes.
    public static SpawnEligibility rule(LongSet candidates, double[] xs, double[] zs, int players) {
        return new SpawnEligibility(candidates, xs, zs, players);
    }

    public boolean contains(long chunkPos) {
        if (!this.set.contains(chunkPos)) {
            return false;
        }
        if (this.xs == null) {
            return true;
        }
        // ChunkPos.pack: x in the low 32 bits, z in the high 32 bits.
        return SpawnCandidates.anyClose(this.xs, this.zs, this.players, (int) chunkPos,
            (int) (chunkPos >>> 32));
    }
}
