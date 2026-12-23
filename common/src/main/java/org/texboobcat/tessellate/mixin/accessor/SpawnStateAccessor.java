package org.texboobcat.tessellate.mixin.accessor;

import net.minecraft.world.level.LocalMobCapCalculator;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.PotentialCalculator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

// Vanilla's natural-spawn snapshot, read once per tick so the parallel spawner need not build
// the same charges and per-player counts again (P1).
@Mixin(NaturalSpawner.SpawnState.class)
public interface SpawnStateAccessor {

    @Accessor("spawnPotential")
    PotentialCalculator tessellate$spawnPotential();

    @Accessor("localMobCapCalculator")
    LocalMobCapCalculator tessellate$localMobCaps();
}
