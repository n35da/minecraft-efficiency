package org.texboobcat.tessellate.mixin.timing;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.BooleanSupplier;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.texboobcat.tessellate.region.PhaseStats;

// Times vanilla's chunk-ticket updates and the chunk map's loading, saving and unloading work on
// the main thread. Timing only; see MinecraftServerTimingMixin.
@Mixin(ServerChunkCache.class)
public abstract class ServerChunkCacheTimingMixin {

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerChunkCache;runDistanceManagerUpdates()Z"),
        require = 0)
    private boolean tessellate$timeTicketUpdates(ServerChunkCache cache,
            Operation<Boolean> original) {
        long start = PhaseStats.begin(PhaseStats.Phase.CHUNK_TICKETS);
        try {
            return original.call(cache);
        } finally {
            PhaseStats.end(PhaseStats.Phase.CHUNK_TICKETS, start);
        }
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ChunkMap;tick(Ljava/util/function/BooleanSupplier;)V"),
        require = 0)
    private void tessellate$timeChunkMap(ChunkMap chunkMap, BooleanSupplier haveTime,
            Operation<Void> original) {
        PhaseStats.measure(PhaseStats.Phase.CHUNK_MAP, () -> original.call(chunkMap, haveTime));
    }
}
