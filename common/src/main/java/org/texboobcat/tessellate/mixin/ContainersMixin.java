package org.texboobcat.tessellate.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.ContainerEntity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.mixin.accessor.RandomizableContainerAccessor;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.EntityMainThreadRetry;
import org.texboobcat.tessellate.region.MainThreadBoundaries;

// Breaking an unopened loot container drops its contents, which first opens it. Opening runs on
// the main thread (RandomizableContainerMixin), but the block or entity is already gone by then,
// so stopping the tick would lose the drop and the rest of the tick (an explosion, for one).
// The drop is queued for the main thread instead. Nobody reads its result, and the container
// object keeps its level, position and loot table after removal.
@Mixin(Containers.class)
public abstract class ContainersMixin {

    @Inject(method = "dropContents(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;"
        + "Lnet/minecraft/world/Container;)V", at = @At("HEAD"), cancellable = true)
    private static void tessellate$queueUnopenedDrop(Level level, BlockPos pos, Container container,
                                                     CallbackInfo ci) {
        if (tessellate$unopened(container) && EntityMainThreadRetry.handles()) {
            BlockPos fixed = pos.immutable();
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                () -> Containers.dropContents(level, fixed, container));
            ci.cancel();
        }
    }

    @Inject(method = "dropContents(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/"
        + "Entity;Lnet/minecraft/world/Container;)V", at = @At("HEAD"), cancellable = true)
    private static void tessellate$queueUnopenedEntityDrop(Level level, Entity entity,
                                                           Container container, CallbackInfo ci) {
        if (tessellate$unopened(container) && EntityMainThreadRetry.handles()) {
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                () -> Containers.dropContents(level, entity, container));
            ci.cancel();
        }
    }

    @Unique
    private static boolean tessellate$unopened(Container container) {
        return container instanceof RandomizableContainerAccessor randomizable
                && randomizable.tessellate$lootTable() != null
            || container instanceof ContainerEntity vehicle
                && vehicle.getLootTable() != null;
    }
}
