package org.texboobcat.tessellate.mixin.timing;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.texboobcat.tessellate.region.PhaseStats;

@Mixin(ChunkMap.class)
public abstract class ChunkMapTimingMixin {

    @WrapMethod(method = "save", require = 0)
    private boolean tessellate$timeSave(ChunkAccess chunk, Operation<Boolean> original) {
        if (!chunk.isUnsaved()) {
            return original.call(chunk);
        }
        long start = PhaseStats.begin(PhaseStats.Phase.CHUNK_SAVES);
        try {
            return original.call(chunk);
        } finally {
            PhaseStats.end(PhaseStats.Phase.CHUNK_SAVES, start);
        }
    }
}
