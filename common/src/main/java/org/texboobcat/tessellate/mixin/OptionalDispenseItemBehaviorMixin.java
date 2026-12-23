package org.texboobcat.tessellate.mixin;

import net.minecraft.core.dispenser.OptionalDispenseItemBehavior;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.IdentityHashMap;
import java.util.Map;

// Each dispenser behaviour is one shared object, and its success flag is a plain field. Two
// dispensers on two region workers would overwrite each other's result, so one could play the
// other's sound. On workers the flag is kept per thread and per behaviour instead. Mods that
// extend the class use the same two methods, so they keep working.
@Mixin(OptionalDispenseItemBehavior.class)
public abstract class OptionalDispenseItemBehaviorMixin {

    @Unique
    private static final ThreadLocal<Map<Object, Boolean>> TESSELLATE$SUCCESS =
        ThreadLocal.withInitial(IdentityHashMap::new);

    @Inject(method = "isSuccess", at = @At("HEAD"), cancellable = true)
    private void tessellate$threadSuccess(CallbackInfoReturnable<Boolean> cir) {
        if (RegionWorkers.isWorkerThread()) {
            cir.setReturnValue(TESSELLATE$SUCCESS.get().getOrDefault(this, Boolean.TRUE));
        }
    }

    @Inject(method = "setSuccess", at = @At("HEAD"), cancellable = true)
    private void tessellate$setThreadSuccess(boolean success, CallbackInfo ci) {
        if (RegionWorkers.isWorkerThread()) {
            TESSELLATE$SUCCESS.get().put(this, success);
            ci.cancel();
        }
    }
}
