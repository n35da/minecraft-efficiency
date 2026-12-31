package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.brigadier.ParseResults;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.Config;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionTracker;
import org.texboobcat.tessellate.region.RegionWorkers;

// Commands can target arbitrary dimensions and selectors, so execution is an explicit barrier.
@Mixin(Commands.class)
public abstract class CommandsMixin {

    // A command block or a mod can run a command from a region tick. Its selectors and targets
    // can reach any entity or chunk, so it runs on the main thread once the regions have finished
    // this tick; the caller sees 0, "nothing done yet" (a command block still gets its result
    // through its own result callback, a tick later than in vanilla).
    @WrapMethod(method = "performCommand")
    private int tessellate$runCommandBoundary(ParseResults<CommandSourceStack> parsed,
                                            String command, Operation<Integer> original) {
        if (!Config.regionsEnabled) {
            return original.call(parsed, command);
        }
        if (RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.COMMAND_BARRIER,
                () -> original.call(parsed, command));
            return 0;
        }
        return MainThreadBoundaries.call(MainThreadBoundaries.Boundary.COMMAND_BARRIER,
            "global/main", () -> {
                RegionTracker.quiesceAndDrain();
                return original.call(parsed, command);
            });
    }
}
