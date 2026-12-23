package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RedstoneWireBlock;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(RedstoneWireBlock.class)
public abstract class RedStoneWireBlockMixin {
    @Unique
    private final ThreadLocal<Boolean> tessellate$shouldSignal = ThreadLocal.withInitial(() -> true);

    // The shared field is replaced by a per-thread value on every path, so the original access is
    // never made: a write would leak one thread's state to another (S14 keeps this deliberate).
    @WrapOperation(method = "getBlockSignal", at = @At(value = "FIELD",
        target = "Lnet/minecraft/world/level/block/RedstoneWireBlock;shouldSignal:Z", opcode = Opcodes.PUTFIELD))
    private void tessellate$setSignal(RedstoneWireBlock wire, boolean value, Operation<Void> original) {
        this.tessellate$shouldSignal.set(value);
    }

    @WrapOperation(method = {"getSignal", "getDirectSignal", "isSignalSource"}, at = @At(value = "FIELD",
        target = "Lnet/minecraft/world/level/block/RedstoneWireBlock;shouldSignal:Z", opcode = Opcodes.GETFIELD))
    private boolean tessellate$getSignal(RedstoneWireBlock wire, Operation<Boolean> original) {
        return this.tessellate$shouldSignal.get();
    }

    @WrapMethod(method = "getBlockSignal")
    private int tessellate$restoreSignal(Level level, BlockPos pos, Operation<Integer> original) {
        boolean previous = this.tessellate$shouldSignal.get();
        try {
            return original.call(level, pos);
        } finally {
            this.tessellate$shouldSignal.set(previous);
        }
    }
}
