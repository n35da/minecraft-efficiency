package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;

// The ticking chunks of one level, sorted into regions, kept between ticks (q25: rebuilding them
// every tick cost about 6 ms of main-thread time with C2ME). The lists change only when a chunk's
// full status changes or the region map changes, and LevelRegionIndex counts both. Every
// CHECK_INTERVAL ticks a kept result is rebuilt and compared, so a missed change is logged and
// corrected instead of lasting. Callers get copies, because they shuffle the lists.
public final class ChunkTickLists {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CHECK_INTERVAL = 200;
    private static final AtomicLong REUSED = new AtomicLong();
    private static final AtomicLong REBUILT = new AtomicLong();
    private static final AtomicLong MISMATCHES = new AtomicLong();

    // Tests compare on every tick.
    public static volatile boolean checkEveryTick;

    private long topologyVersion = Long.MIN_VALUE;
    private long statusVersion = Long.MIN_VALUE;
    private int ticksSinceCheck;
    private Map<Integer, List<LevelChunk>> regional = Map.of();
    private List<LevelChunk> unowned = List.of();

    // Main thread. Fills outRegional and outUnowned with fresh lists the caller may change.
    public void fill(LevelRegionIndex index, Iterable<ChunkHolder> holders,
                     Map<Integer, List<LevelChunk>> outRegional, List<LevelChunk> outUnowned) {
        boolean current = this.topologyVersion == index.topologyVersion()
            && this.statusVersion == index.chunkStatusChanges.get();
        boolean check = current && (checkEveryTick || ++this.ticksSinceCheck >= CHECK_INTERVAL);
        if (current && !check) {
            REUSED.incrementAndGet();
            copyInto(outRegional, outUnowned);
            return;
        }
        Map<Integer, List<LevelChunk>> freshRegional = new HashMap<>();
        List<LevelChunk> freshUnowned = new ArrayList<>();
        build(index, holders, freshRegional, freshUnowned);
        if (check) {
            this.ticksSinceCheck = 0;
            if (!sameChunks(this.regional, this.unowned, freshRegional, freshUnowned)) {
                reportMismatch();
            }
        } else {
            REBUILT.incrementAndGet();
        }
        this.regional = freshRegional;
        this.unowned = freshUnowned;
        this.topologyVersion = index.topologyVersion();
        this.statusVersion = index.chunkStatusChanges.get();
        copyInto(outRegional, outUnowned);
    }

    private static void build(LevelRegionIndex index, Iterable<ChunkHolder> holders,
                              Map<Integer, List<LevelChunk>> regional, List<LevelChunk> unowned) {
        for (ChunkHolder holder : holders) {
            LevelChunk chunk = holder.getTickingChunk();
            if (chunk == null) {
                continue;
            }
            Region region = index.regionForChunk(chunk.getPos());
            if (region == null) {
                unowned.add(chunk);
            } else {
                regional.computeIfAbsent(region.id(), ignored -> new ArrayList<>()).add(chunk);
            }
        }
    }

    private void copyInto(Map<Integer, List<LevelChunk>> outRegional, List<LevelChunk> outUnowned) {
        for (Map.Entry<Integer, List<LevelChunk>> entry : this.regional.entrySet()) {
            outRegional.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        outUnowned.addAll(this.unowned);
    }

    static <T> boolean sameChunks(Map<Integer, List<T>> keptRegional, List<T> keptUnowned,
                                  Map<Integer, List<T>> freshRegional, List<T> freshUnowned) {
        if (!keptRegional.keySet().equals(freshRegional.keySet())
                || !sameMembers(keptUnowned, freshUnowned)) {
            return false;
        }
        for (Map.Entry<Integer, List<T>> entry : keptRegional.entrySet()) {
            if (!sameMembers(entry.getValue(), freshRegional.get(entry.getKey()))) {
                return false;
            }
        }
        return true;
    }

    private static <T> boolean sameMembers(List<T> kept, List<T> fresh) {
        if (kept.size() != fresh.size()) {
            return false;
        }
        Set<T> members = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        members.addAll(kept);
        return members.containsAll(fresh);
    }

    private static void reportMismatch() {
        if (MISMATCHES.getAndIncrement() == 0) {
            LOGGER.warn("tessellate: the kept ticking-chunk lists differed from a fresh build; they "
                + "were rebuilt. Please report this (a chunk or region change was missed).");
        }
    }

    public static long reused() {
        return REUSED.get();
    }

    public static long rebuilt() {
        return REBUILT.get();
    }

    public static long mismatches() {
        return MISMATCHES.get();
    }
}
