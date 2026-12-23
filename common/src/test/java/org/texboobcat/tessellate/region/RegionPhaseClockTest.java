package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RegionPhaseClockTest {

    @Test
    void aTimedPhaseCountsItsWallTimeAndOthersTheirSummedCost() {
        Map<String, Long> wall = new HashMap<>();
        wall.put("overworld", 7_000_000L);
        wall.put("nether", RegionPhaseClock.NOT_TIMED);
        Map<String, Long> summed = Map.of("overworld", 21_000_000L, "nether", 3_000_000L,
            "end", 1_000_000L);
        long total = RegionPhaseClock.total(wall, List.of("overworld", "nether", "end"),
            summed::get);
        // Overworld: its 7 ms wall time, not the 21 ms its regions added up to in parallel.
        assertEquals(7_000_000L + 3_000_000L + 1_000_000L, total);
    }
}
