package org.texboobcat.tessellate.neoforge.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

@Mixin(Block.class)
public abstract class BlockDropCaptureMixin {
    @Unique
    private static final ThreadLocal<List<ItemEntity>> TESSELLATE$CAPTURED_DROPS = new ThreadLocal<>();

    // Replaced by a per-thread value on every path; the shared static is never touched, or one
    // worker's drops would land in another's capture (S14 keeps this deliberate).
    @WrapOperation(method = {"beginCapturingDrops", "stopCapturingDrops"},
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/level/block/Block;capturedDrops:Ljava/util/List;", opcode = Opcodes.PUTSTATIC))
    private static void tessellate$setCapturedDrops(List<ItemEntity> drops, Operation<Void> original) {
        if (drops == null) {
            TESSELLATE$CAPTURED_DROPS.remove();
        } else {
            TESSELLATE$CAPTURED_DROPS.set(drops);
        }
    }

    @WrapOperation(method = {"popResource", "stopCapturingDrops"},
        at = @At(value = "FIELD", target = "Lnet/minecraft/world/level/block/Block;capturedDrops:Ljava/util/List;", opcode = Opcodes.GETSTATIC))
    private static List<ItemEntity> tessellate$getCapturedDrops(Operation<List<ItemEntity>> original) {
        return TESSELLATE$CAPTURED_DROPS.get();
    }
}
