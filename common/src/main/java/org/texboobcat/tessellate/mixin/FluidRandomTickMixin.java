package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.CompatibilityTicks;
import org.texboobcat.tessellate.region.RegionWorkers;

// The fluid half of RandomTickMixin (lava setting fire nearby can reach a neighbouring chunk).
@Mixin(FluidState.class)
public abstract class FluidRandomTickMixin {

    @WrapMethod(method = "randomTick")
    private void tessellate$fluidRandomTickWithRetry(ServerLevel level, BlockPos pos,
                                                     RandomSource random,
                                                     Operation<Void> original) {
        if (!RegionWorkers.isWorkerThread()) {
            original.call(level, pos, random);
            return;
        }
        FluidState state = (FluidState) (Object) this;
        BlockPos fixed = pos.immutable();
        CompatibilityTicks.runBlockWork("random tick", state.getType(),
            () -> original.call(level, fixed, random), () -> {
                if (level.getFluidState(fixed) == state) {
                    original.call(level, fixed, level.getRandom());
                }
            });
    }
}
