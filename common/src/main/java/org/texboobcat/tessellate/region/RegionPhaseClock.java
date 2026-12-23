package org.texboobcat.tessellate.region;

import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * Wall time of each level's region phase in its latest tick, for the throttle's budget (S11).
 *
 * The budget is what is left of the target tick after everything outside the region phase.
 * Before, that "outside" was the server tick minus the sum of all regions' costs. With regions
 * running in parallel the sum is larger than the time the phase takes, so the overhead looked
 * smaller than it was. The wall time of the phase is the right figure. Main thread only.
 */
public final class RegionPhaseClock {

    /** Recorded for a level whose latest tick did not time its region phase as a whole. */
    public static final long NOT_TIMED = -1L;

    private RegionPhaseClock() {
    }

    /**
     * The region work of all levels: the phase's wall time where it was timed, and otherwise the
     * sum of that level's region costs, as before.
     */
    public static <L> long total(Map<L, Long> wallNanos, Iterable<L> levels,
                                 ToLongFunction<L> summedRegionCost) {
        long total = 0L;
        for (L level : levels) {
            Long wall = wallNanos.get(level);
            total += wall != null && wall >= 0L ? wall : summedRegionCost.applyAsLong(level);
        }
        return total;
    }
}
