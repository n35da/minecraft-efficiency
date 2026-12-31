package org.texboobcat.tessellate.region;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SpawnCostsTest {

    private static final Map<String, Set<String>> COSTS =
        Map.of("plains", Set.of(), "soul_sand_valley", Set.of("ghast", "skeleton"));

    @Test
    void onlyTypesWithoutAnyCostGetAStandIn() {
        SpawnCosts<String, String> costs = new SpawnCosts<>(COSTS,
            List.of("plains", "soul_sand_valley"), (biome, type) -> COSTS.get(biome).contains(type));
        assertEquals("plains", costs.stand("cow"));
        assertNull(costs.stand("ghast"));
        assertNull(costs.stand("skeleton"));
    }

    @Test
    void asksTheBiomesOncePerType() {
        AtomicInteger asked = new AtomicInteger();
        String cow = "cow";
        SpawnCosts<String, String> costs = new SpawnCosts<>(COSTS, List.of("plains", "desert"),
            (biome, type) -> asked.incrementAndGet() < 0);
        for (int i = 0; i < 5; i++) {
            assertEquals("plains", costs.stand(cow));
        }
        assertEquals(2, asked.get());
        assertTrue(costs.isFor(COSTS));
        assertFalse(costs.isFor(Map.copyOf(COSTS).entrySet()));
    }

    @Test
    void noBiomesNoStandIn() {
        assertNull(new SpawnCosts<String, String>(COSTS, List.of(), (b, t) -> true).stand("cow"));
    }
}
