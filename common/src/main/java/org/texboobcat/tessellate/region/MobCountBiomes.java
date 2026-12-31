package org.texboobcat.tessellate.region;

import java.util.Iterator;
import javax.annotation.Nullable;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.biome.Biome;
import org.texboobcat.tessellate.Config;

// Spares vanilla's mob count the biome lookups that cannot matter (SpawnCosts). The count takes
// one entity after another and asks for the biome it stands in; the walk over the entities tells
// this class whose turn it is, and NaturalSpawnerMixin answers with the stand-in, if there is one.
// Main thread, while no region ticks.
public final class MobCountBiomes implements AutoCloseable {

    private static final MobCountBiomes OFF = new MobCountBiomes(null);

    @Nullable
    private static SpawnCosts<EntityType<?>, Biome> known;
    @Nullable
    private static Biome standIn;

    @Nullable
    private final SpawnCosts<EntityType<?>, Biome> costs;

    private MobCountBiomes(@Nullable SpawnCosts<EntityType<?>, Biome> costs) {
        this.costs = costs;
    }

    public static MobCountBiomes forLevel(ServerLevel level) {
        if (Config.asyncRegionLoops) {
            return OFF;
        }
        Registry<Biome> biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        if (known == null || !known.isFor(biomes)) {
            known = new SpawnCosts<>(biomes, biomes,
                (biome, type) -> biome.getMobSettings().getMobSpawnCost(type) != null);
        }
        return new MobCountBiomes(known);
    }

    // The biome to use for the entity being counted, or null to look up its own.
    @Nullable
    public static Biome standIn() {
        return standIn;
    }

    public Iterable<Entity> watch(Iterable<Entity> entities) {
        SpawnCosts<EntityType<?>, Biome> current = this.costs;
        if (current == null) {
            return entities;
        }
        return () -> {
            Iterator<Entity> walk = entities.iterator();
            return new Iterator<>() {
                @Override
                public boolean hasNext() {
                    return walk.hasNext();
                }

                @Override
                public Entity next() {
                    Entity entity = walk.next();
                    standIn = current.stand(entity.getType());
                    return entity;
                }
            };
        };
    }

    @Override
    public void close() {
        standIn = null;
    }
}
