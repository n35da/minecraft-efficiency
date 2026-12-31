package org.texboobcat.tessellate.mixin;

import net.minecraft.advancements.critereon.SimpleCriterionTrigger;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.guard.RegionThreadContext;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.function.Predicate;

// Advancement triggers write the player's advancement progress. A mob that dies in one region
// can credit a player standing in another, whose own tick is writing the same progress on
// another worker. Triggers for a player outside the worker's region (or level) run on the main
// thread after the region phase instead; triggers for the worker's own players run at once.
// Player statistics need nothing: vanilla already keeps them in a synchronized map.
@Mixin(SimpleCriterionTrigger.class)
public abstract class SimpleCriterionTriggerMixin {

    @Inject(method = "trigger", at = @At("HEAD"), cancellable = true)
    private void tessellate$triggerForOtherRegions(ServerPlayer player, Predicate<?> matcher,
                                                   CallbackInfo ci) {
        if (!RegionWorkers.isWorkerThread() || tessellate$ownedHere(player)) {
            return;
        }
        @SuppressWarnings({"unchecked", "rawtypes"})
        SimpleCriterionTrigger self = (SimpleCriterionTrigger) (Object) this;
        Predicate predicate = matcher;
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
            () -> {
                if (!player.isRemoved()) {
                    ((SimpleCriterionTriggerInvoker) self).tessellate$trigger(player, predicate);
                }
            });
        ci.cancel();
    }

    @Unique
    private static boolean tessellate$ownedHere(ServerPlayer player) {
        RegionThreadContext.Binding binding = RegionThreadContext.currentBinding();
        if (binding == null || binding.level() != player.level()) {
            return false;
        }
        // Only a player in a chunk this region owns. A player in no region yet (just moved) is
        // not "ours" either: two workers could both claim it and write its progress at once.
        return binding.region().ownsChunk(
            net.minecraft.core.SectionPos.blockToSectionCoord(player.getBlockX()),
            net.minecraft.core.SectionPos.blockToSectionCoord(player.getBlockZ()));
    }
}
