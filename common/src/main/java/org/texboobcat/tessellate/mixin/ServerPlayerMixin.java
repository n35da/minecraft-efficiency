package org.texboobcat.tessellate.mixin;

import com.mojang.logging.LogUtils;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.RelativeMovement;
import org.slf4j.Logger;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.EntityMainThreadRetry;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.concurrent.atomic.AtomicBoolean;

// ServerPlayer overrides Entity.changeDimension without calling it, so EntityMixin's hook never sees a
// player. Vanilla's override moves the player through its connection and, across dimensions,
// removes it from one level and adds it to another: main-thread work in every case.
//
// Vanilla's own callers on workers (ender pearls) already tick on the main thread; this guard is
// for mods. Inside an entity or block-entity tick the whole tick reruns on the main thread, so
// the caller sees vanilla's real return value. Anywhere else the teleport is queued for the main
// thread and null is returned, which callers read as "did not teleport yet".
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerMixin {

    @Unique
    private static final Logger TESSELLATE$LOGGER = LogUtils.getLogger();
    @Unique
    private static final AtomicBoolean TESSELLATE$WARNED = new AtomicBoolean();

    @Inject(
        method = "changeDimension(Lnet/minecraft/server/level/ServerLevel;)"
            + "Lnet/minecraft/world/entity/Entity;",
        at = @At("HEAD"), cancellable = true)
    private void tessellate$teleportOnMainThread(ServerLevel destination,
                                                 CallbackInfoReturnable<Entity> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        ServerPlayer self = (ServerPlayer) (Object) this;
        if (EntityMainThreadRetry.handles()) {
            throw EntityMainThreadRetry.mainThreadOnly(
                SectionPos.blockToSectionCoord(self.getBlockX()),
                SectionPos.blockToSectionCoord(self.getBlockZ()), "a player teleport");
        }
        if (TESSELLATE$WARNED.compareAndSet(false, true)) {
            TESSELLATE$LOGGER.warn("tessellate: a player teleport was requested on a region "
                + "worker outside an entity tick; it runs on the main thread after the region "
                + "phase and the caller saw it as not done yet", new Throwable("caller"));
        }
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> {
                if (!self.isRemoved()) {
                    self.changeDimension(destination);
                }
            });
        cir.setReturnValue(null);
    }

    // ServerPlayer's own teleportTo overloads also skip Entity's versions and go straight to the
    // connection or the other level.
    @Inject(method = "teleportTo(DDD)V", at = @At("HEAD"), cancellable = true)
    private void tessellate$teleportToOnMainThread(double x, double y, double z,
                                                  CallbackInfo ci) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        ServerPlayer self = (ServerPlayer) (Object) this;
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> {
                if (!self.isRemoved()) {
                    self.teleportTo(x, y, z);
                }
            });
        ci.cancel();
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDFF)V",
        at = @At("HEAD"), cancellable = true)
    private void tessellate$teleportToLevelOnMainThread(ServerLevel level, double x, double y,
            double z, float yaw, float pitch, CallbackInfo ci) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        ServerPlayer self = (ServerPlayer) (Object) this;
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> {
                if (!self.isRemoved()) {
                    self.teleportTo(level, x, y, z, yaw, pitch);
                }
            });
        ci.cancel();
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z",
        at = @At("HEAD"), cancellable = true)
    private void tessellate$teleportToRelativeOnMainThread(ServerLevel level, double x, double y,
            double z, java.util.Set<RelativeMovement> movement, float yaw, float pitch,
            CallbackInfoReturnable<Boolean> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        ServerPlayer self = (ServerPlayer) (Object) this;
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.TELEPORT_DIMENSION,
            () -> {
                if (!self.isRemoved()) {
                    self.teleportTo(level, x, y, z, movement, yaw, pitch);
                }
            });
        cir.setReturnValue(true);
    }
}
