package org.texboobcat.tessellate.mixin.compat;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.StoppedTick;

// Neruina catches every exception a tick throws and stops ticking that mob, block or player for
// good. A tick that this mod stopped to rerun on the main thread is not a crash: for that one,
// Neruina is told that it does not handle the case, so it passes the exception on. Real crashes
// are still Neruina's. Added by TessellateMixinPlugin only when Neruina is installed.
@Pseudo
@Mixin(targets = "com.bawnorton.neruina.handler.TickHandler", remap = false)
public abstract class NeruinaTickHandlerMixin {

    @ModifyExpressionValue(method = "*", remap = false, require = 0, at = {
        @At(value = "FIELD", opcode = Opcodes.GETSTATIC, remap = false,
            target = "Lcom/bawnorton/neruina/config/Config;handleTickingEntities:Z"),
        @At(value = "FIELD", opcode = Opcodes.GETSTATIC, remap = false,
            target = "Lcom/bawnorton/neruina/config/Config;handleTickingBlockEntities:Z"),
        @At(value = "FIELD", opcode = Opcodes.GETSTATIC, remap = false,
            target = "Lcom/bawnorton/neruina/config/Config;handleTickingBlockStates:Z"),
        @At(value = "FIELD", opcode = Opcodes.GETSTATIC, remap = false,
            target = "Lcom/bawnorton/neruina/config/Config;handleTickingPlayers:Z"),
        @At(value = "FIELD", opcode = Opcodes.GETSTATIC, remap = false,
            target = "Lcom/bawnorton/neruina/config/Config;handleTickingItemStacks:Z")})
    private boolean tessellate$passOnStoppedTicks(boolean handles) {
        return handles && !StoppedTick.pending();
    }
}
