package org.texboobcat.tessellate.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Relative;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.Set;

// Long-distance and cross-dimension teleports are handed back to the main thread.
@Mixin(Entity.class)
public abstract class EntityMixin {

    // Going through a portal finds or builds the exit portal in the destination level before
    // the teleport itself, and that level may be ticking on another worker. While an entity
    // stands in a portal, its whole portal step runs on the main thread once region work is done.
    @WrapMethod(method = "handlePortal")
    private void tessellate$portalOnMain(Operation<Void> original) {
        Entity self = (Entity) (Object) this;
        if (self.portalProcess == null || !RegionWorkers.isWorkerThread()) {
            original.call();
            return;
        }
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> {
                if (!self.isRemoved()) {
                    original.call();
                }
            });
    }

    @Inject(method = "teleport", at = @At("HEAD"), cancellable = true)
    private void tessellate$deferDimensionChange(TeleportTransition transition,
                                               CallbackInfoReturnable<Entity> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        Entity self = (Entity) (Object) this;
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> self.teleport(transition));
        cir.setReturnValue(null);
    }

    @Inject(
        method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDD"
            + "Ljava/util/Set;FFZ)Z",
        at = @At("HEAD"), cancellable = true)
    private void tessellate$deferLevelTeleport(ServerLevel level, double x, double y, double z,
                                             Set<Relative> movement, float yaw, float pitch, boolean resetCamera,
                                             CallbackInfoReturnable<Boolean> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        Entity self = (Entity) (Object) this;
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> self.teleportTo(level, x, y, z, movement, yaw, pitch, resetCamera));
        cir.setReturnValue(true);
    }

    // Default barrier mode only: the destination's cell is the worker's region's own or next to
    // it, in the level the worker is ticking.
    @org.spongepowered.asm.mixin.Unique
    private static boolean tessellate$staysInRegion(Entity entity, double x, double z) {
        if (org.texboobcat.tessellate.Config.asyncRegionLoops) {
            return false;
        }
        org.texboobcat.tessellate.guard.RegionThreadContext.Binding binding =
            org.texboobcat.tessellate.guard.RegionThreadContext.currentBinding();
        if (binding == null || binding.level() != entity.level()) {
            return false;
        }
        org.texboobcat.tessellate.region.Region region = binding.region();
        int shift = 4 + region.sectionShift();
        // Both ends: a mod may move an entity that another region owns.
        return region.ownsSectionOrNeighbour(entity.getBlockX() >> shift,
                entity.getBlockZ() >> shift)
            && region.ownsSectionOrNeighbour(net.minecraft.util.Mth.floor(x) >> shift,
                net.minecraft.util.Mth.floor(z) >> shift);
    }

    @Inject(method = "teleportTo(DDD)V", at = @At("HEAD"), cancellable = true)
    private void tessellate$deferLocalTeleport(double x, double y, double z, CallbackInfo ci) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        Entity self = (Entity) (Object) this;
        if (tessellate$staysInRegion(self, x, z)) {
            // A short hop inside the worker's own region (enderman, shulker, a pet catching up)
            // is an ordinary move, and ordinary moves already run on workers.
            return;
        }
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> self.teleportTo(x, y, z));
        ci.cancel();
    }
}
