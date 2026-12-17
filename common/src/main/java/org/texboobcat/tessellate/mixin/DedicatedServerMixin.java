package org.texboobcat.tessellate.mixin;

import net.minecraft.server.dedicated.DedicatedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.diag.StallWatchdog;

// Lets the stall watchdog notice a console command that never runs even though the server
// thread keeps ticking, which a tick heartbeat alone cannot see.
@Mixin(DedicatedServer.class)
public abstract class DedicatedServerMixin {

    @Inject(method = "handleConsoleInput", at = @At("HEAD"))
    private void tessellate$consoleQueued(CallbackInfo ci) {
        StallWatchdog.consoleQueued();
    }

    @Inject(method = "handleConsoleInputs", at = @At("TAIL"))
    private void tessellate$consoleDrained(CallbackInfo ci) {
        StallWatchdog.consoleDrained();
    }
}
