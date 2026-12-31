package org.texboobcat.tessellate.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.texboobcat.tessellate.region.RedstoneUpdates;
import org.texboobcat.tessellate.region.RegionWorkers;

// A rail broken by a region worker changes Create's track graphs, which all levels share, so the
// change waits for the main thread. New rails join the graphs from their scheduled tick, which
// already runs there. Added by TessellateMixinPlugin only when Create is installed.
@Pseudo
@Mixin(targets = "com.simibubi.create.content.trains.track.TrackPropagator", remap = false)
public abstract class CreateRailRemovalMixin {

    @WrapMethod(method = "onRailRemoved", remap = false, require = 0)
    private static void tessellate$removeOnMainThread(LevelAccessor level, BlockPos pos,
            BlockState state, Operation<Void> original) {
        if (RegionWorkers.isWorkerThread()) {
            BlockPos target = pos.immutable();
            RedstoneUpdates.defer(() -> original.call(level, target, state));
        } else {
            original.call(level, pos, state);
        }
    }
}
