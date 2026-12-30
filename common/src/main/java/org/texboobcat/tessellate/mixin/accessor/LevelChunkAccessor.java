package org.texboobcat.tessellate.mixin.accessor;

import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

// Whether a chunk is still loaded: unloading clears it before the chunk leaves the level, so a
// worker's chunk cache can tell a stale entry (WorkerChunkCache).
@Mixin(LevelChunk.class)
public interface LevelChunkAccessor {
    @Accessor("loaded")
    boolean tessellate$loaded();
}
