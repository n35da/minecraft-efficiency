package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;

// The chunk holders of one level, sorted into regions, kept between ticks (q25: sorting every
// holder every tick cost about 6 ms of main-thread time, mostly hash lookups). The sorting depends
// only on which holders are visible and on the region map: vanilla replaces the visible-holder map
// with a new one whenever a holder is added or removed, and LevelRegionIndex counts region
// changes, so the kept sorting is reused while both are unchanged. Whether a holder's chunk is
// ticking is still asked every tick, exactly as vanilla does, so a chunk that starts or stops
// ticking is never late. Every CHECK_INTERVAL ticks a kept sorting is rebuilt and compared, so a
// missed change is logged and corrected instead of lasting.
public final class ChunkTickLists {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CHECK_INTERVAL = 200;
    private static final AtomicLong REUSED = new AtomicLong();
    private static final AtomicLong REBUILT = new AtomicLong();
    private static final AtomicLong MISMATCHES = new AtomicLong();

    // Tests compare on every tick.
    public static volatile boolean checkEveryTick;

    private long topologyVersion = Long.MIN_VALUE;
    private Object holdersMap;
    private int holdersSize = -1;
    private int ticksSinceCheck;
    private Map<Integer, List<ChunkHolder>> regional = Map.of();
    private List<ChunkHolder> unowned = List.of();

    // Main thread. Fills outRegional and outUnowned with this tick's ticking chunks, in lists the
    // caller may change.
    public void fill(LevelRegionIndex index, Map<Long, ChunkHolder> holders,
                     Map<Integer, List<LevelChunk>> outRegional, List<LevelChunk> outUnowned) {
        boolean current = this.topologyVersion == index.topologyVersion()
            && this.holdersMap == holders && this.holdersSize == holders.size();
        boolean check = current && (checkEveryTick || ++this.ticksSinceCheck >= CHECK_INTERVAL);
        if (current && !check) {
            REUSED.incrementAndGet();
        } else {
            resort(index, holders, check);
        }
        for (Map.Entry<Integer, List<ChunkHolder>> entry : this.regional.entrySet()) {
            List<LevelChunk> chunks = tickingChunks(entry.getValue());
            if (!chunks.isEmpty()) {
                outRegional.put(entry.getKey(), chunks);
            }
        }
        outUnowned.addAll(tickingChunks(this.unowned));
    }

    private void resort(LevelRegionIndex index, Map<Long, ChunkHolder> holders, boolean check) {
        Map<Integer, List<ChunkHolder>> freshRegional = new Int2ObjectOpenHashMap<>();
        List<ChunkHolder> freshUnowned = new ArrayList<>();
        sort(index, holders.values(), freshRegional, freshUnowned);
        if (check) {
            this.ticksSinceCheck = 0;
            if (!sameMembers(this.regional, this.unowned, freshRegional, freshUnowned)) {
                reportMismatch();
            }
        } else {
            REBUILT.incrementAndGet();
        }
        this.regional = freshRegional;
        this.unowned = freshUnowned;
        this.topologyVersion = index.topologyVersion();
        this.holdersMap = holders;
        this.holdersSize = holders.size();
    }

    private static void sort(LevelRegionIndex index, Iterable<ChunkHolder> holders,
                             Map<Integer, List<ChunkHolder>> regional, List<ChunkHolder> unowned) {
        for (ChunkHolder holder : holders) {
            Region region = index.regionForChunk(holder.getPos());
            if (region == null) {
                unowned.add(holder);
            } else {
                regional.computeIfAbsent(region.id(), ignored -> new ArrayList<>()).add(holder);
            }
        }
    }

    private static List<LevelChunk> tickingChunks(List<ChunkHolder> holders) {
        List<LevelChunk> chunks = new ArrayList<>(holders.size());
        for (ChunkHolder holder : holders) {
            LevelChunk chunk = holder.getTickingChunk();
            if (chunk != null) {
                chunks.add(chunk);
            }
        }
        return chunks;
    }

    static <T> boolean sameMembers(Map<Integer, List<T>> keptRegional, List<T> keptUnowned,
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
            LOGGER.warn("tessellate: the kept chunk-holder sorting differed from a fresh build; it "
                + "was rebuilt. Please report this (a holder or region change was missed).");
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
