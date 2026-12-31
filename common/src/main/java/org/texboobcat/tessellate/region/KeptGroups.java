package org.texboobcat.tessellate.region;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.ToIntFunction;
import org.slf4j.Logger;

// A level's block-entity tickers, sorted into regions and kept between ticks (q58: sorting them
// every tick and looking for removed ones took 3.5% of a tick with players spread out, for lists
// that hardly change). The level's list only grows at its end, except when removed tickers are
// taken out; the owner then calls forget(). So the kept groups hold while the region map and the
// start of the list are unchanged, and new tickers join their groups. Every CHECK_INTERVAL ticks
// they are compared with a fresh sorting, so a change that another mod makes can't last.
public final class KeptGroups<T> {

    // A group for what belongs to no region, and a mark for what can't be placed yet, which joins
    // that group too but is asked again on the next tick.
    public static final int UNOWNED = -1;
    public static final int UNPLACED = -2;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final int CHECK_INTERVAL = 200;
    private static final AtomicLong REUSED = new AtomicLong();
    private static final AtomicLong REBUILT = new AtomicLong();
    private static final AtomicLong MISMATCHES = new AtomicLong();

    // Tests compare on every tick.
    public static volatile boolean checkEveryTick;

    private Map<Integer, List<T>> groups = new HashMap<>();
    private long topologyVersion;
    private T last;
    private int size;
    private int ticksSinceCheck;
    private boolean known;
    private boolean unplaced;

    public void forget() {
        this.known = false;
    }

    // Whether the kept groups still hold for the start of this list.
    public boolean holds(List<T> source, long version) {
        return this.known && !this.unplaced && this.topologyVersion == version
            && source.size() >= this.size
            && (this.size == 0 || source.get(this.size - 1) == this.last);
    }

    // The groups for this list. Nobody may change them; they grow only through this method.
    public Map<Integer, List<T>> groups(List<T> source, long version, ToIntFunction<T> groupOf) {
        if (!holds(source, version)) {
            REBUILT.incrementAndGet();
            rebuild(source, version, groupOf);
            return this.groups;
        }
        addFrom(source, groupOf);
        if (checkEveryTick || ++this.ticksSinceCheck >= CHECK_INTERVAL) {
            Map<Integer, List<T>> kept = this.groups;
            rebuild(source, version, groupOf);
            if (!ChunkTickLists.sameMembers(kept, List.of(), this.groups, List.of())) {
                reportMismatch();
            }
        }
        REUSED.incrementAndGet();
        return this.groups;
    }

    private void rebuild(List<T> source, long version, ToIntFunction<T> groupOf) {
        this.groups = new HashMap<>();
        this.size = 0;
        this.last = null;
        this.unplaced = false;
        this.ticksSinceCheck = 0;
        this.topologyVersion = version;
        this.known = true;
        addFrom(source, groupOf);
    }

    private void addFrom(List<T> source, ToIntFunction<T> groupOf) {
        int end = source.size();
        if (this.size == end) {
            return;
        }
        for (int i = this.size; i < end; i++) {
            T member = source.get(i);
            int group = groupOf.applyAsInt(member);
            if (group == UNPLACED) {
                this.unplaced = true;
                group = UNOWNED;
            }
            this.groups.computeIfAbsent(group, ignored -> new ArrayList<>()).add(member);
        }
        this.size = end;
        this.last = source.get(end - 1);
    }

    private static void reportMismatch() {
        if (MISMATCHES.getAndIncrement() == 0) {
            LOGGER.warn("tessellate: the kept block-entity sorting differed from a fresh one; it "
                + "was replaced. Please report this (another mod changed the level's list).");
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
