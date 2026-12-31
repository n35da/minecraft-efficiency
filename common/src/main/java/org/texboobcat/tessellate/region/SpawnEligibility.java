package org.texboobcat.tessellate.region;

import it.unimi.dsi.fastutil.longs.LongSet;

// Which chunks may spawn mobs, gain inhabited time and get random ticks this tick: those with a
// non-spectator player within 128 blocks of their centre. Asked only for ticking chunks, so
// "ticking" holds already. Either an explicit set (vanilla's answer on a self-check tick), or the
// rule itself with this tick's copy of the player positions, taken on the main thread when the
// chunks are collected, so every thread that asks later in the tick gets the same answer (mt.36).
public final class SpawnEligibility {

    public static final SpawnEligibility NONE = new SpawnEligibility(it.unimi.dsi.fastutil.longs.LongSets.EMPTY_SET, null, null, null, 0);

    private final LongSet set;
    private final long[] recorded;
    private final double[] xs;
    private final double[] zs;
    private final int players;

    private SpawnEligibility(LongSet set, long[] recorded, double[] xs, double[] zs, int players) {
        this.set = set;
        this.recorded = recorded;
        this.xs = xs;
        this.zs = zs;
        this.players = players;
    }

    // Exactly these chunks.
    public static SpawnEligibility of(LongSet chunks) {
        return new SpawnEligibility(chunks, null, null, null, 0);
    }

    // Chunks near one of the players (and in the candidate set, if one is given); the caller hands over arrays it no longer changes.
    public static SpawnEligibility rule(LongSet candidates, long[] recorded, double[] xs, double[] zs, int players) {
        return new SpawnEligibility(candidates, recorded, xs, zs, players);
    }

    public boolean contains(long chunkPos) {
        if (this.set != null && !this.set.contains(chunkPos)) {
            return false;
        }
        if (this.xs == null) {
            return true;
        }
        // ChunkPos.asLong: x in the low 32 bits, z in the high 32 bits.
        int x = (int) chunkPos;
        int z = (int) (chunkPos >>> 32);
        return SpawnCandidates.anyClose(this.xs, this.zs, this.players, x, z)
            && SpawnCandidates.anyRecordedNear(this.recorded, x, z);
    }
}
