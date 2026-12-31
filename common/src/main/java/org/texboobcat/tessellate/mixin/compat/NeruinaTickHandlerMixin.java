package org.texboobcat.tessellate.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.StoppedTick;

// Neruina catches every exception a tick throws and stops ticking that mob, block or player for
// good. A tick that this mod stopped to rerun on the main thread is not a crash, and a tick that
// failed on a worker is first tried on the main thread. So those exceptions are held back while
// Neruina's own catch block could see them, and thrown again when its method returns. A tick that
// fails on the main thread is still Neruina's. Added by the mixin plugin only when Neruina is
// installed; it relies on nothing but Neruina calling the tick as a MixinExtras Operation.
@Pseudo
@Mixin(targets = "com.bawnorton.neruina.handler.TickHandler", remap = false)
public abstract class NeruinaTickHandlerMixin {

    @WrapOperation(method = {"safelyTickEntities*", "safelyTickPlayer*", "safelyTickBlockState*",
        "safelyTickBlockEntity*"}, remap = false, require = 0,
        at = @At(value = "INVOKE", remap = false, target = "Lcom/llamalad7/mixinextras/injector/"
            + "wrapoperation/Operation;call([Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object tessellate$holdTickFailure(Operation<?> tick, Object[] args,
                                              Operation<Object> original) {
        try {
            return original.call(tick, args);
        } catch (Throwable failure) {
            return StoppedTick.holdBack(failure, true);
        }
    }

    // An item fails inside its holder's tick. Only a stopped tick passes on: moving every holder
    // of that type to the main thread for one bad item would cost more than Neruina's own answer.
    @WrapOperation(method = "safelyTickItemStack*", remap = false, require = 0,
        at = @At(value = "INVOKE", remap = false, target = "Lcom/llamalad7/mixinextras/injector/"
            + "wrapoperation/Operation;call([Ljava/lang/Object;)Ljava/lang/Object;"))
    private Object tessellate$holdStoppedItemTick(Operation<?> tick, Object[] args,
                                                  Operation<Object> original) {
        try {
            return original.call(tick, args);
        } catch (Throwable failure) {
            return StoppedTick.holdBack(failure, false);
        }
    }

    @Inject(method = {"safelyTickEntities*", "safelyTickPlayer*", "safelyTickBlockState*",
        "safelyTickBlockEntity*", "safelyTickItemStack*"}, remap = false, require = 0,
        at = @At("RETURN"))
    private void tessellate$passFailureOn(CallbackInfo ci) {
        StoppedTick.throwHeld();
    }
}
