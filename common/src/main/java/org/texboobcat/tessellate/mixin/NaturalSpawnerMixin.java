package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.NaturalSpawner;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.ParallelNaturalSpawner;
import org.texboobcat.tessellate.region.SpawnStatePrefetch;

// Takes the cap reservation only after vanilla and NeoForge accept the mob, but before
// finalizeSpawn or entity insertion can have side effects.
@Mixin(NaturalSpawner.class)
public abstract class NaturalSpawnerMixin {

    @WrapOperation(
        method = "spawnCategoryForPosition(Lnet/minecraft/world/entity/MobCategory;"
            + "Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/world/level/chunk/ChunkAccess;Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/level/NaturalSpawner$SpawnPredicate;"
            + "Lnet/minecraft/world/level/NaturalSpawner$AfterSpawnCallback;)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/NaturalSpawner;"
                + "isValidPositionForMob(Lnet/minecraft/server/level/ServerLevel;"
                + "Lnet/minecraft/world/entity/Mob;D)Z"))
    private static boolean tessellate$reserveAcceptedSpawn(ServerLevel level, Mob mob,
                                                         double distance,
                                                         Operation<Boolean> original) {
        boolean accepted = original.call(level, mob, distance);
        return accepted && (!ParallelNaturalSpawner.active()
            || ParallelNaturalSpawner.reserve(mob));
    }

    // createState's per-entity spawn-settings lookup takes the value prepared on the region workers
    // (SpawnStatePrefetch). require = 0: if a platform changes the lambda, the prefetch sees that
    // createState never asks and stops preparing.
    @WrapOperation(
        method = "lambda$createState$0",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/attribute/EnvironmentAttributeSystem;"
                + "getValue(Lnet/minecraft/world/attribute/EnvironmentAttribute;"
                + "Lnet/minecraft/core/BlockPos;)Ljava/lang/Object;"),
        require = 0)
    private static Object tessellate$preparedSpawnSettings(EnvironmentAttributeSystem system,
            EnvironmentAttribute<?> attribute, BlockPos pos, Operation<Object> original,
            @Local(argsOnly = true) Entity entity) {
        return SpawnStatePrefetch.valueFor(entity, pos, () -> original.call(system, attribute, pos));
    }
}
