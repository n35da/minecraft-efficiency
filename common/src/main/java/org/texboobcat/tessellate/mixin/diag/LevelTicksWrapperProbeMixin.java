package org.texboobcat.tessellate.mixin.diag;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.BiConsumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.ticks.LevelTicks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.diag.WrapperProbe;
import org.texboobcat.tessellate.region.RegionWorkers;

// Stands in for another mod's wrapper around the scheduled-tick drain. Its lower priority puts it
// inside Tessellate's wrapper, so it runs only if Tessellate calls the original (S14); a GameTest
// checks that it does, also on region workers. Only GameTest runs load it (TessellateMixinPlugin).
@Mixin(value = ServerLevel.class, priority = 900)
public abstract class LevelTicksWrapperProbeMixin {

    @WrapOperation(
        method = "tick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/ticks/LevelTicks;tick(JILjava/util/function/BiConsumer;)V"))
    @SuppressWarnings("rawtypes")
    private void tessellate$probeScheduledDrain(LevelTicks ticks, long gameTime, int max,
                                                BiConsumer ticker, Operation<Void> original) {
        WrapperProbe.record(RegionWorkers.isWorkerThread());
        original.call(ticks, gameTime, max, ticker);
    }
}
