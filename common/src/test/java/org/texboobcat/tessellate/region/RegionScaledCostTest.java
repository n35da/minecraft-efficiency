package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

// The whole-region estimate scales only the sliced part of a throttled tick (review-mt20 R1).
class RegionScaledCostTest {

    private static final long MS = 1_000_000L;

    @Test
    void exemptPlayerWorkIsNotScaled() {
        // Row 1 of the review: 6 ms of player work and 15 ms of other work, at half speed. The
        // tick runs all 6 ms of player work and half of the rest.
        Region region = new Region(1, 2);
        region.setTickDivisor(2);
        region.addExemptNanos(6 * MS);
        region.recordTick(6 * MS + 15 * MS / 2);
        assertEquals(21 * MS, region.scaledTickNanos());
    }

    @Test
    void anUnthrottledRegionCostsWhatItTook() {
        Region region = new Region(1, 2);
        region.recordTick(12 * MS);
        assertEquals(12 * MS, region.scaledTickNanos());
    }

    @Test
    void exemptTimeIsClearedEachTick() {
        Region region = new Region(1, 2);
        region.setTickDivisor(4);
        region.addExemptNanos(3 * MS);
        region.recordTick(5 * MS);
        region.recordTick(4 * MS);
        assertEquals(16 * MS, region.scaledTickNanos());
    }
}
