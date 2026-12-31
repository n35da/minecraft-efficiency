package org.texboobcat.tessellate.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.RedstoneUpdates;
import org.texboobcat.tessellate.region.RegionWorkers;

// Create's machines tick on the main thread (Config), but a region worker can still remove one, for
// example with an explosion. A removed machine leaves its kinetic network and its redstone links,
// which are plain maps shared by every region and level, so that part waits for the main thread.
// Added by TessellateMixinPlugin only when Create is installed.
@Pseudo
@Mixin(targets = "com.simibubi.create.foundation.blockEntity.SmartBlockEntity", remap = false)
public abstract class CreateBlockEntityRemovalMixin {

    @WrapOperation(method = {"method_11012", "setRemoved"}, remap = false, require = 0,
        at = @At(value = "INVOKE", remap = false,
            target = "Lcom/simibubi/create/foundation/blockEntity/SmartBlockEntity;remove()V"))
    private void tessellate$removeOnMainThread(@org.spongepowered.asm.mixin.injection.Coerce Object self,
                                               Operation<Void> original) {
        if (RegionWorkers.isWorkerThread()) {
            RedstoneUpdates.defer(() -> original.call(self));
        } else {
            original.call(self);
        }
    }
}
