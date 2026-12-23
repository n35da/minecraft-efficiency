package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.NavigationUpdates;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// A block whose collision shape changes makes vanilla re-path every navigating mob in the
// level. On a region worker that loop would read and rewrite paths of mobs that other
// workers are ticking (a lava flow nulled a mob's path mid-check in PC testing). Workers
// still send the block change at once; the re-path pass runs on the main thread after the
// region phase, once per changed position.
@Mixin(ServerLevel.class)
public abstract class ServerLevelNavigationMixin {
    @Shadow
    @Final
    private Set<Mob> navigatingMobs;

    @Shadow
    private volatile boolean isUpdatingNavigations;

    @Unique
    private final Set<BlockPos> tessellate$pendingNavigationUpdates = ConcurrentHashMap.newKeySet();

    @WrapOperation(
        method = "sendBlockUpdated",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/phys/shapes/Shapes;joinIsNotEmpty(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Z"))
    private boolean tessellate$deferWorkerNavigationUpdate(VoxelShape oldShape, VoxelShape newShape,
                                                         BooleanOp op, Operation<Boolean> original,
                                                         @Local(argsOnly = true) BlockPos pos) {
        boolean changed = original.call(oldShape, newShape, op);
        if (!changed || !RegionWorkers.isWorkerThread()) {
            return changed;
        }
        BlockPos changedPos = pos.immutable();
        if (this.tessellate$pendingNavigationUpdates.add(changedPos)) {
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
                () -> this.tessellate$updateNavigations(changedPos));
        }
        return false;
    }

    // Vanilla's re-path pass, run on the main thread.
    @Unique
    private void tessellate$updateNavigations(BlockPos pos) {
        this.tessellate$pendingNavigationUpdates.remove(pos);
        long start = System.nanoTime();
        try {
            this.tessellate$recomputeNavigations(pos);
        } finally {
            NavigationUpdates.record(System.nanoTime() - start);
        }
    }

    @Unique
    private void tessellate$recomputeNavigations(BlockPos pos) {
        List<PathNavigation> toUpdate = new ObjectArrayList<>();
        for (Mob mob : this.navigatingMobs) {
            PathNavigation navigation = mob.getNavigation();
            if (navigation.shouldRecomputePath(pos)) {
                toUpdate.add(navigation);
            }
        }
        if (toUpdate.isEmpty()) {
            return;
        }
        this.isUpdatingNavigations = true;
        try {
            for (PathNavigation navigation : toUpdate) {
                // Vanilla's own delayed re-path (E7): the mob's next navigation tick computes the
                // path on its own region worker, instead of every mob near a busy block change
                // computing one here on the main thread. A modded navigation may override tick
                // without that check, so it still re-paths at once.
                if (navigation.getClass().getName().startsWith("net.minecraft.")) {
                    ((org.texboobcat.tessellate.mixin.accessor.PathNavigationAccessor) navigation)
                        .tessellate$setHasDelayedRecomputation(true);
                } else {
                    navigation.recomputePath();
                }
            }
        } finally {
            this.isUpdatingNavigations = false;
        }
    }
}
