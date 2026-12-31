package org.texboobcat.tessellate.mixin.compat;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.ScriptEvents;
import org.texboobcat.tessellate.region.StoppedTick;

// All of KubeJS's server scripts share one script engine and their own global variables. Vanilla
// calls them one after the other; here two regions could call them at once, so each handler runs
// under one lock. KubeJS also logs and drops every exception a script throws, so a tick that this
// mod stopped inside a script is thrown again once KubeJS is done. Added by the mixin plugin only
// when KubeJS is installed.
@Pseudo
@Mixin(targets = "dev.latvian.mods.kubejs.event.EventHandlerContainer", remap = false)
public abstract class KubeJsEventMixin {

    @WrapOperation(method = "handle", remap = false, require = 0,
        at = @At(value = "INVOKE", remap = false,
            target = "Ldev/latvian/mods/kubejs/event/IEventHandler;onEvent("
                + "Ldev/latvian/mods/kubejs/event/EventJS;)Ljava/lang/Object;"))
    private Object tessellate$oneScriptAtATime(@Coerce Object handler, @Coerce Object event,
                                               Operation<Object> original) {
        try {
            return ScriptEvents.call(() -> original.call(handler, event));
        } catch (Throwable failure) {
            return StoppedTick.holdBack(failure, false);
        }
    }

    @Inject(method = "handle", remap = false, require = 0, at = @At("RETURN"))
    private void tessellate$passStoppedTickOn(CallbackInfoReturnable<Object> cir) {
        StoppedTick.throwHeld();
    }
}
