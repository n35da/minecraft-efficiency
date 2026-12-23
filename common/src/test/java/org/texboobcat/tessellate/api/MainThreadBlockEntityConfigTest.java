package org.texboobcat.tessellate.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

// "modid:*" in mainThreadBlockEntities names every block entity type of that mod.
class MainThreadBlockEntityConfigTest {

    @AfterEach
    void reset() {
        TessellateApi.configureMainThreadBlockEntities(List.of());
    }

    @Test
    void aWildcardNamesTheModsNamespace() {
        TessellateApi.configureMainThreadBlockEntities(
            List.of("techreborn:*", "minecraft:hopper", "Bad Mod:*", "nocolon*"));
        assertEquals(Set.of("techreborn"), TessellateApi.configuredBlockEntityNamespaces());
    }

    @Test
    void plainIdsAddNoNamespace() {
        TessellateApi.configureMainThreadBlockEntities(List.of("techreborn:cable"));
        assertEquals(Set.of(), TessellateApi.configuredBlockEntityNamespaces());
    }
}
