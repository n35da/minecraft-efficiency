package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ThrottleNoticesTest {

    private static final long SECOND = 1_000_000_000L;

    @Test
    void slowedAndRecoveredAreEachToldOnceAfterTenSeconds() {
        Region region = new Region(1, 2);
        region.addSection(RegionSectionPos.pack(3, -2));
        List<String> told = new ArrayList<>();
        long now = SECOND;
        ThrottleNotices.update(List.of(region), "minecraft:overworld", now, told::add);
        region.setTickDivisor(4);
        for (int second = 1; second <= 9; second++) {
            ThrottleNotices.update(List.of(region), "minecraft:overworld", now + second * SECOND,
                told::add);
        }
        assertTrue(told.isEmpty(), "told before ten seconds: " + told);
        ThrottleNotices.update(List.of(region), "minecraft:overworld", now + 12 * SECOND, told::add);
        ThrottleNotices.update(List.of(region), "minecraft:overworld", now + 13 * SECOND, told::add);
        assertEquals(1, told.size());
        assertTrue(told.get(0).contains("a quarter of normal speed"), told.get(0));
        assertTrue(told.get(0).contains("x 224, z -96"), told.get(0));

        region.setTickDivisor(1);
        ThrottleNotices.update(List.of(region), "minecraft:overworld", now + 14 * SECOND, told::add);
        ThrottleNotices.update(List.of(region), "minecraft:overworld", now + 25 * SECOND, told::add);
        ThrottleNotices.update(List.of(region), "minecraft:overworld", now + 26 * SECOND, told::add);
        assertEquals(2, told.size());
        assertTrue(told.get(1).contains("normal speed again"), told.get(1));
    }

    @Test
    void aRegionThatFlickersSaysNothing() {
        Region region = new Region(1, 2);
        region.addSection(RegionSectionPos.pack(0, 0));
        List<String> told = new ArrayList<>();
        for (int second = 0; second < 60; second++) {
            region.setTickDivisor(second % 6 < 3 ? 2 : 1);
            ThrottleNotices.update(List.of(region), "minecraft:overworld",
                (second + 1) * SECOND, told::add);
        }
        assertTrue(told.isEmpty(), "a flickering region was reported: " + told);
    }
}
