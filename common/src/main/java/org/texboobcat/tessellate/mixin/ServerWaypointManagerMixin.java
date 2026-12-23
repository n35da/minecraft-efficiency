package org.texboobcat.tessellate.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.waypoints.ServerWaypointManager;
import net.minecraft.world.waypoints.WaypointTransmitter;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

import java.util.Set;

// The locator bar's manager keeps plain sets and a table for each level. Every player move
// updates it from Entity.setPosRaw, and riders are moved by their vehicle's tick on a region
// worker, so two regions could change it at once. Every change made on a worker is queued for
// the main thread instead. The queue keeps each worker's order, so an update followed by an
// untrack still ends untracked, and vanilla's updateWaypoint ignores a waypoint it no longer has.
@Mixin(ServerWaypointManager.class)
public abstract class ServerWaypointManagerMixin {

    @Unique
    private static final String WAYPOINT = "(Lnet/minecraft/world/waypoints/WaypointTransmitter;)V";
    @Unique
    private static final String PLAYER = "(Lnet/minecraft/server/level/ServerPlayer;)V";

    @Shadow
    @Final
    private Set<ServerPlayer> players;

    // A queued change can run after the entity left this level or was removed (a rider that went
    // through a portal, a pearl teleport queued earlier in the same drain). Vanilla's methods do
    // not check for that, so the queued call checks again when it runs.
    @Unique
    private boolean tessellate$belongsHere(Object waypoint) {
        if (!(waypoint instanceof net.minecraft.world.entity.Entity entity)) {
            return true;
        }
        return !entity.isRemoved()
            && entity.level() instanceof net.minecraft.server.level.ServerLevel level
            && level.getWaypointManager() == (Object) this;
    }

    @Unique
    private ServerWaypointManager tessellate$self() {
        return (ServerWaypointManager) (Object) this;
    }

    @Unique
    private boolean tessellate$defer(Runnable change, CallbackInfo ci) {
        if (!RegionWorkers.isWorkerThread()) {
            return false;
        }
        DeferredMainThreadWork.deferGlobal(MainThreadBoundaries.Boundary.CROSS_REGION_WRITES,
            change);
        ci.cancel();
        return true;
    }

    @Inject(method = "trackWaypoint" + WAYPOINT, at = @At("HEAD"), cancellable = true)
    private void tessellate$track(WaypointTransmitter waypoint, CallbackInfo ci) {
        ServerWaypointManager self = tessellate$self();
        tessellate$defer(() -> {
            if (tessellate$belongsHere(waypoint)) {
                self.trackWaypoint(waypoint);
            }
        }, ci);
    }

    @Inject(method = "updateWaypoint" + WAYPOINT, at = @At("HEAD"), cancellable = true)
    private void tessellate$update(WaypointTransmitter waypoint, CallbackInfo ci) {
        ServerWaypointManager self = tessellate$self();
        tessellate$defer(() -> self.updateWaypoint(waypoint), ci);
    }

    @Inject(method = "untrackWaypoint" + WAYPOINT, at = @At("HEAD"), cancellable = true)
    private void tessellate$untrack(WaypointTransmitter waypoint, CallbackInfo ci) {
        ServerWaypointManager self = tessellate$self();
        tessellate$defer(() -> self.untrackWaypoint(waypoint), ci);
    }

    @Inject(method = "remakeConnections" + WAYPOINT, at = @At("HEAD"), cancellable = true)
    private void tessellate$remake(WaypointTransmitter waypoint, CallbackInfo ci) {
        ServerWaypointManager self = tessellate$self();
        tessellate$defer(() -> {
            if (tessellate$belongsHere(waypoint)) {
                self.remakeConnections(waypoint);
            }
        }, ci);
    }

    @Inject(method = "addPlayer" + PLAYER, at = @At("HEAD"), cancellable = true)
    private void tessellate$addPlayer(ServerPlayer player, CallbackInfo ci) {
        ServerWaypointManager self = tessellate$self();
        tessellate$defer(() -> {
            if (tessellate$belongsHere(player)) {
                self.addPlayer(player);
            }
        }, ci);
    }

    @Inject(method = "updatePlayer" + PLAYER, at = @At("HEAD"), cancellable = true)
    private void tessellate$updatePlayer(ServerPlayer player, CallbackInfo ci) {
        ServerWaypointManager self = tessellate$self();
        tessellate$defer(() -> {
            if (this.players.contains(player)) {
                self.updatePlayer(player);
            }
        }, ci);
    }

    @Inject(method = "removePlayer" + PLAYER, at = @At("HEAD"), cancellable = true)
    private void tessellate$removePlayer(ServerPlayer player, CallbackInfo ci) {
        ServerWaypointManager self = tessellate$self();
        tessellate$defer(() -> self.removePlayer(player), ci);
    }

    @Inject(method = "breakAllConnections()V", at = @At("HEAD"), cancellable = true)
    private void tessellate$breakAll(CallbackInfo ci) {
        ServerWaypointManager self = tessellate$self();
        tessellate$defer(self::breakAllConnections, ci);
    }
}
