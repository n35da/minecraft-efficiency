package org.texboobcat.tessellate.region;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import javax.annotation.Nullable;

// Says which mob types have a spawn cost in no biome at all. When vanilla counts the mobs of a
// level, every tick, it looks up the biome each mob stands in, only to ask for that cost. Four
// types have one, in two Nether biomes; for all others any biome gives the same answer, so the
// lookup, a walk through cold memory, can be left out. Biomes do not change while a server runs.
// Main thread only.
public final class SpawnCosts<T, B> {

    private final Object source;
    private final List<B> biomes = new ArrayList<>();
    private final BiPredicate<B, T> hasCost;
    private final Map<T, Boolean> free = new IdentityHashMap<>();

    // source: what the biomes belong to, compared by identity.
    public SpawnCosts(Object source, Iterable<B> biomes, BiPredicate<B, T> hasCost) {
        this.source = source;
        biomes.forEach(this.biomes::add);
        this.hasCost = hasCost;
    }

    public boolean isFor(Object other) {
        return this.source == other;
    }

    // A biome to ask in place of the mob's own, or null if the mob's own must be looked up.
    @Nullable
    public B stand(T type) {
        if (this.biomes.isEmpty()) {
            return null;
        }
        Boolean known = this.free.get(type);
        if (known == null) {
            known = this.biomes.stream().noneMatch(biome -> this.hasCost.test(biome, type));
            this.free.put(type, known);
        }
        return known ? this.biomes.get(0) : null;
    }
}
