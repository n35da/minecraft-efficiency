package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongFunction;
import javax.annotation.Nullable;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;

// The chunk holders of one level, sorted into regions, kept between ticks (q25: sorting every
// holder every tick cost about 6 ms of main-thread time, mostly hash lookups). The sorting depends
// only on which holders are visible and on the region map: vanilla replaces the visible-holder map
// with a new one whenever a holder is added or removed, and LevelRegionIndex counts region
// changes, so the kept sorting is reused while both are unchanged. Whether a holder's chunk is
// ticking is still asked every tick, exactly as vanilla does, so a chunk that starts or stops
// ticking is never late; for the regions that is done in their tasks (TickingChunks, mt.32). Every CHECK_INTERVAL ticks a kept sorting is rebuilt and compared, so a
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
    // caller may reorder; a region's list asks its holders when first used (TickingChunks).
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
            outRegional.put(entry.getKey(), new TickingChunks(entry.getValue()));
        }
        outUnowned.addAll(TickingChunks.ask(this.unowned));
    }

    private void resort(LevelRegionIndex index, Map<Long, ChunkHolder> holders, boolean check) {
        Map<Integer, List<ChunkHolder>> freshRegional = new Int2ObjectOpenHashMap<>();
        List<ChunkHolder> freshUnowned = new ArrayList<>();
        sort(index.regionizer()::regionForChunkLong, holders, freshRegional, freshUnowned);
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

    // Reads the positions from the map's keys, which lie side by side in memory. The holders are
    // only passed on: a server with players far apart has tens of thousands, and looking into each
    // one took most of the time.
    static <T> void sort(LongFunction<Region> regionAt, Map<Long, T> holders,
                         Map<Integer, List<T>> regional, List<T> unowned) {
        if (holders instanceof Long2ObjectMap<T> byPosition) {
            for (Long2ObjectMap.Entry<T> entry : Long2ObjectMaps.fastIterable(byPosition)) {
                addTo(regionAt.apply(entry.getLongKey()), entry.getValue(), regional, unowned);
            }
            return;
        }
        for (Map.Entry<Long, T> entry : holders.entrySet()) {
            addTo(regionAt.apply(entry.getKey()), entry.getValue(), regional, unowned);
        }
    }

    private static <T> void addTo(@Nullable Region region, T holder,
                                  Map<Integer, List<T>> regional, List<T> unowned) {
        if (region == null) {
            unowned.add(holder);
        } else {
            regional.computeIfAbsent(region.id(), ignored -> new ArrayList<>()).add(holder);
        }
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
