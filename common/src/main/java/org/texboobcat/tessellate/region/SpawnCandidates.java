package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;

// Vanilla's ChunkMap.collectSpawningChunks, with the player check done against one array of
// positions per tick instead of iterating the player set for every candidate (q26: that loop was
// the largest self time on the main thread). The test per candidate is vanilla's: players who are
// not spectators, x and z only, from the chunk's centre, strictly below 128 blocks. Because a mod
// or platform patch may change vanilla's check, the first call and every CHECK_INTERVAL calls also
// run vanilla's method and compare. On a difference vanilla's result is used and the next call is
// checked too; three in a row keep this level on vanilla's method until the restart (review-mt28,
// review-mt29 V1).
public final class SpawnCandidates {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CHECK_INTERVAL = 200;
    static final double MAX_DISTANCE_SQUARED = 16384.0;
    private static final AtomicLong FAST = new AtomicLong();
    private static final AtomicLong CHECKED = new AtomicLong();
    private static final AtomicLong MISMATCHES = new AtomicLong();
    private static final AtomicLong DIFFERENCES = new AtomicLong();
    private static final int DIFFERENCES_TO_SWITCH = 3;

    private boolean vanillaOnly;
    private int differencesInARow;
    private int callsSinceCheck = CHECK_INTERVAL;
    private double[] xs = new double[8];
    private double[] zs = new double[8];

    // Main thread. candidates is vanilla's getSpawnCandidateChunks (it runs the tracker's pending
    // updates first; a check also calls it again through vanilla's method, which is harmless); vanilla collects with
    // ChunkMap.collectSpawningChunks into the given list.
    public void collect(LongIterator candidates, Long2ObjectMap<ChunkHolder> visible,
                        Collection<ServerPlayer> players, Consumer<List<LevelChunk>> vanilla,
                        List<LevelChunk> out) {
        if (this.vanillaOnly) {
            vanilla.accept(out);
            return;
        }
        int count = snapshot(players);
        List<LevelChunk> fast = new ArrayList<>();
        while (candidates.hasNext()) {
            ChunkHolder holder = visible.get(candidates.nextLong());
            if (holder == null) {
                continue;
            }
            LevelChunk chunk = holder.getTickingChunk();
            if (chunk != null && anyClose(this.xs, this.zs, count, chunk.getPos().x(), chunk.getPos().z())) {
                fast.add(chunk);
            }
        }
        if (++this.callsSinceCheck >= CHECK_INTERVAL) {
            this.callsSinceCheck = 0;
            List<LevelChunk> reference = new ArrayList<>();
            vanilla.accept(reference);
            CHECKED.incrementAndGet();
            if (realDifference(fast, reference, visible)) {
                onDifference(fast.size(), reference.size());
                out.addAll(reference);
                return;
            }
            this.differencesInARow = 0;
        }
        FAST.incrementAndGet();
        out.addAll(fast);
    }

    // A chunk in only one list that has stopped ticking since the first pass is no difference: with
    // C2ME a chunk can be lowered on a background thread between the two passes (review-mt29 V1).
    // Public only for the GameTest realDifferenceIgnoresOnlyStoppedChunks.
    public static boolean realDifference(List<LevelChunk> fast, List<LevelChunk> reference,
                                  Long2ObjectMap<ChunkHolder> visible) {
        if (sameMembers(fast, reference)) {
            return false;
        }
        Set<LevelChunk> inFast = identitySet(fast);
        Set<LevelChunk> inReference = identitySet(reference);
        for (LevelChunk chunk : fast) {
            if (!inReference.contains(chunk) && stillTicking(chunk, visible)) {
                return true;
            }
        }
        for (LevelChunk chunk : reference) {
            if (!inFast.contains(chunk) && stillTicking(chunk, visible)) {
                return true;
            }
        }
        return false;
    }

    private static boolean stillTicking(LevelChunk chunk, Long2ObjectMap<ChunkHolder> visible) {
        ChunkHolder holder = visible.get(chunk.getPos().pack());
        return holder != null && holder.getTickingChunk() == chunk;
    }

    private static Set<LevelChunk> identitySet(List<LevelChunk> chunks) {
        Set<LevelChunk> set = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        set.addAll(chunks);
        return set;
    }

    // Vanilla's result is used for this tick and the next call is checked again; only three
    // differences in a row switch the level to vanilla's method (review-mt29 V1).
    private void onDifference(int fastCount, int vanillaCount) {
        DIFFERENCES.incrementAndGet();
        this.callsSinceCheck = CHECK_INTERVAL;
        if (++this.differencesInARow >= DIFFERENCES_TO_SWITCH) {
            switchToVanilla(fastCount, vanillaCount);
        }
    }

    private int snapshot(Collection<ServerPlayer> players) {
        if (this.xs.length < players.size()) {
            this.xs = new double[players.size() * 2];
            this.zs = new double[players.size() * 2];
        }
        int count = 0;
        for (ServerPlayer player : players) {
            if (!player.isSpectator()) {
                this.xs[count] = player.getX();
                this.zs[count] = player.getZ();
                count++;
            }
        }
        return count;
    }

    // Vanilla's playerIsCloseEnoughForSpawning for each player: the chunk's centre block (8) to
    // the player's x and z, strictly below 128 blocks.
    static boolean anyClose(double[] xs, double[] zs, int count, int chunkX, int chunkZ) {
        double centreX = chunkX * 16 + 8;
        double centreZ = chunkZ * 16 + 8;
        for (int i = 0; i < count; i++) {
            double dx = centreX - xs[i];
            double dz = centreZ - zs[i];
            if (dx * dx + dz * dz < MAX_DISTANCE_SQUARED) {
                return true;
            }
        }
        return false;
    }

    private static <T> boolean sameMembers(List<T> fast, List<T> reference) {
        if (fast.size() != reference.size()) {
            return false;
        }
        Set<T> members = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        members.addAll(reference);
        return members.containsAll(fast);
    }

    private void switchToVanilla(int fastCount, int vanillaCount) {
        this.vanillaOnly = true;
        MISMATCHES.incrementAndGet();
        LOGGER.warn("tessellate: the fast spawn-candidate check differed from vanilla's {} times in "
            + "a row (last: {} chunk(s) against {}); another mod probably changes vanilla's check, so "
            + "this level uses vanilla's from now on", DIFFERENCES_TO_SWITCH, fastCount, vanillaCount);
    }

    public static long fastCalls() {
        return FAST.get();
    }

    public static long checks() {
        return CHECKED.get();
    }

    public static long differences() {
        return DIFFERENCES.get();
    }

    public static long mismatches() {
        return MISMATCHES.get();
    }
}
