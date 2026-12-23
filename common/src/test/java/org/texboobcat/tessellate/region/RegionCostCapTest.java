package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

// One stall must not throttle a cheap region; a region that really is expensive must still be
// throttled within a few ticks (review-mt21 T1).
class RegionCostCapTest {

    private static final long MS = 1_000_000L;
    private static final long BUDGET = 25 * MS;
    private static final long FLOOR = 2 * MS;

    private static int divisorAfter(Region region) {
        RegionThrottle.apply(List.of(region), true, BUDGET, FLOOR, 16, 1);
        return region.tickDivisor();
    }

    private static Region steady(long nanos, int ticks) {
        Region region = new Region(1, 2);
        for (int i = 0; i < ticks; i++) {
            region.updateCost(nanos, 0L, FLOOR);
        }
        return region;
    }

    @Test
    void oneLongStallDoesNotThrottleACheapRegion() {
        Region region = steady(3 * MS, 20);
        region.updateCost(400 * MS, 0L, FLOOR);
        assertEquals(1, divisorAfter(region));
    }

    @Test
    void aNewRegionsFirstSampleIsCapped() {
        Region region = new Region(1, 2);
        region.updateCost(400 * MS, 0L, FLOOR);
        assertEquals(FLOOR, region.costNanos());
        assertEquals(1, divisorAfter(region));
    }

    @Test
    void aSteadilyExpensiveRegionIsStillThrottledWithinTenTicks() {
        Region region = steady(3 * MS, 20);
        int ticks = 0;
        int divisor = 1;
        while (divisor == 1 && ticks < 10) {
            region.updateCost(60 * MS, 0L, FLOOR);
            divisor = divisorAfter(region);
            ticks++;
        }
        assertTrue(divisor > 1, "60 ms a tick should be throttled within ten ticks");
    }

    @Test
    void aRegionGrowsFromNothingEvenWithNoFloor() {
        Region region = new Region(1, 2);
        for (int i = 0; i < 30; i++) {
            region.updateCost(40 * MS, 0L, 0L);
        }
        assertTrue(region.costNanos() > 35 * MS, "estimate should approach the steady cost");
    }
}
