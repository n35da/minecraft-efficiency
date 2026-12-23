package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.CompatibilityTicks;
import org.texboobcat.tessellate.region.RegionWorkers;

// Random block ticks that need a chunk a worker cannot use rerun on the main thread, if the block
// is unchanged by then. Wrapping the method rather than vanilla's call in tickChunk also covers
// Lithium, which random-ticks most sections from its own loop.
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class RandomTickMixin {

    @WrapMethod(method = "randomTick")
    private void tessellate$randomTickWithRetry(ServerLevel level, BlockPos pos,
                                                RandomSource random, Operation<Void> original) {
        if (!RegionWorkers.isWorkerThread()) {
            original.call(level, pos, random);
            return;
        }
        BlockState state = (BlockState) (Object) this;
        BlockPos fixed = pos.immutable();
        CompatibilityTicks.runBlockWork("random tick", state.getBlock(),
            () -> original.call(level, fixed, random), () -> {
                if (level.getBlockState(fixed) == state) {
                    original.call(level, fixed, level.getRandom());
                }
            });
    }
}
