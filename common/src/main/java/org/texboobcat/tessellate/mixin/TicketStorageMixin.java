package org.texboobcat.tessellate.mixin;

import net.minecraft.server.level.Ticket;
import net.minecraft.world.level.TicketStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.texboobcat.tessellate.region.DeferredMainThreadWork;
import org.texboobcat.tessellate.region.MainThreadBoundaries;
import org.texboobcat.tessellate.region.RegionWorkers;

// Chunk tickets live in plain fastutil maps and feed the DistanceManager's level trackers, which
// the main thread also runs. An ender pearl, a portal or a mod adding or removing a ticket from a
// region worker would edit them while the main thread or another worker does, and corrupt them
// (C2ME + Carpet fake players hit this as an ArrayIndexOutOfBoundsException in
// LongLinkedOpenHashSet). Workers hand the change to the main thread, which applies it after the
// region phase of the same tick, before the next distance-manager update.
@Mixin(TicketStorage.class)
public abstract class TicketStorageMixin {

    @Inject(method = "addTicket(JLnet/minecraft/server/level/Ticket;)Z", at = @At("HEAD"),
        cancellable = true)
    private void tessellate$deferWorkerAdd(long key, Ticket ticket,
                                         CallbackInfoReturnable<Boolean> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        TicketStorage self = (TicketStorage) (Object) this;
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.CHUNK_TICKETS,
            () -> self.addTicket(key, ticket));
        cir.setReturnValue(true);
    }

    @Inject(method = "removeTicket(JLnet/minecraft/server/level/Ticket;)Z", at = @At("HEAD"),
        cancellable = true)
    private void tessellate$deferWorkerRemove(long key, Ticket ticket,
                                            CallbackInfoReturnable<Boolean> cir) {
        if (!RegionWorkers.isWorkerThread()) {
            return;
        }
        TicketStorage self = (TicketStorage) (Object) this;
        DeferredMainThreadWork.defer(MainThreadBoundaries.Boundary.CHUNK_TICKETS,
            () -> self.removeTicket(key, ticket));
        cir.setReturnValue(true);
    }
}
