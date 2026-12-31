package org.texboobcat.tessellate.mixin.accessor;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.Ticket;
import net.minecraft.util.SortedArraySet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(DistanceManager.class)
public interface DistanceManagerAccessor {

    // The chunks players were last recorded in; its keys drive vanilla's "a player within 8 chunks".
    @Accessor("playersPerChunk")
    it.unimi.dsi.fastutil.longs.Long2ObjectMap<it.unimi.dsi.fastutil.objects.ObjectSet<
        net.minecraft.server.level.ServerPlayer>> tessellate$getPlayersPerChunk();

    // Read by the game tests only.
    @Accessor("tickets")
    Long2ObjectOpenHashMap<SortedArraySet<Ticket<?>>> tessellate$getTickets();
}
