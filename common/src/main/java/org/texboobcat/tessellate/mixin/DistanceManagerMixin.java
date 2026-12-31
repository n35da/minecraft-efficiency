package org.texboobcat.tessellate.mixin;

import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.Ticket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

// Chunk tickets live in plain fastutil maps and feed the DistanceManager's level trackers, which
// the main thread also runs. An ender pearl, a portal or a mod adding or removing a ticket from a
// region worker would edit them while the main thread or another worker does, and corrupt them
// (C2ME + Carpet fake players hit this as an ArrayIndexOutOfBoundsException in
// LongLinkedOpenHashSet). Workers hand the change to the main thread, which applies it after the
// region phase of the same tick, before the next distance-manager update.
@Mixin(DistanceManager.class)
public abstract class DistanceManagerMixin {

    @Shadow
    abstract void addTicket(long chunkPos, Ticket<?> ticket);

    @Shadow
    abstract void removeTicket(long chunkPos, Ticket<?> ticket);

    @Inject(method = "addTicket(JLnet/minecraft/server/level/Ticket;)V", at = @At("HEAD"),
        cancellable = true)
    private void tessellate$deferWorkerAdd(long chunkPos, Ticket<?> ticket, CallbackInfo ci) {
        if (RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.CHUNK_TICKETS,
                () -> this.addTicket(chunkPos, ticket));
            ci.cancel();
        }
    }

    @Inject(method = "removeTicket(JLnet/minecraft/server/level/Ticket;)V", at = @At("HEAD"),
        cancellable = true)
    private void tessellate$deferWorkerRemove(long chunkPos, Ticket<?> ticket, CallbackInfo ci) {
        if (RegionWorkers.isWorkerThread()) {
            DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.CHUNK_TICKETS,
                () -> this.removeTicket(chunkPos, ticket));
            ci.cancel();
        }
    }
}
