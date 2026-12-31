package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.commands.CommandFunction;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.ServerFunctionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

// An advancement earned on a region worker can run a datapack function as its reward. The
// function can reach anything, and the manager keeps one execution context, so it runs on the
// main thread after the region phase. Nothing in the game reads the reward's result.
@Mixin(ServerFunctionManager.class)
public abstract class ServerFunctionManagerMixin {

    @WrapMethod(method = "execute(Lnet/minecraft/commands/CommandFunction;"
        + "Lnet/minecraft/commands/CommandSourceStack;)I")
    private int tessellate$deferWorkerFunction(CommandFunction function, CommandSourceStack source,
                                               Operation<Integer> original) {
        if (Config.regionsEnabled && RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.COMMAND_BARRIER,
                () -> original.call(function, source));
            return 0;
        }
        return original.call(function, source);
    }
}
